package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.variant.ProductOptionDTO;
import kn.org.deliverybackend.entity.Product;
import kn.org.deliverybackend.entity.Variant;
import kn.org.deliverybackend.enumeration.Fit;
import kn.org.deliverybackend.exception.InvalidStockOperationException;
import kn.org.deliverybackend.repository.VariantRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Couple products ("his & her"): one product, one photo of both pieces, one price for the pair. The customer picks
 * a fit (and colour) for both, then his size and her size.
 *
 * <p>A couple product is one with the built-in option {@link #OPTION_ID} ("For: Him / Her"), so the shop keeps stock
 * per his size and per her size like any other option. An order or cart line of it holds his variant as its variant
 * and her variant as its partner; both take and give back stock.
 */
public final class CoupleProducts {

    public static final String OPTION_ID = "couple";
    public static final String HIM = "him";
    public static final String HER = "her";

    private CoupleProducts() {
    }

    /** The option that makes a product a couple product, as the admin turns it on. */
    public static ProductOptionDTO option() {
        return new ProductOptionDTO(OPTION_ID, "For", "TEXT", new ArrayList<>(List.of(
                new ProductOptionDTO.Value(HIM, "Him", null),
                new ProductOptionDTO.Value(HER, "Her", null))));
    }

    public static boolean isCouple(List<ProductOptionDTO> options) {
        return options != null && options.stream().anyMatch(o -> OPTION_ID.equals(o.getId()));
    }

    public static boolean isCouple(Product product) {
        return product != null && isCouple(ProductOptions.parse(product.getOptionsJson()));
    }

    /** "him", "her", or null for a variant of an ordinary product. */
    public static String part(Variant variant) {
        return variant == null ? null : ProductOptions.choices(variant.getOptionKey()).get(OPTION_ID);
    }

    /** The variant's other choices (colour…) without him/her, so his and her piece can be compared. */
    static String othersKey(Variant variant) {
        Map<String, String> choices = ProductOptions.choices(variant.getOptionKey());
        choices.remove(OPTION_ID);
        return ProductOptions.key(choices);
    }

    /**
     * Checks a couple line: his variant (of the "Him" choice) and her variant (of "Her", same fit and colour, same
     * product). For an ordinary product a partner is refused.
     *
     * @return her variant, or null for an ordinary product
     */
    public static Variant requirePartner(Product product, Variant his, Long partnerVariantId, VariantRepository variants) {
        if (!isCouple(product)) {
            if (partnerVariantId != null) {
                throw new InvalidStockOperationException(product.getName() + " isn't a couple product: choose one size.");
            }
            return null;
        }
        if (his == null || !HIM.equals(part(his))) {
            throw new InvalidStockOperationException("Choose his size for \"" + product.getName() + "\".");
        }
        if (partnerVariantId == null) {
            throw new InvalidStockOperationException("Choose her size for \"" + product.getName() + "\".");
        }
        Variant her = variants.findById(partnerVariantId)
                .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                .orElseThrow(() -> new InvalidStockOperationException("Her size of \"" + product.getName() + "\" is no longer sold."));
        if (!product.getId().equals(her.getProductId()) || !HER.equals(part(her))
                || !Objects.equals(his.getFit(), her.getFit()) || !Objects.equals(othersKey(his), othersKey(her))) {
            throw new InvalidStockOperationException("His and her pieces of \"" + product.getName()
                    + "\" must be the same fit and colour.");
        }
        return her;
    }

    /** What a couple line is called: "Black / Drop Shoulder / His L · Her M". */
    public static String name(List<ProductOptionDTO> options, Variant his, Variant her) {
        List<ProductOptionDTO> others = options == null ? List.of()
                : options.stream().filter(o -> !OPTION_ID.equals(o.getId())).toList();
        List<String> parts = new ArrayList<>();
        String colour = ProductOptions.label(others, his.getOptionKey());
        if (colour != null && !colour.isBlank()) parts.add(colour);
        String fit = his.getFit() == null ? null : Fit.labelOf(his.getFit());
        if (fit != null && !fit.isBlank()) parts.add(fit);
        parts.add("His " + nz(his.getSize()) + " · Her " + nz(her.getSize()));
        String name = String.join(" / ", parts);
        return name.length() > 250 ? name.substring(0, 249) + "…" : name;
    }

    /** "His L · Her M": the sizes alone, for where a short size goes. */
    public static String sizes(Variant his, Variant her) {
        return "His " + nz(his.getSize()) + " · Her " + nz(her.getSize());
    }

    private static String nz(String size) {
        return size == null || size.isBlank() ? "One size" : size.trim();
    }
}
