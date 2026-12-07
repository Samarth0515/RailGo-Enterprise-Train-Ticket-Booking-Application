package com.railgo.repository;

import com.railgo.entity.Booking;
import com.railgo.entity.Refund;
import com.railgo.entity.RefundStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface RefundRepository extends JpaRepository<Refund, Long> {
    Optional<Refund> findByRefundId(String refundId);
    Optional<Refund> findByRefundIdAndOwnerUserId(String refundId, Long ownerUserId);
    Optional<Refund> findByIdempotencyKey(String idempotencyKey);
    List<Refund> findByBookingOrderByCreatedAtDesc(Booking booking);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Refund r WHERE r.refundId = :refundId")
    Optional<Refund> findWithLockByRefundId(@Param("refundId") String refundId);

    @Query("SELECT COALESCE(SUM(r.amountMinor), 0) FROM Refund r WHERE r.booking.id = :bookingId AND r.status <> com.railgo.entity.RefundStatus.FAILED")
    long sumNonFailedRefundMinorByBookingId(@Param("bookingId") Long bookingId);

    @Query("SELECT COALESCE(SUM(r.amountMinor), 0) FROM Refund r WHERE r.paymentOrderId = :paymentOrderId AND r.status <> com.railgo.entity.RefundStatus.FAILED")
    long sumNonFailedRefundMinorByPaymentOrderId(@Param("paymentOrderId") Long paymentOrderId);

    @Query("SELECT r.status, COALESCE(SUM(r.amountMinor), 0), COUNT(r) FROM Refund r " +
           "WHERE r.createdAt >= :fromInst AND r.createdAt <= :toInst GROUP BY r.status")
    List<Object[]> aggregateByStatusInRange(
            @Param("fromInst") Instant fromInst,
            @Param("toInst") Instant toInst);

    @Query("SELECT r.booking.coachType, COALESCE(SUM(r.amountMinor), 0) FROM Refund r " +
           "WHERE r.status = com.railgo.entity.RefundStatus.SUCCEEDED " +
           "AND r.createdAt >= :fromInst AND r.createdAt <= :toInst GROUP BY r.booking.coachType")
    List<Object[]> sumSucceededRefundsByCoachTypeInRange(
            @Param("fromInst") Instant fromInst,
            @Param("toInst") Instant toInst);
}
