package com.railgo.repository;

import com.railgo.entity.Train;
import com.railgo.entity.TrainSchedule;
import com.railgo.entity.TrainStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface TrainScheduleRepository extends JpaRepository<TrainSchedule, Long> {
    Optional<TrainSchedule> findByTrainAndJourneyDate(Train train, LocalDate journeyDate);
    List<TrainSchedule> findByJourneyDate(LocalDate journeyDate);
    List<TrainSchedule> findByTrain(Train train);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ts FROM TrainSchedule ts WHERE ts.id = :id")
    Optional<TrainSchedule> findWithLockById(@Param("id") Long id);

    @Query("SELECT ts FROM TrainSchedule ts WHERE ts.train.id IN :trainIds AND ts.journeyDate BETWEEN :minDate AND :maxDate")
    List<TrainSchedule> findByTrainIdsAndJourneyDateBetween(
            @Param("trainIds") List<Long> trainIds,
            @Param("minDate") LocalDate minDate,
            @Param("maxDate") LocalDate maxDate
    );

    @Query("SELECT ts.train.id, ts.status, COUNT(ts) FROM TrainSchedule ts " +
           "WHERE ts.journeyDate BETWEEN :fromDate AND :toDate GROUP BY ts.train.id, ts.status")
    List<Object[]> aggregateScheduleCountsByTrainInRange(
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate);

    long countByJourneyDateBetweenAndStatus(LocalDate fromDate, LocalDate toDate, TrainStatus status);
}
