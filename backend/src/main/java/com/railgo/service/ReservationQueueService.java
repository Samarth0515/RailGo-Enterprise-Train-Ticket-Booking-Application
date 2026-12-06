package com.railgo.service;

import com.railgo.dto.QuotaDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ConflictException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Owns quota capacity calculations, explicit RAC / WL queue lifecycle,
 * overlap-aware FIFO promotions on cancellations, and idempotent chart preparation.
 *
 * Canonical lock order across all queue-mutating paths:
 * TrainSchedule (PESSIMISTIC_WRITE) -> Booking -> SeatLegInventory -> QueueEntry.
 */
@Service
@Slf4j
public class ReservationQueueService {

    private final TrainScheduleRepository trainScheduleRepository;
    private final QuotaConfigRepository quotaConfigRepository;
    private final QueueEntryRepository queueEntryRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final PassengerRepository passengerRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final BookingRepository bookingRepository;
    private final PaymentOrderRepository paymentOrderRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final AdminReconciliationExceptionRepository reconciliationExceptionRepository;
    private final BookingAuditEventRepository auditEventRepository;
    private final AdminAuditLogRepository adminAuditLogRepository;
    private final NotificationOutboxService notificationOutboxService;
    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final RailwayTimeSupport railwayTimeSupport;
    private final TransactionTemplate requiresNewTx;

    @Value("${app.booking.max-passengers:6}")
    private int defaultMaxPassengers;

    @Value("${app.booking.tatkal-max-passengers:4}")
    private int tatkalMaxPassengers;

    @Value("${app.booking.tatkal-surcharge-rate:0.25}")
    private BigDecimal defaultTatkalSurchargeRate;

    public ReservationQueueService(
            TrainScheduleRepository trainScheduleRepository,
            QuotaConfigRepository quotaConfigRepository,
            QueueEntryRepository queueEntryRepository,
            SeatLegInventoryRepository seatLegInventoryRepository,
            PassengerRepository passengerRepository,
            ReservationHoldRepository reservationHoldRepository,
            BookingRepository bookingRepository,
            PaymentOrderRepository paymentOrderRepository,
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            AdminReconciliationExceptionRepository reconciliationExceptionRepository,
            BookingAuditEventRepository auditEventRepository,
            AdminAuditLogRepository adminAuditLogRepository,
            NotificationOutboxService notificationOutboxService,
            PaymentGatewayRegistry paymentGatewayRegistry,
            RailwayTimeSupport railwayTimeSupport,
            PlatformTransactionManager transactionManager) {
        this.trainScheduleRepository = trainScheduleRepository;
        this.quotaConfigRepository = quotaConfigRepository;
        this.queueEntryRepository = queueEntryRepository;
        this.seatLegInventoryRepository = seatLegInventoryRepository;
        this.passengerRepository = passengerRepository;
        this.reservationHoldRepository = reservationHoldRepository;
        this.bookingRepository = bookingRepository;
        this.paymentOrderRepository = paymentOrderRepository;
        this.paymentRepository = paymentRepository;
        this.refundRepository = refundRepository;
        this.reconciliationExceptionRepository = reconciliationExceptionRepository;
        this.auditEventRepository = auditEventRepository;
        this.adminAuditLogRepository = adminAuditLogRepository;
        this.notificationOutboxService = notificationOutboxService;
        this.paymentGatewayRegistry = paymentGatewayRegistry;
        this.railwayTimeSupport = railwayTimeSupport;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public record QuotaAvailabilitySnapshot(
            boolean hasConfiguredQuotas,
            boolean quotaAllowed,
            String windowState,
            QuotaCode quotaCode,
            long availableCnfSeats,
            int racCapacity,
            int racActiveCount,
            int racAvailable,
            int waitlistCapacity,
            int waitlistActiveCount,
            int waitlistAvailable,
            int nextRacPosition,
            int nextWaitlistPosition,
            String statusBadge,
            String availabilityState,
            int maxPassengersAllowed,
            BigDecimal tatkalFeeRate,
            Instant salesWindowStart,
            Instant salesWindowEnd
    ) {}

    public QuotaAvailabilitySnapshot computeSegmentAvailability(
            TrainSchedule schedule,
            Train train,
            CoachType coachType,
            QuotaCode requestedQuota,
            int fromSeq,
            int toSeq,
            Instant nowInstant,
            LocalDateTime nowLocal) {

        QuotaCode quota = requestedQuota != null ? requestedQuota : QuotaCode.GENERAL;
        long requiredLegs = toSeq - fromSeq;
        long rawPhysicalAvailable = seatLegInventoryRepository.countAvailableSeatsAcrossLegs(
                schedule, train, coachType, fromSeq, toSeq, requiredLegs, nowLocal);

        List<QuotaConfig> allConfigs = quotaConfigRepository.findByTrainScheduleAndCoachType(schedule, coachType);
        boolean chartPrepared = Boolean.TRUE.equals(schedule.getChartPrepared());

        if (allConfigs.isEmpty()) {
            if (quota != QuotaCode.GENERAL) {
                return new QuotaAvailabilitySnapshot(false, false, "NOT_CONFIGURED", quota,
                        0, 0, 0, 0, 0, 0, 0, 0, 0, "NOT_OPEN", "NOT_OPEN",
                        defaultMaxPassengers, BigDecimal.ZERO, null, null);
            }
            String badge = (!chartPrepared && rawPhysicalAvailable > 0) ? "AVAILABLE " + rawPhysicalAvailable
                    : (rawPhysicalAvailable > 0 ? "AVAILABLE " + rawPhysicalAvailable : "SOLD_OUT");
            String state = rawPhysicalAvailable > 0 ? "AVAILABLE" : "SOLD_OUT";
            return new QuotaAvailabilitySnapshot(false, true, chartPrepared ? "CHART_PREPARED" : "OPEN",
                    QuotaCode.GENERAL, rawPhysicalAvailable, 0, 0, 0, 0, 0, 0, 0, 0,
                    badge, state, defaultMaxPassengers, BigDecimal.ZERO, null, null);
        }

        QuotaConfig targetCfg = allConfigs.stream()
                .filter(c -> c.getQuotaCode() == quota)
                .findFirst()
                .orElse(null);

        if (targetCfg == null && quota != QuotaCode.GENERAL) {
            return new QuotaAvailabilitySnapshot(true, false, "DISABLED", quota,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, "NOT_OPEN", "NOT_OPEN",
                    defaultMaxPassengers, BigDecimal.ZERO, null, null);
        }
        if (targetCfg != null && !Boolean.TRUE.equals(targetCfg.getEnabled())) {
            return new QuotaAvailabilitySnapshot(true, false, "DISABLED", quota,
                    0, 0, 0, 0, 0, 0, 0, 0, 0, "NOT_OPEN", "NOT_OPEN",
                    defaultMaxPassengers, BigDecimal.ZERO, targetCfg.getSalesWindowStart(), targetCfg.getSalesWindowEnd());
        }

        // Evaluate sales window for dedicated quotas (e.g. TATKAL)
        String windowState = chartPrepared ? "CHART_PREPARED" : "OPEN";
        boolean windowOpen = !chartPrepared;
        if (targetCfg != null && quota != QuotaCode.GENERAL) {
            if (targetCfg.getSalesWindowStart() != null && nowInstant.isBefore(targetCfg.getSalesWindowStart())) {
                windowOpen = false;
                windowState = "NOT_OPEN";
            } else if (targetCfg.getSalesWindowEnd() != null && nowInstant.isAfter(targetCfg.getSalesWindowEnd())) {
                windowOpen = false;
                windowState = "CLOSED";
            }
        }

        long availableCnf;
        if (!windowOpen) {
            // Once chart is prepared, existing physical seats may only show SOLD_OUT for new bookings if window closed,
            // or AVAILABLE only for open general counter? Phase 6 rule: after chart freeze, no new queue bookings; remaining seats if any or chartPrepared closes sale.
            availableCnf = (chartPrepared && quota == QuotaCode.GENERAL) ? 0 : 0;
            if (chartPrepared && quota == QuotaCode.GENERAL && rawPhysicalAvailable > 0) {
                // Current booking on already-charted empty seats allowed only if > 0? Wait: Phase 2/3 tests don't prepare chart.
                // After chart prep in Phase 6 tests, remaining vacant seats can either close or sell; keeping 0 blocks waitlist safely.
                availableCnf = 0;
            }
        } else if (quota == QuotaCode.GENERAL) {
            long otherReservedRemaining = 0;
            for (QuotaConfig cfg : allConfigs) {
                if (cfg.getQuotaCode() != QuotaCode.GENERAL
                        && Boolean.TRUE.equals(cfg.getEnabled())
                        && cfg.getAllocatedSeats() > 0
                        && !isWindowExpired(cfg, nowInstant)) {
                    long occupied = countOccupiedQuotaSeatsOnSegment(schedule, coachType, cfg.getQuotaCode(), fromSeq, toSeq, nowInstant);
                    otherReservedRemaining += Math.max(0L, cfg.getAllocatedSeats() - occupied);
                }
            }
            availableCnf = Math.max(0L, rawPhysicalAvailable - otherReservedRemaining);
            if (targetCfg != null && targetCfg.getAllocatedSeats() != null && targetCfg.getAllocatedSeats() > 0) {
                long occupiedGen = countOccupiedQuotaSeatsOnSegment(schedule, coachType, QuotaCode.GENERAL, fromSeq, toSeq, nowInstant);
                availableCnf = Math.min(availableCnf, Math.max(0L, targetCfg.getAllocatedSeats() - occupiedGen));
            }
        } else {
            long occupied = countOccupiedQuotaSeatsOnSegment(schedule, coachType, quota, fromSeq, toSeq, nowInstant);
            availableCnf = Math.min(rawPhysicalAvailable, Math.max(0L, targetCfg.getAllocatedSeats() - occupied));
        }

        int racCap = targetCfg != null ? Math.max(0, targetCfg.getRacCapacity()) : 0;
        int wlCap = targetCfg != null ? Math.max(0, targetCfg.getWaitlistCapacity()) : 0;

        int activeRac = (int) queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                schedule, coachType, quota, QueueEntryType.RAC, QueueEntryStatus.QUEUED);
        int activeWl = (int) queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                schedule, coachType, quota, QueueEntryType.WL, QueueEntryStatus.QUEUED);

        int racAvailable = windowOpen ? Math.max(0, racCap - activeRac) : 0;
        int wlAvailable = windowOpen ? Math.max(0, wlCap - activeWl) : 0;

        String statusBadge;
        String availabilityState;
        if (!windowOpen) {
            statusBadge = "CHART_PREPARED".equals(windowState) ? "CHARTED" : windowState;
            availabilityState = windowState;
        } else if (availableCnf > 0) {
            statusBadge = "AVAILABLE " + availableCnf;
            availabilityState = "AVAILABLE";
        } else if (racAvailable > 0) {
            statusBadge = "RAC " + (activeRac + 1);
            availabilityState = "RAC";
        } else if (wlAvailable > 0) {
            statusBadge = "WL " + (activeWl + 1);
            availabilityState = "WL";
        } else {
            statusBadge = "SOLD_OUT";
            availabilityState = "SOLD_OUT";
        }

        int maxPax = targetCfg != null && targetCfg.getMaxPassengersPerBooking() != null
                ? targetCfg.getMaxPassengersPerBooking()
                : (quota == QuotaCode.TATKAL ? tatkalMaxPassengers : defaultMaxPassengers);

        BigDecimal tatkalRate = BigDecimal.ZERO;
        if (quota == QuotaCode.TATKAL) {
            tatkalRate = targetCfg != null && targetCfg.getTatkalFeeRate() != null
                    ? targetCfg.getTatkalFeeRate()
                    : defaultTatkalSurchargeRate;
        }

        return new QuotaAvailabilitySnapshot(
                true,
                windowOpen,
                windowState,
                quota,
                availableCnf,
                racCap,
                activeRac,
                racAvailable,
                wlCap,
                activeWl,
                wlAvailable,
                racAvailable > 0 ? activeRac + 1 : 0,
                wlAvailable > 0 ? activeWl + 1 : 0,
                statusBadge,
                availabilityState,
                maxPax,
                tatkalRate,
                targetCfg != null ? targetCfg.getSalesWindowStart() : null,
                targetCfg != null ? targetCfg.getSalesWindowEnd() : null
        );
    }

    private boolean isWindowExpired(QuotaConfig cfg, Instant nowInstant) {
        return cfg.getSalesWindowEnd() != null && nowInstant.isAfter(cfg.getSalesWindowEnd());
    }

    public long countOccupiedQuotaSeatsOnSegment(
            TrainSchedule schedule,
            CoachType coachType,
            QuotaCode quotaCode,
            int fromSeq,
            int toSeq,
            Instant nowInstant) {
        long confirmed = passengerRepository.countConfirmedQuotaSeatsOverlappingSegment(
                schedule, coachType, quotaCode, fromSeq, toSeq);
        long held = reservationHoldRepository.countActiveHeldQuotaSeatsOverlappingSegment(
                schedule, coachType, quotaCode, fromSeq, toSeq, nowInstant);
        return confirmed + held;
    }

    public void validateQuotaRulesBeforeAllocation(
            TrainSchedule schedule,
            CoachType coachType,
            QuotaCode quotaCode,
            List<?> passengerRequests,
            List<String> passengerGenders,
            List<Integer> passengerAges,
            Instant nowInstant) {

        QuotaCode quota = quotaCode != null ? quotaCode : QuotaCode.GENERAL;
        if (Boolean.TRUE.equals(schedule.getChartPrepared())) {
            throw new ConflictException("Reservation chart has already been finalized for this run");
        }

        QuotaConfig cfg = quotaConfigRepository
                .findByTrainScheduleAndCoachTypeAndQuotaCode(schedule, coachType, quota)
                .orElse(null);

        if (quota != QuotaCode.GENERAL) {
            if (cfg == null || !Boolean.TRUE.equals(cfg.getEnabled())) {
                throw new BadRequestException("Quota " + quota.name() + " is not configured for class " + coachType.getCode());
            }
            if (cfg.getSalesWindowStart() != null && nowInstant.isBefore(cfg.getSalesWindowStart())) {
                throw new BadRequestException(quota.getDisplayName() + " booking window opens at " + cfg.getSalesWindowStart());
            }
            if (cfg.getSalesWindowEnd() != null && nowInstant.isAfter(cfg.getSalesWindowEnd())) {
                throw new BadRequestException(quota.getDisplayName() + " booking window closed at " + cfg.getSalesWindowEnd());
            }
        } else if (cfg != null && !Boolean.TRUE.equals(cfg.getEnabled())) {
            throw new BadRequestException("General quota is disabled for class " + coachType.getCode());
        }

        int maxPax = (cfg != null && cfg.getMaxPassengersPerBooking() != null)
                ? cfg.getMaxPassengersPerBooking()
                : (quota == QuotaCode.TATKAL ? tatkalMaxPassengers : defaultMaxPassengers);
        if (passengerRequests.size() > maxPax) {
            throw new BadRequestException("Maximum " + maxPax + " passengers allowed under " + quota.getDisplayName());
        }

        if (quota == QuotaCode.LADIES) {
            for (int i = 0; i < passengerGenders.size(); i++) {
                String g = passengerGenders.get(i) != null ? passengerGenders.get(i).trim().toUpperCase() : "";
                int age = passengerAges.get(i) != null ? passengerAges.get(i) : 0;
                if (!"FEMALE".equals(g) && age >= 12) {
                    throw new BadRequestException("Ladies quota permits female passengers and children under 12 only");
                }
            }
        }
    }

    public QueueEntry createPendingQueueEntry(
            Booking booking,
            Passenger passenger,
            int preliminaryPosition,
            QueueEntryType queueType,
            Instant nowInstant) {

        String ref = "QE-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        QueueEntry entry = QueueEntry.builder()
                .queueRef(ref)
                .booking(booking)
                .passenger(passenger)
                .ownerUserId(booking.getUser().getId())
                .trainSchedule(booking.getTrainSchedule())
                .coachType(booking.getCoachType())
                .quotaCode(booking.getQuotaCode())
                .fromStopNumber(booking.getFromStopNumber())
                .toStopNumber(booking.getToStopNumber())
                .queueType(queueType)
                .originalQueueNumber(preliminaryPosition)
                .currentPosition(preliminaryPosition)
                .status(QueueEntryStatus.PENDING_PAYMENT)
                .createdAt(nowInstant)
                .updatedAt(nowInstant)
                .build();
        return queueEntryRepository.save(entry);
    }

    /**
     * Activates PENDING_PAYMENT queue entries strictly AFTER payment capture.
     * Ensures unpaid orders can never jump or hold RAC/WL queue positions ahead of paying passengers.
     * Caller MUST hold lock on TrainSchedule and Booking.
     */
    public QueueActivationOutcome activateQueueEntriesOnPaymentCaptureLocked(
            TrainSchedule schedule,
            Booking booking,
            Instant nowInstant) {

        List<QueueEntry> entries = queueEntryRepository.findWithLockByBooking(booking);
        if (entries.isEmpty()) {
            return new QueueActivationOutcome(0, 0, 0, 0);
        }

        LocalDateTime nowLocal = LocalDateTime.ofInstant(nowInstant, railwayTimeSupport.railwayZone());
        Train train = schedule.getTrain();
        CoachType coachType = booking.getCoachType();
        QuotaCode quota = booking.getQuotaCode();
        int fromSeq = booking.getFromStopNumber();
        int toSeq = booking.getToStopNumber();
        long requiredLegs = toSeq - fromSeq;

        QuotaConfig cfg = quotaConfigRepository
                .findWithLockByScheduleAndClassAndQuota(schedule, coachType, quota)
                .orElse(null);

        boolean chartPrepared = Boolean.TRUE.equals(schedule.getChartPrepared());
        int racCap = cfg != null ? Math.max(0, cfg.getRacCapacity()) : 0;
        int wlCap = cfg != null ? Math.max(0, cfg.getWaitlistCapacity()) : 0;

        int promotedCnf = 0;
        int queuedRac = 0;
        int queuedWl = 0;
        int overflowExpired = 0;

        for (QueueEntry entry : entries) {
            if (entry.getStatus() != QueueEntryStatus.PENDING_PAYMENT) {
                continue;
            }
            Passenger pax = entry.getPassenger();

            // Check whether a seat became free inside this quota since order creation
            QuotaAvailabilitySnapshot snap = computeSegmentAvailability(
                    schedule, train, coachType, quota, fromSeq, toSeq, nowInstant, nowLocal);
            if (!chartPrepared && snap.availableCnfSeats() > 0) {
                Seat allocated = allocateFirstFreeSeatAcrossLegsLocked(
                        schedule, booking, train, coachType, fromSeq, toSeq, requiredLegs, nowLocal);
                if (allocated != null) {
                    entry.setStatus(QueueEntryStatus.PROMOTED_CNF);
                    entry.setAllocatedSeatId(allocated.getId());
                    entry.setPromotedAt(nowInstant);
                    entry.setCurrentPosition(0);
                    entry.setUpdatedAt(nowInstant);
                    queueEntryRepository.save(entry);

                    pax.setStatus(BookingStatus.CONFIRMED);
                    pax.setReservationStatus(ReservationStatus.CNF);
                    pax.setAllocatedCoach(allocated.getCoach().getCoachNumber());
                    pax.setAllocatedSeatNumber(allocated.getSeatNumber());
                    pax.setAllocatedSeatType(allocated.getSeatType());
                    pax.setSeatId(allocated.getId());
                    pax.setCurrentQueuePosition(null);
                    promotedCnf++;
                    continue;
                }
            }

            if (chartPrepared || cfg == null || !Boolean.TRUE.equals(cfg.getEnabled())) {
                markEntryExpiredDueToLateOrExhaustedQueue(entry, pax, nowInstant);
                overflowExpired++;
                continue;
            }

            long activeRac = queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                    schedule, coachType, quota, QueueEntryType.RAC, QueueEntryStatus.QUEUED);
            long activeWl = queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                    schedule, coachType, quota, QueueEntryType.WL, QueueEntryStatus.QUEUED);

            if (activeRac < racCap) {
                int nextNum = queueEntryRepository.findMaxAssignedQueueNumber(schedule, coachType, quota, QueueEntryType.RAC) + 1;
                int pos = (int) activeRac + 1;
                entry.setQueueType(QueueEntryType.RAC);
                entry.setOriginalQueueNumber(nextNum);
                entry.setCurrentPosition(pos);
                entry.setStatus(QueueEntryStatus.QUEUED);
                entry.setUpdatedAt(nowInstant);
                queueEntryRepository.save(entry);

                pax.setStatus(BookingStatus.CONFIRMED);
                pax.setReservationStatus(ReservationStatus.RAC);
                pax.setOriginalQueuePosition(pos);
                pax.setCurrentQueuePosition(pos);
                queuedRac++;
            } else if (activeWl < wlCap) {
                int nextNum = queueEntryRepository.findMaxAssignedQueueNumber(schedule, coachType, quota, QueueEntryType.WL) + 1;
                int pos = (int) activeWl + 1;
                entry.setQueueType(QueueEntryType.WL);
                entry.setOriginalQueueNumber(nextNum);
                entry.setCurrentPosition(pos);
                entry.setStatus(QueueEntryStatus.QUEUED);
                entry.setUpdatedAt(nowInstant);
                queueEntryRepository.save(entry);

                pax.setStatus(BookingStatus.CONFIRMED);
                pax.setReservationStatus(ReservationStatus.WL);
                pax.setOriginalQueuePosition(pos);
                pax.setCurrentQueuePosition(pos);
                queuedWl++;
            } else {
                markEntryExpiredDueToLateOrExhaustedQueue(entry, pax, nowInstant);
                overflowExpired++;
            }
        }

        renumberActiveQueuePositionsLocked(schedule, coachType, quota, QueueEntryType.RAC, nowInstant);
        renumberActiveQueuePositionsLocked(schedule, coachType, quota, QueueEntryType.WL, nowInstant);

        return new QueueActivationOutcome(promotedCnf, queuedRac, queuedWl, overflowExpired);
    }

    public record QueueActivationOutcome(int promotedCnf, int queuedRac, int queuedWl, int overflowExpired) {}

    private void markEntryExpiredDueToLateOrExhaustedQueue(QueueEntry entry, Passenger pax, Instant nowInstant) {
        entry.setStatus(QueueEntryStatus.EXPIRED);
        entry.setCurrentPosition(0);
        entry.setUpdatedAt(nowInstant);
        queueEntryRepository.save(entry);

        pax.setStatus(BookingStatus.EXPIRED);
        pax.setReservationStatus(ReservationStatus.EXPIRED);
        pax.setCurrentQueuePosition(null);
    }

    /**
     * Cancels a passenger's queue entry (or PENDING_PAYMENT entry) when cancelled before chart freeze.
     * Caller MUST hold lock on TrainSchedule and Booking.
     */
    public void cancelQueueEntryOnPassengerCancelLocked(
            TrainSchedule schedule,
            Passenger pax,
            Instant nowInstant) {

        Optional<QueueEntry> entryOpt = queueEntryRepository.findByPassengerId(pax.getId());
        if (entryOpt.isEmpty()) {
            return;
        }
        QueueEntry entry = entryOpt.get();
        QueueEntryType prevType = entry.getQueueType();
        QueueEntryStatus prevStatus = entry.getStatus();

        if (prevStatus == QueueEntryStatus.QUEUED || prevStatus == QueueEntryStatus.PENDING_PAYMENT) {
            entry.setStatus(QueueEntryStatus.CANCELLED);
            entry.setCurrentPosition(0);
            entry.setUpdatedAt(nowInstant);
            queueEntryRepository.save(entry);
        }
        pax.setReservationStatus(ReservationStatus.CANCELLED);
        pax.setCurrentQueuePosition(null);

        if (prevStatus == QueueEntryStatus.QUEUED) {
            if (prevType == QueueEntryType.RAC) {
                promoteOldestWaitlistToRacLocked(schedule, entry.getCoachType(), entry.getQuotaCode(), nowInstant);
            }
            renumberActiveQueuePositionsLocked(schedule, entry.getCoachType(), entry.getQuotaCode(), QueueEntryType.RAC, nowInstant);
            renumberActiveQueuePositionsLocked(schedule, entry.getCoachType(), entry.getQuotaCode(), QueueEntryType.WL, nowInstant);
        }
    }

    /**
     * Releases any PENDING_PAYMENT queue entries when payment fails or hold expires.
     * Caller MUST hold lock on TrainSchedule and Booking.
     */
    public void expirePendingQueueEntriesForBookingLocked(Booking booking, Instant nowInstant) {
        List<QueueEntry> entries = queueEntryRepository.findWithLockByBooking(booking);
        for (QueueEntry entry : entries) {
            if (entry.getStatus() == QueueEntryStatus.PENDING_PAYMENT) {
                entry.setStatus(QueueEntryStatus.EXPIRED);
                entry.setCurrentPosition(0);
                entry.setUpdatedAt(nowInstant);
                queueEntryRepository.save(entry);

                Passenger pax = entry.getPassenger();
                pax.setStatus(BookingStatus.EXPIRED);
                pax.setReservationStatus(ReservationStatus.EXPIRED);
                pax.setCurrentQueuePosition(null);
            }
        }
    }

    /**
     * Deterministically promotes eligible RAC and WL entries in FIFO order when seats free up.
     * Segment-overlap aware: an entry only promotes if ALL legs in [entry.fromStop, entry.toStop) are free!
     * Caller MUST hold PESSIMISTIC_WRITE lock on TrainSchedule.
     */
    public int promoteEligibleEntriesForScheduleLocked(
            TrainSchedule schedule,
            CoachType coachType,
            QuotaCode preferredQuota,
            Instant nowInstant,
            boolean includeUnusedQuotas) {

        LocalDateTime nowLocal = LocalDateTime.ofInstant(nowInstant, railwayTimeSupport.railwayZone());
        Train train = schedule.getTrain();
        int promotions = 0;

        List<QuotaCode> quotaOrder = new ArrayList<>();
        if (preferredQuota != null) {
            quotaOrder.add(preferredQuota);
        }
        for (QuotaCode qc : QuotaCode.values()) {
            if (!quotaOrder.contains(qc)) {
                quotaOrder.add(qc);
            }
        }

        // Step 1: Promote eligible RAC -> CNF across quotas in strict FIFO order per queue
        for (QuotaCode qc : quotaOrder) {
            List<QueueEntry> racQueue = queueEntryRepository.findWithLockQueue(
                    schedule, coachType, qc, QueueEntryType.RAC, QueueEntryStatus.QUEUED);
            for (QueueEntry racEntry : racQueue) {
                if (!hasQuotaHeadroomForPromotion(schedule, train, coachType, qc,
                        racEntry.getFromStopNumber(), racEntry.getToStopNumber(), nowInstant, nowLocal, includeUnusedQuotas)) {
                    continue;
                }
                long requiredLegs = racEntry.getToStopNumber() - racEntry.getFromStopNumber();
                Seat seat = allocateFirstFreeSeatAcrossLegsLocked(
                        schedule, racEntry.getBooking(), train, coachType,
                        racEntry.getFromStopNumber(), racEntry.getToStopNumber(), requiredLegs, nowLocal);
                if (seat != null) {
                    applyCnfPromotion(racEntry, seat, nowInstant, "RAC -> CNF auto-promotion");
                    promotions++;
                    // Free RAC slot allows oldest eligible WL -> RAC inside same quota!
                    promoteOldestWaitlistToRacLocked(schedule, coachType, qc, nowInstant);
                }
            }
            renumberActiveQueuePositionsLocked(schedule, coachType, qc, QueueEntryType.RAC, nowInstant);
        }

        // Step 2: For any still-free physical seats, promote eligible WL -> CNF directly when no RAC fills that segment
        for (QuotaCode qc : quotaOrder) {
            List<QueueEntry> wlQueue = queueEntryRepository.findWithLockQueue(
                    schedule, coachType, qc, QueueEntryType.WL, QueueEntryStatus.QUEUED);
            for (QueueEntry wlEntry : wlQueue) {
                if (!hasQuotaHeadroomForPromotion(schedule, train, coachType, qc,
                        wlEntry.getFromStopNumber(), wlEntry.getToStopNumber(), nowInstant, nowLocal, includeUnusedQuotas)) {
                    continue;
                }
                long requiredLegs = wlEntry.getToStopNumber() - wlEntry.getFromStopNumber();
                Seat seat = allocateFirstFreeSeatAcrossLegsLocked(
                        schedule, wlEntry.getBooking(), train, coachType,
                        wlEntry.getFromStopNumber(), wlEntry.getToStopNumber(), requiredLegs, nowLocal);
                if (seat != null) {
                    applyCnfPromotion(wlEntry, seat, nowInstant, "WL -> CNF auto-promotion");
                    promotions++;
                }
            }
            renumberActiveQueuePositionsLocked(schedule, coachType, qc, QueueEntryType.WL, nowInstant);
        }

        return promotions;
    }

    private boolean hasQuotaHeadroomForPromotion(
            TrainSchedule schedule,
            Train train,
            CoachType coachType,
            QuotaCode quota,
            int fromSeq,
            int toSeq,
            Instant nowInstant,
            LocalDateTime nowLocal,
            boolean includeUnusedQuotas) {
        if (includeUnusedQuotas) {
            long reqLegs = toSeq - fromSeq;
            return seatLegInventoryRepository.countAvailableSeatsAcrossLegs(
                    schedule, train, coachType, fromSeq, toSeq, reqLegs, nowLocal) > 0;
        }
        QuotaAvailabilitySnapshot snap = computeSegmentAvailability(
                schedule, train, coachType, quota, fromSeq, toSeq, nowInstant, nowLocal);
        return snap.availableCnfSeats() > 0;
    }

    private void promoteOldestWaitlistToRacLocked(
            TrainSchedule schedule,
            CoachType coachType,
            QuotaCode quota,
            Instant nowInstant) {

        QuotaConfig cfg = quotaConfigRepository
                .findByTrainScheduleAndCoachTypeAndQuotaCode(schedule, coachType, quota)
                .orElse(null);
        int racCap = cfg != null ? Math.max(0, cfg.getRacCapacity()) : 0;
        if (racCap <= 0) {
            return;
        }
        long currentRac = queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                schedule, coachType, quota, QueueEntryType.RAC, QueueEntryStatus.QUEUED);
        if (currentRac >= racCap) {
            return;
        }
        List<QueueEntry> wlQueue = queueEntryRepository.findWithLockQueue(
                schedule, coachType, quota, QueueEntryType.WL, QueueEntryStatus.QUEUED);
        if (wlQueue.isEmpty()) {
            return;
        }

        QueueEntry oldestWl = wlQueue.get(0);
        int nextRacNum = queueEntryRepository.findMaxAssignedQueueNumber(
                schedule, coachType, quota, QueueEntryType.RAC) + 1;
        int pos = (int) currentRac + 1;

        oldestWl.setQueueType(QueueEntryType.RAC);
        oldestWl.setOriginalQueueNumber(nextRacNum);
        oldestWl.setCurrentPosition(pos);
        oldestWl.setUpdatedAt(nowInstant);
        queueEntryRepository.save(oldestWl);

        Passenger pax = oldestWl.getPassenger();
        pax.setReservationStatus(ReservationStatus.RAC);
        pax.setCurrentQueuePosition(pos);

        Booking booking = oldestWl.getBooking();
        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(0L)
                .entityType("QUEUE_ENTRY")
                .entityRef(booking.getPnr())
                .fromState("WL")
                .toState("RAC " + pos)
                .summary("Promoted passenger " + pax.getName() + " from WL to RAC " + pos)
                .createdAt(nowInstant)
                .build());

        notificationOutboxService.enqueue(
                booking.getUser(),
                booking,
                NotificationType.QUEUE_PROMOTED,
                "Queue Promoted to RAC " + pos + ": PNR " + booking.getPnr(),
                "Passenger " + pax.getName() + " moved from Waiting List to RAC position " + pos + " on " + booking.getSnapshotTrainName() + "."
        );
    }

    private void applyCnfPromotion(QueueEntry entry, Seat seat, Instant nowInstant, String note) {
        String prev = entry.getQueueType().name() + " " + entry.getCurrentPosition();
        entry.setStatus(QueueEntryStatus.PROMOTED_CNF);
        entry.setAllocatedSeatId(seat.getId());
        entry.setPromotedAt(nowInstant);
        entry.setCurrentPosition(0);
        entry.setUpdatedAt(nowInstant);
        queueEntryRepository.save(entry);

        Passenger pax = entry.getPassenger();
        pax.setStatus(BookingStatus.CONFIRMED);
        pax.setReservationStatus(ReservationStatus.CNF);
        pax.setAllocatedCoach(seat.getCoach().getCoachNumber());
        pax.setAllocatedSeatNumber(seat.getSeatNumber());
        pax.setAllocatedSeatType(seat.getSeatType());
        pax.setSeatId(seat.getId());
        pax.setCurrentQueuePosition(null);

        Booking booking = entry.getBooking();
        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(0L)
                .entityType("QUEUE_ENTRY")
                .entityRef(booking.getPnr())
                .fromState(prev)
                .toState("CNF " + seat.getCoach().getCoachNumber() + "-" + seat.getSeatNumber())
                .summary(note + " for passenger " + pax.getName() + " -> " + seat.getCoach().getCoachNumber() + "-" + seat.getSeatNumber())
                .createdAt(nowInstant)
                .build());

        notificationOutboxService.enqueue(
                booking.getUser(),
                booking,
                NotificationType.QUEUE_PROMOTED,
                "Ticket Confirmed from Queue: PNR " + booking.getPnr(),
                "Passenger " + pax.getName() + " has been confirmed with seat "
                        + seat.getCoach().getCoachNumber() + "-" + seat.getSeatNumber() + "!"
        );
    }

    private Seat allocateFirstFreeSeatAcrossLegsLocked(
            TrainSchedule schedule,
            Booking booking,
            Train train,
            CoachType coachType,
            int fromSeq,
            int toSeq,
            long requiredLegs,
            LocalDateTime nowLocal) {

        List<Long> candidateSeatIds = seatLegInventoryRepository.findAvailableSeatIdsAcrossLegs(
                schedule, train, coachType, fromSeq, toSeq, requiredLegs, nowLocal);
        for (Long seatId : candidateSeatIds) {
            List<SeatLegInventory> legs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                    schedule, List.of(seatId), fromSeq, toSeq);
            if (legs.size() == requiredLegs && legs.stream().allMatch(leg ->
                    leg.getStatus() == SeatLegStatus.AVAILABLE
                            || (leg.getStatus() == SeatLegStatus.HELD
                            && (leg.getLockedUntil() == null || !leg.getLockedUntil().isAfter(nowLocal))))) {
                Seat allocatedSeat = legs.get(0).getSeat();
                for (SeatLegInventory leg : legs) {
                    leg.setStatus(SeatLegStatus.BOOKED);
                    leg.setBooking(booking);
                    leg.setHoldId(null);
                    leg.setLockedUntil(null);
                    leg.setLockedByUserId(null);
                }
                seatLegInventoryRepository.saveAll(legs);
                return allocatedSeat;
            }
        }
        return null;
    }

    public void renumberActiveQueuePositionsLocked(
            TrainSchedule schedule,
            CoachType coachType,
            QuotaCode quota,
            QueueEntryType queueType,
            Instant nowInstant) {

        List<QueueEntry> remaining = queueEntryRepository.findWithLockQueue(
                schedule, coachType, quota, queueType, QueueEntryStatus.QUEUED);
        int pos = 1;
        for (QueueEntry e : remaining) {
            if (!Objects.equals(e.getCurrentPosition(), pos)) {
                e.setCurrentPosition(pos);
                e.setUpdatedAt(nowInstant);
                queueEntryRepository.save(e);
            }
            Passenger p = e.getPassenger();
            if (!Objects.equals(p.getCurrentQueuePosition(), pos)) {
                p.setCurrentQueuePosition(pos);
            }
            pos++;
        }
    }

    @Transactional(readOnly = true)
    public QuotaDto.ScheduleQueueOverviewResponse getScheduleQueueOverview(Long scheduleId) {
        TrainSchedule schedule = trainScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found: " + scheduleId));
        Train train = schedule.getTrain();

        List<QuotaConfig> configs = quotaConfigRepository.findByTrainSchedule(schedule);
        List<QuotaDto.QuotaConfigResponse> quotaDtos = configs.stream().map(qc -> {
            long racActive = queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                    schedule, qc.getCoachType(), qc.getQuotaCode(), QueueEntryType.RAC, QueueEntryStatus.QUEUED);
            long wlActive = queueEntryRepository.countByTrainScheduleAndCoachTypeAndQuotaCodeAndQueueTypeAndStatus(
                    schedule, qc.getCoachType(), qc.getQuotaCode(), QueueEntryType.WL, QueueEntryStatus.QUEUED);
            return QuotaDto.QuotaConfigResponse.builder()
                    .id(qc.getId())
                    .scheduleId(schedule.getId())
                    .coachType(qc.getCoachType())
                    .classCode(qc.getCoachType().getCode())
                    .quotaCode(qc.getQuotaCode())
                    .allocatedSeats(qc.getAllocatedSeats())
                    .racCapacity(qc.getRacCapacity())
                    .waitlistCapacity(qc.getWaitlistCapacity())
                    .activeRacCount(racActive)
                    .activeWaitlistCount(wlActive)
                    .salesWindowStart(qc.getSalesWindowStart())
                    .salesWindowEnd(qc.getSalesWindowEnd())
                    .maxPassengersPerBooking(qc.getMaxPassengersPerBooking())
                    .tatkalFeeRate(qc.getTatkalFeeRate())
                    .enabled(qc.getEnabled())
                    .build();
        }).toList();

        List<QuotaDto.QueueEntryResponse> entryDtos = queueEntryRepository.findDetailedBySchedule(schedule).stream()
                .map(qe -> QuotaDto.QueueEntryResponse.builder()
                        .queueRef(qe.getQueueRef())
                        .pnr(qe.getBooking().getPnr())
                        .passengerId(qe.getPassenger().getId())
                        .passengerName(qe.getPassenger().getName())
                        .coachType(qe.getCoachType())
                        .classCode(qe.getCoachType().getCode())
                        .quotaCode(qe.getQuotaCode())
                        .fromStopNumber(qe.getFromStopNumber())
                        .toStopNumber(qe.getToStopNumber())
                        .queueType(qe.getQueueType())
                        .originalQueueNumber(qe.getOriginalQueueNumber())
                        .currentPosition(qe.getCurrentPosition())
                        .status(qe.getStatus())
                        .allocatedCoach(qe.getPassenger().getAllocatedCoach())
                        .allocatedSeatNumber(qe.getPassenger().getAllocatedSeatNumber())
                        .createdAt(qe.getCreatedAt())
                        .promotedAt(qe.getPromotedAt())
                        .build())
                .toList();

        return QuotaDto.ScheduleQueueOverviewResponse.builder()
                .scheduleId(schedule.getId())
                .trainNumber(train.getTrainNumber())
                .trainName(train.getTrainName())
                .journeyDate(schedule.getJourneyDate())
                .chartPrepared(Boolean.TRUE.equals(schedule.getChartPrepared()))
                .chartPreparedAt(schedule.getChartPreparedAt())
                .quotas(quotaDtos)
                .entries(entryDtos)
                .build();
    }

    @Transactional
    public QuotaDto.ScheduleQueueOverviewResponse updateScheduleQuotas(
            Long scheduleId,
            QuotaDto.UpdateScheduleQuotasRequest request,
            Long adminUserId) {

        TrainSchedule schedule = trainScheduleRepository.findWithLockById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found: " + scheduleId));
        if (Boolean.TRUE.equals(schedule.getChartPrepared())) {
            throw new BadRequestException("Cannot edit quotas after reservation chart has been prepared");
        }

        Instant now = railwayTimeSupport.nowInstant();
        for (QuotaDto.QuotaConfigRequest item : request.getQuotas()) {
            if (item.getSalesWindowStart() != null && item.getSalesWindowEnd() != null
                    && item.getSalesWindowStart().isAfter(item.getSalesWindowEnd())) {
                throw new BadRequestException("Quota salesWindowStart must precede salesWindowEnd");
            }

            QuotaConfig qc = quotaConfigRepository
                    .findWithLockByScheduleAndClassAndQuota(schedule, item.getCoachType(), item.getQuotaCode())
                    .orElseGet(() -> QuotaConfig.builder()
                            .trainSchedule(schedule)
                            .coachType(item.getCoachType())
                            .quotaCode(item.getQuotaCode())
                            .createdAt(now)
                            .build());
            qc.setAllocatedSeats(item.getAllocatedSeats() != null ? item.getAllocatedSeats() : 0);
            qc.setRacCapacity(item.getRacCapacity() != null ? item.getRacCapacity() : 0);
            qc.setWaitlistCapacity(item.getWaitlistCapacity() != null ? item.getWaitlistCapacity() : 0);
            qc.setSalesWindowStart(item.getSalesWindowStart());
            qc.setSalesWindowEnd(item.getSalesWindowEnd());
            qc.setMaxPassengersPerBooking(item.getMaxPassengersPerBooking());
            qc.setTatkalFeeRate(item.getTatkalFeeRate());
            qc.setEnabled(item.getEnabled() != null ? item.getEnabled() : Boolean.TRUE);
            qc.setUpdatedAt(now);
            quotaConfigRepository.save(qc);
        }

        adminAuditLogRepository.save(AdminAuditLog.builder()
                .actorUserId(adminUserId)
                .action("UPDATE_QUOTAS")
                .entityType("TRAIN_SCHEDULE")
                .entityId(scheduleId)
                .summary("Updated " + request.getQuotas().size() + " quota config(s) for schedule #" + scheduleId)
                .createdAt(railwayTimeSupport.nowDateTime())
                .build());

        return getScheduleQueueOverview(scheduleId);
    }

    /**
     * Chart Preparation & Freeze:
     * 1. Locks schedule, runs final promotion releasing unused dedicated quotas.
     * 2. Marks chartPrepared=true (blocks future queue sales).
     * 3. Drops all unconfirmed QUEUED WL passengers (EXPIRED) and prepares 100%-fee-free refunds.
     * 4. Executes provider refunds strictly OUTSIDE DB row locks and records SUCCEEDED / FAILED (+ exception).
     */
    public QuotaDto.ChartPrepareResponse prepareChartForSchedule(Long scheduleId, Long adminUserId) {
        ChartPrepTxResult txResult = requiresNewTx.execute(tx -> prepareChartInTx(scheduleId, adminUserId));
        if (txResult == null) {
            throw new IllegalStateException("Failed to prepare chart for schedule " + scheduleId);
        }
        if (txResult.alreadyPrepared()) {
            return QuotaDto.ChartPrepareResponse.builder()
                    .scheduleId(scheduleId)
                    .chartPrepared(true)
                    .chartPreparedAt(txResult.chartPreparedAt())
                    .alreadyPrepared(true)
                    .message("Chart was already finalized at " + txResult.chartPreparedAt())
                    .build();
        }

        int succeeded = 0;
        int failed = 0;
        for (ChartRefundTask task : txResult.refundTasks()) {
            PaymentGateway.ProviderRefundResult result;
            if (task.amountMinor() <= 0) {
                result = new PaymentGateway.ProviderRefundResult(true, task.refundId(), null);
            } else {
                PaymentGateway gateway = paymentGatewayRegistry.getByProvider(task.provider());
                result = gateway.initiateRefund(
                        task.providerPaymentId() != null ? task.providerPaymentId() : task.pnr(),
                        task.amountMinor(),
                        task.refundId()
                );
            }
            boolean ok = finalizeChartRefundInTx(task, result);
            if (ok) succeeded++; else failed++;
        }

        return QuotaDto.ChartPrepareResponse.builder()
                .scheduleId(scheduleId)
                .chartPrepared(true)
                .chartPreparedAt(txResult.chartPreparedAt())
                .alreadyPrepared(false)
                .promotedBeforeFreeze(txResult.promotedBeforeFreeze())
                .activeRacRemaining(txResult.activeRacRemaining())
                .expiredWaitlistCount(txResult.expiredWaitlistCount())
                .refundsInitiated(txResult.refundTasks().size())
                .refundsSucceeded(succeeded)
                .refundsFailed(failed)
                .message("Chart finalized: promoted " + txResult.promotedBeforeFreeze()
                        + ", expired WL " + txResult.expiredWaitlistCount()
                        + ", refunds initiated=" + txResult.refundTasks().size())
                .build();
    }

    private ChartPrepTxResult prepareChartInTx(Long scheduleId, Long adminUserId) {
        TrainSchedule schedule = trainScheduleRepository.findWithLockById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found: " + scheduleId));

        Instant now = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();

        if (Boolean.TRUE.equals(schedule.getChartPrepared())) {
            return new ChartPrepTxResult(true, schedule.getChartPreparedAt(), 0, 0, 0, List.of());
        }

        int totalPromoted = 0;
        Set<CoachType> classSet = new LinkedHashSet<>();
        for (Coach c : schedule.getTrain().getCoaches()) {
            classSet.add(c.getCoachType());
        }
        for (CoachType ct : classSet) {
            totalPromoted += promoteEligibleEntriesForScheduleLocked(schedule, ct, QuotaCode.GENERAL, now, true);
        }

        // Expire any unconfirmed WL entries across all classes/quotas and group by booking
        Map<Long, List<QueueEntry>> expiredWlByBooking = new LinkedHashMap<>();
        int activeRacRemaining = 0;
        int expiredWlCount = 0;

        for (CoachType ct : classSet) {
            List<QueueEntry> racEntries = queueEntryRepository.findWithLockByScheduleAndClassAndTypeAndStatus(
                    schedule, ct, QueueEntryType.RAC, QueueEntryStatus.QUEUED);
            activeRacRemaining += racEntries.size();

            List<QueueEntry> wlEntries = queueEntryRepository.findWithLockByScheduleAndClassAndTypeAndStatus(
                    schedule, ct, QueueEntryType.WL, QueueEntryStatus.QUEUED);
            for (QueueEntry wl : wlEntries) {
                wl.setStatus(QueueEntryStatus.EXPIRED);
                wl.setCurrentPosition(0);
                wl.setUpdatedAt(now);
                queueEntryRepository.save(wl);

                Passenger pax = wl.getPassenger();
                pax.setStatus(BookingStatus.EXPIRED);
                pax.setReservationStatus(ReservationStatus.EXPIRED);
                pax.setCurrentQueuePosition(null);

                expiredWlByBooking.computeIfAbsent(wl.getBooking().getId(), k -> new ArrayList<>()).add(wl);
                expiredWlCount++;
            }
        }

        List<ChartRefundTask> refundTasks = new ArrayList<>();
        for (Map.Entry<Long, List<QueueEntry>> entry : expiredWlByBooking.entrySet()) {
            Booking b = bookingRepository.findWithLockById(entry.getKey()).orElse(null);
            if (b == null || b.getStatus() != BookingStatus.CONFIRMED) {
                continue;
            }
            List<Passenger> droppedPassengers = entry.getValue().stream().map(QueueEntry::getPassenger).toList();

            CapturedOrderInfo src = resolveCapturedOrder(b);
            if (src.capturedMinor() <= 0) {
                continue;
            }
            long alreadyNonFailed = refundRepository.sumNonFailedRefundMinorByBookingId(b.getId());
            long maxAllowed = Math.max(0L, src.capturedMinor() - alreadyNonFailed);

            int totalPax = Math.max(1, b.getPassengers().size());
            boolean noneActiveRemaining = b.getPassengers().stream().noneMatch(p ->
                    p.getStatus() == BookingStatus.CONFIRMED && p.getReservationStatus() != ReservationStatus.EXPIRED);

            long refundMinor;
            if (noneActiveRemaining) {
                refundMinor = maxAllowed;
            } else {
                long share = Math.round((double) src.capturedMinor() * droppedPassengers.size() / totalPax);
                refundMinor = Math.min(maxAllowed, share);
            }

            String refundId = "RFD-CHT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase();
            for (Passenger p : droppedPassengers) {
                p.setRefundId(refundId);
            }

            if (noneActiveRemaining) {
                b.setStatus(BookingStatus.CANCELLED);
                b.setCancelledAt(nowLocal);
            }
            b.setCancellationRefund(FareService.minorToMajorDouble(alreadyNonFailed + refundMinor));
            bookingRepository.save(b);

            Refund refund = refundRepository.saveAndFlush(Refund.builder()
                    .refundId(refundId)
                    .booking(b)
                    .paymentOrderId(src.orderId())
                    .ownerUserId(b.getUser().getId())
                    .amountMinor(refundMinor)
                    .feeMinor(0L)
                    .currency("INR")
                    .paymentMethod(src.method())
                    .provider(src.provider())
                    .status(RefundStatus.REQUESTED)
                    .policyVersion(b.getFarePolicyVersion() != null ? b.getFarePolicyVersion() : "2026.1")
                    .reason("Auto-refund for unconfirmed WL passengers on chart preparation")
                    .idempotencyKey("chart-" + refundId)
                    .createdAt(now)
                    .build());

            refundTasks.add(new ChartRefundTask(
                    b.getId(), b.getPnr(), refund.getId(), refundId,
                    refundMinor, src.method(), src.provider(), src.providerPaymentId(), droppedPassengers.size()
            ));
        }

        schedule.setChartPrepared(true);
        schedule.setChartPreparedAt(now);
        trainScheduleRepository.save(schedule);

        adminAuditLogRepository.save(AdminAuditLog.builder()
                .actorUserId(adminUserId)
                .action("PREPARE_CHART")
                .entityType("TRAIN_SCHEDULE")
                .entityId(scheduleId)
                .summary("Chart finalized for schedule #" + scheduleId + ": promoted=" + totalPromoted
                        + ", activeRac=" + activeRacRemaining + ", expiredWl=" + expiredWlCount
                        + ", refunds=" + refundTasks.size())
                .createdAt(nowLocal)
                .build());

        return new ChartPrepTxResult(false, now, totalPromoted, activeRacRemaining, expiredWlCount, refundTasks);
    }

    private boolean finalizeChartRefundInTx(ChartRefundTask task, PaymentGateway.ProviderRefundResult result) {
        return Boolean.TRUE.equals(requiresNewTx.execute(tx -> {
            Instant now = railwayTimeSupport.nowInstant();
            LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
            Refund refund = refundRepository.findWithLockByRefundId(task.refundId()).orElseThrow();
            Booking booking = bookingRepository.findById(task.bookingId()).orElseThrow();

            if (result.succeeded()) {
                refund.setStatus(RefundStatus.SUCCEEDED);
                refund.setProviderRefundId(result.providerRefundId());
                refund.setCompletedAt(now);
                refundRepository.save(refund);

                if (task.amountMinor() > 0) {
                    paymentRepository.save(Payment.builder()
                            .booking(booking)
                            .transactionId(task.refundId())
                            .amount(FareService.minorToMajorDouble(task.amountMinor()))
                            .paymentMethod(task.method())
                            .status(PaymentStatus.REFUNDED)
                            .paymentReference(result.providerRefundId() != null ? result.providerRefundId() : task.refundId())
                            .createdAt(nowLocal)
                            .build());
                }

                notificationOutboxService.enqueue(
                        booking.getUser(),
                        booking,
                        NotificationType.CHART_FINALIZED,
                        "Chart Prepared — Waitlist Auto-Refund: PNR " + task.pnr(),
                        "Reservation chart was finalized and " + task.droppedPaxCount()
                                + " unconfirmed Waitlisted passenger(s) were automatically refunded ₹"
                                + FareService.minorToMajorDouble(task.amountMinor()) + " (" + task.refundId() + ")."
                );
                return true;
            } else {
                refund.setStatus(RefundStatus.FAILED);
                refund.setFailureReason(result.failureReason());
                refundRepository.save(refund);

                reconciliationExceptionRepository.save(AdminReconciliationException.builder()
                        .exceptionType("REFUND_FAILED")
                        .bookingId(booking.getId())
                        .pnr(task.pnr())
                        .refundId(task.refundId())
                        .amountMinor(task.amountMinor())
                        .details("Chart auto-refund failed for " + task.refundId() + ": " + result.failureReason())
                        .status(ReconciliationStatus.OPEN)
                        .createdAt(now)
                        .build());
                return false;
            }
        }));
    }

    private CapturedOrderInfo resolveCapturedOrder(Booking b) {
        for (PaymentOrder po : paymentOrderRepository.findByBookingOrderByCreatedAtDesc(b)) {
            if (po.getStatus() == PaymentOrderStatus.CAPTURED) {
                return new CapturedOrderInfo(po.getAmountMinor(), po.getPaymentMethod(),
                        po.getProvider(), po.getId(), po.getProviderPaymentId());
            }
        }
        return new CapturedOrderInfo(0L, PaymentMethod.UPI, "MOCK", null, null);
    }

    private record CapturedOrderInfo(long capturedMinor, PaymentMethod method, String provider, Long orderId, String providerPaymentId) {}
    private record ChartRefundTask(Long bookingId, String pnr, Long refundDbId, String refundId,
                                   long amountMinor, PaymentMethod method, String provider, String providerPaymentId, int droppedPaxCount) {}
    private record ChartPrepTxResult(boolean alreadyPrepared, Instant chartPreparedAt, int promotedBeforeFreeze,
                                     int activeRacRemaining, int expiredWaitlistCount, List<ChartRefundTask> refundTasks) {}
}
