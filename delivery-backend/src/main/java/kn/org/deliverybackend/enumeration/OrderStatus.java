package kn.org.deliverybackend.enumeration;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Erezer order lifecycle.
 *
 * Each constant declares the set of statuses it may transition into. Statuses
 * without an entry in {@link #ALLOWED_TRANSITIONS} are terminal.
 *
 * Legacy data from the delivery-app era used "PENDING" as the initial status.
 * That value is retained here as a deprecated alias so existing rows still
 * parse; new orders are created with {@link #PLACED}.
 */
public enum OrderStatus {
    PLACED,
    ACCEPTED,
    /**
     * Staff rang the customer and the order is real. An optional step, for the
     * shop only: no email, SMS or app message, and customers see it as
     * {@link #ACCEPTED} (see {@link #forCustomer()}).
     */
    CALL_CONFIRMED,
    IN_PRODUCTION,
    PROCESSING,
    SHIPPED,
    OUT_FOR_DELIVERY,
    DELIVERED,
    CANCELLED,
    RETURNED,

    /** @deprecated legacy initial state from the delivery-app era. Treated as {@link #PLACED}. */
    @Deprecated
    PENDING;

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = Map.of(
            PLACED,           EnumSet.of(ACCEPTED, CANCELLED),
            PENDING,          EnumSet.of(ACCEPTED, CANCELLED),
            // "In production" is no longer a step (2026-10-15); an order still
            // standing there from before can only move on to Processing.
            ACCEPTED,         EnumSet.of(CALL_CONFIRMED, PROCESSING, CANCELLED),
            CALL_CONFIRMED,   EnumSet.of(PROCESSING, CANCELLED),
            IN_PRODUCTION,    EnumSet.of(PROCESSING, CANCELLED),
            PROCESSING,       EnumSet.of(SHIPPED, CANCELLED),
            SHIPPED,          EnumSet.of(OUT_FOR_DELIVERY, DELIVERED, RETURNED),
            OUT_FOR_DELIVERY, EnumSet.of(DELIVERED, RETURNED),
            DELIVERED,        EnumSet.of(RETURNED)
            // CANCELLED and RETURNED are terminal.
    );

    private static final Set<OrderStatus> CANCELLABLE_BY_CUSTOMER =
            EnumSet.of(PLACED, PENDING, ACCEPTED, CALL_CONFIRMED);

    public Set<OrderStatus> nextStates() {
        return ALLOWED_TRANSITIONS.getOrDefault(this, Set.of());
    }

    public boolean canTransitionTo(OrderStatus next) {
        return nextStates().contains(next);
    }

    public boolean isTerminal() {
        return nextStates().isEmpty();
    }

    public boolean isCancellableByCustomer() {
        return CANCELLABLE_BY_CUSTOMER.contains(this);
    }

    /**
     * Parse a status string, accepting any case and the legacy "PENDING" alias.
     * Returns empty for unknown input — callers should reject with a 400.
     */
    public static Optional<OrderStatus> parse(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        try {
            return Optional.of(OrderStatus.valueOf(raw.trim().toUpperCase()));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /** The status as a customer sees it: the shop's own call check shows as Accepted. */
    public OrderStatus forCustomer() {
        return this == CALL_CONFIRMED ? ACCEPTED : normalize();
    }

    /** {@link #forCustomer()} for a stored status string; unknown values are left as they are. */
    public static String forCustomer(String raw) {
        return parse(raw).map(s -> s.forCustomer().name()).orElse(raw);
    }

    /** The way forward, in order; Cancelled and Returned branch off it. */
    private static final java.util.List<OrderStatus> FLOW = java.util.List.of(
            PLACED, ACCEPTED, CALL_CONFIRMED, IN_PRODUCTION, PROCESSING, SHIPPED, OUT_FOR_DELIVERY, DELIVERED);

    /**
     * Whether an order can be moved from {@code current} to {@code target} when steps may be skipped (statuses
     * coming from Erezer Invoice): forward only; cancelled before it is shipped, returned only after; nothing after
     * Cancelled or Returned.
     */
    public static boolean canFollowAhead(OrderStatus current, OrderStatus target) {
        OrderStatus from = current.normalize();
        OrderStatus to = target.normalize();
        if (from == to || from == CANCELLED || from == RETURNED || to == PENDING || to == IN_PRODUCTION) return false;
        int at = FLOW.indexOf(from);
        int shipped = FLOW.indexOf(SHIPPED);
        if (to == CANCELLED) return at < shipped;
        if (to == RETURNED) return at >= shipped;
        return FLOW.indexOf(to) > at;
    }

    /** Normalize legacy PENDING → PLACED for display & comparison purposes. */
    public OrderStatus normalize() {
        return this == PENDING ? PLACED : this;
    }
}
