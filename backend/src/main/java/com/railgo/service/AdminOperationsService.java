package com.railgo.service;

import com.railgo.dto.AdminOpsDto;
import com.railgo.dto.BookingDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ConflictException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
@Slf4j
public class AdminOperationsService {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final TrainScheduleRepository trainScheduleRepository;
    private final BookingRepository bookingRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final QueueEntryRepository queueEntryRepository;
    private final JourneyOperationalEventRepository operationalEventRepository;
    private final BookingService bookingService;
    private final AdminAuditService adminAuditService;
    private final NotificationOutboxService notificationOutboxService;
    private final RailwayTimeSupport railwayTimeSupport;
    private final TransactionTemplate requiresNewTx;

    public AdminOperationsService(
            TrainScheduleRepository trainScheduleRepository,
            BookingRepository bookingRepository,
            ReservationHoldRepository reservationHoldRepository,
            SeatLegInventoryRepository seatLegInventoryRepository,
            QueueEntryRepository queueEntryRepository,
            JourneyOperationalEventRepository operationalEventRepository,
            BookingService bookingService,
            AdminAuditService adminAuditService,
            NotificationOutboxService notificationOutboxService,
            RailwayTimeSupport railwayTimeSupport,
            PlatformTransactionManager transactionManager) {
        this.trainScheduleRepository = trainScheduleRepository;
        this.bookingRepository = bookingRepository;
        this.reservationHoldRepository = reservationHoldRepository;
        this.seatLegInventoryRepository = seatLegInventoryRepository;
        this.queueEntryRepository = queueEntryRepository;
        this.operationalEventRepository = operationalEventRepository;
        this.bookingService = bookingService;
        this.adminAuditService = adminAuditService;
        this.notificationOutboxService = notificationOutboxService;
        this.railwayTimeSupport = railwayTimeSupport;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public AdminOpsDto.ScheduleOperationsResponse getScheduleOperations(Long scheduleId) {
        TrainSchedule schedule = trainScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + scheduleId));
        Train train = schedule.getTrain();

        List<Booking> bookings = bookingRepository.findByScheduleId(scheduleId);
        long confirmed = bookings.stream().filter(b -> b.getStatus() == BookingStatus.CONFIRMED).count();
        long pending = bookings.stream().filter(b -> b.getStatus() == BookingStatus.PENDING).count();
        long cancelled = bookings.stream().filter(b -> b.getStatus() == BookingStatus.CANCELLED).count();

        List<AdminOpsDto.OperationalEventResponse> events = operationalEventRepository
                .findByTrainScheduleIdOrderByCreatedAtDesc(scheduleId)
                .stream()
                .map(this::toEventResponse)
                .toList();

        boolean hasAdvisory = (schedule.getDelayMinutes() != null && schedule.getDelayMinutes() > 0)
                || StringUtils.hasText(schedule.getPlatformOverride())
                || StringUtils.hasText(schedule.getRescheduledDepartureTime())
                || StringUtils.hasText(schedule.getOperationalReason())
                || schedule.getStatus() == TrainStatus.CANCELLED;

        return AdminOpsDto.ScheduleOperationsResponse.builder()
                .scheduleId(schedule.getId())
                .trainId(train.getId())
                .trainNumber(train.getTrainNumber())
                .trainName(train.getTrainName())
                .trainStatus(train.getStatus())
                .journeyDate(schedule.getJourneyDate())
                .runStatus(schedule.getStatus())
                .delayMinutes(schedule.getDelayMinutes() != null ? schedule.getDelayMinutes() : 0)
                .platformOverride(schedule.getPlatformOverride())
                .rescheduledDepartureTime(schedule.getRescheduledDepartureTime())
                .operationalReason(schedule.getOperationalReason())
                .operationalEffectiveAt(schedule.getOperationalEffectiveAt())
                .operationalUpdatedAt(schedule.getOperationalUpdatedAt())
                .operationalUpdatedBy(schedule.getOperationalUpdatedBy())
                .operationalAdvisorySource(hasAdvisory ? "ADMIN_ENTERED" : null)
                .chartPrepared(Boolean.TRUE.equals(schedule.getChartPrepared()))
                .confirmedBookingsCount(confirmed)
                .pendingBookingsCount(pending)
                .cancelledBookingsCount(cancelled)
                .events(events)
                .build();
    }

    @Transactional
    public AdminOpsDto.ScheduleOperationsResponse updateRunOperation(
            Long scheduleId,
            AdminOpsDto.RunOperationRequest req,
            Long actorUserId) {

        TrainSchedule schedule = trainScheduleRepository.findWithLockById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + scheduleId));

        if (req.getStatus() != null && req.getStatus() != TrainStatus.ACTIVE && req.getStatus() != TrainStatus.CANCELLED) {
            throw new BadRequestException("Run status must be ACTIVE or CANCELLED");
        }
        if (StringUtils.hasText(req.getRescheduledDepartureTime())) {
            try {
                LocalTime.parse(req.getRescheduledDepartureTime().trim(), HH_MM);
            } catch (DateTimeParseException ex) {
                throw new BadRequestException("Rescheduled departure time must use HH:mm format");
            }
        }

        Map<String, Object> beforeState = new LinkedHashMap<>();
        beforeState.put("runStatus", schedule.getStatus());
        beforeState.put("delayMinutes", schedule.getDelayMinutes());
        beforeState.put("platformOverride", schedule.getPlatformOverride());
        beforeState.put("rescheduledDepartureTime", schedule.getRescheduledDepartureTime());
        beforeState.put("operationalReason", schedule.getOperationalReason());

        Instant now = railwayTimeSupport.nowInstant();
        Instant effectiveAt = req.getEffectiveAt() != null ? req.getEffectiveAt() : now;
        String cleanReason = req.getReason().trim();

        JourneyOperationalEventType eventType = JourneyOperationalEventType.DELAY_UPDATED;

        if (req.getStatus() != null && req.getStatus() != schedule.getStatus()) {
            schedule.setStatus(req.getStatus());
            eventType = req.getStatus() == TrainStatus.CANCELLED
                    ? JourneyOperationalEventType.RUN_CANCELLED
                    : JourneyOperationalEventType.RUN_RESTORED;
        }
        if (req.getDelayMinutes() != null) {
            schedule.setDelayMinutes(req.getDelayMinutes());
            if (eventType == JourneyOperationalEventType.DELAY_UPDATED && req.getDelayMinutes() > 0) {
                eventType = JourneyOperationalEventType.DELAY_UPDATED;
            }
        }
        if (req.getPlatformOverride() != null) {
            String cleanPlatform = req.getPlatformOverride().trim();
            schedule.setPlatformOverride(cleanPlatform.isEmpty() ? null : cleanPlatform);
            if (StringUtils.hasText(cleanPlatform) && req.getStatus() == null
                    && (req.getDelayMinutes() == null || Objects.equals(req.getDelayMinutes(), beforeState.get("delayMinutes")))) {
                eventType = JourneyOperationalEventType.PLATFORM_CHANGED;
            }
        }
        if (req.getRescheduledDepartureTime() != null) {
            String cleanTime = req.getRescheduledDepartureTime().trim();
            schedule.setRescheduledDepartureTime(cleanTime.isEmpty() ? null : cleanTime);
            if (StringUtils.hasText(cleanTime) && req.getStatus() == null) {
                eventType = JourneyOperationalEventType.RESCHEDULED;
            }
        }

        schedule.setOperationalReason(cleanReason);
        schedule.setOperationalEffectiveAt(effectiveAt);
        schedule.setOperationalUpdatedAt(now);
        schedule.setOperationalUpdatedBy(actorUserId);
        TrainSchedule saved = trainScheduleRepository.save(schedule);

        // Notify active travelers (CONFIRMED / PENDING) with clear [Admin Operational Update] framing
        List<Booking> activeBookings = bookingRepository.findByScheduleId(scheduleId).stream()
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED || b.getStatus() == BookingStatus.PENDING)
                .toList();

        String advisoryText = buildAdvisoryMessage(saved, cleanReason);
        for (Booking b : activeBookings) {
            notificationOutboxService.enqueue(
                    b.getUser(),
                    b,
                    NotificationType.SCHEDULE_CHANGED,
                    "Schedule Advisory (" + saved.getTrain().getTrainNumber() + " on " + saved.getJourneyDate() + ")",
                    advisoryText
            );
        }

        String correlationId = "CORR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        operationalEventRepository.save(JourneyOperationalEvent.builder()
                .trainSchedule(saved)
                .eventType(eventType)
                .delayMinutes(saved.getDelayMinutes())
                .platformOverride(saved.getPlatformOverride())
                .rescheduledDepartureTime(saved.getRescheduledDepartureTime())
                .reason(cleanReason)
                .effectiveAt(effectiveAt)
                .affectedBookingsCount(activeBookings.size())
                .refundedBookingsCount(0)
                .failedRefundBookingsCount(0)
                .actorUserId(actorUserId)
                .correlationId(correlationId)
                .createdAt(now)
                .build());

        Map<String, Object> afterState = new LinkedHashMap<>();
        afterState.put("runStatus", saved.getStatus());
        afterState.put("delayMinutes", saved.getDelayMinutes());
        afterState.put("platformOverride", saved.getPlatformOverride());
        afterState.put("rescheduledDepartureTime", saved.getRescheduledDepartureTime());
        afterState.put("operationalReason", saved.getOperationalReason());
        afterState.put("notifiedBookings", activeBookings.size());

        adminAuditService.recordAudit(
                actorUserId,
                "RUN_OPERATION_" + eventType.name(),
                "TRAIN_SCHEDULE",
                saved.getId(),
                "Updated run operations for " + saved.getTrain().getTrainNumber() + " (" + saved.getJourneyDate() + "): "
                        + eventType.name() + ", notified " + activeBookings.size() + " booking(s)",
                cleanReason,
                beforeState,
                afterState,
                correlationId
        );

        return getScheduleOperations(saved.getId());
    }

    @Transactional(readOnly = true)
    public AdminOpsDto.BulkCancelPreviewResponse previewBulkRunCancellation(Long scheduleId) {
        TrainSchedule schedule = trainScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + scheduleId));
        Train train = schedule.getTrain();

        List<Booking> allBookings = bookingRepository.findByScheduleId(scheduleId);
        int confirmedCount = 0;
        int pendingCount = 0;
        int alreadyCancelledCount = 0;
        long totalRefundableMinor = 0L;

        List<AdminOpsDto.AffectedBookingSummary> summaries = new ArrayList<>();
        for (Booking b : allBookings) {
            if (b.getStatus() == BookingStatus.CONFIRMED) {
                confirmedCount++;
                long refundableMinor = bookingService.computeRemainingRefundableMinor(b, true);
                totalRefundableMinor += refundableMinor;
                summaries.add(AdminOpsDto.AffectedBookingSummary.builder()
                        .pnr(b.getPnr())
                        .status(b.getStatus())
                        .coachType(b.getCoachType().getCode())
                        .quotaCode(b.getQuotaCode())
                        .passengerCount(b.getPassengers() != null ? b.getPassengers().size() : 0)
                        .totalAmount(b.getTotalAmount())
                        .refundableMinor(refundableMinor)
                        .refundableAmount(FareService.minorToMajorDouble(refundableMinor))
                        .accountHolderMasked(AdminAuditService.maskName(b.getUser().getName()))
                        .build());
            } else if (b.getStatus() == BookingStatus.PENDING) {
                pendingCount++;
                summaries.add(AdminOpsDto.AffectedBookingSummary.builder()
                        .pnr(b.getPnr())
                        .status(b.getStatus())
                        .coachType(b.getCoachType().getCode())
                        .quotaCode(b.getQuotaCode())
                        .passengerCount(b.getPassengers() != null ? b.getPassengers().size() : 0)
                        .totalAmount(b.getTotalAmount())
                        .refundableMinor(0L)
                        .refundableAmount(0.0)
                        .accountHolderMasked(AdminAuditService.maskName(b.getUser().getName()))
                        .build());
            } else if (b.getStatus() == BookingStatus.CANCELLED) {
                alreadyCancelledCount++;
            }
        }

        return AdminOpsDto.BulkCancelPreviewResponse.builder()
                .scheduleId(schedule.getId())
                .trainNumber(train.getTrainNumber())
                .trainName(train.getTrainName())
                .journeyDate(schedule.getJourneyDate())
                .currentRunStatus(schedule.getStatus())
                .activeConfirmedCount(confirmedCount)
                .pendingCount(pendingCount)
                .alreadyCancelledCount(alreadyCancelledCount)
                .totalRefundableMinor(totalRefundableMinor)
                .totalRefundableAmount(FareService.minorToMajorDouble(totalRefundableMinor))
                .bookings(summaries)
                .build();
    }

    public AdminOpsDto.BulkCancelExecutionResponse executeBulkRunCancellation(
            Long scheduleId,
            AdminOpsDto.BulkCancelRunRequest request,
            Long actorUserId) {

        String reason = request.getReason().trim();
        boolean waiveFee = request.getWaiveCancellationFee() == null || request.getWaiveCancellationFee();
        String correlationId = "CORR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        Instant effectiveAt = request.getEffectiveAt() != null ? request.getEffectiveAt() : railwayTimeSupport.nowInstant();

        // Step A (short locked tx): Cancel the dated TrainSchedule, release HELD inventory, expire PENDING bookings, snapshot CONFIRMED PNRs
        LockedCancellationSnapshot snapshot = requiresNewTx.execute(tx ->
                cancelScheduleAndSnapshotInTx(scheduleId, reason, effectiveAt, actorUserId, correlationId));

        if (snapshot == null) {
            throw new ResourceNotFoundException("Schedule not found with id: " + scheduleId);
        }

        // Step B (outside schedule lock; each booking runs isolated lock -> external refund -> finalize tx with per-PNR idempotency key)
        List<AdminOpsDto.BulkCancelBookingOutcome> outcomes = new ArrayList<>();
        int refundSucceeded = 0;
        int refundFailed = 0;
        int alreadyCancelledFromRace = 0;
        long totalRefundedMinor = 0L;

        for (String pnr : snapshot.confirmedPnrs()) {
            String perBookingIdemKey = "BULK-RUN-CANCEL:" + scheduleId + ":" + pnr;
            try {
                BookingDto.CancelBookingResponse resp = bookingService.cancelBookingForRunCancellation(
                        pnr,
                        "[Train Run Cancelled] " + reason,
                        waiveFee,
                        perBookingIdemKey,
                        actorUserId
                );

                boolean failed = resp.getRefundStatus() == RefundStatus.FAILED;
                if (failed) {
                    refundFailed++;
                } else {
                    refundSucceeded++;
                    if (resp.getRefundAmountMinor() != null) {
                        totalRefundedMinor += resp.getRefundAmountMinor();
                    }
                }
                outcomes.add(AdminOpsDto.BulkCancelBookingOutcome.builder()
                        .pnr(pnr)
                        .outcome(failed ? "REFUND_FAILED" : "REFUND_SUCCEEDED")
                        .refundId(resp.getRefundId())
                        .refundedAmount(resp.getRefundAmount() != null ? resp.getRefundAmount() : 0.0)
                        .message(resp.getMessage())
                        .build());
            } catch (ConflictException ex) {
                alreadyCancelledFromRace++;
                outcomes.add(AdminOpsDto.BulkCancelBookingOutcome.builder()
                        .pnr(pnr)
                        .outcome("ALREADY_CANCELLED")
                        .refundedAmount(0.0)
                        .message(ex.getMessage())
                        .build());
            } catch (Exception ex) {
                log.error("Bulk run cancellation failed for scheduleId={}, PNR={}: {}", scheduleId, pnr, ex.getMessage());
                refundFailed++;
                outcomes.add(AdminOpsDto.BulkCancelBookingOutcome.builder()
                        .pnr(pnr)
                        .outcome("REFUND_FAILED")
                        .refundedAmount(0.0)
                        .message(ex.getMessage())
                        .build());
            }
        }

        for (String pendingPnr : snapshot.expiredPendingPnrs()) {
            outcomes.add(AdminOpsDto.BulkCancelBookingOutcome.builder()
                    .pnr(pendingPnr)
                    .outcome("EXPIRED_PENDING")
                    .refundedAmount(0.0)
                    .message("Pending unpaid booking expired and held seats released")
                    .build());
        }

        final int finalSucceeded = refundSucceeded;
        final int finalFailed = refundFailed;
        final long finalRefundedMinor = totalRefundedMinor;
        final boolean replay = snapshot.wasAlreadyCancelled() && snapshot.confirmedPnrs().isEmpty() && snapshot.expiredPendingPnrs().isEmpty();

        // Step C (short tx): Persist operational event summary + immutable audit log
        requiresNewTx.executeWithoutResult(tx -> {
            TrainSchedule sched = trainScheduleRepository.findById(scheduleId).orElseThrow();
            operationalEventRepository.save(JourneyOperationalEvent.builder()
                    .trainSchedule(sched)
                    .eventType(JourneyOperationalEventType.BULK_REFUND_EXECUTED)
                    .delayMinutes(sched.getDelayMinutes())
                    .platformOverride(sched.getPlatformOverride())
                    .rescheduledDepartureTime(sched.getRescheduledDepartureTime())
                    .reason(reason)
                    .effectiveAt(effectiveAt)
                    .affectedBookingsCount(snapshot.confirmedPnrs().size() + snapshot.expiredPendingPnrs().size())
                    .refundedBookingsCount(finalSucceeded)
                    .failedRefundBookingsCount(finalFailed)
                    .actorUserId(actorUserId)
                    .correlationId(correlationId)
                    .createdAt(railwayTimeSupport.nowInstant())
                    .build());

            Map<String, Object> beforeState = new LinkedHashMap<>();
            beforeState.put("previousRunStatus", snapshot.previousStatus());
            beforeState.put("activeConfirmedBookings", snapshot.confirmedPnrs().size());
            beforeState.put("pendingBookings", snapshot.expiredPendingPnrs().size());

            Map<String, Object> afterState = new LinkedHashMap<>();
            afterState.put("runStatus", TrainStatus.CANCELLED);
            afterState.put("refundSucceededCount", finalSucceeded);
            afterState.put("refundFailedCount", finalFailed);
            afterState.put("totalRefundedMinor", finalRefundedMinor);
            afterState.put("idempotentReplay", replay);

            adminAuditService.recordAudit(
                    actorUserId,
                    "BULK_CANCEL_RUN_REFUND",
                    "TRAIN_SCHEDULE",
                    scheduleId,
                    "Bulk cancelled run #" + scheduleId + " (" + snapshot.trainNumber() + " on " + snapshot.journeyDate()
                            + "): refunded=" + finalSucceeded + ", failed=" + finalFailed
                            + ", totalRefund=₹" + FareService.minorToMajorDouble(finalRefundedMinor),
                    reason,
                    beforeState,
                    afterState,
                    correlationId
            );
        });

        return AdminOpsDto.BulkCancelExecutionResponse.builder()
                .scheduleId(scheduleId)
                .trainNumber(snapshot.trainNumber())
                .trainName(snapshot.trainName())
                .journeyDate(snapshot.journeyDate())
                .runStatus(TrainStatus.CANCELLED)
                .correlationId(correlationId)
                .idempotentReplay(replay)
                .cancelledConfirmedCount(refundSucceeded + refundFailed)
                .expiredPendingCount(snapshot.expiredPendingPnrs().size())
                .alreadyCancelledCount(snapshot.alreadyCancelledCount() + alreadyCancelledFromRace)
                .refundSucceededCount(refundSucceeded)
                .refundFailedCount(refundFailed)
                .totalRefundedMinor(totalRefundedMinor)
                .totalRefundedAmount(FareService.minorToMajorDouble(totalRefundedMinor))
                .outcomes(outcomes)
                .build();
    }

    private LockedCancellationSnapshot cancelScheduleAndSnapshotInTx(
            Long scheduleId,
            String reason,
            Instant effectiveAt,
            Long actorUserId,
            String correlationId) {

        TrainSchedule schedule = trainScheduleRepository.findWithLockById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + scheduleId));

        TrainStatus prevStatus = schedule.getStatus();
        boolean wasAlreadyCancelled = prevStatus == TrainStatus.CANCELLED;
        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();

        schedule.setStatus(TrainStatus.CANCELLED);
        schedule.setOperationalReason(reason);
        schedule.setOperationalEffectiveAt(effectiveAt);
        schedule.setOperationalUpdatedAt(nowInstant);
        schedule.setOperationalUpdatedBy(actorUserId);
        trainScheduleRepository.save(schedule);

        // Expire all ACTIVE holds on this cancelled schedule & release held legs
        List<Long> activeHoldIds = reservationHoldRepository.findIdsByScheduleIdAndStatus(scheduleId, HoldStatus.ACTIVE);
        for (Long holdId : activeHoldIds) {
            reservationHoldRepository.findWithLockById(holdId).ifPresent(hold -> {
                if (hold.getStatus() == HoldStatus.ACTIVE) {
                    hold.setStatus(HoldStatus.RELEASED);
                    hold.setUpdatedAt(nowInstant);
                    reservationHoldRepository.save(hold);
                }
            });
        }

        List<SeatLegInventory> heldLegs = seatLegInventoryRepository.findWithLockHeldByScheduleId(scheduleId);
        for (SeatLegInventory leg : heldLegs) {
            leg.setStatus(SeatLegStatus.AVAILABLE);
            leg.setHoldId(null);
            leg.setLockedUntil(null);
            leg.setLockedByUserId(null);
        }
        if (!heldLegs.isEmpty()) {
            seatLegInventoryRepository.saveAll(heldLegs);
        }

        List<Booking> bookings = bookingRepository.findByScheduleId(scheduleId);
        List<String> confirmedPnrs = new ArrayList<>();
        List<String> expiredPendingPnrs = new ArrayList<>();
        int alreadyCancelled = 0;

        for (Booking b : bookings) {
            if (b.getStatus() == BookingStatus.CONFIRMED) {
                confirmedPnrs.add(b.getPnr());
            } else if (b.getStatus() == BookingStatus.PENDING) {
                b.setStatus(BookingStatus.EXPIRED);
                b.setCancelledAt(nowLocal);
                if (b.getPassengers() != null) {
                    for (Passenger p : b.getPassengers()) {
                        p.setStatus(BookingStatus.EXPIRED);
                        p.setReservationStatus(ReservationStatus.EXPIRED);
                    }
                }
                bookingRepository.save(b);
                List<QueueEntry> qEntries = queueEntryRepository.findWithLockByBooking(b);
                for (QueueEntry qe : qEntries) {
                    if (qe.getStatus() == QueueEntryStatus.PENDING_PAYMENT) {
                        qe.setStatus(QueueEntryStatus.EXPIRED);
                        qe.setUpdatedAt(nowInstant);
                    }
                }
                if (!qEntries.isEmpty()) {
                    queueEntryRepository.saveAll(qEntries);
                }
                expiredPendingPnrs.add(b.getPnr());
            } else if (b.getStatus() == BookingStatus.CANCELLED) {
                alreadyCancelled++;
            }
        }

        if (!wasAlreadyCancelled) {
            operationalEventRepository.save(JourneyOperationalEvent.builder()
                    .trainSchedule(schedule)
                    .eventType(JourneyOperationalEventType.RUN_CANCELLED)
                    .delayMinutes(schedule.getDelayMinutes())
                    .platformOverride(schedule.getPlatformOverride())
                    .rescheduledDepartureTime(schedule.getRescheduledDepartureTime())
                    .reason(reason)
                    .effectiveAt(effectiveAt)
                    .affectedBookingsCount(confirmedPnrs.size() + expiredPendingPnrs.size())
                    .actorUserId(actorUserId)
                    .correlationId(correlationId)
                    .createdAt(nowInstant)
                    .build());
        }

        return new LockedCancellationSnapshot(
                schedule.getTrain().getTrainNumber(),
                schedule.getTrain().getTrainName(),
                schedule.getJourneyDate(),
                prevStatus,
                wasAlreadyCancelled,
                confirmedPnrs,
                expiredPendingPnrs,
                alreadyCancelled
        );
    }

    @Transactional(readOnly = true)
    public AdminOpsDto.ScheduleManifestResponse getScheduleManifest(Long scheduleId) {
        TrainSchedule schedule = trainScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + scheduleId));

        List<Booking> bookings = bookingRepository.findByScheduleId(scheduleId).stream()
                .filter(b -> b.getStatus() == BookingStatus.CONFIRMED)
                .sorted(Comparator.comparing(Booking::getPnr))
                .toList();

        List<AdminOpsDto.ManifestPassengerRow> rows = new ArrayList<>();
        int cnfCount = 0;
        int racCount = 0;
        int wlCount = 0;

        for (Booking b : bookings) {
            String segment = (b.getFromStation() != null ? b.getFromStation().getCode() : b.getSnapshotFromStationCode())
                    + " -> "
                    + (b.getToStation() != null ? b.getToStation().getCode() : b.getSnapshotToStationCode());
            String contactMasked = AdminAuditService.maskMobile(b.getUser().getMobile());

            for (Passenger p : b.getPassengers()) {
                if (p.getStatus() == BookingStatus.CANCELLED || p.getStatus() == BookingStatus.EXPIRED) {
                    continue;
                }
                ReservationStatus rs = p.getReservationStatus() != null ? p.getReservationStatus() : ReservationStatus.CNF;
                if (rs == ReservationStatus.CNF) cnfCount++;
                else if (rs == ReservationStatus.RAC) racCount++;
                else if (rs == ReservationStatus.WL) wlCount++;

                rows.add(AdminOpsDto.ManifestPassengerRow.builder()
                        .pnr(b.getPnr())
                        .passengerMasked(AdminAuditService.maskName(p.getName()))
                        .age(p.getAge())
                        .gender(p.getGender())
                        .segment(segment)
                        .coachType(b.getCoachType().getCode())
                        .quotaCode(b.getQuotaCode())
                        .reservationStatus(rs)
                        .allocatedCoach(p.getAllocatedCoach())
                        .allocatedSeatNumber(p.getAllocatedSeatNumber())
                        .seatType(p.getAllocatedSeatType() != null ? p.getAllocatedSeatType().name() : null)
                        .queuePosition(p.getCurrentQueuePosition())
                        .contactMasked(contactMasked)
                        .build());
            }
        }

        return AdminOpsDto.ScheduleManifestResponse.builder()
                .scheduleId(schedule.getId())
                .trainNumber(schedule.getTrain().getTrainNumber())
                .trainName(schedule.getTrain().getTrainName())
                .journeyDate(schedule.getJourneyDate())
                .runStatus(schedule.getStatus())
                .chartPrepared(Boolean.TRUE.equals(schedule.getChartPrepared()))
                .generatedAt(railwayTimeSupport.nowInstant())
                .totalEntries(rows.size())
                .confirmedCount(cnfCount)
                .racCount(racCount)
                .waitlistCount(wlCount)
                .entries(rows)
                .build();
    }

    @Transactional
    public byte[] exportScheduleManifestCsv(Long scheduleId, Long actorUserId) {
        AdminOpsDto.ScheduleManifestResponse manifest = getScheduleManifest(scheduleId);

        StringBuilder sb = new StringBuilder();
        sb.append("PNR,Passenger(Masked),Age,Gender,Segment,Class,Quota,Status,Coach,SeatNumber,BerthType,QueuePos,Contact(Masked)\n");
        for (AdminOpsDto.ManifestPassengerRow r : manifest.getEntries()) {
            sb.append(csvEscape(r.getPnr())).append(',')
                    .append(csvEscape(r.getPassengerMasked())).append(',')
                    .append(r.getAge() != null ? r.getAge() : "").append(',')
                    .append(csvEscape(r.getGender())).append(',')
                    .append(csvEscape(r.getSegment())).append(',')
                    .append(csvEscape(r.getCoachType())).append(',')
                    .append(r.getQuotaCode() != null ? r.getQuotaCode().name() : "").append(',')
                    .append(r.getReservationStatus() != null ? r.getReservationStatus().name() : "").append(',')
                    .append(csvEscape(r.getAllocatedCoach())).append(',')
                    .append(r.getAllocatedSeatNumber() != null ? r.getAllocatedSeatNumber() : "").append(',')
                    .append(csvEscape(r.getSeatType())).append(',')
                    .append(r.getQueuePosition() != null ? r.getQueuePosition() : "").append(',')
                    .append(csvEscape(r.getContactMasked())).append('\n');
        }

        adminAuditService.recordAudit(
                actorUserId,
                "EXPORT_SCHEDULE_MANIFEST",
                "TRAIN_SCHEDULE",
                scheduleId,
                "Exported least-privilege masked passenger manifest CSV for " + manifest.getTrainNumber()
                        + " (" + manifest.getJourneyDate() + "), rows=" + manifest.getTotalEntries(),
                "Authorized chart/operations review",
                null,
                Map.of("rowsExported", manifest.getTotalEntries(), "piiMode", "MASKED"),
                null
        );

        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private String csvEscape(String value) {
        if (value == null) return "";
        // Neutralize CSV formula injection (=, +, -, @) and quote commas/quotes cleanly
        String safe = value;
        if (!safe.isEmpty() && (safe.startsWith("=") || safe.startsWith("+") || safe.startsWith("-") || safe.startsWith("@"))) {
            safe = "'" + safe;
        }
        if (safe.contains(",") || safe.contains("\"") || safe.contains("\n")) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private String buildAdvisoryMessage(TrainSchedule sched, String reason) {
        StringBuilder sb = new StringBuilder("[Admin Operational Update] Train ")
                .append(sched.getTrain().getTrainNumber())
                .append(" (").append(sched.getJourneyDate()).append("): ");
        if (sched.getStatus() == TrainStatus.CANCELLED) {
            sb.append("Run CANCELLED. ");
        } else {
            sb.append("Status ACTIVE. ");
        }
        if (sched.getDelayMinutes() != null && sched.getDelayMinutes() > 0) {
            sb.append("Estimated delay: ").append(sched.getDelayMinutes()).append(" min. ");
        }
        if (StringUtils.hasText(sched.getPlatformOverride())) {
            sb.append("Platform update: ").append(sched.getPlatformOverride()).append(". ");
        }
        if (StringUtils.hasText(sched.getRescheduledDepartureTime())) {
            sb.append("Rescheduled departure: ").append(sched.getRescheduledDepartureTime()).append(". ");
        }
        sb.append("Reason: ").append(reason);
        return sb.toString();
    }

    private AdminOpsDto.OperationalEventResponse toEventResponse(JourneyOperationalEvent e) {
        return AdminOpsDto.OperationalEventResponse.builder()
                .id(e.getId())
                .eventType(e.getEventType())
                .delayMinutes(e.getDelayMinutes())
                .platformOverride(e.getPlatformOverride())
                .rescheduledDepartureTime(e.getRescheduledDepartureTime())
                .reason(e.getReason())
                .effectiveAt(e.getEffectiveAt())
                .affectedBookingsCount(e.getAffectedBookingsCount() != null ? e.getAffectedBookingsCount() : 0)
                .refundedBookingsCount(e.getRefundedBookingsCount() != null ? e.getRefundedBookingsCount() : 0)
                .failedRefundBookingsCount(e.getFailedRefundBookingsCount() != null ? e.getFailedRefundBookingsCount() : 0)
                .actorUserId(e.getActorUserId())
                .correlationId(e.getCorrelationId())
                .createdAt(e.getCreatedAt())
                .build();
    }

    private record LockedCancellationSnapshot(
            String trainNumber,
            String trainName,
            java.time.LocalDate journeyDate,
            TrainStatus previousStatus,
            boolean wasAlreadyCancelled,
            List<String> confirmedPnrs,
            List<String> expiredPendingPnrs,
            int alreadyCancelledCount
    ) {}
}
