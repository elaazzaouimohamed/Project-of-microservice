package eco.tp1.order.model;

import org.junit.jupiter.api.Test;

import static eco.tp1.order.model.OrderStatus.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The status graph of the API contract: PENDING_PAYMENT -> PAID -> SHIPPED -> DELIVERED, cancel from the first two. */
class OrderStatusTest {

    @Test
    void allowedTransitions() {
        assertTrue(PENDING_PAYMENT.canTransitionTo(PAID));
        assertTrue(PENDING_PAYMENT.canTransitionTo(CANCELLED));
        assertTrue(PAID.canTransitionTo(SHIPPED));
        assertTrue(PAID.canTransitionTo(CANCELLED));
        assertTrue(SHIPPED.canTransitionTo(DELIVERED));
    }

    @Test
    void forbiddenTransitions() {
        assertFalse(PENDING_PAYMENT.canTransitionTo(SHIPPED));
        assertFalse(PAID.canTransitionTo(DELIVERED));
        assertFalse(SHIPPED.canTransitionTo(CANCELLED));
        assertFalse(DELIVERED.canTransitionTo(PAID));
        assertFalse(CANCELLED.canTransitionTo(PAID));
    }

    @Test
    void onlyPendingAndPaidAreCancellable() {
        assertTrue(PENDING_PAYMENT.isCancellable());
        assertTrue(PAID.isCancellable());
        assertFalse(SHIPPED.isCancellable());
        assertFalse(DELIVERED.isCancellable());
        assertFalse(CANCELLED.isCancellable());
        assertEquals(0, DELIVERED.allowedNext().size());
    }
}
