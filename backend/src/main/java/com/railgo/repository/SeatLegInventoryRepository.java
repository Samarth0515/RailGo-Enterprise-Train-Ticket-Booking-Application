package com.railgo.repository;

import com.railgo.entity.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface SeatLegInventoryRepository extends JpaRepository<SeatLegInventory, Long> {

    long countByTrainSchedule(TrainSchedule trainSchedule);

    void deleteByTrainScheduleIn(List<TrainSchedule> trainSchedules);

    long countByTrainScheduleAndStatus(TrainSchedule trainSchedule, SeatLegStatus status);

    @Query("SELECT sli.seat.id, sli.legIndex FROM SeatLegInventory sli WHERE sli.trainSchedule = :schedule")
    List<Object[]> findExistingSeatLegPairs(@Param("schedule") TrainSchedule schedule);

    @Query("SELECT COUNT(DISTINCT sli.seat.id) FROM SeatLegInventory sli " +
           "WHERE sli.trainSchedule = :schedule AND sli.status = :status")
    long countDistinctSeatsByScheduleAndStatus(
            @Param("schedule") TrainSchedule schedule,
            @Param("status") SeatLegStatus status
    );

    /**
     * Counts seats in the requested coachType that have EVERY leg row present in [fromSeq, toSeq)
     * and FREE (AVAILABLE, or HELD whose lock has expired as of :now).
     */
    @Query("SELECT COUNT(s.id) FROM Seat s " +
           "WHERE s.coach.train = :train " +
           "AND s.coach.coachType = :coachType " +
           "AND (" +
           "  SELECT COUNT(sli.id) FROM SeatLegInventory sli " +
           "  WHERE sli.trainSchedule = :schedule " +
           "  AND sli.seat = s " +
           "  AND sli.legIndex >= :fromSeq " +
           "  AND sli.legIndex < :toSeq " +
           "  AND (" +
           "    sli.status = com.railgo.entity.SeatLegStatus.AVAILABLE " +
           "    OR (sli.status = com.railgo.entity.SeatLegStatus.HELD AND (sli.lockedUntil IS NULL OR sli.lockedUntil <= :now))" +
           "  )" +
           ") = :requiredLegs")
    long countAvailableSeatsAcrossLegs(
            @Param("schedule") TrainSchedule schedule,
            @Param("train") Train train,
            @Param("coachType") CoachType coachType,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq,
            @Param("requiredLegs") long requiredLegs,
            @Param("now") LocalDateTime now
    );

    /**
     * Finds seat IDs in the requested coachType free across every leg in [fromSeq, toSeq),
     * ordered deterministically by coach number and seat number.
     */
    @Query("SELECT s.id FROM Seat s " +
           "WHERE s.coach.train = :train " +
           "AND s.coach.coachType = :coachType " +
           "AND (" +
           "  SELECT COUNT(sli.id) FROM SeatLegInventory sli " +
           "  WHERE sli.trainSchedule = :schedule " +
           "  AND sli.seat = s " +
           "  AND sli.legIndex >= :fromSeq " +
           "  AND sli.legIndex < :toSeq " +
           "  AND (" +
           "    sli.status = com.railgo.entity.SeatLegStatus.AVAILABLE " +
           "    OR (sli.status = com.railgo.entity.SeatLegStatus.HELD AND (sli.lockedUntil IS NULL OR sli.lockedUntil <= :now))" +
           "  )" +
           ") = :requiredLegs " +
           "ORDER BY s.coach.coachNumber ASC, s.seatNumber ASC")
    List<Long> findAvailableSeatIdsAcrossLegs(
            @Param("schedule") TrainSchedule schedule,
            @Param("train") Train train,
            @Param("coachType") CoachType coachType,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq,
            @Param("requiredLegs") long requiredLegs,
            @Param("now") LocalDateTime now
    );

    @Query("SELECT sli FROM SeatLegInventory sli " +
           "JOIN FETCH sli.seat st " +
           "JOIN FETCH st.coach c " +
           "WHERE sli.trainSchedule = :schedule " +
           "AND sli.legIndex >= :fromSeq " +
           "AND sli.legIndex < :toSeq " +
           "ORDER BY c.coachNumber ASC, st.seatNumber ASC, sli.legIndex ASC")
    List<SeatLegInventory> findByScheduleAndLegRange(
            @Param("schedule") TrainSchedule schedule,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT sli FROM SeatLegInventory sli " +
           "JOIN FETCH sli.seat st " +
           "JOIN FETCH st.coach c " +
           "WHERE sli.trainSchedule = :schedule " +
           "AND sli.seat.id IN :seatIds " +
           "AND sli.legIndex >= :fromSeq " +
           "AND sli.legIndex < :toSeq " +
           "ORDER BY sli.seat.id ASC, sli.legIndex ASC")
    List<SeatLegInventory> findWithLockByScheduleAndSeatIdsAndLegRange(
            @Param("schedule") TrainSchedule schedule,
            @Param("seatIds") List<Long> seatIds,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT sli FROM SeatLegInventory sli " +
           "JOIN FETCH sli.seat st " +
           "JOIN FETCH st.coach c " +
           "WHERE sli.trainSchedule = :schedule " +
           "AND sli.seat = :seat " +
           "AND sli.legIndex >= :fromSeq " +
           "AND sli.legIndex < :toSeq " +
           "ORDER BY sli.legIndex ASC")
    List<SeatLegInventory> findWithLockByScheduleAndSeatAndLegRange(
            @Param("schedule") TrainSchedule schedule,
            @Param("seat") Seat seat,
            @Param("fromSeq") int fromSeq,
            @Param("toSeq") int toSeq
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT sli FROM SeatLegInventory sli WHERE sli.booking.id = :bookingId ORDER BY sli.seat.id ASC, sli.legIndex ASC")
    List<SeatLegInventory> findWithLockByBookingId(@Param("bookingId") Long bookingId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT sli FROM SeatLegInventory sli WHERE sli.trainSchedule.id = :scheduleId AND sli.status = com.railgo.entity.SeatLegStatus.HELD ORDER BY sli.seat.id ASC, sli.legIndex ASC")
    List<SeatLegInventory> findWithLockHeldByScheduleId(@Param("scheduleId") Long scheduleId);

    @Query("SELECT sli FROM SeatLegInventory sli " +
           "WHERE sli.status = com.railgo.entity.SeatLegStatus.HELD " +
           "AND (sli.lockedUntil IS NULL OR sli.lockedUntil < :now)")
    List<SeatLegInventory> findExpiredHolds(@Param("now") LocalDateTime now);

    @Query("SELECT sli.trainSchedule.train.id, sli.status, COUNT(sli) FROM SeatLegInventory sli " +
           "WHERE sli.trainSchedule.journeyDate BETWEEN :fromDate AND :toDate " +
           "GROUP BY sli.trainSchedule.train.id, sli.status")
    List<Object[]> aggregateSeatLegsByTrainInDateRange(
            @Param("fromDate") java.time.LocalDate fromDate,
            @Param("toDate") java.time.LocalDate toDate);
}
