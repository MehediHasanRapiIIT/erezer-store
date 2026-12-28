package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.request.cart.AddToCartRequestDTO;
import kn.org.deliverybackend.dto.response.cart.CartItemDTO;
import kn.org.deliverybackend.dto.response.cart.CartResponseDTO;
import kn.org.deliverybackend.entity.Cart;
import kn.org.deliverybackend.entity.Product;
import kn.org.deliverybackend.entity.Variant;
import kn.org.deliverybackend.enumeration.StockStatus;
import kn.org.deliverybackend.exception.ResourceNotFoundException;
import kn.org.deliverybackend.mapper.CartMapper;
import kn.org.deliverybackend.repository.CartRepository;
import kn.org.deliverybackend.repository.ProductRepository;
import kn.org.deliverybackend.repository.UsersRepository;
import kn.org.deliverybackend.repository.VariantRepository;
import kn.org.deliverybackend.service.CartService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CartServiceImpl implements CartService {

    private final CartRepository cartRepository;
    private final UsersRepository usersRepository;
    private final ProductRepository productRepository;
    private final VariantRepository variantRepository;
    private final CartMapper cartMapper;
    private final kn.org.deliverybackend.service.InventoryService inventoryService;
    private final DiscountEngine discountEngine;

    @Override
    @Transactional
    public CartItemDTO addToCart(UUID userId, AddToCartRequestDTO request) {
        usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        Product product = productRepository.findById(request.getProductId())
                .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + request.getProductId()));

        // Resolve the variant (if any) and validate it belongs to this product.
        Long variantId = request.getVariantId();
        Variant variant = null;
        if (variantId != null) {
            variant = variantRepository.findById(variantId)
                    .orElseThrow(() -> new ResourceNotFoundException("Variant not found: " + variantId));
            if (!product.getId().equals(variant.getProductId())) {
                throw new IllegalArgumentException(
                        "Variant " + variantId + " does not belong to product " + product.getId());
            }
        }

        // A couple product: her size comes with his (same fit and colour).
        Variant her = CoupleProducts.requirePartner(product, variant, request.getPartnerVariantId(), variantRepository);
        Long partnerId = her == null ? null : her.getId();

        // Price and display name are resolved server-side — never trust the client.
        BigDecimal unitPrice = resolveUnitPrice(product, variant);
        String displayName = her == null ? resolveDisplayName(product, variant)
                : product.getName() + " — " + CoupleProducts.name(ProductOptions.parse(product.getOptionsJson()), variant, her);
        int addQty = request.getQuantity() != null && request.getQuantity() > 0 ? request.getQuantity() : 1;

        // Never more in the cart than there is to sell.
        int already = cartRepository.findByUserIdAndProductIdAndVariantIdAndPartnerVariantId(userId, product.getId(), variantId, partnerId)
                .map(Cart::getQuantity).orElse(0);
        requireStock(available(product.getId(), variantId, partnerId), already, addQty);

        // Same product+variant increments the existing line; otherwise a new line.
        Cart cart = cartRepository.findByUserIdAndProductIdAndVariantIdAndPartnerVariantId(userId, product.getId(), variantId, partnerId)
                .map(existing -> {
                    existing.setQuantity(existing.getQuantity() + addQty);
                    return cartRepository.save(existing);
                })
                .orElseGet(() -> {
                    Cart newCart = new Cart();
                    newCart.setUserId(userId);
                    newCart.setProductId(product.getId());
                    newCart.setVariantId(variantId);
                    newCart.setPartnerVariantId(partnerId);
                    newCart.setProductName(displayName);
                    newCart.setImageUrl(product.getImageUrl());
                    newCart.setUnitPrice(unitPrice);
                    newCart.setQuantity(addQty);
                    newCart.setStockStatus(StockStatus.IN_STOCK);
                    return cartRepository.save(newCart);
                });
        return toItemDTO(cart);
    }

    /** Variant price override wins; otherwise the product's discounted/base price. */
    private BigDecimal resolveUnitPrice(Product product, Variant variant) {
        // The same rule the checkout and the order use, so the cart never disagrees with them.
        return PricingSupport.effectiveUnitPrice(product, variant);
    }

    /** Product name, suffixed with the variant label (name, or size/colour) when present. */
    private String resolveDisplayName(Product product, Variant variant) {
        if (variant == null) {
            return product.getName();
        }
        // Variants are size-only — label by size, ignoring any legacy colour
        // that may be baked into the stored variant name.
        // In a fit, the label says so: "Drop Shoulder / M".
        // With options of its own, those come first: "Black / Long / Drop Shoulder / M".
        String label = ProductOptions.variantName(ProductOptions.parse(product.getOptionsJson()),
                variant.getOptionKey(), variant.getFit(), variant.getSize());
        if (label == null || label.isBlank()) {
            label = variant.getName();
        }
        return (label == null || label.isBlank())
                ? product.getName()
                : product.getName() + " — " + label;
    }

    @Override
    @Transactional(readOnly = true)
    public CartResponseDTO getCart(UUID userId) {
        usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));
        return buildCartResponse(cartRepository.findByUserId(userId));
    }

    @Override
    @Transactional
    public CartItemDTO incrementQuantity(UUID userId, UUID cartItemId) {
        Cart cart = cartRepository.findByIdAndUserId(cartItemId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found: " + cartItemId));
        requireStock(available(cart.getProductId(), cart.getVariantId(), cart.getPartnerVariantId()), cart.getQuantity(), 1);
        cart.setQuantity(cart.getQuantity() + 1); // FR-07-03
        return toItemDTO(cartRepository.save(cart));
    }

    @Override
    @Transactional
    public CartItemDTO decrementQuantity(UUID userId, UUID cartItemId) {
        Cart cart = cartRepository.findByIdAndUserId(cartItemId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found: " + cartItemId));
        if (cart.getQuantity() <= 1) {
            cartRepository.delete(cart);
            return null; // null signals to controller that item was removed → 204
        }
        cart.setQuantity(cart.getQuantity() - 1); // FR-07-04
        return toItemDTO(cartRepository.save(cart));
    }

    @Override
    @Transactional
    public void removeCartItem(UUID userId, UUID cartItemId) {
        Cart cart = cartRepository.findByIdAndUserId(cartItemId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Cart item not found: " + cartItemId));
        cartRepository.delete(cart);
    }

    @Override
    @Transactional(readOnly = true)
    public long getCartCount(UUID userId) {
        usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));
        return cartRepository.countByUserId(userId);
    }

    @Override
    @Transactional
    public CartResponseDTO mergeGuestCart(UUID userId, List<AddToCartRequestDTO> guestItems) {
        usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));
        for (AddToCartRequestDTO item : guestItems) {
            // If the same product+variant exists in the user cart, add guest quantity
            // on top; otherwise create a new line.
            cartRepository.findByUserIdAndProductIdAndVariantIdAndPartnerVariantId(userId, item.getProductId(),
                            item.getVariantId(), item.getPartnerVariantId())
                    .ifPresentOrElse(
                            existing -> {
                                int want = existing.getQuantity() + (item.getQuantity() != null && item.getQuantity() > 0 ? item.getQuantity() : 1);
                                int left = available(existing.getProductId(), existing.getVariantId(), existing.getPartnerVariantId());
                                existing.setQuantity(Math.max(1, Math.min(want, left)));
                                cartRepository.save(existing);
                            },
                            () -> {
                                Cart newCart = new Cart();
                                newCart.setUserId(userId);
                                newCart.setProductId(item.getProductId()); // Long
                                newCart.setVariantId(item.getVariantId());
                                newCart.setPartnerVariantId(item.getPartnerVariantId());
                                newCart.setProductName(item.getProductName());
                                newCart.setImageUrl(item.getImageUrl());
                                newCart.setUnitPrice(item.getUnitPrice());
                                int want = item.getQuantity() != null && item.getQuantity() > 0 ? item.getQuantity() : 1;
                                newCart.setQuantity(Math.max(1, Math.min(want,
                                        available(item.getProductId(), item.getVariantId(), item.getPartnerVariantId()))));
                                newCart.setStockStatus(StockStatus.IN_STOCK);
                                cartRepository.save(newCart);
                            }
                    );
        }
        return buildCartResponse(cartRepository.findByUserId(userId));
    }

    @Override
    @Transactional
    public void clearCart(UUID userId) {
        usersRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));
        cartRepository.deleteByUserId(userId);
    }

    /**
     * A cart line as the customer sees it: today's price (a sale that began or ended since it was added shows), and
     * how many there are to sell, so the cart never offers more.
     */
    private CartItemDTO toItemDTO(Cart cart) {
        CartItemDTO dto = cartMapper.toCartItemDTO(cart);
        Product product = cart.getProductId() == null ? null : productRepository.findById(cart.getProductId()).orElse(null);
        if (product != null) {
            Variant variant = cart.getVariantId() == null ? null : variantRepository.findById(cart.getVariantId()).orElse(null);
            BigDecimal now = PricingSupport.effectiveUnitPrice(product, variant);
            // Today's price after automatic discounts, as the product page and a guest's
            // cart show it: the cart's total is then what a coupon and free delivery are judged on.
            if (now != null) now = now.subtract(discountEngine.discountForLine(product, now));
            if (now != null) {
                dto.setUnitPrice(now);
                dto.setLineTotal(now.multiply(BigDecimal.valueOf(cart.getQuantity() == null ? 0 : cart.getQuantity())));
            }
        }
        dto.setAvailableStock(available(cart.getProductId(), cart.getVariantId(), cart.getPartnerVariantId()));
        return dto;
    }

    /** How many can be sold: the size's stock (for a couple line, the smaller of his and hers), else the product's. */
    private int available(Long productId, Long variantId, Long partnerVariantId) {
        if (variantId != null) {
            int his = variantRepository.findById(variantId).filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                    .map(v -> v.getStockQuantity() == null ? 0 : v.getStockQuantity()).orElse(0);
            if (partnerVariantId == null) return Math.max(0, his);
            int her = variantRepository.findById(partnerVariantId).filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                    .map(v -> v.getStockQuantity() == null ? 0 : v.getStockQuantity()).orElse(0);
            return Math.max(0, Math.min(his, her));
        }
        if (productId == null) return 0;
        try {
            return Math.max(0, inventoryService.getAvailableStock(productId));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Refuses to put more in the cart than there is, saying how many are left and how many are already in it. */
    private static void requireStock(int available, int alreadyInCart, int adding) {
        if (alreadyInCart + adding <= available) return;
        if (available <= 0) {
            throw new kn.org.deliverybackend.exception.InvalidRequestException("Sorry, this is sold out.");
        }
        if (alreadyInCart >= available) {
            throw new kn.org.deliverybackend.exception.InvalidRequestException(available == 1
                    ? "Only 1 left, and it's already in your cart."
                    : "Only " + available + " left, and all of them are already in your cart.");
        }
        throw new kn.org.deliverybackend.exception.InvalidRequestException(
                "Only " + available + " left: you can add " + (available - alreadyInCart) + " more.");
    }

    // Build cart response with item list, subtotal and grand total
    private CartResponseDTO buildCartResponse(List<Cart> cartItems) {
        List<CartItemDTO> itemDTOs = cartItems.stream()
                .map(this::toItemDTO)
                .toList();
        // OOS items shown but excluded from subtotal (FR-07-13)
        BigDecimal subtotal = itemDTOs.stream()
                .filter(i -> i.getStockStatus() != StockStatus.OUT_OF_STOCK)
                .map(i -> i.getLineTotal() != null ? i.getLineTotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Grand total equals subtotal at cart stage; delivery fee added at checkout (FR-07-06)
        return CartResponseDTO.builder()
                .items(itemDTOs)
                .cartSubtotal(subtotal)
                .cartGrandTotal(subtotal)
                .build();
    }
}