package kn.org.deliverybackend.service;

import kn.org.deliverybackend.dto.coupon.CouponRequestDTO;
import kn.org.deliverybackend.dto.coupon.CouponResponseDTO;
import kn.org.deliverybackend.dto.coupon.CouponValidateRequestDTO;
import kn.org.deliverybackend.dto.coupon.CouponValidateResponseDTO;
import kn.org.deliverybackend.entity.Coupon;
import org.springframework.data.domain.Page;

import java.math.BigDecimal;
import java.util.UUID;

public interface CouponService {

    // ── Admin CRUD ─────────────────────────────────────────────────────────────
    /** One page of coupons, newest first; {@code q} searches the code and description. */
    Page<CouponResponseDTO> list(String q, int page, int size);
    CouponResponseDTO create(CouponRequestDTO request);
    CouponResponseDTO update(UUID id, CouponRequestDTO request);
    void delete(UUID id);

    // ── Public validation ──────────────────────────────────────────────────────
    CouponValidateResponseDTO validate(CouponValidateRequestDTO request);

    // ── Internal redemption (called from OrderServiceImpl after the order is saved) ──
    void recordRedemption(Coupon coupon, UUID userId, UUID orderId, BigDecimal discountAmount);

    /**
     * The coupon for an order being placed, checked by every rule the checkout
     * showed: active, dates, total uses, minimum spend (on {@code couponBase},
     * the goods after automatic discounts) and uses per customer. Throws with
     * the reason when it can't be used.
     */
    Coupon getUsableForOrder(String code, java.math.BigDecimal couponBase, UUID userId);

    /**
     * The same for a guest order: the uses per customer are counted by the guest's
     * mobile number and email, so a "one per customer" code can't be used again
     * and again by checking out without an account.
     */
    Coupon getUsableForGuestOrder(String code, java.math.BigDecimal couponBase, String phone, String email);

    /** The coupon with this code, if there is one (switched on or not). */
    java.util.Optional<Coupon> findByCode(String code);

    /**
     * The coupon, when a customer could use it right now (codes switched on, active,
     * in its dates, uses left): what a flash sale banner may advertise. Its own
     * minimum spend and per-customer limit still apply at checkout.
     */
    java.util.Optional<Coupon> advertisable(String code);
}
