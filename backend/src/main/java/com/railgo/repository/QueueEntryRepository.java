package com.railgo.repository;

import com.railgo.entity.*;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface QueueEntryRepository extends JpaRepository<QueueEntry, Long> {

    List<QueueEntry> findByBookingOrderByIdAsc(Booking booking);

    Optional<QueueEntry> findByPassengerId(Long passengerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT qe FROM QueueEntry qe WHERE qe.booking = :booking ORDER BY qe.id ASC")
    List<QueueEntry> findWithLockByBooking(@Param("booking") Booking booking);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT qe FROM QueueEntry qe " +
           "WHERE qe.trainSchedule = :schedule " +
           "AND qe.coachType = :coachType " +
           "AND qe.quotaCode = :quotaCode " +
           "AND qe.queueType = :queueType " +
           "AND qe.status = :status " +
           "ORDER BY qe.originalQueueNumber ASC, qe.id ASC")
    List<QueueEntry> findWithLockQueue(
            @Param("schedule") TrainSchedule schedule,
            @Param("coachType") CoachType coachType,
            @Param("quotaCode") QuotaCode quotaCode,
            @Param("queueType") QueueEntryType queueType,
            @Param("status") QueueEntryStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT qe FROM QueueEntry qe " +
           "WHERE qe.trainSchedule = :schedule " +
           "AND qe.coachType = :coachType " +
           "AND qe.queueType = :queueType " +
           "AND qe.status = :status " +
           "ORDER BY qe.createdAt ASC, qe.id ASC")
    List<QueueEntry> findWithLockByScheduleAndClassAndTypeAndStatus(
            @Param("schedule") TrainSchedule schedule,
            @Param("coachType") CoachType coachType,
            @Param("queueType") QueueEntryType queueType,
            @Param("status") QueueEntryStatus status);

    @Query("SELECT qe FROM QueueEntry qe " +
           "JOIN FETCH qe.booking b " +
           "JOIN FETCH qe.passenger p " +
           "WHERE qe.trainSchedule = :schedule " +
           "ORDER BY qe.coachType ASC, qe.quotaCode ASC, qe.queueType ASC, qe.originalQueueNumber ASC, qe.id ASC")
    List<QueueEntry> findDetailedBySchedule(@Param("schedule") TrainSchedule schedule);

    long countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
            TrainSchedule trainSchedule,
            CoachType coachType,
            QuotaCode quotaCode,
            QueueEntryType queueType,
            QueueEntryStatus status);

    @Query("SELECT COALESCE(MAX(qe.originalQueueNumber), 0) FROM QueueEntry qe " +
           "WHERE qe.trainSchedule = :schedule " +
           "AND qe.coachType = :coachType " +
           "AND qe.quotaCode = :quotaCode " +
           "AND qe.queueType = :queueType " +
           "AND qe.status <> com.railgo.entity.QueueEntryStatus.PENDING_PAYMENT")
    int findMaxAssignedQueueNumber(
            @Param("schedule") TrainSchedule schedule,
            @Param("coachType") CoachType coachType,
            @Param("quotaCode") QuotaCode quotaCode,
            @Param("queueType") QueueEntryType queueType);

    long countByQueueTypeAndStatus(QueueEntryType queueType, QueueEntryStatus status);
}
