package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.response.product.ProductResponseDTO;
import kn.org.deliverybackend.entity.Product;
import kn.org.deliverybackend.entity.Variant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** A flash sale's price is the price charged, not only the price on the card. */
class FlashSalePricesTest {

    private static final LocalDateTime NOW = LocalDateTime.now();

    @AfterEach
    void clear() {
        FlashSalePrices.install(List.of());
    }

    private static FlashSalePrices.Sale percent(long productId, int pct) {
        return new FlashSalePrices.Sale(Set.of(productId), false, BigDecimal.valueOf(pct), NOW.minusHours(1), NOW.plusHours(1));
    }

    private static Product product(long id, String price, String sale) {
        Product p = new Product();
        p.setId(id);
        p.setPrice(new BigDecimal(price));
        if (sale != null) p.setDiscountPrice(new BigDecimal(sale));
        return p;
    }

    @Test
    void forty_percent_off_849_is_charged_509_40() {
        FlashSalePrices.install(List.of(percent(7, 40)));
        assertEquals(new BigDecimal("509.40"), PricingSupport.effectiveProductPrice(product(7, "849", null)));
    }

    @Test
    void flat_cut_takes_the_amount_off() {
        FlashSalePrices.install(List.of(new FlashSalePrices.Sale(Set.of(7L), true, new BigDecimal("100"), NOW.minusHours(1), NOW.plusHours(1))));
        assertEquals(new BigDecimal("749.00"), PricingSupport.effectiveProductPrice(product(7, "849", null)));
    }

    @Test
    void other_products_and_sales_not_running_keep_their_price() {
        FlashSalePrices.install(List.of(
                percent(8, 40),
                new FlashSalePrices.Sale(Set.of(7L), false, BigDecimal.valueOf(50), NOW.plusHours(1), NOW.plusHours(2)),
                new FlashSalePrices.Sale(Set.of(7L), false, BigDecimal.valueOf(50), NOW.minusHours(2), NOW.minusHours(1))));
        assertEquals(new BigDecimal("849"), PricingSupport.effectiveProductPrice(product(7, "849", null)));
        assertFalse(FlashSalePrices.onSale(7L, new BigDecimal("849")));
    }

    @Test
    void the_products_own_lower_sale_stays() {
        FlashSalePrices.install(List.of(percent(7, 10)));
        assertEquals(new BigDecimal("600"), PricingSupport.effectiveProductPrice(product(7, "849", "600")));
    }

    @Test
    void a_sizes_own_price_gets_the_same_cut() {
        FlashSalePrices.install(List.of(percent(7, 40)));
        Variant xxl = new Variant();
        xxl.setPriceOverride(new BigDecimal("1000"));
        assertEquals(new BigDecimal("600.00"), PricingSupport.effectiveUnitPrice(product(7, "849", null), xxl));
    }

    @Test
    void customers_are_shown_the_flash_price_as_the_sale_price() {
        FlashSalePrices.install(List.of(percent(7, 40)));
        ProductResponseDTO dto = new ProductResponseDTO();
        dto.setId(7L);
        dto.setPrice(new BigDecimal("849"));
        FlashSalePrices.showTo(dto);
        assertEquals(new BigDecimal("509.40"), dto.getDiscountPrice());
    }
}
