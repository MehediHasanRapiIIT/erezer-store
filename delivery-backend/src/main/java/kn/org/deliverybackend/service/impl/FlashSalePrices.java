package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.response.product.ProductResponseDTO;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * Flash sales as real prices. While a sale is running (switched on, started, not ended) each of its products costs
 * the flash price: its own price (a fit's or size's own price, else the product's regular price) less the sale's
 * percentage or amount, the way the sale cards show it. When the product's own sale is lower, that stays. The same
 * rule is used by the cart, the checkout quote, the order and, through {@link #showTo}, what customers are shown.
 *
 * <p>{@link FlashSaleCatalog} keeps the running sales here ({@link #install}), as {@code Fit} keeps the fits, so the
 * static price rule in {@link PricingSupport} can read them without a database call per line.
 */
public final class FlashSalePrices {

    /** The header the admin panel sends: it sees products as stored, never a sale's price. */
    public static final String PANEL_HEADER = "X-Erezer-Panel";

    /** A sale's prices: its products, its cut, and when it runs (shop time). */
    public record Sale(Set<Long> productIds, boolean byAmount, BigDecimal value, LocalDateTime startsAt, LocalDateTime endsAt) {
    }

    private static volatile List<Sale> sales = List.of();

    private FlashSalePrices() {
    }

    public static void install(List<Sale> running) {
        sales = List.copyOf(running);
    }

    /**
     * The flash price of a product whose own price is {@code ownPrice}, or null when no running sale includes it.
     * Several sales including it: the lowest price.
     */
    public static BigDecimal flashPrice(Long productId, BigDecimal ownPrice) {
        if (productId == null || ownPrice == null || ownPrice.signum() <= 0) return null;
        LocalDateTime now = LocalDateTime.now();
        BigDecimal best = null;
        for (Sale s : sales) {
            if (!s.productIds().contains(productId) || s.value() == null || s.value().signum() <= 0) continue;
            if (s.startsAt() != null && now.isBefore(s.startsAt())) continue;
            if (s.endsAt() == null || !now.isBefore(s.endsAt())) continue;
            BigDecimal price = s.byAmount()
                    ? ownPrice.subtract(s.value())
                    : ownPrice.multiply(BigDecimal.valueOf(100).subtract(s.value())).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            if (price.signum() <= 0) continue;   // a cut that would leave nothing to pay is a mistake, not a price
            price = price.setScale(2, RoundingMode.HALF_UP);
            if (best == null || price.compareTo(best) < 0) best = price;
        }
        return best;
    }

    /** True while a running sale includes the product: automatic discounts don't add to a flash price. */
    public static boolean onSale(Long productId, BigDecimal regularPrice) {
        return flashPrice(productId, regularPrice) != null;
    }

    /**
     * What a customer is shown: during a sale the flash price as the product's sale price, so every card, the product
     * page and the cart show it (and a fit's or size's own price follows by the same cut). The admin panel's own
     * requests are left as stored, so saving a product never keeps a sale's price.
     */
    public static void showTo(ProductResponseDTO dto) {
        if (dto == null || dto.getPrice() == null || fromAdminPanel()) return;
        BigDecimal flash = flashPrice(dto.getId(), dto.getPrice());
        if (flash == null) return;
        BigDecimal current = dto.getDiscountPrice() != null && dto.getDiscountPrice().signum() > 0 ? dto.getDiscountPrice() : dto.getPrice();
        if (flash.compareTo(current) >= 0) return;
        dto.setDiscountPrice(flash);
        // How a fit's or size's own price gets the same cut: by the same amount for a flat sale, else in proportion.
        dto.setSaleByAmount(byAmountFor(dto.getId(), dto.getPrice(), flash));
        dto.setDiscountExcluded(true);
    }

    private static boolean byAmountFor(Long productId, BigDecimal price, BigDecimal flash) {
        LocalDateTime now = LocalDateTime.now();
        for (Sale s : sales) {
            if (!s.productIds().contains(productId)) continue;
            if (s.startsAt() != null && now.isBefore(s.startsAt())) continue;
            if (s.endsAt() == null || !now.isBefore(s.endsAt())) continue;
            if (s.byAmount() && price.subtract(s.value()).setScale(2, RoundingMode.HALF_UP).compareTo(flash) == 0) return true;
        }
        return false;
    }

    private static boolean fromAdminPanel() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs)) return false;
        return "admin".equalsIgnoreCase(attrs.getRequest().getHeader(PANEL_HEADER));
    }
}
