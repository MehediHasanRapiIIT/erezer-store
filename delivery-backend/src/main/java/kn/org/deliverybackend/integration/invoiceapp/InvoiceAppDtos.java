package kn.org.deliverybackend.integration.invoiceapp;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Everything the admin panel and Erezer Invoice exchange about sending orders. */
public final class InvoiceAppDtos {

    private InvoiceAppDtos() {
    }

    // ── Settings ────────────────────────────────────────────────────────────

    /**
     * Settings → Erezer Invoice. The key itself never comes back, only its last letters.
     *
     * @param statusSync    statuses changed in Erezer Invoice come back here (and staff change them there only)
     * @param lastCheckedAt when the shop last asked Erezer Invoice for new statuses
     * @param lastError     why that check failed; null when it worked
     */
    public record Settings(String url, boolean keySaved, String keyHint, boolean connected,
                           boolean statusSync, Instant lastCheckedAt, String lastError) {
    }

    /**
     * A change from the Settings page.
     *
     * @param url       Erezer Invoice's address, e.g. https://invoice.erezer.com; empty clears it
     * @param key       a new key from its Shop connection page; left out, the saved one is kept
     * @param removeKey true forgets the saved key
     */
    public record Change(@Size(max = 300, message = "That address is too long") String url,
                         @Size(max = 200, message = "That key is too long") String key,
                         Boolean removeKey,
                         /** Statuses come back from Erezer Invoice; left out, unchanged. */
                         Boolean statusSync) {
    }

    // ── Sending ─────────────────────────────────────────────────────────────

    public record SendRequest(
            @NotEmpty(message = "Choose at least one order")
            @Size(max = InvoiceAppSender.MAX_PER_SEND, message = "Send at most " + InvoiceAppSender.MAX_PER_SEND + " orders at a time")
            List<@NotNull UUID> orderIds) {
    }

    public enum Outcome {
        /** Added to the Erezer Invoice order list. */
        SENT,
        /** Erezer Invoice already had an order with this number; nothing changed there. */
        ALREADY_THERE,
        /** Not sent; {@code message} says why. */
        FAILED
    }

    /** What became of one order. {@code missingPhotos}: product photos that couldn't go with it. */
    public record SendResult(UUID orderId, String orderNumber, Outcome outcome, Long invoiceOrderId,
                             String message, int missingPhotos) {
    }

    /**
     * The "In Invoice ✓" mark on the order list and the order page.
     *
     * @param invoiceStatus        its status in Erezer Invoice as last heard (may be one the shop lacks, e.g. ON_HOLD)
     * @param statusFollowsInvoice its status is changed in Erezer Invoice, not here
     * @param cancelPending        the customer cancelled and Erezer Invoice hasn't been told yet
     * @param cancelProblem        the customer cancelled, but Erezer Invoice had already shipped it
     */
    public record SentMark(Long invoiceOrderId, Instant sentAt, String sentBy, int missingPhotos,
                           String invoiceStatus, boolean statusFollowsInvoice, boolean cancelPending, String cancelProblem,
                           /** Erezer Invoice is ahead and staff may bring the shop's order up to it ("Match"). */
                           boolean canMatch,
                           /** A change made here waits for Erezer Invoice (it couldn't be reached). */
                           boolean editPending,
                           /** Why the last change (either way) didn't fully go through; null when it did. */
                           String editProblem,
                           /** Shipped (or further): neither side changes the order any more. */
                           boolean editingClosed) {
    }

    // ── What goes to Erezer Invoice (its ShopDtos.ShopOrder) ────────────────

    public record ShopCustomer(String name, String phone, String email, String address) {
    }

    public record ShopItem(String productName, String productCode, String description, String color, String size,
                           BigDecimal unitPrice, int quantity, String imageDescription) {
    }

    public record ShopOrder(String orderNumber, Instant orderedAt, String paymentMethod, BigDecimal advance,
                            ShopCustomer customer, BigDecimal deliveryCharge, BigDecimal discount,
                            List<ShopItem> items) {
    }
}
