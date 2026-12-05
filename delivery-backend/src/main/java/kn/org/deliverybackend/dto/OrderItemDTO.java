package kn.org.deliverybackend.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class OrderItemDTO {

    private UUID id;

    private UUID orderId;

    private Long productId;

    private String productName;

    /** The product code when the order was placed. */
    private String productCode;

    private String imageUrl;

    private Integer quantity;

    private BigDecimal priceAtOrder;

    private Long variantId;

    /** Her piece of a couple product (his is {@code variantId}). */
    private Long partnerVariantId;

    private String variantName;

    private String variantSize;

    // Custom (made-to-order) sizing — measurements JSON + applied surcharge.
    private String customMeasurements;

    private BigDecimal customSurcharge;
}
