package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.variant.ProductOptionDTO;
import kn.org.deliverybackend.entity.Product;
import kn.org.deliverybackend.entity.Variant;
import kn.org.deliverybackend.exception.InvalidStockOperationException;
import kn.org.deliverybackend.repository.VariantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A his & her product: his size and her size, same fit and colour. */
class CoupleProductsTest {

    private final VariantRepository variants = mock(VariantRepository.class);
    private final Product couple = new Product();
    private final ProductOptionDTO colour = new ProductOptionDTO("c1", "Colour", "COLOUR", List.of(
            new ProductOptionDTO.Value("blk", "Black", "#000"), new ProductOptionDTO.Value("wht", "White", "#fff")));
    private Variant hisL;
    private Variant herM;

    @BeforeEach
    void aCoupleTee() {
        couple.setId(5L);
        couple.setName("Couple Tee");
        couple.setOptionsJson(ProductOptions.write(List.of(colour, CoupleProducts.option())));
        hisL = variant(50L, "him", "blk", "DROP_SHOULDER", "L");
        herM = variant(51L, "her", "blk", "DROP_SHOULDER", "M");
    }

    @Test
    void aCoupleProductIsOneWithTheForHimHerOption() {
        assertTrue(CoupleProducts.isCouple(couple));
        Product plain = new Product();
        plain.setOptionsJson(ProductOptions.write(List.of(colour)));
        assertFalse(CoupleProducts.isCouple(plain));
        assertEquals("him", CoupleProducts.part(hisL));
        assertEquals("her", CoupleProducts.part(herM));
    }

    @Test
    void hisAndHerSizeMakeTheLine() {
        assertSame(herM, CoupleProducts.requirePartner(couple, hisL, 51L, variants));
        assertEquals("Black / Drop Shoulder / His L · Her M",
                CoupleProducts.name(ProductOptions.parse(couple.getOptionsJson()), hisL, herM));
        assertEquals("His L · Her M", CoupleProducts.sizes(hisL, herM));
    }

    @Test
    void herSizeIsNeeded() {
        InvalidStockOperationException e = assertThrows(InvalidStockOperationException.class,
                () -> CoupleProducts.requirePartner(couple, hisL, null, variants));
        assertEquals("Choose her size for \"Couple Tee\".", e.getMessage());
    }

    @Test
    void bothPiecesMustBeTheSameFitAndColour() {
        variant(52L, "her", "wht", "DROP_SHOULDER", "M");
        variant(53L, "her", "blk", "REGULAR_FIT", "M");
        assertThrows(InvalidStockOperationException.class, () -> CoupleProducts.requirePartner(couple, hisL, 52L, variants));
        assertThrows(InvalidStockOperationException.class, () -> CoupleProducts.requirePartner(couple, hisL, 53L, variants));
    }

    @Test
    void hisPieceMustBeHisAndHersMustBeHers() {
        assertThrows(InvalidStockOperationException.class, () -> CoupleProducts.requirePartner(couple, herM, 50L, variants));
        assertThrows(InvalidStockOperationException.class, () -> CoupleProducts.requirePartner(couple, hisL, 50L, variants));
    }

    @Test
    void anOrdinaryProductTakesNoPartner() {
        Product plain = new Product();
        plain.setName("Tee");
        plain.setOptionsJson(ProductOptions.write(List.of(colour)));
        assertNull(CoupleProducts.requirePartner(plain, hisL, null, variants));
        assertThrows(InvalidStockOperationException.class, () -> CoupleProducts.requirePartner(plain, hisL, 51L, variants));
    }

    private Variant variant(long id, String part, String colourId, String fit, String size) {
        Variant v = new Variant();
        v.setId(id);
        v.setProductId(5L);
        v.setFit(fit);
        v.setSize(size);
        v.setOptionKey(ProductOptions.key(Map.of(CoupleProducts.OPTION_ID, part, "c1", colourId)));
        when(variants.findById(id)).thenReturn(Optional.of(v));
        return v;
    }
}
