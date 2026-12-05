package kn.org.deliverybackend.entity;

import jakarta.persistence.*;
import kn.org.deliverybackend.entity.base.AbstractBaseEntity;
import lombok.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "order_item")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class OrderItem extends AbstractBaseEntity<UUID> {
    
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    
    private UUID orderId;

    private Long productId;

    /** The product's name when the order was placed, so the order still says what was bought after the product is renamed or deleted. */
    @Column(name = "product_name")
    private String productName;

    /** The product code when the order was placed, kept like the price so later edits don't rewrite invoices. */
    @Column(name = "product_code", length = 40)
    private String productCode;

    private Integer quantity;

    private BigDecimal priceAtOrder;

    private Long variantId;

    /** Her piece of a couple product (his is {@link #variantId}); null for any other line. */
    @Column(name = "partner_variant_id")
    private Long partnerVariantId;

    // Variant attributes snapshotted at order time so the order history stays
    // accurate even if the variant is later edited or soft-deleted.
    private String variantName;

    private String variantSize;

    // ── Custom (made-to-order) sizing ──────────────────────────────────────────
    /** JSON of the customer's measurements, e.g. {"Chest":38,"Length":40,"comments":"…"}. */
    @Column(name = "custom_measurements", length = 2000)
    private String customMeasurements;

    /** Flat surcharge applied to this line for custom sizing (snapshot of product config). */
    @Column(name = "custom_surcharge", precision = 12, scale = 2)
    private BigDecimal customSurcharge;
}
