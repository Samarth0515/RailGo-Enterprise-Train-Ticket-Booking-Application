package com.railgo.repository;

import com.railgo.entity.HoldStatus;
import com.railgo.entity.ReservationHold;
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
public interface ReservationHoldRepository extends JpaRepository<ReservationHold, Long> {

    Optional<ReservationHold> findByHoldId(String holdId);

    Optional<ReservationHold> findByHoldIdAndOwnerUserId(String holdId, Long ownerUserId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT rh FROM ReservationHold rh WHERE rh.holdId = :holdId")
    Optional<ReservationHold> findWithLockByHoldId(@Param("holdId") String holdId);

    @Query("SELECT rh.id FROM ReservationHold rh WHERE rh.status = :status AND rh.expiresAt <= :now")
    List<Long> findExpiredHoldIds(@Param("status") HoldStatus status, @Param("now") Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT rh FROM ReservationHold rh WHERE rh.id = :id")
    Optional<ReservationHold> findWithLockById(@Param("id") Long id);
}
