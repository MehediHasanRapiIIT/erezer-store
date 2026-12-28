package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.util.OrderNumbers;
import kn.org.deliverybackend.dto.OrderDTO;
import kn.org.deliverybackend.dto.OrderItemDTO;
import kn.org.deliverybackend.dto.order.CancelOrderRequestDTO;
import kn.org.deliverybackend.dto.order.GuestOrderRequestDTO;
import kn.org.deliverybackend.dto.order.UpdateOrderContactRequestDTO;
import kn.org.deliverybackend.dto.order.OrderStatusHistoryDTO;
import kn.org.deliverybackend.dto.shipping.BasketShipping;
import kn.org.deliverybackend.dto.order.OrderTrackingDTO;
import kn.org.deliverybackend.dto.request.order.OrderItemRequestDTO;
import kn.org.deliverybackend.dto.request.order.PlaceOrderRequestDTO;
import kn.org.deliverybackend.entity.Coupon;
import kn.org.deliverybackend.entity.Order;
import kn.org.deliverybackend.entity.OrderItem;
import kn.org.deliverybackend.entity.OrderStatusHistory;
import kn.org.deliverybackend.entity.Product;
import kn.org.deliverybackend.entity.Variant;
import kn.org.deliverybackend.entity.ShippingZone;
import kn.org.deliverybackend.enumeration.CouponDiscountType;
import kn.org.deliverybackend.enumeration.OrderStatus;
import kn.org.deliverybackend.event.OrderPlacedEvent;
import kn.org.deliverybackend.event.OrderStatusChangedEvent;
import kn.org.deliverybackend.event.StockUpdateEvent;
import kn.org.deliverybackend.exception.EmailNotVerifiedException;
import kn.org.deliverybackend.exception.InsufficientStockException;
import kn.org.deliverybackend.exception.InvalidRequestException;
import kn.org.deliverybackend.exception.InvalidStockOperationException;
import kn.org.deliverybackend.exception.ResourceNotFoundException;
import kn.org.deliverybackend.repository.CartRepository;
import kn.org.deliverybackend.repository.OrderItemRepository;
import kn.org.deliverybackend.repository.OrderRepository;
import kn.org.deliverybackend.repository.OrderStatusHistoryRepository;
import kn.org.deliverybackend.repository.ShippingZoneRepository;
import kn.org.deliverybackend.repository.UsersRepository;
import kn.org.deliverybackend.repository.VariantRepository;
import kn.org.deliverybackend.service.BundleService;
import kn.org.deliverybackend.service.CouponService;
import kn.org.deliverybackend.service.InventoryService;
import kn.org.deliverybackend.service.OrderService;
import kn.org.deliverybackend.service.ShippingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@Slf4j
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final OrderNumbers orderNumbers;
    private final UsersRepository usersRepository;
    private final InventoryService inventoryService;
    private final OrderStockRestorer stockRestorer;
    private final ApplicationEventPublisher eventPublisher;
    private final CartRepository cartRepository;

    // Phase 4: coupon + shipping pricing
    private final CouponService couponService;
    private final ShippingService shippingService;
    private final ShippingZoneRepository shippingZoneRepository;
    private final VariantRepository variantRepository;

    // Phase 9: automatic product/category/global discounts
    private final DiscountEngine discountEngine;
    // Bundle offers ("Buy X Get Y") — server-authoritative fixed pricing.
    private final BundleService bundleService;
    // Delivery charges set on products and categories (V21).
    private final ShippingCharges shippingCharges;
    private final kn.org.deliverybackend.service.StoreSettingsService storeSettingsService;
    private final PaymentMethodRules paymentMethodRules;

    @org.springframework.beans.factory.annotation.Value("${app.orders.cancellation-window-minutes:60}")
    private long cancellationWindowMinutes;

    // ── Authenticated checkout ─────────────────────────────────────────────────

    @Override
    @Transactional
    public OrderDTO placeOrder(PlaceOrderRequestDTO request) {
        // A signed-in customer must have a verified email before they can order.
        requireVerifiedEmail(request.getClientId());
        String paymentMethod = checkedPaymentMethod(request.getPaymentMethod());

        // Reserve inventory and compute the raw subtotal (no shipping yet).
        BigDecimal subtotal = computeAndReserveStock(request.getItems(), null);
        checkBasketPayment(paymentMethod, request.getItems());
        BigDecimal autoDiscount = computeAutoDiscount(request.getItems());
        BigDecimal customSurcharge = computeCustomSurcharge(request.getItems());
        BigDecimal bundleDiscount = request.getBundleId() != null
                ? bundleService.bundleDiscount(request.getBundleId(), request.getItems(), subtotal) : null;
        BasketShipping basketShipping = computeBasketShipping(request.getItems());

        PricedOrder priced = price(subtotal,
                autoDiscount,
                customSurcharge,
                bundleDiscount != null ? null : request.getCouponCode(),
                request.getShippingZoneId(),
                request.getDeliveryAddress(),
                request.getClientId(),
                bundleDiscount,
                basketShipping);

        Order order = new Order();
        order.setOrderNumber(orderNumbers.next());
        order.setClientId(request.getClientId());
        order.setDeliveryAddress(request.getDeliveryAddress());
        order.setPaymentMethod(paymentMethod);
        order.setShopId(request.getShopId());
        order.setDeliveryCharge(priced.shippingFee.doubleValue());
        order.setShippingFee(priced.shippingFee);
        order.setLatitude(request.getLatitude());
        order.setLongitude(request.getLongitude());
        order.setSubtotalAmount(priced.subtotal);
        order.setDiscountAmount(priced.discountAmount);
        order.setCouponId(priced.couponId);
        order.setCouponCode(priced.couponCode);
        order.setShippingZoneId(priced.shippingZoneId);
        order.setTotalAmount(priced.total);
        order.setOrderStatus(OrderStatus.PLACED.name());

        // Snapshot the customer's identity for emailing & display continuity
        if (request.getClientId() != null) {
            usersRepository.findById(request.getClientId()).ifPresent(user -> {
                order.setCustomerEmail(user.getEmail());
                order.setCustomerName(joinName(user.getFirstName(), user.getLastName()));
                // Prefer the phone entered at checkout; fall back to the profile.
                order.setCustomerPhone(
                        (request.getPhone() != null && !request.getPhone().isBlank())
                                ? request.getPhone().trim()
                                : user.getPhoneNumber());
            });
        }
        if (order.getCustomerPhone() == null && request.getPhone() != null && !request.getPhone().isBlank()) {
            order.setCustomerPhone(request.getPhone().trim());
        }
        // Only a Bangladeshi mobile number, kept as 01XXXXXXXXX: the courier and the confirmation call need it.
        order.setCustomerPhone(kn.org.deliverybackend.util.BdPhone.require(order.getCustomerPhone()));
        order.setPushToken(blankToNull(request.getPushToken()));

        Order savedOrder = orderRepository.save(order);
        persistItems(savedOrder.getId(), request.getItems());
        recordHistory(savedOrder.getId(), null, OrderStatus.PLACED, null, "customer");

        // Persist coupon redemption (and bump times_used).
        if (priced.appliedCoupon != null) {
            couponService.recordRedemption(priced.appliedCoupon, request.getClientId(),
                    savedOrder.getId(), priced.discountAmount);
        }

        // Clear cart on successful authenticated checkout
        if (request.getClientId() != null) {
            cartRepository.deleteByUserId(request.getClientId());
        }

        eventPublisher.publishEvent(new OrderPlacedEvent(this, savedOrder.getId(), order.getCustomerEmail()));

        return toOrderDTO(savedOrder);
    }

    /**
     * The payment method as stored ("CASH", "BKASH" or "CARD"), refused when the
     * admin has switched it off in Settings. The checkout page hides switched-off
     * methods, but only this check stops an order that skips the page.
     */
    private String checkedPaymentMethod(String requested) {
        String method = requested == null ? "" : requested.trim().toUpperCase(java.util.Locale.ROOT);
        if (method.equals("COD")) method = "CASH";
        var settings = storeSettingsService.get();
        boolean enabled = switch (method) {
            case "CASH" -> !Boolean.FALSE.equals(settings.getPaymentCodEnabled());
            case "BKASH" -> !Boolean.FALSE.equals(settings.getPaymentBkashEnabled());
            case "CARD" -> !Boolean.FALSE.equals(settings.getPaymentCardEnabled());
            default -> throw new kn.org.deliverybackend.exception.InvalidRequestException(
                    "Choose cash on delivery, bKash or card.");
        };
        if (!enabled) {
            throw new kn.org.deliverybackend.exception.InvalidRequestException(
                    "This payment method isn't available right now. Please choose another one.");
        }
        return method;
    }

    // ── Guest checkout ─────────────────────────────────────────────────────────

    @Override
    @Transactional
    public OrderDTO placeGuestOrder(GuestOrderRequestDTO request) {
        String paymentMethod = checkedPaymentMethod(request.getPaymentMethod());
        BigDecimal subtotal = computeAndReserveStock(request.getItems(), null);
        checkBasketPayment(paymentMethod, request.getItems());
        BigDecimal autoDiscount = computeAutoDiscount(request.getItems());
        BigDecimal customSurcharge = computeCustomSurcharge(request.getItems());
        BigDecimal bundleDiscount = request.getBundleId() != null
                ? bundleService.bundleDiscount(request.getBundleId(), request.getItems(), subtotal) : null;
        BasketShipping basketShipping = computeBasketShipping(request.getItems());

        PricedOrder priced = price(subtotal,
                autoDiscount,
                customSurcharge,
                bundleDiscount != null ? null : request.getCouponCode(),
                request.getShippingZoneId(),
                request.getDeliveryAddress(),
                null,
                bundleDiscount,
                basketShipping,
                request.getPhone(),
                request.getEmail());

        Order order = new Order();
        order.setOrderNumber(orderNumbers.next());
        order.setClientId(null); // guest — no Users row
        order.setDeliveryAddress(request.getDeliveryAddress());
        order.setPaymentMethod(paymentMethod);
        order.setShopId(request.getShopId());
        order.setDeliveryCharge(priced.shippingFee.doubleValue());
        order.setShippingFee(priced.shippingFee);
        order.setSubtotalAmount(priced.subtotal);
        order.setDiscountAmount(priced.discountAmount);
        order.setCouponId(priced.couponId);
        order.setCouponCode(priced.couponCode);
        order.setShippingZoneId(priced.shippingZoneId);
        order.setTotalAmount(priced.total);
        order.setOrderStatus(OrderStatus.PLACED.name());
        order.setCustomerEmail(request.getEmail());
        order.setCustomerName(joinName(request.getFirstName(), request.getLastName()));
        order.setCustomerPhone(kn.org.deliverybackend.util.BdPhone.require(request.getPhone()));
        order.setPushToken(blankToNull(request.getPushToken()));

        Order savedOrder = orderRepository.save(order);
        persistItems(savedOrder.getId(), request.getItems());
        recordHistory(savedOrder.getId(), null, OrderStatus.PLACED, null, "guest:" + request.getEmail());

        if (priced.appliedCoupon != null) {
            couponService.recordRedemption(priced.appliedCoupon, null,
                    savedOrder.getId(), priced.discountAmount);
        }

        eventPublisher.publishEvent(new OrderPlacedEvent(this, savedOrder.getId(), order.getCustomerEmail()));

        return toOrderDTO(savedOrder);
    }

    /** Internal carrier for pricing output. */
    private static final class PricedOrder {
        BigDecimal subtotal;
        BigDecimal discountAmount;
        BigDecimal shippingFee;
        BigDecimal total;
        Long shippingZoneId;
        UUID couponId;
        String couponCode;
        Coupon appliedCoupon;
    }

    /**
     * Computes a priced order given the already-tallied subtotal. Centralises
     * coupon + zone + shipping arithmetic so {@code placeOrder} and
     * {@code placeGuestOrder} can't drift apart.
     */
    /** "Name — L" (his size) or "Name — Her M", for a stock message the customer can act on. */
    private static String stockLabel(Product product, Variant his, Variant her) {
        Variant v = her != null ? her : his;
        String size = v == null ? null : v.getSize();
        if (size == null || size.isBlank()) return product.getName();
        return product.getName() + " — " + (her != null ? "Her " : "") + size;
    }

    private PricedOrder price(BigDecimal subtotal,
                              BigDecimal autoDiscount,
                              BigDecimal customSurcharge,
                              String couponCode,
                              Long shippingZoneId,
                              String deliveryAddress,
                              UUID userId,
                              BigDecimal bundleDiscount,
                              BasketShipping basketShipping) {
        return price(subtotal, autoDiscount, customSurcharge, couponCode, shippingZoneId, deliveryAddress,
                userId, bundleDiscount, basketShipping, null, null);
    }

    /** {@code guestPhone}/{@code guestEmail}: a guest order's contact, by which its coupon uses are counted. */
    private PricedOrder price(BigDecimal subtotal,
                              BigDecimal autoDiscount,
                              BigDecimal customSurcharge,
                              String couponCode,
                              Long shippingZoneId,
                              String deliveryAddress,
                              UUID userId,
                              BigDecimal bundleDiscount,
                              BasketShipping basketShipping,
                              String guestPhone,
                              String guestEmail) {
        PricedOrder out = new PricedOrder();
        out.subtotal = subtotal != null ? subtotal : BigDecimal.ZERO;
        BigDecimal auto = autoDiscount != null ? autoDiscount : BigDecimal.ZERO;
        BigDecimal surcharge = customSurcharge != null ? customSurcharge : BigDecimal.ZERO;

        // Zone
        ShippingZone zone = shippingZoneId != null
                ? shippingZoneRepository.findById(shippingZoneId)
                        .filter(z -> !Boolean.TRUE.equals(z.getDeleted())
                                && Boolean.TRUE.equals(z.getIsActive()))
                        .orElse(shippingService.resolveZone(deliveryAddress))
                : shippingService.resolveZone(deliveryAddress);
        out.shippingZoneId = zone != null ? zone.getId() : null;

        // Bundle offer: fixed deal, exclusive of coupons/auto-discounts.
        if (bundleDiscount != null) {
            // Free shipping is judged on the bundle price actually paid (see CheckoutQuoteService).
            BigDecimal bundleGoods = out.subtotal.subtract(bundleDiscount);
            if (bundleGoods.signum() < 0) bundleGoods = BigDecimal.ZERO;
            BigDecimal shipping = shippingService.quoteShipping(zone, bundleGoods, basketShipping).fee();
            out.shippingFee = shipping;
            out.discountAmount = bundleDiscount;
            out.total = bundleGoods.add(shipping).add(surcharge);
            if (out.total.signum() < 0) out.total = BigDecimal.ZERO;
            return out;
        }

        // Automatic discounts come off first; the coupon then applies to the remainder.
        BigDecimal couponBase = out.subtotal.subtract(auto);
        if (couponBase.signum() < 0) couponBase = BigDecimal.ZERO;

        // Coupon (re-validated server-side)
        BigDecimal couponDiscount = BigDecimal.ZERO;
        boolean couponFreeShipping = false;
        if (couponCode != null && !couponCode.isBlank()) {
            try {
                Coupon coupon = userId == null && (guestPhone != null || guestEmail != null)
                        ? couponService.getUsableForGuestOrder(couponCode, couponBase, guestPhone, guestEmail)
                        : couponService.getUsableForOrder(couponCode, couponBase, userId);
                CouponDiscountType type = CouponDiscountType.parse(coupon.getDiscountType())
                        .orElseThrow(() -> new InvalidStockOperationException(
                                "Stored coupon has bad type: " + coupon.getDiscountType()));
                couponDiscount = computeDiscount(type, coupon.getDiscountValue(), couponBase);
                couponFreeShipping = type == CouponDiscountType.FREE_SHIPPING;
                out.appliedCoupon = coupon;
                out.couponId = coupon.getId();
                out.couponCode = coupon.getCode();
            } catch (ResourceNotFoundException | InvalidStockOperationException ex) {
                // The checkout showed this coupon's discount. Placing the order at full
                // price without a word would charge more than the customer agreed to
                // (a code used up or expired between the quote and "Place order"), so
                // the order stops and says why; the customer removes it and goes on.
                log.warn("Coupon '{}' could not be applied: {}", couponCode, ex.getMessage());
                throw new InvalidRequestException("Your coupon " + couponCode.trim().toUpperCase()
                        + " can't be used: " + ex.getMessage() + " Please remove it and place the order again.");
            }
        }

        out.discountAmount = auto.add(couponDiscount);
        // Shipping is judged on what the customer pays for the goods after every
        // discount, the same rule checkout shows (CheckoutQuoteService).
        BigDecimal goods = out.subtotal.subtract(out.discountAmount);
        if (goods.signum() < 0) goods = BigDecimal.ZERO;
        BigDecimal shipping = couponFreeShipping
                ? BigDecimal.ZERO
                : shippingService.quoteShipping(zone, goods, basketShipping).fee();
        out.shippingFee = shipping;
        // Custom-size surcharge is a service fee — added after discounts (not discounted).
        out.total = out.subtotal.subtract(out.discountAmount).add(shipping).add(surcharge);
        if (out.total.signum() < 0) out.total = BigDecimal.ZERO;
        return out;
    }

    /**
     * Sums automatic product/category/global discounts across the order's lines,
     * deriving each line's subtotal the same way {@link #computeAndReserveStock}
     * does (variant price-override else product base price) so the numbers stay
     * coherent with {@code out.subtotal}.
     */
    private BigDecimal computeAutoDiscount(List<OrderItemRequestDTO> items) {
        if (items == null || items.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal total = BigDecimal.ZERO;
        for (OrderItemRequestDTO item : items) {
            Product product = inventoryService.lockAndGetProduct(item.getProductId());
            Variant variant = item.getVariantId() != null
                    ? variantRepository.findById(item.getVariantId()).orElse(null)
                    : null;
            BigDecimal unitPrice = PricingSupport.effectiveUnitPrice(product, variant);
            total = total.add(discountEngine.discountForLine(product, unitPrice, item.getQuantity()));
        }
        return total;
    }

    /**
     * Refuses a way to pay that a product in the basket (or its category) doesn't
     * allow. Checkout only offers the allowed ones; this stops an order that skips it.
     */
    private void checkBasketPayment(String paymentMethod, List<OrderItemRequestDTO> items) {
        if (items == null || items.isEmpty()) return;
        List<Product> products = new ArrayList<>(items.size());
        for (OrderItemRequestDTO item : items) {
            products.add(inventoryService.lockAndGetProduct(item.getProductId()));
        }
        paymentMethodRules.check(paymentMethod, products);
    }

    /**
     * What the basket says about delivery: the charges set on its products, or on
     * their categories. The products are already locked by
     * {@code computeAndReserveStock}, so this adds no new row locks.
     */
    private BasketShipping computeBasketShipping(List<OrderItemRequestDTO> items) {
        if (items == null || items.isEmpty()) {
            return BasketShipping.areaPriceOnly();
        }
        List<Product> products = new ArrayList<>(items.size());
        for (OrderItemRequestDTO item : items) {
            products.add(inventoryService.lockAndGetProduct(item.getProductId()));
        }
        return shippingCharges.forBasket(products);
    }

    /** A line is a (valid) custom made-to-order line when it carries measurements and the product enables it. */
    private boolean isCustomLine(OrderItemRequestDTO item, Product product) {
        return item.getCustomMeasurements() != null && !item.getCustomMeasurements().isBlank()
                && Boolean.TRUE.equals(product.getCustomSizeEnabled());
    }

    /** Flat surcharge for a single line (server-authoritative), or ZERO when not a custom line. */
    private BigDecimal customSurchargeForLine(OrderItemRequestDTO item, Product product) {
        if (!isCustomLine(item, product)) return BigDecimal.ZERO;
        BigDecimal s = product.getCustomSizeSurcharge();
        return s != null ? s : BigDecimal.ZERO;
    }

    /** Sum of flat custom-size surcharges across the order's lines. */
    private BigDecimal computeCustomSurcharge(List<OrderItemRequestDTO> items) {
        if (items == null || items.isEmpty()) return BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        for (OrderItemRequestDTO item : items) {
            Product product = inventoryService.lockAndGetProduct(item.getProductId());
            total = total.add(customSurchargeForLine(item, product));
        }
        return total;
    }

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private BigDecimal computeDiscount(CouponDiscountType type, BigDecimal value, BigDecimal subtotal) {
        return switch (type) {
            case PERCENT -> {
                BigDecimal pct = value == null ? BigDecimal.ZERO : value;
                BigDecimal raw = subtotal.multiply(pct).divide(HUNDRED, 2, java.math.RoundingMode.HALF_UP);
                yield raw.min(subtotal);
            }
            case FLAT -> {
                BigDecimal flat = value == null ? BigDecimal.ZERO : value;
                yield flat.min(subtotal);
            }
            case FREE_SHIPPING -> BigDecimal.ZERO;
        };
    }

    // ── Customer-initiated cancel ──────────────────────────────────────────────

    @Override
    @Transactional
    public OrderDTO cancelOrder(UUID userId, UUID orderId, CancelOrderRequestDTO request) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        if (order.getClientId() == null || !order.getClientId().equals(userId)) {
            throw new ResourceNotFoundException("Order not found: " + orderId);
        }

        OrderStatus current = OrderStatus.parse(order.getOrderStatus())
                .orElseThrow(() -> new InvalidStockOperationException(
                        "Order is in an unknown status and cannot be cancelled."));

        if (!current.isCancellableByCustomer()) {
            throw new InvalidStockOperationException(
                    "This order can no longer be cancelled (status: " + current.normalize() + ").");
        }
        if (!current.canTransitionTo(OrderStatus.CANCELLED)) {
            throw new InvalidStockOperationException(
                    "Cannot cancel an order in status: " + current.normalize());
        }
        // Cancellation is governed purely by ORDER STATUS: a customer may cancel
        // while the order is still PLACED or ACCEPTED, and not once it has moved
        // into production. There is deliberately no elapsed-time cut-off - an
        // order that has not been actioned is cancellable however long it has
        // been sitting, and one already in production is not, five minutes in.

        order.setOrderStatus(OrderStatus.CANCELLED.name());
        order.setCancellationReason(request != null ? request.getReason() : null);
        order.setCancelledAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);

        // Put the reserved units back. Guarded by the status checks above, which
        // reject an already-CANCELLED order, so this cannot double-credit.
        stockRestorer.restoreForCancelledOrder(saved.getId());

        recordHistory(saved.getId(), current, OrderStatus.CANCELLED,
                request != null ? request.getReason() : null, "customer");

        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                this, saved.getId(), saved.getCustomerEmail(),
                current, OrderStatus.CANCELLED,
                request != null ? request.getReason() : null,
                null, null));

        return toOrderDTO(saved);
    }

    @Override
    @Transactional
    public OrderDTO updateOrderContact(UUID userId, UUID orderId, UpdateOrderContactRequestDTO request) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        // Ownership (mask as not-found to avoid leaking other users' orders).
        if (order.getClientId() == null || !order.getClientId().equals(userId)) {
            throw new ResourceNotFoundException("Order not found: " + orderId);
        }

        // Editable only while still PLACED (not yet accepted/processed).
        OrderStatus current = OrderStatus.parse(order.getOrderStatus())
                .orElseThrow(() -> new InvalidStockOperationException("Order is in an unknown status."));
        if (current != OrderStatus.PLACED) {
            throw new InvalidStockOperationException(
                    "Shipping details can only be changed while the order is Placed (status: "
                            + current.normalize() + ").");
        }

        order.setDeliveryAddress(request.getDeliveryAddress().trim());
        order.setCustomerPhone(kn.org.deliverybackend.util.BdPhone.require(request.getPhone()));
        return toOrderDTO(orderRepository.save(order));
    }

    // ── Customer-facing tracking ───────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public OrderTrackingDTO getOrderTracking(UUID userId, UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));
        // 404 (not 403) on ownership mismatch so we don't leak that the order exists.
        if (order.getClientId() == null || !order.getClientId().equals(userId)) {
            throw new ResourceNotFoundException("Order not found: " + orderId);
        }
        return getOrderTrackingForCustomer(orderId);
    }

    @Override
    public OrderTrackingDTO getOrderTrackingForCustomer(UUID orderId) {
        OrderTrackingDTO all = getOrderTracking(orderId);
        // The shop's call check stays in the shop: its step is left out, and while
        // the order stands there the customer sees Accepted.
        List<OrderStatusHistoryDTO> steps = all.getHistory() == null ? List.of() : all.getHistory().stream()
                .filter(h -> !OrderStatus.CALL_CONFIRMED.name().equalsIgnoreCase(h.getToStatus()))
                .peek(h -> h.setFromStatus(OrderStatus.forCustomer(h.getFromStatus())))
                .toList();
        all.setHistory(steps);
        all.setCurrentStatus(OrderStatus.forCustomer(all.getCurrentStatus()));
        return all;
    }

    @Override
    public OrderTrackingDTO getOrderTracking(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        OrderStatus current = OrderStatus.parse(order.getOrderStatus()).orElse(OrderStatus.PLACED);

        List<OrderStatusHistoryDTO> history = statusHistoryRepository
                .findByOrderIdOrderByCreatedAtAsc(orderId).stream()
                .map(this::toHistoryDTO)
                .toList();

        // Cancellability is a pure function of status now - see cancelOrder.
        // cancellationDeadline stays in the payload (clients still read the
        // field) but is always null: there is no longer a deadline to meet.
        List<String> customerAllowed = current.isCancellableByCustomer()
                ? List.of(OrderStatus.CANCELLED.name())
                : List.of();

        return OrderTrackingDTO.builder()
                .orderId(orderId)
                .currentStatus(current.normalize().name())
                .courierName(order.getCourierName())
                .trackingNumber(order.getTrackingNumber())
                .trackingUrl(order.getTrackingUrl())
                .history(history)
                .allowedCustomerNextStates(customerAllowed)
                .cancellationDeadline(null)
                .build();
    }

    // ── helpers ────────────────────────────────────────────────────────────────

    /**
     * Enforces that a signed-in customer has verified their email before
     * ordering. Guest checkout passes {@code clientId == null} and is exempt
     * (guests have no account to verify). Throws {@link EmailNotVerifiedException}
     * (HTTP 403) otherwise.
     */
    private void requireVerifiedEmail(UUID clientId) {
        if (clientId == null) {
            return; // guest checkout — no account to verify
        }
        boolean verified = usersRepository.findById(clientId)
                .map(u -> Boolean.TRUE.equals(u.getEmailVerified()))
                .orElse(false);
        if (!verified) {
            throw new EmailNotVerifiedException(
                    "Please verify your email address before placing an order. "
                            + "Check your inbox for the verification link or request a new one.");
        }
    }

    /**
     * Locks each product row, validates stock, decrements inventory, publishes
     * stock-update events, and returns the running total (item cost + shipping).
     */
    private BigDecimal computeAndReserveStock(List<OrderItemRequestDTO> items, Double shippingFee) {
        if (items == null || items.isEmpty()) {
            throw new InvalidStockOperationException("Order must contain at least one item.");
        }

        BigDecimal totalAmount = BigDecimal.ZERO;
        List<Product> lockedProducts = new ArrayList<>();
        // Aligned with items/lockedProducts; null = product-level (no variant).
        List<Variant> lockedVariants = new ArrayList<>();
        // Aligned with items; true = made-to-order custom line (no stock reservation).
        List<Boolean> customFlags = new ArrayList<>();
        // How many of each size (or of each product without sizes) the whole order
        // asks for: the same size on two lines must fit the stock together, not
        // each line on its own.
        java.util.Map<String, Integer> wanted = new java.util.LinkedHashMap<>();

        for (OrderItemRequestDTO item : items) {
            Product product = inventoryService.lockAndGetProduct(item.getProductId());
            int requested = item.getQuantity();
            Variant variant = null;
            boolean custom = isCustomLine(item, product);

            if (custom) {
                // Made-to-order custom line: no variant and no stock reservation.
            } else if (item.getVariantId() != null) {
                // Variant order: validate against the *variant's* stock & price.
                variant = variantRepository.findById(item.getVariantId())
                        .filter(v -> !Boolean.TRUE.equals(v.getDeleted()))
                        .orElseThrow(() -> new InvalidStockOperationException(
                                "Variant not found: " + item.getVariantId()));
                if (!product.getId().equals(variant.getProductId())) {
                    throw new InvalidStockOperationException(
                            "Variant " + item.getVariantId() + " does not belong to product " + product.getId());
                }
                int vAvail = variant.getStockQuantity() != null ? variant.getStockQuantity() : 0;
                int total = wanted.merge("v" + variant.getId(), requested, Integer::sum);
                if (vAvail < total) {
                    throw new InsufficientStockException(product.getId(), stockLabel(product, variant, null), total, vAvail);
                }
                // A couple product: her piece is checked and counted the same way.
                Variant her = CoupleProducts.requirePartner(product, variant, item.getPartnerVariantId(), variantRepository);
                if (her != null) {
                    int herAvail = her.getStockQuantity() != null ? her.getStockQuantity() : 0;
                    int herTotal = wanted.merge("v" + her.getId(), requested, Integer::sum);
                    if (herAvail < herTotal) {
                        throw new InsufficientStockException(product.getId(), stockLabel(product, null, her), herTotal, herAvail);
                    }
                }
            } else {
                // A product that comes in sizes can't be ordered without one: the
                // shop would not know what to send. (A cart filled before the
                // shop asked for the size can still hold such a line.)
                if (!variantRepository.findByProductId(product.getId()).isEmpty()) {
                    throw new InvalidStockOperationException("Please choose a size for \"" + product.getName()
                            + "\" in your order summary before placing the order.");
                }
                int available = inventoryService.getAvailableStock(item.getProductId());
                int total = wanted.merge("p" + product.getId(), requested, Integer::sum);
                if (available < total) {
                    throw new InsufficientStockException(product.getId(), product.getName(), total, available);
                }
            }

            // Canonical effective price (variant override → sale → base) — must
            // match the checkout quote so the customer is charged what they saw.
            BigDecimal unitPrice = PricingSupport.effectiveUnitPrice(product, variant);

            lockedProducts.add(product);
            lockedVariants.add(variant);
            customFlags.add(custom);
            totalAmount = totalAmount.add(unitPrice.multiply(BigDecimal.valueOf(requested)));
        }

        for (int i = 0; i < items.size(); i++) {
            if (customFlags.get(i)) continue; // made-to-order: nothing to decrement
            int qty = items.get(i).getQuantity();
            Variant variant = lockedVariants.get(i);
            if (variant != null) {
                variant.setStockQuantity(variant.getStockQuantity() - qty);
                variantRepository.saveAndFlush(variant);
                Long partnerId = items.get(i).getPartnerVariantId();
                if (partnerId != null) {
                    // Her piece of a couple line goes too (checked above).
                    variantRepository.findById(partnerId).ifPresent(her -> {
                        her.setStockQuantity((her.getStockQuantity() == null ? 0 : her.getStockQuantity()) - qty);
                        variantRepository.saveAndFlush(her);
                    });
                }
                inventoryService.followSizes(variant.getProductId());
            } else {
                Product product = lockedProducts.get(i);
                inventoryService.decrementStock(product, qty);
                int newQty = inventoryService.getAvailableStock(product.getId());
                eventPublisher.publishEvent(new StockUpdateEvent(this, product.getId(), newQty,
                        inventoryService.computeStatus(product)));
            }
        }

        if (shippingFee != null) {
            totalAmount = totalAmount.add(BigDecimal.valueOf(shippingFee));
        }
        return totalAmount;
    }

    private void persistItems(UUID orderId, List<OrderItemRequestDTO> items) {
        for (OrderItemRequestDTO item : items) {
            OrderItem oi = new OrderItem();
            oi.setOrderId(orderId);
            oi.setProductId(item.getProductId());
            oi.setQuantity(item.getQuantity());
            // priceAtOrder snapshot — use the same canonical effective price.
            Product p = inventoryService.lockAndGetProduct(item.getProductId());
            oi.setVariantId(item.getVariantId());
            Variant variant = item.getVariantId() != null
                    ? variantRepository.findById(item.getVariantId()).orElse(null)
                    : null;
            oi.setPriceAtOrder(PricingSupport.effectiveUnitPrice(p, variant));
            // Kept like the price, so changing the product's code later leaves this order's invoice alone.
            oi.setProductCode(p.getProductCode());
            oi.setProductName(p.getName());
            // Snapshot variant attributes so order history survives later edits/deletes.
            if (variant != null) {
                // Variants are size-only — snapshot the size as the name too.
                // In a fit, both say so ("Drop Shoulder / M"), which is then what the
                // invoice, order tracking and the admin order page print as the size.
                // With options of its own, those come first: "Black / Long / Drop Shoulder / M".
                String chosen = ProductOptions.variantName(ProductOptions.parse(p.getOptionsJson()),
                        variant.getOptionKey(), variant.getFit(), variant.getSize());
                Variant her = item.getPartnerVariantId() == null ? null
                        : variantRepository.findById(item.getPartnerVariantId()).orElse(null);
                if (her != null) {
                    // A couple line: "Black / Drop Shoulder / His L · Her M" wherever the order is shown.
                    oi.setPartnerVariantId(her.getId());
                    chosen = CoupleProducts.name(ProductOptions.parse(p.getOptionsJson()), variant, her);
                }
                oi.setVariantName(chosen);
                oi.setVariantSize(chosen);
            }
            // Custom (made-to-order) snapshot: measurements + server-authoritative surcharge.
            if (isCustomLine(item, p)) {
                oi.setCustomMeasurements(item.getCustomMeasurements());
                oi.setCustomSurcharge(customSurchargeForLine(item, p));
                oi.setVariantSize("Custom");
                oi.setVariantName("Custom");
            }
            orderItemRepository.save(oi);
        }
    }

    private void recordHistory(UUID orderId,
                                OrderStatus from,
                                OrderStatus to,
                                String note,
                                String changedBy) {
        OrderStatusHistory h = OrderStatusHistory.builder()
                .orderId(orderId)
                .fromStatus(from == null ? null : from.normalize().name())
                .toStatus(to.normalize().name())
                .note(note)
                .changedBy(changedBy)
                .build();
        statusHistoryRepository.save(h);
    }

    private OrderDTO toOrderDTO(Order order) {
        OrderDTO dto = new OrderDTO();
        dto.setId(order.getId());
        dto.setOrderNumber(order.getOrderNumber());
        dto.setClientId(order.getClientId());
        dto.setDeliveryAddress(order.getDeliveryAddress());
        dto.setPaymentMethod(order.getPaymentMethod());
        dto.setShopId(order.getShopId());
        dto.setDeliveryCharge(order.getDeliveryCharge());
        dto.setLatitude(order.getLatitude());
        dto.setLongitude(order.getLongitude());
        dto.setTotalAmount(order.getTotalAmount());
        dto.setOrderStatus(order.getOrderStatus());

        List<OrderItemDTO> itemDTOs = orderItemRepository.findByOrderId(order.getId()).stream()
                .map(this::toItemDTO).toList();
        dto.setOrderItems(itemDTOs);
        dto.setCustomerName(order.getCustomerName());
        dto.setCustomerPhone(order.getCustomerPhone());
        dto.setCustomerEmail(order.getCustomerEmail());
        return dto;
    }

    private OrderItemDTO toItemDTO(OrderItem item) {
        OrderItemDTO dto = new OrderItemDTO();
        dto.setId(item.getId());
        dto.setOrderId(item.getOrderId());
        dto.setProductId(item.getProductId());
        dto.setQuantity(item.getQuantity());
        dto.setPriceAtOrder(item.getPriceAtOrder());
        dto.setVariantId(item.getVariantId());
        dto.setVariantName(item.getVariantName());
        dto.setVariantSize(item.getVariantSize());
        dto.setCustomMeasurements(item.getCustomMeasurements());
        dto.setCustomSurcharge(item.getCustomSurcharge());
        return dto;
    }

    private OrderStatusHistoryDTO toHistoryDTO(OrderStatusHistory h) {
        java.util.Date created = h.getCreatedAt();
        LocalDateTime ldt = created == null ? null
                : LocalDateTime.ofInstant(created.toInstant(), java.time.ZoneId.systemDefault());
        return OrderStatusHistoryDTO.builder()
                .id(h.getId())
                .orderId(h.getOrderId())
                .fromStatus(h.getFromStatus())
                .toStatus(h.getToStatus())
                .note(h.getNote())
                .changedBy(h.getChangedBy())
                .createdAt(ldt)
                .build();
    }

    private String joinName(String first, String last) {
        String f = first == null ? "" : first.trim();
        String l = last == null ? "" : last.trim();
        String combined = (f + " " + l).trim();
        return combined.isEmpty() ? null : combined;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
