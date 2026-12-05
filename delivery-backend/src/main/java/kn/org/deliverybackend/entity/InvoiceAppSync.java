package kn.org.deliverybackend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Statuses coming back from Erezer Invoice: on or off, and how far the shop has read. One row. */
@Entity
@Table(name = "invoice_app_sync")
@Getter
@Setter
@NoArgsConstructor
public class InvoiceAppSync {

    public static final short ID = 1;

    @Id
    private Short id;

    /** Null counts as on. */
    private Boolean enabled;

    /** The last status change taken from Erezer Invoice (its id there). */
    @Column(name = "last_change", nullable = false)
    private long lastChange;

    @Column(name = "checked_at")
    private Instant checkedAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    /**
     * False until the first check after statuses were switched on: that check only notes where each sent order
     * stands in Erezer Invoice ("start from now"), so old changes never send customers late emails.
     */
    @Column(name = "started", nullable = false)
    private boolean started;

    /** The last staff edit of an order taken from Erezer Invoice (its id there). */
    @Column(name = "last_edit", nullable = false)
    private long lastEdit;

    public boolean isOn() {
        return !Boolean.FALSE.equals(enabled);
    }
}
