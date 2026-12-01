package kn.org.deliverybackend.integration.invoiceapp;

import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.event.OrderStatusChangedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * An order that went to Erezer Invoice was cancelled here (by the customer on the website): Erezer Invoice is told, so
 * the parcel isn't sent. Runs after the cancel is saved, without holding the customer up.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class InvoiceCancelListener {

    private final InvoiceStatusSync sync;

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStatusChanged(OrderStatusChangedEvent event) {
        if (event.getToStatus() != OrderStatus.CANCELLED) return;
        try {
            sync.customerCancelled(event.getOrderId(), event.getNote());
        } catch (RuntimeException e) {
            log.warn("Couldn't pass the cancel of order {} to Erezer Invoice: {}", event.getOrderId(), e.toString());
        }
    }
}
