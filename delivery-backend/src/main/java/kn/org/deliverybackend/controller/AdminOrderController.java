package kn.org.deliverybackend.controller;

import kn.org.deliverybackend.access.Perm;
import kn.org.deliverybackend.access.StaffAccess;
import kn.org.deliverybackend.access.RequiresPermission;
import jakarta.validation.Valid;
import kn.org.deliverybackend.dto.OrderDTO;
import kn.org.deliverybackend.dto.OrderSummaryDTO;
import kn.org.deliverybackend.dto.invoice.InvoiceSendResultDTO;
import kn.org.deliverybackend.dto.order.OrderStatusHistoryDTO;
import kn.org.deliverybackend.dto.order.OrderStatusUpdateRequestDTO;
import kn.org.deliverybackend.dto.order.OrderTrackingDTO;
import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.service.InvoiceService;
import kn.org.deliverybackend.service.OrderHistoryService;
import kn.org.deliverybackend.service.OrderService;
import kn.org.deliverybackend.service.impl.CustomerHistoryService;
import kn.org.deliverybackend.dto.order.CustomerHistoryDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/admin/orders")
@RequiredArgsConstructor
@CrossOrigin("*")
public class AdminOrderController {

    private final OrderHistoryService orderHistoryService;
    private final OrderService orderService;
    private final InvoiceService invoiceService;
    private final kn.org.deliverybackend.service.impl.OrderEditService orderEditService;
    private final CustomerHistoryService customerHistoryService;
    private final kn.org.deliverybackend.integration.invoiceapp.InvoiceStatusSync invoiceStatusSync;
    private final kn.org.deliverybackend.integration.invoiceapp.InvoiceEditSync invoiceEditSync;

    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/summary")
    public ResponseEntity<OrderSummaryDTO> getSummary() {
        return ResponseEntity.ok(orderHistoryService.getSummary());
    }

    /**
     * Totals for the dates the list shows, for the top of it (?fromDate=2026-11-15&toDate=2026-11-21;
     * leave both out for every order). The amount needs "See money totals".
     */
    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/period-summary")
    public ResponseEntity<kn.org.deliverybackend.dto.order.OrderDaySummaryDTO> getPeriodSummary(
            @RequestParam(required = false) String fromDate, @RequestParam(required = false) String toDate) {
        var day = orderHistoryService.getPeriodSummary(fromDate, toDate);
        return ResponseEntity.ok(StaffAccess.has(Perm.FINANCE_REVENUE) ? day : day.withoutAmount());
    }

    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/paged")
    public ResponseEntity<Page<OrderDTO>> getOrdersPaged(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String excludeStatus,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String payment) {
        return ResponseEntity.ok(orderHistoryService.getOrdersPaged(page, size, status, excludeStatus,
                fromDate, toDate, q, payment));
    }

    /**
     * Customer history for a page of the order list: for each order id, how many
     * other orders came from the same phone number (delivered, cancelled,
     * returned, still on their way). ?ids=a,b,c (at most a page's worth).
     */
    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/customer-history")
    public ResponseEntity<Map<UUID, CustomerHistoryDTO>> customerHistoryCounts(@RequestParam List<UUID> ids) {
        return ResponseEntity.ok(customerHistoryService.countsFor(ids));
    }

    /** The other orders from this order's phone number, newest first, with the counts. */
    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/{orderId}/customer-history")
    public ResponseEntity<CustomerHistoryDTO> customerHistory(@PathVariable UUID orderId) {
        return ResponseEntity.ok(customerHistoryService.historyFor(orderId));
    }

    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/{orderId}")
    public ResponseEntity<OrderDTO> getOrder(@PathVariable UUID orderId) {
        return ResponseEntity.ok(orderHistoryService.getOrderByIdForAdmin(orderId));
    }

    /** Invoice PDF for viewing / printing. */
    @RequiresPermission(Perm.ORDERS_INVOICE_PRINT)
    @GetMapping("/{orderId}/invoice/pdf")
    public ResponseEntity<byte[]> invoicePdf(@PathVariable UUID orderId) {
        byte[] pdf = invoiceService.generateInvoicePdf(orderId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"invoice-" + orderId + ".pdf\"")
                .body(pdf);
    }

    /** Emails the invoice PDF to the customer and sends a short SMS. */
    @RequiresPermission(Perm.ORDERS_INVOICE_SEND)
    @PostMapping("/{orderId}/invoice/send")
    public ResponseEntity<InvoiceSendResultDTO> sendInvoice(@PathVariable UUID orderId) {
        return ResponseEntity.ok(invoiceService.sendInvoice(orderId));
    }

    /**
     * State-machine-validated status update. Body shape:
     * <pre>
     *   { "status": "SHIPPED", "note": "...", "courierName": "DHL", "trackingNumber": "..." }
     * </pre>
     * Returns 400 if the requested transition is not allowed from the current
     * status. Persists an audit row and fires an email to the customer.
     */
    @RequiresPermission(value = {Perm.ORDERS_STATUS, Perm.ORDERS_CANCEL}, mode = RequiresPermission.Mode.ANY)
    @PatchMapping("/{orderId}/status")
    public ResponseEntity<OrderDTO> updateOrderStatus(
            @PathVariable UUID orderId,
            @Valid @RequestBody OrderStatusUpdateRequestDTO body,
            @AuthenticationPrincipal Jwt jwt) {
        // Cancelling is its own permission, separate from moving an order along.
        boolean cancelling = OrderStatus.parse(body.getStatus())
                .map(s -> s == OrderStatus.CANCELLED).orElse(false);
        StaffAccess.require(cancelling ? Perm.ORDERS_CANCEL : Perm.ORDERS_STATUS);
        if (invoiceStatusSync.followsInvoice(orderId)) {
            throw new kn.org.deliverybackend.exception.InvalidRequestException(
                    "This order is in Erezer Invoice, so its status is changed there. The change shows here within 2 minutes.");
        }
        StaffAccess.describe("Changed order status to " + body.getStatus());
        String changedBy = jwt != null
                ? jwt.getClaimAsString("preferred_username") != null
                        ? "admin:" + jwt.getClaimAsString("preferred_username")
                        : "admin:" + jwt.getSubject()
                : "admin";
        return ResponseEntity.ok(orderHistoryService.updateOrderStatus(orderId, body, changedBy));
    }

    /** Returns the full status-history timeline for an order. */
    /**
     * Corrects an order: the customer's details, the items and their quantities,
     * and (with "Change prices on an order") the prices. Stock follows the items.
     */
    @RequiresPermission(Perm.ORDERS_EDIT)
    @org.springframework.web.bind.annotation.PutMapping("/{orderId}")
    public ResponseEntity<OrderDTO> editOrder(@PathVariable UUID orderId,
                                              @RequestBody kn.org.deliverybackend.dto.OrderEditRequestDTO request) {
        if (invoiceEditSync.editingClosed(orderId)) {
            throw new kn.org.deliverybackend.exception.InvalidRequestException(
                    "This order is in Erezer Invoice and already shipped, so it can no longer be changed.");
        }
        String editor = kn.org.deliverybackend.access.StaffAccess.current()
                .map(staff -> staff.name() != null && !staff.name().isBlank() ? staff.name() : staff.username())
                .orElse("admin");
        java.util.List<String> changes = orderEditService.edit(orderId, request,
                kn.org.deliverybackend.access.StaffAccess.has(Perm.ORDERS_REPRICE), editor);
        if (!changes.isEmpty()) {
            invoiceEditSync.pushSoon(orderId);   // a sent order: Erezer Invoice gets the change too
            OrderDTO edited = orderHistoryService.getOrderByIdForAdmin(orderId);
            kn.org.deliverybackend.access.StaffAccess.describe("Edited order "
                    + (edited.getOrderNumber() != null ? edited.getOrderNumber() : orderId) + " (" + changes.size()
                    + (changes.size() == 1 ? " change)" : " changes)"));
            kn.org.deliverybackend.access.StaffAccess.details(String.join("; ", changes));
            return ResponseEntity.ok(edited);
        }
        return ResponseEntity.ok(orderHistoryService.getOrderByIdForAdmin(orderId));
    }

    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/{orderId}/track")
    public ResponseEntity<OrderTrackingDTO> getTracking(@PathVariable UUID orderId) {
        return ResponseEntity.ok(orderService.getOrderTracking(orderId));
    }

    /** Lists all status values + which transitions are legal from each. */
    @RequiresPermission(Perm.ORDERS_VIEW)
    @GetMapping("/statuses")
    public ResponseEntity<List<StatusOptionDTO>> getStatusOptions() {
        List<StatusOptionDTO> options = Arrays.stream(OrderStatus.values())
                .filter(s -> s != OrderStatus.PENDING) // hide deprecated alias from UI
                .map(s -> new StatusOptionDTO(
                        s.name(),
                        // In the order of the steps (Cancelled last), so the list reads the same every time.
                        s.nextStates().stream().sorted().map(Enum::name)
                                .collect(Collectors.toCollection(java.util.LinkedHashSet::new))))
                .collect(Collectors.toUnmodifiableList());
        return ResponseEntity.ok(options);
    }

    public record StatusOptionDTO(String status, Set<String> allowedNext) {}

    public record HistoryListResponse(List<OrderStatusHistoryDTO> history) {}
}
