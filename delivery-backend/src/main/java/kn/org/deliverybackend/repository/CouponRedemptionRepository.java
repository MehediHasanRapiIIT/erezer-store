package kn.org.deliverybackend.repository;

import kn.org.deliverybackend.entity.CouponRedemption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface CouponRedemptionRepository extends JpaRepository<CouponRedemption, UUID> {

    long countByCouponIdAndUserId(UUID couponId, UUID userId);

    /**
     * Orders that used this coupon from the same mobile number (its last 10 digits,
     * however it was written) or the same email: how a guest's uses are counted.
     */
    @Query(value = "SELECT COUNT(*) FROM orders o WHERE o.deleted = false AND o.coupon_id = :couponId "
            + "AND ((:phoneTail <> '' AND RIGHT(REGEXP_REPLACE(COALESCE(o.customer_phone, ''), '[^0-9]', '', 'g'), 10) = :phoneTail) "
            + "OR (:email <> '' AND LOWER(o.customer_email) = :email))", nativeQuery = true)
    long countOrdersByContact(@Param("couponId") UUID couponId, @Param("phoneTail") String phoneTail, @Param("email") String email);
}
