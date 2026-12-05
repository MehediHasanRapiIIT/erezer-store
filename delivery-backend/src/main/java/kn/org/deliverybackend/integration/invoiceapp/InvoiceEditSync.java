package kn.org.deliverybackend.integration.invoiceapp;

import kn.org.deliverybackend.dto.OrderEditRequestDTO;
import kn.org.deliverybackend.entity.InvoiceAppSync;
import kn.org.deliverybackend.entity.Order;
import kn.org.deliverybackend.entity.OrderInvoiceSend;
import kn.org.deliverybackend.entity.OrderItem;
import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.exception.InvalidRequestException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.EditItem;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.EditPage;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.KeyRefusedException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.OrderEdit;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.OrderRefusedException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.Reply;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.UnreachableException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppDtos.Outcome;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppSettingsService.Connection;
import kn.org.deliverybackend.repository.InvoiceAppSyncRepository;
import kn.org.deliverybackend.repository.OrderInvoiceSendRepository;
import kn.org.deliverybackend.repository.OrderRepository;
import kn.org.deliverybackend.service.impl.OrderEditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Changes to a sent order, both ways, until it is shipped:
 * <ul>
 * <li>Staff edit it here (or the customer changes their phone or address on the website): Erezer Invoice gets the
 * order as it is now, at once ({@link #pushSoon}); if it can't be reached, at the next check.</li>
 * <li>Staff edit it in Erezer Invoice: every check reads those edits ({@link #pull}) and applies them here the way
 * Edit Order does, so website stock follows. A product added there comes across when its code (with size and colour)
 * is a shop product; otherwise the order page says so.</li>
 * </ul>
 * A change that came from the other side is never sent back. Once the order is shipped, neither side changes it.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class InvoiceEditSync {

    static final int PAGE_SIZE = 100;
    static final int MAX_PAGES = 10;

    private final InvoiceAppSettingsService settings;
    private final InvoiceAppClient client;
    private final InvoiceAppSyncRepository syncRepository;
    private final OrderInvoiceSendRepository sentRepository;
    private final OrderRepository orderRepository;
    private final InvoiceOrderBuilder builder;
    private final OrderEditService orderEditService;

    // ── the rule ─────────────────────────────────────────────────────────────

    /** Changes go both ways: statuses come back (the switch is on) and Erezer Invoice is connected. */
    boolean active() {
        InvoiceAppSync s = syncRepository.findById(InvoiceAppSync.ID).orElse(null);
        return (s == null || s.isOn()) && settings.connection().isPresent();
    }

    /** Shipped (or further) and in Erezer Invoice: the order can't be changed any more, here or there. */
    public boolean editingClosed(UUID orderId) {
        if (orderId == null || !sentRepository.existsById(orderId) || !active()) return false;
        return orderRepository.findById(orderId).map(o -> shippedOrDone(o.getOrderStatus())).orElse(false);
    }

    static boolean shippedOrDone(String status) {
        OrderStatus s = OrderStatus.parse(status).map(OrderStatus::normalize).orElse(OrderStatus.PLACED);
        return s == OrderStatus.SHIPPED || s == OrderStatus.OUT_FOR_DELIVERY || s == OrderStatus.DELIVERED
                || s == OrderStatus.CANCELLED || s == OrderStatus.RETURNED;
    }

    // ── here → Erezer Invoice ────────────────────────────────────────────────

    /** The order was changed here: tell Erezer Invoice in the background, so the person saving isn't kept waiting. */
    @Async
    public void pushSoon(UUID orderId) {
        try {
            push(orderId);
        } catch (RuntimeException e) {
            log.warn("Order {} change not passed to Erezer Invoice: {}", orderId, e.toString());
        }
    }

    /** Sends the order as it is now; when Erezer Invoice can't be reached, it waits for the next check. */
    public void push(UUID orderId) {
        OrderInvoiceSend sent = sentRepository.findById(orderId).orElse(null);
        if (sent == null || !active()) return;
        Order order = orderRepository.findById(orderId).orElse(null);
        if (order == null || shippedOrDone(order.getOrderStatus())) return;
        Optional<Connection> to = settings.connection();
        if (to.isEmpty()) return;
        sent.setEditPending(true);
        sentRepository.save(sent);
        try {
            send(to.get(), sent, order);
        } catch (KeyRefusedException | UnreachableException e) {
            log.info("Order {} change waits for Erezer Invoice: {}", order.getOrderNumber(), e.getMessage());
        }
    }

    /** Changes Erezer Invoice couldn't get before; called by every check. */
    void retryPending(Connection to) {
        for (OrderInvoiceSend sent : sentRepository.findByEditPendingTrue()) {
            Order order = orderRepository.findById(sent.getOrderId()).orElse(null);
            if (order == null || shippedOrDone(order.getOrderStatus())) {
                sent.setEditPending(false);
                sentRepository.save(sent);
                continue;
            }
            send(to, sent, order);
        }
    }

    private void send(Connection to, OrderInvoiceSend sent, Order order) {
        try {
            InvoiceOrderBuilder.Prepared prepared = builder.build(order);
            Reply reply = client.update(to, order.getOrderNumber(), prepared);
            sent.setEditProblem(reply.outcome() == Outcome.FAILED
                    ? cut("Erezer Invoice didn't take the change: " + (reply.message() == null ? "no reason given." : reply.message()), 500)
                    : null);
        } catch (IllegalArgumentException | OrderRefusedException e) {
            sent.setEditProblem(cut("Erezer Invoice didn't take the change: " + e.getMessage(), 500));
        }
        sent.setEditPending(false);
        sentRepository.save(sent);
    }

    // ── Erezer Invoice → here ────────────────────────────────────────────────

    /**
     * Applies staff edits made in Erezer Invoice after the last one taken. With {@code apply} false (the first look
     * after switching on) it only moves past them.
     *
     * @return how many orders changed here
     */
    int pull(Connection to, InvoiceAppSync state, boolean apply) {
        int applied = 0;
        long after = state.getLastEdit();
        for (int page = 0; page < (apply ? MAX_PAGES : 1000); page++) {
            EditPage edits = client.orderEdits(to, after, PAGE_SIZE);
            for (OrderEdit edit : edits.edits()) {
                if (apply) {
                    try {
                        if (applyEdit(edit)) applied++;
                    } catch (RuntimeException e) {
                        log.warn("Erezer Invoice edit {} of {} not applied: {}", edit.id(), edit.orderNumber(), e.toString());
                    }
                }
                after = Math.max(after, edit.id());
            }
            state.setLastEdit(after);
            syncRepository.save(state);
            if (!edits.more()) break;
        }
        return applied;
    }

    /** @return whether the order here changed */
    boolean applyEdit(OrderEdit edit) {
        Order order = edit.orderNumber() == null ? null
                : orderRepository.findByOrderNumberAndDeletedFalse(edit.orderNumber()).orElse(null);
        if (order == null) return false;
        OrderInvoiceSend sent = sentRepository.findById(order.getId()).orElse(null);
        if (sent == null) return false;
        if (shippedOrDone(order.getOrderStatus())) {
            sent.setEditProblem("It was changed in Erezer Invoice after it was shipped here, so the change wasn't copied.");
            sentRepository.save(sent);
            return false;
        }

        Map<String, OrderItem> lines = builder.linesByKey(order);
        List<OrderEditRequestDTO.Line> wanted = new ArrayList<>();
        List<String> notShopProducts = new ArrayList<>();
        for (EditItem item : edit.items()) {
            if (InvoiceOrderBuilder.isChargeLine(item.productCode(), item.productName())) continue;
            OrderItem line = lines.get(InvoiceOrderBuilder.key(item.productCode(), item.size(), item.color(), item.productName()));
            OrderEditRequestDTO.Line want = new OrderEditRequestDTO.Line();
            want.setQuantity(item.quantity());
            want.setUnitPrice(item.unitPrice());
            if (line != null) {
                want.setId(line.getId());
            } else {
                Optional<InvoiceOrderBuilder.Pick> pick = builder.findProduct(item.productCode(), item.size(), item.color());
                if (pick.isEmpty()) {
                    notShopProducts.add(item.productName() + (item.productCode() == null ? "" : " (" + item.productCode() + ")"));
                    continue;
                }
                want.setProductId(pick.get().productId());
                want.setVariantId(pick.get().variantId());
            }
            wanted.add(want);
        }

        OrderEditRequestDTO request = new OrderEditRequestDTO();
        if (edit.customer() != null) {
            request.setCustomerName(edit.customer().name());
            request.setCustomerPhone(edit.customer().phone());
            request.setCustomerEmail(edit.customer().email());
            request.setDeliveryAddress(edit.customer().address());
        }
        request.setShippingFee(edit.deliveryCharge());
        request.setDiscountAmount(edit.discount());
        if (!wanted.isEmpty()) request.setItems(wanted);

        String who = edit.editedByName() == null || edit.editedByName().isBlank() ? "staff" : edit.editedByName().trim();
        List<String> changes;
        try {
            changes = orderEditService.edit(order.getId(), request, true, cut("Erezer Invoice: " + who, 200));
        } catch (InvalidRequestException e) {
            sent.setEditProblem(cut("A change made in Erezer Invoice couldn't be copied here: " + e.getMessage(), 500));
            sentRepository.save(sent);
            return false;
        }
        sent.setEditProblem(notShopProducts.isEmpty() ? null : cut((notShopProducts.size() == 1
                ? "A product added in Erezer Invoice isn't a shop product, so it isn't on the order here: "
                : notShopProducts.size() + " products added in Erezer Invoice aren't shop products, so they aren't on the order here: ")
                + String.join(", ", notShopProducts) + ". The totals differ.", 500));
        sentRepository.save(sent);
        if (!changes.isEmpty()) {
            log.info("Order {} changed from Erezer Invoice by {}: {}", order.getOrderNumber(), who, changes);
        }
        return !changes.isEmpty();
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
