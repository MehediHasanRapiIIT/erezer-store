package kn.org.deliverybackend.exception;

public class InsufficientStockException extends RuntimeException {

    private final Long productId;
    private final int requested;
    private final int available;

    public InsufficientStockException(Long productId, int requested, int available) {
        super(String.format("Insufficient stock for product %d: requested %d, available %d",
                productId, requested, available));
        this.productId = productId;
        this.requested = requested;
        this.available = available;
    }

    /**
     * The same, worded for the customer: which item ("Drop Shoulder Tee — L") and
     * how many are left, instead of a product number.
     */
    public InsufficientStockException(Long productId, String item, int requested, int available) {
        super(available <= 0
                ? String.format("Sorry, \"%s\" is sold out. Please remove it from your order.", item)
                : String.format("Sorry, only %d of \"%s\" left (your order has %d). Please lower the quantity.",
                        available, item, requested));
        this.productId = productId;
        this.requested = requested;
        this.available = available;
    }

    public Long getProductId() {
        return productId;
    }

    public int getRequested() {
        return requested;
    }

    public int getAvailable() {
        return available;
    }
}
