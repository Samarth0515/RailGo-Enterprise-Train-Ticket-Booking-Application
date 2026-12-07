package com.railgo.repository;

import com.railgo.entity.Booking;
import com.railgo.entity.PaymentOrder;
import com.railgo.entity.PaymentOrderStatus;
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
public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {
    Optional<PaymentOrder> findByOrderId(String orderId);
    Optional<PaymentOrder> findByOrderIdAndOwnerUserId(String orderId, Long ownerUserId);
    Optional<PaymentOrder> findByProviderOrderId(String providerOrderId);
    List<PaymentOrder> findByBookingOrderByCreatedAtDesc(Booking booking);
    List<PaymentOrder> findByStatusIn(List<PaymentOrderStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT po FROM PaymentOrder po WHERE po.orderId = :orderId")
    Optional<PaymentOrder> findWithLockByOrderId(@Param("orderId") String orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT po FROM PaymentOrder po WHERE po.providerOrderId = :providerOrderId")
    Optional<PaymentOrder> findWithLockByProviderOrderId(@Param("providerOrderId") String providerOrderId);

    @Query("SELECT COALESCE(SUM(po.amountMinor), 0), COUNT(po) FROM PaymentOrder po " +
           "WHERE po.status = :status AND po.createdAt >= :fromInst AND po.createdAt <= :toInst")
    List<Object[]> sumAmountAndCountByStatusInRange(
            @Param("status") PaymentOrderStatus status,
            @Param("fromInst") Instant fromInst,
            @Param("toInst") Instant toInst);

    @Query("SELECT po.booking.trainSchedule.id FROM PaymentOrder po WHERE po.providerOrderId = :providerOrderId")
    Optional<Long> findScheduleIdByProviderOrderId(@Param("providerOrderId") String providerOrderId);
}
