package com.railgo.service;

import com.railgo.entity.*;
import com.railgo.repository.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.*;

/**
 * Owns idempotent, concurrency-safe generation of dated schedules and canonical
 * per-leg seat inventories, as well as the bounded rolling schedule generator.
 */
@Service
@Slf4j
public class ScheduleInventoryService {

    private final TrainRepository trainRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final TrainStopRepository trainStopRepository;
    private final CoachRepository coachRepository;
    private final SeatRepository seatRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final RailwayTimeSupport railwayTimeSupport;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate requiresNewTx;

    @Value("${app.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    @Value("${app.scheduler.rolling-days:14}")
    private int rollingDays;

    public ScheduleInventoryService(
            TrainRepository trainRepository,
            TrainScheduleRepository trainScheduleRepository,
            TrainStopRepository trainStopRepository,
            CoachRepository coachRepository,
            SeatRepository seatRepository,
            SeatLegInventoryRepository seatLegInventoryRepository,
            RailwayTimeSupport railwayTimeSupport,
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager) {
        this.trainRepository = trainRepository;
        this.trainScheduleRepository = trainScheduleRepository;
        this.trainStopRepository = trainStopRepository;
        this.coachRepository = coachRepository;
        this.seatRepository = seatRepository;
        this.seatLegInventoryRepository = seatLegInventoryRepository;
        this.railwayTimeSupport = railwayTimeSupport;
        this.jdbcTemplate = jdbcTemplate;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Scheduled(
            fixedDelayString = "${app.scheduler.interval-ms:3600000}",
            initialDelayString = "${app.scheduler.initial-delay-ms:15000}"
    )
    public void scheduledRollingGeneration() {
        if (!schedulerEnabled) {
            return;
        }
        int createdOrVerified = ensureRollingSchedulesForAllActiveTrains();
        if (createdOrVerified > 0) {
            log.info("Rolling scheduler ensured {} dated schedule(s) across next {} days", createdOrVerified, rollingDays);
        }
    }

    public int ensureRollingSchedulesForAllActiveTrains() {
        LocalDate start = railwayTimeSupport.today();
        int maxDays = Math.min(rollingDays, railwayTimeSupport.getMaxAdvanceDays());
        LocalDate end = start.plusDays(Math.max(0, maxDays));

        List<Train> activeTrains = trainRepository.findByStatus(TrainStatus.ACTIVE);
        int count = 0;

        for (Train train : activeTrains) {
            LocalDate cursor = start;
            while (!cursor.isAfter(end)) {
                if (railwayTimeSupport.isTrainRunningOnOriginDate(train, cursor)) {
                    ensureScheduleWithCompleteInventory(train, cursor);
                    count++;
                }
                cursor = cursor.plusDays(1);
            }
        }
        return count;
    }

    public void generateSchedulesIdempotently(Train train, List<LocalDate> dates) {
        if (dates == null || dates.isEmpty()) {
            return;
        }
        for (LocalDate date : dates) {
            ensureScheduleWithCompleteInventory(train, date);
        }
    }

    /**
     * Ensures exactly one TrainSchedule exists for (train, originDate) and every expected
     * adjacent-leg row (seat x legIndex 1..N-1) is materialized and verified complete.
     * Joins active outer transactions (e.g., newly created/published train) and uses isolated
     * REQUIRES_NEW retries when invoked concurrently outside a transaction.
     */
    public TrainSchedule ensureScheduleWithCompleteInventory(Train train, LocalDate originDate) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TrainSchedule schedule = trainScheduleRepository.findByTrainAndJourneyDate(train, originDate)
                    .orElseGet(() -> trainScheduleRepository.saveAndFlush(TrainSchedule.builder()
                            .train(train)
                            .journeyDate(originDate)
                            .status(TrainStatus.ACTIVE)
                            .routeVersion(train.getRouteVersion() != null ? train.getRouteVersion() : 1)
                            .coachVersion(train.getCoachVersion() != null ? train.getCoachVersion() : 1)
                            .build()));
            materializeMissingLegsForLockedSchedule(schedule);
            return schedule;
        }

        // Atomic creation + leg materialization in REQUIRES_NEW so readers never observe a schedule with 0 legs
        Train ref = trainRepository.findById(train.getId())
                .orElseThrow(() -> new IllegalStateException("Train not found: " + train.getId()));
        try {
            return requiresNewTx.execute(status -> {
                Train managedTrain = trainRepository.findById(train.getId())
                        .orElseThrow(() -> new IllegalStateException("Train not found: " + train.getId()));
                TrainSchedule sched = trainScheduleRepository.findByTrainAndJourneyDate(managedTrain, originDate)
                        .orElseGet(() -> trainScheduleRepository.saveAndFlush(TrainSchedule.builder()
                                .train(managedTrain)
                                .journeyDate(originDate)
                                .status(TrainStatus.ACTIVE)
                                .routeVersion(managedTrain.getRouteVersion() != null ? managedTrain.getRouteVersion() : 1)
                                .coachVersion(managedTrain.getCoachVersion() != null ? managedTrain.getCoachVersion() : 1)
                                .build()));
                TrainSchedule locked = trainScheduleRepository.findWithLockById(sched.getId())
                        .orElseThrow(() -> new IllegalStateException("TrainSchedule not found: " + sched.getId()));
                materializeMissingLegsForLockedSchedule(locked);
                return locked;
            });
        } catch (DataIntegrityViolationException raceLost) {
            log.debug("Concurrent insert race resolved for trainId={} date={}", train.getId(), originDate);
            TrainSchedule winner = trainScheduleRepository.findByTrainAndJourneyDate(ref, originDate)
                    .orElseThrow(() -> new IllegalStateException(
                            "Schedule expected after unique-key contention for trainId=" + train.getId() + " date=" + originDate, raceLost));
            ensureCompleteLegInventoryForSchedule(winner.getId());
            return trainScheduleRepository.findById(winner.getId()).orElse(winner);
        }
    }

    public void ensureCompleteLegInventoryForSchedule(Long scheduleId) {
        requiresNewTx.executeWithoutResult(status -> {
            TrainSchedule lockedSchedule = trainScheduleRepository.findWithLockById(scheduleId)
                    .orElseThrow(() -> new IllegalStateException("TrainSchedule not found: " + scheduleId));
            materializeMissingLegsForLockedSchedule(lockedSchedule);
        });
    }

    private void materializeMissingLegsForLockedSchedule(TrainSchedule lockedSchedule) {
        Long scheduleId = lockedSchedule.getId();
        Train train = lockedSchedule.getTrain();
        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
        if (stops.size() < 2) {
            throw new IllegalStateException("Train #" + train.getTrainNumber() + " has fewer than 2 stops");
        }

        int totalLegs = stops.size() - 1;
        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);
        List<Seat> allSeats = new ArrayList<>();
        for (Coach coach : coaches) {
            allSeats.addAll(seatRepository.findByCoachOrderBySeatNumberAsc(coach));
        }
        if (allSeats.isEmpty()) {
            throw new IllegalStateException("Train #" + train.getTrainNumber() + " has zero configured seats");
        }

        long expectedRows = (long) allSeats.size() * totalLegs;
        long currentCount = seatLegInventoryRepository.countByTrainSchedule(lockedSchedule);
        if (currentCount == expectedRows) {
            return;
        }

        List<Object[]> existingPairs = seatLegInventoryRepository.findExistingSeatLegPairs(lockedSchedule);
        Set<String> presentKeys = new HashSet<>(existingPairs.size() * 2);
        for (Object[] pair : existingPairs) {
            presentKeys.add(pair[0] + ":" + pair[1]);
        }

        record MissingLegRow(long seatId, int legIndex) {}
        List<MissingLegRow> toInsert = new ArrayList<>();
        for (Seat seat : allSeats) {
            for (int legIdx = 1; legIdx <= totalLegs; legIdx++) {
                String key = seat.getId() + ":" + legIdx;
                if (!presentKeys.contains(key)) {
                    toInsert.add(new MissingLegRow(seat.getId(), legIdx));
                }
            }
        }

        if (!toInsert.isEmpty()) {
            // Execute chunked multi-row parameterized inserts to avoid slow per-row IDENTITY round-trips
            final int chunkSize = 250;
            for (int start = 0; start < toInsert.size(); start += chunkSize) {
                List<MissingLegRow> chunk = toInsert.subList(start, Math.min(start + chunkSize, toInsert.size()));
                StringBuilder sql = new StringBuilder(
                        "INSERT INTO seat_leg_inventories (train_schedule_id, seat_id, leg_index, from_stop_number, to_stop_number, status, version) VALUES ");
                for (int i = 0; i < chunk.size(); i++) {
                    if (i > 0) sql.append(',');
                    sql.append("(?,?,?,?,?,'AVAILABLE',0)");
                }
                jdbcTemplate.update(sql.toString(), ps -> {
                    int paramIdx = 1;
                    for (MissingLegRow row : chunk) {
                        ps.setLong(paramIdx++, scheduleId);
                        ps.setLong(paramIdx++, row.seatId());
                        ps.setInt(paramIdx++, row.legIndex());
                        ps.setInt(paramIdx++, row.legIndex());
                        ps.setInt(paramIdx++, row.legIndex() + 1);
                    }
                });
            }
        }

        long verifiedCount = seatLegInventoryRepository.countByTrainSchedule(lockedSchedule);
        if (verifiedCount != expectedRows) {
            throw new IllegalStateException(
                    "Incomplete seat-leg inventory for scheduleId=" + scheduleId +
                    ": expected=" + expectedRows + ", actual=" + verifiedCount);
        }
    }
}
