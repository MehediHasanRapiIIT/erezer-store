package kn.org.deliverybackend.service;

import kn.org.deliverybackend.dto.OrderDTO;
import kn.org.deliverybackend.dto.OrderSummaryDTO;
import kn.org.deliverybackend.dto.order.OrderStatusUpdateRequestDTO;
import org.springframework.data.domain.Page;

import java.util.List;
import java.util.UUID;

public interface OrderHistoryService {

    List<OrderDTO> getOrderHistory(UUID userId);

    /** The customer's order history one page at a time, newest first, without deleted orders. */
    Page<OrderDTO> getOrderHistoryPage(UUID userId, int page, int size);
    OrderDTO getOrderDetails(UUID userId, UUID orderId);

    /** Admin: fetch one order (with enriched customer/items) by id. */
    OrderDTO getOrderByIdForAdmin(UUID orderId);
    /**
     * The admin order list, newest first. Every filter is optional. {@code fromDate}/{@code toDate}
     * are shop days (Asia/Dhaka), both inclusive; {@code q} searches the order number, the customer's
     * name, phone and email, and the address; {@code payment} is CASH, BKASH, CARD, ...
     */
    Page<OrderDTO> getOrdersPaged(int page, int size, String status, String excludeStatus,
                                  String fromDate, String toDate, String q, String payment);

    /**
     * Admin-driven status update with full audit (state-machine validated, history row,
     * customer email notification). Use this for /admin/orders/{id}/status.
     */
    OrderDTO updateOrderStatus(UUID orderId, OrderStatusUpdateRequestDTO request, String changedBy);

    /**
     * A status changed in Erezer Invoice. Applied like a staff change (emails, SMS, stock, timeline), but it may skip
     * steps, and is ignored when it would move the order back.
     *
     * @return whether the order changed
     */
    boolean applyFromInvoiceApp(UUID orderId, kn.org.deliverybackend.enumeration.OrderStatus target, String note,
                                String changedBy, String courierName, String trackingNumber, String trackingUrl,
                                boolean quiet);

    /** @deprecated kept for any legacy callers; prefer the richer overload. */
    @Deprecated
    OrderDTO updateOrderStatus(UUID orderId, String status);

    OrderSummaryDTO getSummary();

    /** The orders of some shop days (either end blank: no limit), every status: how many, how each ended up, and their amount. */
    kn.org.deliverybackend.dto.order.OrderDaySummaryDTO getPeriodSummary(String fromDate, String toDate);
}
