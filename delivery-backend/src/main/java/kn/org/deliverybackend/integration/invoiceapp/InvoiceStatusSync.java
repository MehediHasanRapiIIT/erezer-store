package kn.org.deliverybackend.integration.invoiceapp;

import kn.org.deliverybackend.entity.InvoiceAppSync;
import kn.org.deliverybackend.entity.Order;
import kn.org.deliverybackend.entity.OrderInvoiceSend;
import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.CancelReply;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.KeyRefusedException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.OrderRefusedException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.StatusChange;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.StatusPage;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppClient.UnreachableException;
import kn.org.deliverybackend.integration.invoiceapp.InvoiceAppSettingsService.Connection;
import kn.org.deliverybackend.repository.InvoiceAppSyncRepository;
import kn.org.deliverybackend.repository.OrderInvoiceSendRepository;
import kn.org.deliverybackend.repository.OrderRepository;
import kn.org.deliverybackend.service.OrderHistoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Statuses changed in Erezer Invoice come back to the shop's orders, every two minutes (and on "Check now"): the
 * customer then gets the same email, SMS and app notification as when staff change it here, and a parcel booked with
 * Steadfast brings its tracking number and link. A customer who cancels on the website is passed on to Erezer Invoice.
 *
 * <p>Erezer Invoice keeps its list of changes, so nothing is lost while either side is down: the next check carries on
 * from the last change taken. Only orders that were sent there are touched; a change that would move an order back
 * here is not applied (the order page shows the difference).
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class InvoiceStatusSync {

    static final int PAGE_SIZE = 200;
    /** Pages taken in one check, so a long backlog never ties the server up; the next check carries on. */
    static final int MAX_PAGES = 10;
    static final String STEADFAST_TRACKING = "https://steadfast.com.bd/t/";

    private final InvoiceAppSettingsService settings;
    private final InvoiceAppClient client;
    private final InvoiceAppSyncRepository syncRepository;
    private final OrderInvoiceSendRepository sentRepository;
    private final OrderRepository orderRepository;
    private final OrderHistoryService orderHistory;
    private final InvoiceEditSync editSync;
    private final Clock clock = Clock.systemUTC();
    private final AtomicBoolean running = new AtomicBoolean();

    /**
     * How a check went. {@code error} is why it couldn't finish, null when it did. {@code firstLook}: this was the first
     * check, which only noted each order's status there (seen orders) and changed nothing here.
     */
    public record Result(int seen, int applied, String error, boolean firstLook, int edited) {

        Result(int seen, int applied, String error) {
            this(seen, applied, error, false, 0);
        }

        Result(int seen, int applied, String error, boolean firstLook) {
            this(seen, applied, error, firstLook, 0);
        }
    }

    /** The first look reads Erezer Invoice's whole list; this keeps even a huge one bounded. */
    static final int MAX_FIRST_LOOK_PAGES = 1000;

    @Scheduled(fixedDelayString = "${app.invoice-app.sync-ms:120000}", initialDelayString = "${app.invoice-app.sync-initial-ms:60000}")
    public void every2Minutes() {
        try {
            check();
        } catch (RuntimeException e) {
            log.warn("Erezer Invoice status check failed: {}", e.toString());
        }
    }

    /** One check now: customer cancellations still to pass on, then the new status changes. */
    public Result check() {
        if (!running.compareAndSet(false, true)) {
            return new Result(0, 0, "A check is already running. Try again in a moment.");
        }
        try {
            return checkOnce();
        } finally {
            running.set(false);
        }
    }

    /** Statuses coming back are on (the default) and Erezer Invoice is connected. */
    public boolean active() {
        return state().isOn() && settings.connection().isPresent();
    }

    /** Staff change this order's status in Erezer Invoice, not here: it was sent there and statuses come back. */
    public boolean followsInvoice(UUID orderId) {
        return orderId != null && sentRepository.existsById(orderId) && active();
    }

    public InvoiceAppSync state() {
        return syncRepository.findById(InvoiceAppSync.ID).orElseGet(() -> {
            InvoiceAppSync fresh = new InvoiceAppSync();
            fresh.setId(InvoiceAppSync.ID);
            return syncRepository.save(fresh);
        });
    }


    // ── a check ──────────────────────────────────────────────────────────────

    private Result checkOnce() {
        InvoiceAppSync s = state();
        Optional<Connection> connection = settings.connection();
        if (!s.isOn() || connection.isEmpty()) {
            return new Result(0, 0, null);
        }
        Connection to = connection.get();
        int seen = 0;
        int applied = 0;
        try {
            for (OrderInvoiceSend pending : sentRepository.findByCancelPendingTrue()) {
                passOnCancel(to, pending);
            }
            editSync.retryPending(to);
            if (!s.isStarted()) {
                return firstLook(to, s);
            }
            long after = s.getLastChange();
            for (int page = 0; page < MAX_PAGES; page++) {
                StatusPage changes = client.statusChanges(to, after, PAGE_SIZE);
                for (StatusChange change : changes.changes()) {
                    seen++;
                    try {
                        if (apply(change)) applied++;
                    } catch (RuntimeException e) {
                        // One odd change never blocks the rest; it is in the log.
                        log.warn("Erezer Invoice change {} ({} → {}) not applied: {}", change.id(), change.orderNumber(),
                                change.toStatus(), e.toString());
                    }
                    after = Math.max(after, change.id());
                }
                s.setLastChange(after);
                syncRepository.save(s);
                if (!changes.more()) break;
            }
            // Order changes made there come after its statuses, so a product change lands on the latest status.
            int edited = editSync.pull(to, s, true);
            s.setLastError(null);
            return new Result(seen, applied, null, false, edited);
        } catch (KeyRefusedException | UnreachableException e) {
            s.setLastError(cut(e.getMessage(), 500));
            return new Result(seen, applied, e.getMessage());
        } finally {
            s.setCheckedAt(clock.instant());
            syncRepository.save(s);
            if (applied > 0) log.info("Erezer Invoice: {} order status(es) updated", applied);
        }
    }

    /**
     * "Start from now": reads Erezer Invoice's list to its end, notes where each sent order stands there (shown on the
     * order page when it differs), and moves no order and sends no email. From the next check on, changes apply.
     */
    private Result firstLook(Connection to, InvoiceAppSync s) {
        java.util.Map<String, StatusChange> latest = new java.util.LinkedHashMap<>();
        long after = s.getLastChange();
        for (int page = 0; page < MAX_FIRST_LOOK_PAGES; page++) {
            StatusPage changes = client.statusChanges(to, after, PAGE_SIZE);
            for (StatusChange change : changes.changes()) {
                if (change.orderNumber() != null) latest.put(change.orderNumber(), change);
                after = Math.max(after, change.id());
            }
            if (!changes.more()) break;
        }
        int noted = 0;
        for (StatusChange change : latest.values()) {
            Order order = orderRepository.findByOrderNumberAndDeletedFalse(change.orderNumber()).orElse(null);
            OrderInvoiceSend sent = order == null ? null : sentRepository.findById(order.getId()).orElse(null);
            if (sent == null) continue;
            sent.setInvoiceStatus(change.currentStatus() != null ? change.currentStatus() : change.toStatus());
            sent.setInvoiceStatusAt(change.changedAt() == null ? clock.instant() : change.changedAt());
            sentRepository.save(sent);
            noted++;
        }
        s.setLastChange(after);
        editSync.pull(to, s, false);   // old order changes there are behind us too
        s.setStarted(true);
        s.setLastError(null);
        log.info("Erezer Invoice: first look, noted {} order(s); changes apply from now on", noted);
        return new Result(noted, 0, null, true);
    }

    /** @return whether the shop's order moved */
    boolean apply(StatusChange change) {
        Order order = change.orderNumber() == null ? null
                : orderRepository.findByOrderNumberAndDeletedFalse(change.orderNumber()).orElse(null);
        if (order == null) return false;
        OrderInvoiceSend sent = sentRepository.findById(order.getId()).orElse(null);
        if (sent == null) return false;   // never sent from here: not ours to follow

        // What Erezer Invoice says now, shown on the order page, even when it isn't applied here.
        sent.setInvoiceStatus(change.toStatus());
        sent.setInvoiceStatusAt(change.changedAt() == null ? clock.instant() : change.changedAt());
        if ("CANCELLED".equals(change.toStatus())) {
            sent.setCancelPending(false);
        }
        sentRepository.save(sent);

        OrderStatus target = toShop(change.toStatus());
        if (target == null) return false;

        String who = change.changedByName() == null || change.changedByName().isBlank() ? "staff" : change.changedByName().trim();
        String courier = null;
        String tracking = null;
        String trackingUrl = null;
        if (target == OrderStatus.SHIPPED) {
            courier = blankToNull(change.courier());
            tracking = blankToNull(change.trackingNumber());
            trackingUrl = trackingUrl(courier, tracking);
        }
        // Erezer Invoice's notes are written for staff; the customer sees a status change's note, so none goes along.
        return orderHistory.applyFromInvoiceApp(order.getId(), target, null, cut("Erezer Invoice: " + who, 200),
                courier, tracking, trackingUrl, false);
    }

    /**
     * Erezer Invoice is ahead and the shop can follow (e.g. Delivered there, Placed here, after "start from now"):
     * whether staff may bring the order up to date.
     */
    public boolean canMatch(String shopStatus, String invoiceStatus) {
        OrderStatus target = toShop(invoiceStatus);
        OrderStatus current = shopStatus == null ? null : OrderStatus.parse(shopStatus).orElse(null);
        return target != null && current != null && OrderStatus.canFollowAhead(current, target);
    }

    /**
     * Staff bring a sent order up to Erezer Invoice's status, quietly: the shop's record catches up, the customer
     * isn't emailed or texted again.
     *
     * @return the status it moved to
     */
    public OrderStatus match(UUID orderId, String staffName) {
        OrderInvoiceSend sent = sentRepository.findById(orderId).orElseThrow(() ->
                new kn.org.deliverybackend.exception.InvalidRequestException("This order wasn't sent to Erezer Invoice."));
        Order order = orderRepository.findById(orderId).orElseThrow(() ->
                new kn.org.deliverybackend.exception.ResourceNotFoundException("Order not found."));
        if (!canMatch(order.getOrderStatus(), sent.getInvoiceStatus())) {
            throw new kn.org.deliverybackend.exception.InvalidRequestException(
                    "Nothing to match: Erezer Invoice isn't ahead of the shop for this order.");
        }
        OrderStatus target = toShop(sent.getInvoiceStatus());
        orderHistory.applyFromInvoiceApp(orderId, target, null,
                cut("Matched Erezer Invoice: " + (staffName == null ? "staff" : staffName), 200), null, null, null, true);
        return target;
    }

    /** The status a match would move the order to, or null. */
    public OrderStatus matchTarget(UUID orderId) {
        OrderInvoiceSend sent = sentRepository.findById(orderId).orElse(null);
        return sent == null ? null : toShop(sent.getInvoiceStatus());
    }

    // ── customer cancellations ───────────────────────────────────────────────

    /** The customer cancelled a sent order here: tell Erezer Invoice, now or at the next check. */
    public void customerCancelled(UUID orderId, String reason) {
        if (!state().isOn()) return;   // switched off: the two go their own ways
        OrderInvoiceSend sent = sentRepository.findById(orderId).orElse(null);
        // Cancelled because Erezer Invoice said so: nothing to tell it.
        if (sent == null || "CANCELLED".equals(sent.getInvoiceStatus())) return;
        sent.setCancelPending(true);
        sent.setCancelReason(cut(reason, 500));
        sentRepository.save(sent);
        settings.connection().ifPresent(to -> {
            try {
                passOnCancel(to, sent);
            } catch (KeyRefusedException | UnreachableException e) {
                log.info("Customer cancel of order {} will be passed to Erezer Invoice later: {}", orderId, e.getMessage());
            }
        });
    }

    private void passOnCancel(Connection to, OrderInvoiceSend sent) {
        Order order = orderRepository.findById(sent.getOrderId()).orElse(null);
        if (order == null || order.getOrderNumber() == null) {
            sent.setCancelPending(false);
            sentRepository.save(sent);
            return;
        }
        try {
            CancelReply reply = client.cancel(to, order.getOrderNumber(), sent.getCancelReason());
            sent.setCancelPending(false);
            if (reply.status() != null) {
                sent.setInvoiceStatus(reply.status());
                sent.setInvoiceStatusAt(clock.instant());
            }
            sent.setCancelProblem("TOO_LATE".equals(reply.outcome())
                    ? "The customer cancelled on the website, but in Erezer Invoice it is already "
                            + label(reply.status()) + ". Stop the parcel there if you can."
                    : null);
        } catch (OrderRefusedException e) {
            // Erezer Invoice no longer has it (deleted there): nothing to cancel.
            sent.setCancelPending(false);
            sent.setCancelProblem(cut("Erezer Invoice couldn't cancel it: " + e.getMessage(), 500));
        }
        sentRepository.save(sent);
    }

    // ── the pieces ───────────────────────────────────────────────────────────

    /** Erezer Invoice's status as the shop's; null for those the shop has no step for (Placed, Hold). */
    static OrderStatus toShop(String invoiceStatus) {
        if (invoiceStatus == null) return null;
        return switch (invoiceStatus) {
            case "ACCEPTED" -> OrderStatus.ACCEPTED;
            case "CALL_CONFIRMED" -> OrderStatus.CALL_CONFIRMED;
            case "PROCESSING" -> OrderStatus.PROCESSING;
            case "SHIPPED" -> OrderStatus.SHIPPED;
            case "OUT_FOR_DELIVERY" -> OrderStatus.OUT_FOR_DELIVERY;
            case "DELIVERED" -> OrderStatus.DELIVERED;
            case "CANCELLED" -> OrderStatus.CANCELLED;
            case "RETURNED" -> OrderStatus.RETURNED;
            default -> null;   // PLACED, ON_HOLD, IN_PRODUCTION
        };
    }

    /** Steadfast's public tracking page for the parcel; none for other couriers. */
    static String trackingUrl(String courier, String tracking) {
        if (courier == null || tracking == null || !courier.toLowerCase(Locale.ROOT).contains("steadfast")) return null;
        if (!tracking.matches("^[A-Za-z0-9-]{1,80}$")) return null;
        return STEADFAST_TRACKING + tracking;
    }

    /** "Out for delivery", "Hold"… as Erezer Invoice calls them. */
    static String label(String status) {
        if (status == null) return "moved on";
        if (status.equals("ON_HOLD")) return "on hold";
        if (status.equals("CALL_CONFIRMED")) return "call confirmed";
        return status.replace('_', ' ').toLowerCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String cut(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}
