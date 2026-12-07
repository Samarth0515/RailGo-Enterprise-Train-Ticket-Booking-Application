package com.railgo.repository;

import com.railgo.entity.CoachType;
import com.railgo.entity.HoldStatus;
import com.railgo.entity.QuotaCode;
import com.railgo.entity.ReservationHold;
import com.railgo.entity.TrainSchedule;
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

    @Query("SELECT rh.id FROM ReservationHold rh WHERE rh.trainSchedule.id = :scheduleId AND rh.status = :status")
    List<Long> findIdsByScheduleIdAndStatus(@Param("scheduleId") Long scheduleId, @Param("status") HoldStatus status);

    @Query("SELECT COALESCE(SUM(rh.seatCount), 0) FROM ReservationHold rh " +
           "WHERE rh.trainSchedule = :schedule " +
           "AND rh.coachType = :coachType " +
           "AND rh.quotaCode = :quotaCode " +
           "AND rh.status = com.railgo.entity.HoldStatus.ACTIVE " +
           "AND rh.expiresAt > :now " +
           "AND rh.fromStopNumber < :toSeq " +
           "AND rh.toStopNumber > :fromSeq")
    long countActiveHeldQuotaSeatsOverlappingSegment(
            @Param("schedule") TrainSchedule schedule,
            @Param("coachType") CoachType coachType,
            @Param("quotaCode") QuotaCode quotaCode,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq,
            @Param("now") Instant now);

    @Query("SELECT rh.status, COUNT(rh) FROM ReservationHold rh " +
           "WHERE rh.createdAt >= :fromInst AND rh.createdAt <= :toInst GROUP BY rh.status")
    List<Object[]> countGroupedByStatusInRange(
            @Param("fromInst") Instant fromInst,
            @Param("toInst") Instant toInst);
}
