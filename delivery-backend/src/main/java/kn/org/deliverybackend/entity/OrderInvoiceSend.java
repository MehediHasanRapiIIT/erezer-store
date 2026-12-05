package kn.org.deliverybackend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** An order that reached Erezer Invoice: when, by whom, and its number there. The latest send only. */
@Entity
@Table(name = "order_invoice_send")
@Getter
@Setter
@NoArgsConstructor
public class OrderInvoiceSend {

    @Id
    @Column(name = "order_id")
    private UUID orderId;

    /** The order's id in Erezer Invoice. */
    @Column(name = "invoice_order_id")
    private Long invoiceOrderId;

    @Column(name = "sent_at", nullable = false)
    private Instant sentAt;

    @Column(name = "sent_by_name", length = 150)
    private String sentByName;

    /** Photos that couldn't go with it (none stored, unreadable, refused there). */
    @Column(name = "missing_photos", nullable = false)
    private int missingPhotos;

    /** Its status in Erezer Invoice, as last heard (ACCEPTED, ON_HOLD…). */
    @Column(name = "invoice_status", length = 30)
    private String invoiceStatus;

    @Column(name = "invoice_status_at")
    private Instant invoiceStatusAt;

    /** The customer cancelled here and Erezer Invoice hasn't been told yet (it couldn't be reached). */
    @Column(name = "cancel_pending", nullable = false)
    private boolean cancelPending;

    @Column(name = "cancel_reason", length = 500)
    private String cancelReason;

    /** The customer cancelled here, but Erezer Invoice had already shipped it. */
    @Column(name = "cancel_problem", length = 500)
    private String cancelProblem;

    /** A change made here that Erezer Invoice hasn't got yet (it couldn't be reached). */
    @Column(name = "edit_pending", nullable = false)
    private boolean editPending;

    /** Why the last change (either way) didn't fully go through; null when it did. */
    @Column(name = "edit_problem", length = 500)
    private String editProblem;
}
