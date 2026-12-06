package com.railgo.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.config.AppTimeConfig;
import com.railgo.dto.BookingDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ConflictException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.exception.SeatUnavailableException;
import com.railgo.repository.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
@Slf4j
public class ReservationHoldService {

    public static final String OP_CREATE_HOLD = "CREATE_HOLD";

    private final ReservationHoldRepository reservationHoldRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final StationRepository stationRepository;
    private final TrainStopRepository trainStopRepository;
    private final SeatRepository seatRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final BookingIdempotencyRecordRepository idempotencyRepository;
    private final BookingAuditEventRepository auditEventRepository;
    private final FareService fareService;
    private final ReservationQueueService reservationQueueService;
    private final RailwayTimeSupport railwayTimeSupport;
    private final DeadlockRetryHelper deadlockRetryHelper;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;

    @Value("${app.booking.seat-lock-timeout-minutes:5}")
    private int seatLockTimeoutMinutes;

    @Value("${app.booking.max-passengers:6}")
    private int maxPassengers;

    @Value("${app.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    public ReservationHoldService(
            ReservationHoldRepository reservationHoldRepository,
            TrainScheduleRepository trainScheduleRepository,
            StationRepository stationRepository,
            TrainStopRepository trainStopRepository,
            SeatRepository seatRepository,
            SeatLegInventoryRepository seatLegInventoryRepository,
            BookingIdempotencyRecordRepository idempotencyRepository,
            BookingAuditEventRepository auditEventRepository,
            FareService fareService,
            ReservationQueueService reservationQueueService,
            RailwayTimeSupport railwayTimeSupport,
            DeadlockRetryHelper deadlockRetryHelper,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.reservationHoldRepository = reservationHoldRepository;
        this.trainScheduleRepository = trainScheduleRepository;
        this.stationRepository = stationRepository;
        this.trainStopRepository = trainStopRepository;
        this.seatRepository = seatRepository;
        this.seatLegInventoryRepository = seatLegInventoryRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.auditEventRepository = auditEventRepository;
        this.fareService = fareService;
        this.reservationQueueService = reservationQueueService;
        this.railwayTimeSupport = railwayTimeSupport;
        this.deadlockRetryHelper = deadlockRetryHelper;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public BookingDto.FareQuoteResponse calculateQuote(BookingDto.FareQuoteRequest request) {
        if (request.getPassengerCount() == null || request.getPassengerCount() < 1 || request.getPassengerCount() > maxPassengers) {
            throw new BadRequestException("Passenger count must be between 1 and " + maxPassengers);
        }

        TrainSchedule schedule = trainScheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + request.getScheduleId()));
        Train train = schedule.getTrain();
        validateScheduleAndTrainOpen(schedule, train);

        Station fromStation = stationRepository.findById(request.getFromStationId())
                .orElseThrow(() -> new ResourceNotFoundException("From station not found with id: " + request.getFromStationId()));
        Station toStation = stationRepository.findById(request.getToStationId())
                .orElseThrow(() -> new ResourceNotFoundException("To station not found with id: " + request.getToStationId()));
        validateStationsActive(fromStation, toStation);

        SegmentContext seg = resolveAndValidateSegment(schedule, train, fromStation.getId(), toStation.getId());
        double distanceKm = Math.abs(seg.toStop().getDistanceFromSourceKm() - seg.fromStop().getDistanceFromSourceKm());
        Instant now = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
        QuotaCode quota = request.getQuotaCode() != null ? request.getQuotaCode() : QuotaCode.GENERAL;
        ReservationQueueService.QuotaAvailabilitySnapshot snap = reservationQueueService.computeSegmentAvailability(
                schedule, train, request.getCoachType(), quota,
                seg.fromStop().getStopNumber(), seg.toStop().getStopNumber(), now, nowLocal);
        FareService.FareBreakdown fare = fareService.calculateFare(
                distanceKm, request.getCoachType(), request.getPassengerCount(), quota, snap.tatkalFeeRate());

        return buildQuoteResponse(schedule, train, fromStation, toStation, request.getCoachType(), quota,
                request.getPassengerCount(), distanceKm, fare, now, now.plusSeconds(seatLockTimeoutMinutes * 60L));
    }

    public BookingDto.HoldResponse createHold(
            BookingDto.CreateHoldRequest request,
            Long userId,
            String headerIdempotencyKey) {

        String idemKey = resolveIdempotencyKey(headerIdempotencyKey, request.getIdempotencyKey());
        String fingerprint = computeHoldFingerprint(request);

        if (idemKey != null) {
            Optional<BookingIdempotencyRecord> existing = idempotencyRepository
                    .findByActorUserIdAndOperationAndIdempotencyKey(userId, OP_CREATE_HOLD, idemKey);
            if (existing.isPresent()) {
                return resolveIdempotentHoldReplay(existing.get(), fingerprint);
            }
        }

        try {
            return deadlockRetryHelper.executeWithDeadlockRetry(() ->
                    requiresNewTx.execute(txStatus -> createHoldInternal(request, userId, idemKey, fingerprint))
            );
        } catch (DataIntegrityViolationException | ConflictException | SeatUnavailableException ex) {
            // Re-check outside the rolled-back REPEATABLE_READ snapshot so concurrent idempotent retries always converge
            if (idemKey != null) {
                Optional<BookingIdempotencyRecord> winner = idempotencyRepository
                        .findByActorUserIdAndOperationAndIdempotencyKey(userId, OP_CREATE_HOLD, idemKey);
                if (winner.isPresent()) {
                    return resolveIdempotentHoldReplay(winner.get(), fingerprint);
                }
            }
            throw ex;
        }
    }

    private BookingDto.HoldResponse createHoldInternal(
            BookingDto.CreateHoldRequest request,
            Long userId,
            String idemKey,
            String fingerprint) {

        if (idemKey != null) {
            Optional<BookingIdempotencyRecord> existing = idempotencyRepository
                    .findByActorUserIdAndOperationAndIdempotencyKey(userId, OP_CREATE_HOLD, idemKey);
            if (existing.isPresent()) {
                return resolveIdempotentHoldReplay(existing.get(), fingerprint);
            }
        }

        TrainSchedule schedule = trainScheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + request.getScheduleId()));
        Train train = schedule.getTrain();
        validateScheduleAndTrainOpen(schedule, train);

        Station fromStation = stationRepository.findById(request.getFromStationId())
                .orElseThrow(() -> new ResourceNotFoundException("From station not found with id: " + request.getFromStationId()));
        Station toStation = stationRepository.findById(request.getToStationId())
                .orElseThrow(() -> new ResourceNotFoundException("To station not found with id: " + request.getToStationId()));
        validateStationsActive(fromStation, toStation);

        SegmentContext seg = resolveAndValidateSegment(schedule, train, fromStation.getId(), toStation.getId());
        int fromSeq = seg.fromStop().getStopNumber();
        int toSeq = seg.toStop().getStopNumber();
        int requiredLegs = toSeq - fromSeq;

        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
        QuotaCode quota = request.getQuotaCode() != null ? request.getQuotaCode() : QuotaCode.GENERAL;
        ReservationQueueService.QuotaAvailabilitySnapshot quotaSnap = reservationQueueService.computeSegmentAvailability(
                schedule, train, request.getCoachType(), quota, fromSeq, toSeq, nowInstant, nowLocal);
        if (!quotaSnap.quotaAllowed()) {
            throw new BadRequestException("Quota " + quota.getDisplayName() + " is not open for booking (" + quotaSnap.windowState() + ")");
        }

        List<Long> selectedSeatIds;
        if (request.getSeatIds() != null && !request.getSeatIds().isEmpty()) {
            if (request.getSeatIds().stream().anyMatch(Objects::isNull)) {
                throw new BadRequestException("seatIds cannot contain null entries");
            }
            Set<Long> uniqueSet = new LinkedHashSet<>(request.getSeatIds());
            if (uniqueSet.size() != request.getSeatIds().size()) {
                throw new BadRequestException("Duplicate seat selections are not allowed in a single hold");
            }
            if (uniqueSet.size() > maxPassengers) {
                throw new BadRequestException("Cannot hold more than " + maxPassengers + " seats in one reservation");
            }
            if (request.getSeatCount() != null && request.getSeatCount() != uniqueSet.size()) {
                throw new BadRequestException("seatCount (" + request.getSeatCount() + ") does not match selected seat count (" + uniqueSet.size() + ")");
            }
            selectedSeatIds = uniqueSet.stream().sorted().toList();
        } else {
            int requestedCount = request.getSeatCount() != null ? request.getSeatCount() : 1;
            if (requestedCount < 1 || requestedCount > maxPassengers) {
                throw new BadRequestException("seatCount must be between 1 and " + maxPassengers);
            }
            List<Long> candidateIds = seatLegInventoryRepository.findAvailableSeatIdsAcrossLegs(
                    schedule, train, request.getCoachType(), fromSeq, toSeq, requiredLegs, nowLocal);
            if (candidateIds.size() < requestedCount) {
                throw new SeatUnavailableException("Only " + candidateIds.size() + " seat(s) available across all requested legs");
            }
            if (request.getSeatPreference() != null && !request.getSeatPreference().isBlank()) {
                String pref = request.getSeatPreference().trim().toUpperCase();
                List<Seat> candSeats = seatRepository.findAllById(candidateIds);
                Map<Long, Seat> seatMap = new HashMap<>();
                for (Seat s : candSeats) seatMap.put(s.getId(), s);
                candidateIds = candidateIds.stream()
                        .sorted(Comparator.comparingInt((Long id) -> {
                            Seat st = seatMap.get(id);
                            return (st != null && st.getSeatType() != null && st.getSeatType().name().equalsIgnoreCase(pref)) ? 0 : 1;
                        }).thenComparingLong(Long::longValue))
                        .toList();
            }
            selectedSeatIds = candidateIds.subList(0, requestedCount).stream().sorted().toList();
        }

        List<Seat> seats = seatRepository.findAllById(selectedSeatIds);
        if (seats.size() != selectedSeatIds.size()) {
            throw new BadRequestException("One or more requested seats do not exist");
        }
        Map<Long, Seat> seatById = new HashMap<>();
        for (Seat s : seats) {
            if (!Objects.equals(s.getCoach().getTrain().getId(), train.getId())) {
                throw new BadRequestException("Seat " + s.getId() + " does not belong to train #" + train.getTrainNumber());
            }
            if (s.getCoach().getCoachType() != request.getCoachType()) {
                throw new BadRequestException("Seat " + s.getCoach().getCoachNumber() + "-" + s.getSeatNumber()
                        + " belongs to class " + s.getCoach().getCoachType().getCode() + ", not " + request.getCoachType().getCode());
            }
            seatById.put(s.getId(), s);
        }

        // Global lock order: sorted seat_id ASC, leg_index ASC
        if (selectedSeatIds.size() > quotaSnap.availableCnfSeats()) {
            throw new SeatUnavailableException("Only " + quotaSnap.availableCnfSeats()
                    + " confirmed seat(s) available under " + quota.getDisplayName());
        }
        List<SeatLegInventory> lockedLegs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                schedule, selectedSeatIds, fromSeq, toSeq);
        if (lockedLegs.size() != selectedSeatIds.size() * requiredLegs) {
            throw new BadRequestException("Seat-leg inventory is incomplete for this schedule segment");
        }

        for (SeatLegInventory leg : lockedLegs) {
            if (leg.getStatus() == SeatLegStatus.BOOKED) {
                throw new SeatUnavailableException("Seat " + leg.getSeat().getCoach().getCoachNumber() + "-"
                        + leg.getSeat().getSeatNumber() + " is already booked on leg " + leg.getLegIndex());
            }
            if (leg.getStatus() == SeatLegStatus.HELD
                    && leg.getLockedUntil() != null
                    && leg.getLockedUntil().isAfter(nowLocal)) {
                throw new SeatUnavailableException("Seat " + leg.getSeat().getCoach().getCoachNumber() + "-"
                        + leg.getSeat().getSeatNumber() + " is currently held by another reservation session");
            }
        }

        String holdId = "HOLD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
        Instant expiresAt = nowInstant.plusSeconds(seatLockTimeoutMinutes * 60L);
        LocalDateTime lockedUntilLocal = LocalDateTime.ofInstant(expiresAt, AppTimeConfig.RAILWAY_ZONE);

        for (SeatLegInventory leg : lockedLegs) {
            leg.setStatus(SeatLegStatus.HELD);
            leg.setLockedUntil(lockedUntilLocal);
            leg.setLockedByUserId(userId);
            leg.setHoldId(holdId);
        }
        seatLegInventoryRepository.saveAll(lockedLegs);

        double distanceKm = Math.abs(seg.toStop().getDistanceFromSourceKm() - seg.fromStop().getDistanceFromSourceKm());
        FareService.FareBreakdown fare = fareService.calculateFare(
                distanceKm, request.getCoachType(), selectedSeatIds.size(), quota, quotaSnap.tatkalFeeRate());

        ReservationHold hold = ReservationHold.builder()
                .holdId(holdId)
                .ownerUserId(userId)
                .trainSchedule(schedule)
                .fromStation(fromStation)
                .toStation(toStation)
                .fromStopNumber(fromSeq)
                .toStopNumber(toSeq)
                .coachType(request.getCoachType())
                .quotaCode(quota)
                .routeVersion(train.getRouteVersion())
                .seatCount(selectedSeatIds.size())
                .status(HoldStatus.ACTIVE)
                .expiresAt(expiresAt)
                .policyVersion(fare.getPolicyVersion())
                .baseFareMinor(fare.getBaseFareMinor())
                .reservationFeeMinor(fare.getReservationFeeMinor())
                .gstMinor(fare.getGstMinor())
                .totalAmountMinor(fare.getTotalFareMinor())
                .createdAt(nowInstant)
                .updatedAt(nowInstant)
                .build();

        List<ReservationHoldItem> items = new ArrayList<>();
        for (Long sid : selectedSeatIds) {
            Seat s = seatById.get(sid);
            items.add(ReservationHoldItem.builder()
                    .reservationHold(hold)
                    .seat(s)
                    .coachNumber(s.getCoach().getCoachNumber())
                    .seatNumber(s.getSeatNumber())
                    .seatType(s.getSeatType())
                    .build());
        }
        hold.setItems(items);
        ReservationHold savedHold = reservationHoldRepository.saveAndFlush(hold);

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(userId)
                .entityType("RESERVATION_HOLD")
                .entityRef(holdId)
                .fromState(null)
                .toState(HoldStatus.ACTIVE.name())
                .summary("Created hold for " + selectedSeatIds.size() + " seat(s) on train #" + train.getTrainNumber()
                        + " [" + fromStation.getCode() + "->" + toStation.getCode() + "]")
                .createdAt(nowInstant)
                .build());

        BookingDto.HoldResponse response = toHoldResponse(savedHold, nowInstant);

        if (idemKey != null) {
            idempotencyRepository.saveAndFlush(BookingIdempotencyRecord.builder()
                    .actorUserId(userId)
                    .operation(OP_CREATE_HOLD)
                    .idempotencyKey(idemKey)
                    .requestFingerprint(fingerprint)
                    .responseStatus(200)
                    .responseBody(serializeJson(response))
                    .resourceId(holdId)
                    .createdAt(nowInstant)
                    .build());
        }

        return response;
    }

    @Transactional(readOnly = true)
    public BookingDto.HoldResponse getHold(String holdId, Long userId) {
        ReservationHold hold = reservationHoldRepository.findByHoldIdAndOwnerUserId(holdId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation hold not found: " + holdId));
        return toHoldResponse(hold, railwayTimeSupport.nowInstant());
    }

    public BookingDto.HoldResponse releaseHold(String holdId, Long userId) {
        return deadlockRetryHelper.executeWithDeadlockRetry(() ->
                requiresNewTx.execute(txStatus -> {
                    ReservationHold hold = reservationHoldRepository.findWithLockByHoldId(holdId)
                            .orElseThrow(() -> new ResourceNotFoundException("Reservation hold not found: " + holdId));
                    if (!Objects.equals(hold.getOwnerUserId(), userId)) {
                        throw new ResourceNotFoundException("Reservation hold not found: " + holdId);
                    }

                    Instant now = railwayTimeSupport.nowInstant();
                    if (hold.getStatus() == HoldStatus.CONFIRMED) {
                        throw new BadRequestException("Confirmed hold cannot be released");
                    }
                    if (hold.getStatus() == HoldStatus.RELEASED || hold.getStatus() == HoldStatus.EXPIRED) {
                        return toHoldResponse(hold, now);
                    }

                    releaseLegsBoundToHold(hold);
                    HoldStatus prev = hold.getStatus();
                    hold.setStatus(HoldStatus.RELEASED);
                    hold.setUpdatedAt(now);
                    ReservationHold saved = reservationHoldRepository.saveAndFlush(hold);

                    auditEventRepository.save(BookingAuditEvent.builder()
                            .actorUserId(userId)
                            .entityType("RESERVATION_HOLD")
                            .entityRef(hold.getHoldId())
                            .fromState(prev.name())
                            .toState(HoldStatus.RELEASED.name())
                            .summary("Hold explicitly released by owner")
                            .createdAt(now)
                            .build());

                    return toHoldResponse(saved, now);
                })
        );
    }

    public void markHoldExpiredInNewTx(Long holdEntityId) {
        requiresNewTx.executeWithoutResult(txStatus -> expireSingleHoldInternal(holdEntityId));
    }

    @Scheduled(fixedRate = 30000)
    public void scheduledExpireHolds() {
        if (!schedulerEnabled) {
            return;
        }
        expireStaleHoldsNow();
    }

    public int expireStaleHoldsNow() {
        Instant now = railwayTimeSupport.nowInstant();
        List<Long> expiredIds = reservationHoldRepository.findExpiredHoldIds(HoldStatus.ACTIVE, now);
        int expiredCount = 0;
        for (Long id : expiredIds) {
            Boolean transitioned = deadlockRetryHelper.executeWithDeadlockRetry(() ->
                    requiresNewTx.execute(txStatus -> expireSingleHoldInternal(id))
            );
            if (Boolean.TRUE.equals(transitioned)) {
                expiredCount++;
            }
        }

        // Also sweep any orphaned non-hold locks (if any) safely
        requiresNewTx.executeWithoutResult(txStatus -> {
            LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
            List<SeatLegInventory> orphanHolds = seatLegInventoryRepository.findExpiredHolds(nowLocal);
            List<SeatLegInventory> toClear = new ArrayList<>();
            for (SeatLegInventory leg : orphanHolds) {
                if (leg.getHoldId() == null) {
                    leg.setStatus(SeatLegStatus.AVAILABLE);
                    leg.setLockedUntil(null);
                    leg.setLockedByUserId(null);
                    toClear.add(leg);
                }
            }
            if (!toClear.isEmpty()) {
                seatLegInventoryRepository.saveAll(toClear);
            }
        });
        return expiredCount;
    }

    private boolean expireSingleHoldInternal(Long holdEntityId) {
        ReservationHold hold = reservationHoldRepository.findWithLockById(holdEntityId).orElse(null);
        Instant now = railwayTimeSupport.nowInstant();
        // Safe reaper vs confirm race guard: only expire if STILL ACTIVE and past expiry under lock
        if (hold == null || hold.getStatus() != HoldStatus.ACTIVE || hold.getExpiresAt().isAfter(now)) {
            return false;
        }

        releaseLegsBoundToHold(hold);
        hold.setStatus(HoldStatus.EXPIRED);
        hold.setUpdatedAt(now);
        reservationHoldRepository.saveAndFlush(hold);

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(hold.getOwnerUserId())
                .entityType("RESERVATION_HOLD")
                .entityRef(hold.getHoldId())
                .fromState(HoldStatus.ACTIVE.name())
                .toState(HoldStatus.EXPIRED.name())
                .summary("Hold expired by server reaper after expiry " + hold.getExpiresAt())
                .createdAt(now)
                .build());
        return true;
    }

    private void releaseLegsBoundToHold(ReservationHold hold) {
        List<Long> seatIds = hold.getItems().stream()
                .map(i -> i.getSeat().getId())
                .distinct()
                .sorted()
                .toList();
        if (seatIds.isEmpty()) {
            return;
        }
        List<SeatLegInventory> legs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                hold.getTrainSchedule(), seatIds, hold.getFromStopNumber(), hold.getToStopNumber());
        List<SeatLegInventory> toFree = new ArrayList<>();
        for (SeatLegInventory leg : legs) {
            if (leg.getStatus() == SeatLegStatus.HELD && Objects.equals(leg.getHoldId(), hold.getHoldId())) {
                leg.setStatus(SeatLegStatus.AVAILABLE);
                leg.setLockedUntil(null);
                leg.setLockedByUserId(null);
                leg.setHoldId(null);
                toFree.add(leg);
            }
        }
        if (!toFree.isEmpty()) {
            seatLegInventoryRepository.saveAll(toFree);
        }
    }

    private BookingDto.HoldResponse resolveIdempotentHoldReplay(BookingIdempotencyRecord record, String fingerprint) {
        if (!Objects.equals(record.getRequestFingerprint(), fingerprint)) {
            throw new ConflictException("Idempotency-Key already used with a different hold request payload");
        }
        try {
            return objectMapper.readValue(record.getResponseBody(), BookingDto.HoldResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupted idempotency hold response payload", e);
        }
    }

    private BookingDto.HoldResponse toHoldResponse(ReservationHold hold, Instant now) {
        HoldStatus effectiveStatus = hold.getStatus();
        if (effectiveStatus == HoldStatus.ACTIVE && !hold.getExpiresAt().isAfter(now)) {
            effectiveStatus = HoldStatus.EXPIRED;
        }
        long remainingSeconds = effectiveStatus == HoldStatus.ACTIVE
                ? Math.max(0L, Duration.between(now, hold.getExpiresAt()).getSeconds())
                : 0L;

        Train train = hold.getTrainSchedule().getTrain();
        List<BookingDto.HoldItemResponse> seatDtos = hold.getItems().stream()
                .sorted(Comparator.comparing(ReservationHoldItem::getCoachNumber).thenComparingInt(ReservationHoldItem::getSeatNumber))
                .map(i -> BookingDto.HoldItemResponse.builder()
                        .seatId(i.getSeat().getId())
                        .coachNumber(i.getCoachNumber())
                        .seatNumber(i.getSeatNumber())
                        .seatType(i.getSeatType())
                        .build())
                .toList();

        BookingDto.FareQuoteResponse quote = BookingDto.FareQuoteResponse.builder()
                .scheduleId(hold.getTrainSchedule().getId())
                .trainNumber(train.getTrainNumber())
                .fromStationCode(hold.getFromStation().getCode())
                .toStationCode(hold.getToStation().getCode())
                .coachType(hold.getCoachType())
                .classCode(hold.getCoachType().getCode())
                .quotaCode(hold.getQuotaCode())
                .passengerCount(hold.getSeatCount())
                .policyVersion(hold.getPolicyVersion())
                .baseFare(FareService.minorToMajorDouble(hold.getBaseFareMinor()))
                .reservationFee(FareService.minorToMajorDouble(hold.getReservationFeeMinor()))
                .gst(FareService.minorToMajorDouble(hold.getGstMinor()))
                .totalAmount(FareService.minorToMajorDouble(hold.getTotalAmountMinor()))
                .baseFareMinor(hold.getBaseFareMinor())
                .reservationFeeMinor(hold.getReservationFeeMinor())
                .gstMinor(hold.getGstMinor())
                .totalAmountMinor(hold.getTotalAmountMinor())
                .quotedAt(hold.getCreatedAt())
                .validUntil(hold.getExpiresAt())
                .build();

        return BookingDto.HoldResponse.builder()
                .holdId(hold.getHoldId())
                .scheduleId(hold.getTrainSchedule().getId())
                .trainId(train.getId())
                .trainNumber(train.getTrainNumber())
                .trainName(train.getTrainName())
                .fromStationId(hold.getFromStation().getId())
                .fromStationCode(hold.getFromStation().getCode())
                .toStationId(hold.getToStation().getId())
                .toStationCode(hold.getToStation().getCode())
                .fromStopNumber(hold.getFromStopNumber())
                .toStopNumber(hold.getToStopNumber())
                .coachType(hold.getCoachType())
                .classCode(hold.getCoachType().getCode())
                .quotaCode(hold.getQuotaCode())
                .routeVersion(hold.getRouteVersion())
                .seatCount(hold.getSeatCount())
                .status(effectiveStatus)
                .expiresAt(hold.getExpiresAt())
                .remainingSeconds(remainingSeconds)
                .seats(seatDtos)
                .fareQuote(quote)
                .build();
    }

    private BookingDto.FareQuoteResponse buildQuoteResponse(
            TrainSchedule schedule,
            Train train,
            Station fromStation,
            Station toStation,
            CoachType coachType,
            QuotaCode quotaCode,
            int passengerCount,
            double distanceKm,
            FareService.FareBreakdown fare,
            Instant quotedAt,
            Instant validUntil) {
        return BookingDto.FareQuoteResponse.builder()
                .scheduleId(schedule.getId())
                .trainNumber(train.getTrainNumber())
                .fromStationCode(fromStation.getCode())
                .toStationCode(toStation.getCode())
                .coachType(coachType)
                .classCode(coachType.getCode())
                .quotaCode(quotaCode)
                .passengerCount(passengerCount)
                .distanceKm(distanceKm)
                .policyVersion(fare.getPolicyVersion())
                .baseFare(fare.getBaseFare())
                .reservationFee(fare.getReservationFee())
                .gst(fare.getGst())
                .totalAmount(fare.getTotalFare())
                .baseFareMinor(fare.getBaseFareMinor())
                .reservationFeeMinor(fare.getReservationFeeMinor())
                .gstMinor(fare.getGstMinor())
                .totalAmountMinor(fare.getTotalFareMinor())
                .quotedAt(quotedAt)
                .validUntil(validUntil)
                .build();
    }

    private void validateScheduleAndTrainOpen(TrainSchedule schedule, Train train) {
        if (train.getStatus() != TrainStatus.ACTIVE || schedule.getStatus() != TrainStatus.ACTIVE) {
            throw new BadRequestException("This train or dated schedule is not open for booking");
        }
        if (!Objects.equals(schedule.getRouteVersion(), train.getRouteVersion())) {
            throw new BadRequestException("Schedule route version is out of sync with the published train route");
        }
        if (!railwayTimeSupport.isTrainRunningOnOriginDate(train, schedule.getJourneyDate())) {
            throw new BadRequestException("Train #" + train.getTrainNumber() + " does not run on origin service date " + schedule.getJourneyDate());
        }
    }

    private void validateStationsActive(Station fromStation, Station toStation) {
        if (!Boolean.TRUE.equals(fromStation.getActive()) || !Boolean.TRUE.equals(toStation.getActive())) {
            throw new BadRequestException("Selected origin or destination station is inactive");
        }
    }

    private record SegmentContext(TrainStop fromStop, TrainStop toStop) {}

    private SegmentContext resolveAndValidateSegment(TrainSchedule schedule, Train train, Long fromStationId, Long toStationId) {
        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
        if (stops.size() < 2) {
            throw new BadRequestException("Train route has fewer than 2 stops");
        }
        TrainStop fromStop = stops.stream()
                .filter(s -> Objects.equals(s.getStation().getId(), fromStationId))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("Origin stop not on train route"));
        TrainStop toStop = stops.stream()
                .filter(s -> Objects.equals(s.getStation().getId(), toStationId))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("Destination stop not on train route"));
        if (fromStop.getStopNumber() >= toStop.getStopNumber()) {
            throw new BadRequestException("Origin stop must precede destination stop");
        }
        LocalDate boardingDate = railwayTimeSupport.resolveStopDate(schedule.getJourneyDate(), fromStop);
        Instant departureInstant = railwayTimeSupport.resolveDepartureInstant(schedule, fromStop);
        railwayTimeSupport.validateDepartureWithinBookingWindow(boardingDate, departureInstant);
        return new SegmentContext(fromStop, toStop);
    }

    private String resolveIdempotencyKey(String headerKey, String bodyKey) {
        String raw = (headerKey != null && !headerKey.isBlank()) ? headerKey.trim() : (bodyKey != null && !bodyKey.isBlank() ? bodyKey.trim() : null);
        if (raw != null && raw.length() > 128) {
            throw new BadRequestException("Idempotency-Key cannot exceed 128 characters");
        }
        return raw;
    }

    private String computeHoldFingerprint(BookingDto.CreateHoldRequest req) {
        List<Long> sortedSeats = req.getSeatIds() == null ? List.of() : req.getSeatIds().stream().filter(Objects::nonNull).sorted().toList();
        String canonical = String.format("%s|%s|%s|%s|%s|%s|%s",
                req.getScheduleId(), req.getFromStationId(), req.getToStationId(),
                req.getCoachType(), sortedSeats, req.getSeatCount(),
                req.getSeatPreference() == null ? "" : req.getSeatPreference().trim().toUpperCase());
        return sha256Hex(canonical);
    }

    private String serializeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency response", e);
        }
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
