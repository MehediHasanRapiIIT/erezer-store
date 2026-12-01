package kn.org.deliverybackend.enumeration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shop's optional "Call confirmed" step after Accepted. */
class OrderStatusTest {

    @Test
    void callConfirmedIsAnOptionalStepAfterAccepted() {
        assertThat(OrderStatus.ACCEPTED.nextStates())
                .containsExactlyInAnyOrder(OrderStatus.CALL_CONFIRMED, OrderStatus.PROCESSING, OrderStatus.CANCELLED);
        assertThat(OrderStatus.CALL_CONFIRMED.nextStates())
                .containsExactlyInAnyOrder(OrderStatus.PROCESSING, OrderStatus.CANCELLED);
        assertThat(OrderStatus.PLACED.canTransitionTo(OrderStatus.CALL_CONFIRMED)).isFalse();
    }

    @Test
    void theCustomerCanStillCancelAndSeesAccepted() {
        assertThat(OrderStatus.CALL_CONFIRMED.isCancellableByCustomer()).isTrue();
        assertThat(OrderStatus.CALL_CONFIRMED.forCustomer()).isEqualTo(OrderStatus.ACCEPTED);
        assertThat(OrderStatus.forCustomer("CALL_CONFIRMED")).isEqualTo("ACCEPTED");
        assertThat(OrderStatus.forCustomer("SHIPPED")).isEqualTo("SHIPPED");
        assertThat(OrderStatus.forCustomer("PENDING")).isEqualTo("PLACED");
    }

    @Test
    void statusesFromErezerInvoiceMayJumpAheadButNeverBack() {
        assertTrue(OrderStatus.canFollowAhead(OrderStatus.PLACED, OrderStatus.SHIPPED), "skips steps");
        assertTrue(OrderStatus.canFollowAhead(OrderStatus.PENDING, OrderStatus.ACCEPTED), "old Pending counts as Placed");
        assertTrue(OrderStatus.canFollowAhead(OrderStatus.CALL_CONFIRMED, OrderStatus.CANCELLED));
        assertTrue(OrderStatus.canFollowAhead(OrderStatus.DELIVERED, OrderStatus.RETURNED));
        assertTrue(OrderStatus.canFollowAhead(OrderStatus.SHIPPED, OrderStatus.RETURNED), "refused at the door");

        assertFalse(OrderStatus.canFollowAhead(OrderStatus.SHIPPED, OrderStatus.PROCESSING), "never back");
        assertFalse(OrderStatus.canFollowAhead(OrderStatus.SHIPPED, OrderStatus.CANCELLED), "too late to cancel");
        assertFalse(OrderStatus.canFollowAhead(OrderStatus.PROCESSING, OrderStatus.RETURNED), "not sent yet");
        assertFalse(OrderStatus.canFollowAhead(OrderStatus.CANCELLED, OrderStatus.ACCEPTED), "cancelled is final");
        assertFalse(OrderStatus.canFollowAhead(OrderStatus.RETURNED, OrderStatus.DELIVERED), "returned is final");
        assertFalse(OrderStatus.canFollowAhead(OrderStatus.ACCEPTED, OrderStatus.ACCEPTED));
    }
}
