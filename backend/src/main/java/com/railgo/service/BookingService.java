package com.railgo.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.dto.BookingDto;
import com.railgo.dto.PaymentDto;
import com.railgo.dto.TrainDto;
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

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class BookingService {

    public static final String OP_CONFIRM_BOOKING = "CONFIRM_BOOKING";
    public static final String OP_CANCEL_BOOKING = "CANCEL_BOOKING";

    private final BookingRepository bookingRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final StationRepository stationRepository;
    private final SeatRepository seatRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final BookingIdempotencyRecordRepository idempotencyRepository;
    private final BookingAuditEventRepository auditEventRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentOrderRepository paymentOrderRepository;
    private final RefundRepository refundRepository;
    private final AdminReconciliationExceptionRepository reconciliationExceptionRepository;
    private final UserRepository userRepository;
    private final FareService fareService;
    private final TrainStopRepository trainStopRepository;
    private final RailwayTimeSupport railwayTimeSupport;
    private final ReservationHoldService reservationHoldService;
    private final ReservationQueueService reservationQueueService;
    private final PaymentLifecycleService paymentLifecycleService;
    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final NotificationOutboxService notificationOutboxService;
    private final DeadlockRetryHelper deadlockRetryHelper;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;

    @Value("${app.booking.seat-lock-timeout-minutes:5}")
    private int seatLockTimeoutMinutes;

    @Value("${app.booking.max-passengers:6}")
    private int maxPassengers;

    @Value("${app.booking.cancellation-cutoff-minutes:30}")
    private long cancellationCutoffMinutes;

    @Value("${app.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    private static final SecureRandom RANDOM = new SecureRandom();

    public BookingService(
            BookingRepository bookingRepository,
            TrainScheduleRepository trainScheduleRepository,
            StationRepository stationRepository,
            SeatRepository seatRepository,
            SeatLegInventoryRepository seatLegInventoryRepository,
            ReservationHoldRepository reservationHoldRepository,
            BookingIdempotencyRecordRepository idempotencyRepository,
            BookingAuditEventRepository auditEventRepository,
            PaymentRepository paymentRepository,
            PaymentOrderRepository paymentOrderRepository,
            RefundRepository refundRepository,
            AdminReconciliationExceptionRepository reconciliationExceptionRepository,
            UserRepository userRepository,
            FareService fareService,
            TrainStopRepository trainStopRepository,
            RailwayTimeSupport railwayTimeSupport,
            ReservationHoldService reservationHoldService,
            ReservationQueueService reservationQueueService,
            PaymentLifecycleService paymentLifecycleService,
            PaymentGatewayRegistry paymentGatewayRegistry,
            NotificationOutboxService notificationOutboxService,
            DeadlockRetryHelper deadlockRetryHelper,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.bookingRepository = bookingRepository;
        this.trainScheduleRepository = trainScheduleRepository;
        this.stationRepository = stationRepository;
        this.seatRepository = seatRepository;
        this.seatLegInventoryRepository = seatLegInventoryRepository;
        this.reservationHoldRepository = reservationHoldRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.auditEventRepository = auditEventRepository;
        this.paymentRepository = paymentRepository;
        this.paymentOrderRepository = paymentOrderRepository;
        this.refundRepository = refundRepository;
        this.reconciliationExceptionRepository = reconciliationExceptionRepository;
        this.userRepository = userRepository;
        this.fareService = fareService;
        this.trainStopRepository = trainStopRepository;
        this.railwayTimeSupport = railwayTimeSupport;
        this.reservationHoldService = reservationHoldService;
        this.reservationQueueService = reservationQueueService;
        this.paymentLifecycleService = paymentLifecycleService;
        this.paymentGatewayRegistry = paymentGatewayRegistry;
        this.notificationOutboxService = notificationOutboxService;
        this.deadlockRetryHelper = deadlockRetryHelper;
        this.objectMapper = objectMapper;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Backward-compatible seat lock endpoint delegating directly to the canonical
     * ReservationHoldService so no check can ever be bypassed.
     */
    public TrainDto.LockSeatsResponse lockSeats(TrainDto.LockSeatsRequest request, Long userId) {
        if (request.getScheduleId() == null || request.getSeatIds() == null || request.getSeatIds().isEmpty()) {
            throw new BadRequestException("scheduleId and at least one seatId are required");
        }
        TrainSchedule schedule = trainScheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + request.getScheduleId()));
        Train train = schedule.getTrain();

        Long fromStationId = request.getFromStationId();
        Long toStationId = request.getToStationId();
        if (fromStationId == null || toStationId == null) {
            List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
            if (stops.size() < 2) {
                throw new BadRequestException("Train route has fewer than 2 stops");
            }
            fromStationId = stops.get(0).getStation().getId();
            toStationId = stops.get(stops.size() - 1).getStation().getId();
        }

        CoachType coachType = request.getCoachType();
        if (coachType == null) {
            Long firstSeatId = request.getSeatIds().stream().filter(Objects::nonNull).findFirst()
                    .orElseThrow(() -> new BadRequestException("At least one valid seatId is required"));
            Seat firstSeat = seatRepository.findById(firstSeatId)
                    .orElseThrow(() -> new BadRequestException("Seat not found: " + firstSeatId));
            if (!Objects.equals(firstSeat.getCoach().getTrain().getId(), train.getId())) {
                throw new BadRequestException("Seat " + firstSeatId + " does not belong to this train");
            }
            coachType = firstSeat.getCoach().getCoachType();
        }

        BookingDto.HoldResponse hold = reservationHoldService.createHold(
                BookingDto.CreateHoldRequest.builder()
                        .scheduleId(schedule.getId())
                        .fromStationId(fromStationId)
                        .toStationId(toStationId)
                        .coachType(coachType)
                        .seatIds(request.getSeatIds())
                        .build(),
                userId,
                null
        );

        return TrainDto.LockSeatsResponse.builder()
                .success(true)
                .message("Seats held for " + seatLockTimeoutMinutes + " minutes")
                .holdId(hold.getHoldId())
                .expiresAt(hold.getExpiresAt())
                .lockedSeatIds(hold.getSeats().stream().map(BookingDto.HoldItemResponse::getSeatId).toList())
                .lockDurationSeconds((int) hold.getRemainingSeconds())
                .fareQuote(hold.getFareQuote())
                .build();
    }

    public BookingDto.BookingResponse createBooking(BookingDto.CreateBookingRequest request, Long userId) {
        return createBooking(request, userId, null);
    }

    public BookingDto.BookingResponse createBooking(
            BookingDto.CreateBookingRequest request,
            Long userId,
            String headerIdempotencyKey) {

        validatePassengerPayload(request);
        String idemKey = resolveIdempotencyKey(headerIdempotencyKey, request.getIdempotencyKey());
        String fingerprint = computeBookingFingerprint(request);

        if (idemKey != null) {
            Optional<BookingIdempotencyRecord> existing = idempotencyRepository
                    .findByActorUserIdAndOperationAndIdempotencyKey(userId, OP_CONFIRM_BOOKING, idemKey);
            if (existing.isPresent()) {
                BookingDto.BookingResponse replayed = resolveIdempotentBookingReplay(existing.get(), fingerprint);
                if (replayed.getStatus() == BookingStatus.PENDING && replayed.getPaymentOrder() == null) {
                    PaymentDto.PaymentOrderResponse orderResp = paymentLifecycleService
                            .createOrGetOrderForBooking(replayed.getPnr(), request.getPaymentMethod(), userId);
                    replayed.setPaymentOrder(orderResp);
                }
                return replayed;
            }
        }

        BookingDto.BookingResponse created;
        try {
            created = deadlockRetryHelper.executeWithDeadlockRetry(() ->
                    requiresNewTx.execute(txStatus -> createBookingInternal(request, userId, idemKey, fingerprint))
            );
        } catch (HoldExpiredInternalException expiredEx) {
            if (expiredEx.holdEntityId != null) {
                reservationHoldService.markHoldExpiredInNewTx(expiredEx.holdEntityId);
            }
            throw new ConflictException("Reservation hold has expired. Please select seats again.");
        } catch (DataIntegrityViolationException | ConflictException | SeatUnavailableException ex) {
            // Re-check outside the rolled-back REPEATABLE_READ snapshot so concurrent idempotent retries always converge
            if (idemKey != null) {
                Optional<BookingIdempotencyRecord> winner = idempotencyRepository
                        .findByActorUserIdAndOperationAndIdempotencyKey(userId, OP_CONFIRM_BOOKING, idemKey);
                if (winner.isPresent()) {
                    BookingDto.BookingResponse replayed = resolveIdempotentBookingReplay(winner.get(), fingerprint);
                    if (replayed.getStatus() == BookingStatus.PENDING && replayed.getPaymentOrder() == null) {
                        PaymentDto.PaymentOrderResponse orderResp = paymentLifecycleService
                                .createOrGetOrderForBooking(replayed.getPnr(), request.getPaymentMethod(), userId);
                        replayed.setPaymentOrder(orderResp);
                    }
                    return replayed;
                }
            }
            throw ex;
        }

        // Create authoritative PaymentOrder outside DB row lock transactions
        PaymentDto.PaymentOrderResponse orderResp = paymentLifecycleService
                .createOrGetOrderForBooking(created.getPnr(), request.getPaymentMethod(), userId);
        created.setPaymentOrder(orderResp);
        return created;
    }

    private BookingDto.BookingResponse createBookingInternal(
            BookingDto.CreateBookingRequest request,
            Long userId,
            String idemKey,
            String fingerprint) {

        if (idemKey != null) {
            Optional<BookingIdempotencyRecord> existing = idempotencyRepository
                    .findByActorUserIdAndOperationAndIdempotencyKey(userId, OP_CONFIRM_BOOKING, idemKey);
            if (existing.isPresent()) {
                return resolveIdempotentBookingReplay(existing.get(), fingerprint);
            }
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        TrainSchedule schedule = trainScheduleRepository.findWithLockById(request.getScheduleId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + request.getScheduleId()));

        Train train = schedule.getTrain();
        validateScheduleAndTrainOpen(schedule, train);

        Station fromStation = stationRepository.findById(request.getFromStationId())
                .orElseThrow(() -> new ResourceNotFoundException("From station not found with id: " + request.getFromStationId()));
        Station toStation = stationRepository.findById(request.getToStationId())
                .orElseThrow(() -> new ResourceNotFoundException("To station not found with id: " + request.getToStationId()));

        if (!Boolean.TRUE.equals(fromStation.getActive()) || !Boolean.TRUE.equals(toStation.getActive())) {
            throw new BadRequestException("Selected origin or destination station is inactive");
        }

        StopSegment segment = resolveAndValidateSegment(schedule, train, fromStation.getId(), toStation.getId());
        TrainStop fromStop = segment.fromStop();
        TrainStop toStop = segment.toStop();
        int fromSeq = fromStop.getStopNumber();
        int toSeq = toStop.getStopNumber();
        int requiredLegs = toSeq - fromSeq;

        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();

        QuotaCode effectiveQuota = request.getQuotaCode() != null ? request.getQuotaCode() : QuotaCode.GENERAL;
        List<String> paxGenders = request.getPassengers().stream().map(BookingDto.PassengerRequest::getGender).toList();
        List<Integer> paxAges = request.getPassengers().stream().map(BookingDto.PassengerRequest::getAge).toList();
        reservationQueueService.validateQuotaRulesBeforeAllocation(
                schedule, request.getCoachType(), effectiveQuota, request.getPassengers(), paxGenders, paxAges, nowInstant);

        ReservationHold lockedHold = null;
        List<Seat> allocatedSeatsForPassengers;
        List<SeatLegInventory> legsToConfirm = new ArrayList<>();
        ReservationQueueService.QuotaAvailabilitySnapshot queueSnapshot = null;
        long baseFareMinor;
        long reservationFeeMinor;
        long gstMinor;
        long totalAmountMinor;
        String policyVersion;

        if (request.getHoldId() != null && !request.getHoldId().isBlank()) {
            String requestedHoldId = request.getHoldId().trim();
            lockedHold = reservationHoldRepository.findWithLockByHoldId(requestedHoldId)
                    .orElseThrow(() -> new ResourceNotFoundException("Reservation hold not found: " + requestedHoldId));

            if (!Objects.equals(lockedHold.getOwnerUserId(), userId)) {
                throw new ResourceNotFoundException("Reservation hold not found: " + requestedHoldId);
            }
            if (lockedHold.getStatus() == HoldStatus.RELEASED) {
                throw new ConflictException("Reservation hold was already released. Please select seats again.");
            }
            if (lockedHold.getStatus() == HoldStatus.CONFIRMED) {
                throw new ConflictException("Reservation hold has already been confirmed.");
            }
            if (lockedHold.getStatus() == HoldStatus.EXPIRED) {
                throw new ConflictException("Reservation hold has expired. Please select seats again.");
            }
            if (!lockedHold.getExpiresAt().isAfter(nowInstant)) {
                throw new HoldExpiredInternalException(lockedHold.getId());
            }

            if (!Objects.equals(lockedHold.getTrainSchedule().getId(), schedule.getId())
                    || !Objects.equals(lockedHold.getFromStation().getId(), fromStation.getId())
                    || !Objects.equals(lockedHold.getToStation().getId(), toStation.getId())
                    || lockedHold.getCoachType() != request.getCoachType()
                    || !Objects.equals(lockedHold.getRouteVersion(), train.getRouteVersion())) {
                throw new BadRequestException("Booking request does not match the held schedule, segment, class, or route version");
            }
            if (request.getQuotaCode() != null && request.getQuotaCode() != lockedHold.getQuotaCode()) {
                throw new BadRequestException("Booking quota does not match the reservation hold quota (" + lockedHold.getQuotaCode() + ")");
            }
            effectiveQuota = lockedHold.getQuotaCode() != null ? lockedHold.getQuotaCode() : QuotaCode.GENERAL;
            if (request.getPassengers().size() != lockedHold.getSeatCount()) {
                throw new BadRequestException("Passenger count (" + request.getPassengers().size()
                        + ") must match held seat count (" + lockedHold.getSeatCount() + ")");
            }

            Map<Long, Seat> heldSeatById = new LinkedHashMap<>();
            for (ReservationHoldItem item : lockedHold.getItems()) {
                heldSeatById.put(item.getSeat().getId(), item.getSeat());
            }
            List<Long> sortedHoldSeatIds = heldSeatById.keySet().stream().sorted().toList();

            List<SeatLegInventory> holdLegs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                    schedule, sortedHoldSeatIds, fromSeq, toSeq);
            if (holdLegs.size() != sortedHoldSeatIds.size() * requiredLegs) {
                throw new BadRequestException("Incomplete leg inventory for held seats");
            }
            for (SeatLegInventory leg : holdLegs) {
                if (leg.getStatus() != SeatLegStatus.HELD || !Objects.equals(leg.getHoldId(), lockedHold.getHoldId())) {
                    throw new SeatUnavailableException("Held seat inventory state changed; please create a new hold");
                }
            }
            legsToConfirm.addAll(holdLegs);

            // Match explicit passenger seatIds (if sent) against held seats without duplicates
            List<Seat> orderedHoldSeats = lockedHold.getItems().stream()
                    .sorted(Comparator.comparing(ReservationHoldItem::getCoachNumber).thenComparingInt(ReservationHoldItem::getSeatNumber))
                    .map(ReservationHoldItem::getSeat)
                    .toList();
            Set<Long> usedHoldSeats = new HashSet<>();
            allocatedSeatsForPassengers = new ArrayList<>();
            int holdIdx = 0;

            for (BookingDto.PassengerRequest pReq : request.getPassengers()) {
                if (pReq.getSeatId() != null) {
                    Seat match = heldSeatById.get(pReq.getSeatId());
                    if (match == null) {
                        throw new BadRequestException("Requested seatId " + pReq.getSeatId() + " is not part of hold " + requestedHoldId);
                    }
                    if (!usedHoldSeats.add(match.getId())) {
                        throw new BadRequestException("Duplicate seat assignment in booking request");
                    }
                    allocatedSeatsForPassengers.add(match);
                } else {
                    while (holdIdx < orderedHoldSeats.size() && usedHoldSeats.contains(orderedHoldSeats.get(holdIdx).getId())) {
                        holdIdx++;
                    }
                    if (holdIdx >= orderedHoldSeats.size()) {
                        throw new IllegalStateException("Unable to map passenger to held seat");
                    }
                    Seat assigned = orderedHoldSeats.get(holdIdx++);
                    usedHoldSeats.add(assigned.getId());
                    allocatedSeatsForPassengers.add(assigned);
                }
            }

            baseFareMinor = lockedHold.getBaseFareMinor();
            reservationFeeMinor = lockedHold.getReservationFeeMinor();
            gstMinor = lockedHold.getGstMinor();
            totalAmountMinor = lockedHold.getTotalAmountMinor();
            policyVersion = lockedHold.getPolicyVersion();

        } else {
            queueSnapshot = reservationQueueService.computeSegmentAvailability(
                    schedule, train, request.getCoachType(), effectiveQuota, fromSeq, toSeq, nowInstant, nowLocal);

            double distanceKm = Math.abs(toStop.getDistanceFromSourceKm() - fromStop.getDistanceFromSourceKm());
            FareService.FareBreakdown fare = fareService.calculateFare(
                    distanceKm, request.getCoachType(), request.getPassengers().size(),
                    effectiveQuota, queueSnapshot.tatkalFeeRate());
            baseFareMinor = fare.getBaseFareMinor();
            reservationFeeMinor = fare.getReservationFeeMinor();
            gstMinor = fare.getGstMinor();
            totalAmountMinor = fare.getTotalFareMinor();
            policyVersion = fare.getPolicyVersion();

            List<Long> explicitSeatIds = request.getPassengers().stream()
                    .map(BookingDto.PassengerRequest::getSeatId)
                    .filter(Objects::nonNull)
                    .toList();
            Set<Long> uniqueExplicitIds = new HashSet<>(explicitSeatIds);
            if (uniqueExplicitIds.size() != explicitSeatIds.size()) {
                throw new BadRequestException("Duplicate seat selections are not allowed within the same booking");
            }

            if (!explicitSeatIds.isEmpty() && queueSnapshot.availableCnfSeats() < explicitSeatIds.size()) {
                throw new SeatUnavailableException("Insufficient confirmed seat quota (" + queueSnapshot.availableCnfSeats()
                        + " remaining) under " + effectiveQuota.getDisplayName());
            }

            Map<Long, Seat> seatById = new HashMap<>();
            Map<Long, List<SeatLegInventory>> lockedLegsBySeatId = new HashMap<>();

            if (!explicitSeatIds.isEmpty()) {
                List<Long> sortedIds = uniqueExplicitIds.stream().sorted().toList();
                List<Seat> seats = seatRepository.findAllById(sortedIds);
                if (seats.size() != sortedIds.size()) {
                    throw new ResourceNotFoundException("One or more requested seats do not exist");
                }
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

                List<SeatLegInventory> explicitLegs = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                        schedule, sortedIds, fromSeq, toSeq);
                Map<Long, List<SeatLegInventory>> grouped = explicitLegs.stream()
                        .collect(Collectors.groupingBy(sli -> sli.getSeat().getId()));

                for (Long sid : sortedIds) {
                    Seat s = seatById.get(sid);
                    List<SeatLegInventory> sLegs = grouped.getOrDefault(sid, List.of());
                    if (sLegs.size() != requiredLegs) {
                        throw new BadRequestException("Incomplete leg inventory for seat " + s.getCoach().getCoachNumber() + "-" + s.getSeatNumber());
                    }
                    for (SeatLegInventory leg : sLegs) {
                        if (leg.getStatus() == SeatLegStatus.BOOKED) {
                            throw new SeatUnavailableException("Seat " + s.getSeatNumber() + " in coach " + s.getCoach().getCoachNumber() + " is already booked on this segment");
                        }
                        if (leg.getStatus() == SeatLegStatus.HELD
                                && leg.getLockedUntil() != null
                                && leg.getLockedUntil().isAfter(nowLocal)
                                && (!Objects.equals(leg.getLockedByUserId(), userId) || leg.getHoldId() != null)) {
                            throw new SeatUnavailableException("Seat " + s.getCoach().getCoachNumber() + "-" + s.getSeatNumber()
                                    + " is held by an active reservation hold. Provide matching holdId or pick another seat.");
                        }
                    }
                    lockedLegsBySeatId.put(sid, sLegs);
                }
            }

            List<Long> candidateAutoSeatIds = null;
            int autoCursor = 0;
            Set<Long> claimedSeatIdsInTx = new HashSet<>(uniqueExplicitIds);
            allocatedSeatsForPassengers = new ArrayList<>();
            long quotaAutoHeadroom = Math.max(0L, queueSnapshot.availableCnfSeats() - uniqueExplicitIds.size());
            long autoAllocatedSoFar = 0L;
            int queuedPassengersPlanned = 0;

            for (BookingDto.PassengerRequest pReq : request.getPassengers()) {
                if (pReq.getSeatId() != null) {
                    allocatedSeatsForPassengers.add(seatById.get(pReq.getSeatId()));
                    legsToConfirm.addAll(lockedLegsBySeatId.get(pReq.getSeatId()));
                } else {
                    Seat chosen = null;
                    List<SeatLegInventory> chosenLegs = null;

                    if (autoAllocatedSoFar < quotaAutoHeadroom) {
                        if (candidateAutoSeatIds == null) {
                            candidateAutoSeatIds = seatLegInventoryRepository.findAvailableSeatIdsAcrossLegs(
                                    schedule, train, request.getCoachType(), fromSeq, toSeq, requiredLegs, nowLocal);
                        }
                        while (autoCursor < candidateAutoSeatIds.size()) {
                            Long candSeatId = candidateAutoSeatIds.get(autoCursor++);
                            if (claimedSeatIdsInTx.contains(candSeatId)) {
                                continue;
                            }
                            Seat candSeat = seatRepository.findById(candSeatId).orElse(null);
                            if (candSeat == null) {
                                continue;
                            }
                            List<SeatLegInventory> candLegs = seatLegInventoryRepository.findWithLockByScheduleAndSeatAndLegRange(
                                    schedule, candSeat, fromSeq, toSeq);
                            if (candLegs.size() == requiredLegs && candLegs.stream().allMatch(leg ->
                                    leg.getStatus() == SeatLegStatus.AVAILABLE
                                            || (leg.getStatus() == SeatLegStatus.HELD
                                            && (leg.getLockedUntil() == null || !leg.getLockedUntil().isAfter(nowLocal))))) {
                                chosen = candSeat;
                                chosenLegs = candLegs;
                                claimedSeatIdsInTx.add(candSeatId);
                                autoAllocatedSoFar++;
                                break;
                            }
                        }
                    }

                    if (chosen != null && chosenLegs != null) {
                        allocatedSeatsForPassengers.add(chosen);
                        legsToConfirm.addAll(chosenLegs);
                    } else if (queueSnapshot.hasConfiguredQuotas()
                            && !Boolean.FALSE.equals(request.getAllowQueueBooking())
                            && (queueSnapshot.racAvailable() + queueSnapshot.waitlistAvailable() > queuedPassengersPlanned)) {
                        // Admit passenger into real RAC / WL queue (activated on payment capture)
                        allocatedSeatsForPassengers.add(null);
                        queuedPassengersPlanned++;
                    } else {
                        throw new SeatUnavailableException("No seats or queue capacity available across segments in class "
                                + request.getCoachType().getDisplayName() + " (" + effectiveQuota.getDisplayName() + ")");
                    }
                }
            }
        }

        String pnr = generateUniquePnr();

        List<Seat> cnfAllocatedSeats = allocatedSeatsForPassengers.stream().filter(Objects::nonNull).toList();
        // Ensure every PENDING booking with CNF seats has an authoritative ReservationHold backing its HELD legs
        if (lockedHold == null && !cnfAllocatedSeats.isEmpty()) {
            Instant holdExpiresAt = nowInstant.plusSeconds(seatLockTimeoutMinutes * 60L);
            String generatedHoldId = "HLD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
            lockedHold = ReservationHold.builder()
                    .holdId(generatedHoldId)
                    .ownerUserId(userId)
                    .trainSchedule(schedule)
                    .fromStation(fromStation)
                    .toStation(toStation)
                    .fromStopNumber(fromSeq)
                    .toStopNumber(toSeq)
                    .coachType(request.getCoachType())
                    .quotaCode(effectiveQuota)
                    .routeVersion(train.getRouteVersion())
                    .seatCount(cnfAllocatedSeats.size())
                    .status(HoldStatus.ACTIVE)
                    .expiresAt(holdExpiresAt)
                    .policyVersion(policyVersion)
                    .baseFareMinor(baseFareMinor)
                    .reservationFeeMinor(reservationFeeMinor)
                    .gstMinor(gstMinor)
                    .totalAmountMinor(totalAmountMinor)
                    .createdAt(nowInstant)
                    .updatedAt(nowInstant)
                    .build();

            List<ReservationHoldItem> items = new ArrayList<>();
            for (Seat s : cnfAllocatedSeats) {
                items.add(ReservationHoldItem.builder()
                        .reservationHold(lockedHold)
                        .seat(s)
                        .coachNumber(s.getCoach().getCoachNumber())
                        .seatNumber(s.getSeatNumber())
                        .seatType(s.getSeatType())
                        .build());
            }
            lockedHold.setItems(items);
            lockedHold = reservationHoldRepository.saveAndFlush(lockedHold);

            LocalDateTime heldUntilLocal = LocalDateTime.ofInstant(holdExpiresAt, railwayTimeSupport.railwayZone());
            for (SeatLegInventory leg : legsToConfirm) {
                leg.setStatus(SeatLegStatus.HELD);
                leg.setBooking(null);
                leg.setHoldId(lockedHold.getHoldId());
                leg.setLockedUntil(heldUntilLocal);
                leg.setLockedByUserId(userId);
            }
            seatLegInventoryRepository.saveAll(legsToConfirm);
        }

        Booking booking = Booking.builder()
                .pnr(pnr)
                .user(user)
                .trainSchedule(schedule)
                .fromStation(fromStation)
                .toStation(toStation)
                .coachType(request.getCoachType())
                .quotaCode(effectiveQuota)
                .journeyDate(schedule.getJourneyDate())
                .boardingDate(segment.boardingDate())
                .arrivalDate(segment.arrivalDate())
                .fromStopNumber(fromSeq)
                .toStopNumber(toSeq)
                .departureInstant(segment.departureInstant())
                .arrivalInstant(segment.arrivalInstant())
                .bookingDate(nowLocal)
                .status(BookingStatus.PENDING)
                .baseFare(FareService.minorToMajorDouble(baseFareMinor))
                .reservationFee(FareService.minorToMajorDouble(reservationFeeMinor))
                .gst(FareService.minorToMajorDouble(gstMinor))
                .totalAmount(FareService.minorToMajorDouble(totalAmountMinor))
                .baseFareMinor(baseFareMinor)
                .reservationFeeMinor(reservationFeeMinor)
                .gstMinor(gstMinor)
                .totalAmountMinor(totalAmountMinor)
                .farePolicyVersion(policyVersion)
                .holdId(lockedHold != null ? lockedHold.getHoldId() : null)
                .snapshotTrainNumber(train.getTrainNumber())
                .snapshotTrainName(train.getTrainName())
                .snapshotFromStationCode(fromStation.getCode())
                .snapshotFromStationName(fromStation.getName())
                .snapshotToStationCode(toStation.getCode())
                .snapshotToStationName(toStation.getName())
                .snapshotDepartureTime(fromStop.getDepartureTime())
                .snapshotArrivalTime(toStop.getArrivalTime())
                .snapshotRouteVersion(train.getRouteVersion())
                .build();

        List<Passenger> passengers = new ArrayList<>();
        List<Integer> queuedIndices = new ArrayList<>();
        for (int i = 0; i < request.getPassengers().size(); i++) {
            BookingDto.PassengerRequest pReq = request.getPassengers().get(i);
            Seat allocatedSeat = allocatedSeatsForPassengers.get(i);
            Passenger.PassengerBuilder pb = Passenger.builder()
                    .booking(booking)
                    .name(pReq.getName().trim())
                    .age(pReq.getAge())
                    .gender(pReq.getGender().trim().toUpperCase())
                    .seatPreference(pReq.getSeatPreference())
                    .quotaCode(effectiveQuota)
                    .status(BookingStatus.PENDING)
                    .reservationStatus(ReservationStatus.PENDING_PAYMENT);
            if (allocatedSeat != null) {
                pb.allocatedCoach(allocatedSeat.getCoach().getCoachNumber())
                  .allocatedSeatNumber(allocatedSeat.getSeatNumber())
                  .allocatedSeatType(allocatedSeat.getSeatType())
                  .seatId(allocatedSeat.getId());
            } else {
                queuedIndices.add(i);
            }
            passengers.add(pb.build());
        }

        booking.setPassengers(passengers);
        Booking savedBooking = bookingRepository.saveAndFlush(booking);

        if (!queuedIndices.isEmpty() && queueSnapshot != null) {
            int racRem = queueSnapshot.racAvailable();
            int prelimRacPos = queueSnapshot.nextRacPosition();
            int prelimWlPos = queueSnapshot.nextWaitlistPosition();
            for (Integer idx : queuedIndices) {
                Passenger qp = savedBooking.getPassengers().get(idx);
                QueueEntryType qType = racRem > 0 ? QueueEntryType.RAC : QueueEntryType.WL;
                int pos = qType == QueueEntryType.RAC ? prelimRacPos++ : prelimWlPos++;
                if (qType == QueueEntryType.RAC) racRem--;
                reservationQueueService.createPendingQueueEntry(savedBooking, qp, pos, qType, nowInstant);
            }
        }

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(userId)
                .entityType("BOOKING")
                .entityRef(pnr)
                .fromState(null)
                .toState(BookingStatus.PENDING.name())
                .summary("Created PENDING booking PNR " + pnr + " quota=" + effectiveQuota
                        + (lockedHold != null ? " under hold " + lockedHold.getHoldId() : " (queued)")
                        + " for " + passengers.size() + " pax (" + cnfAllocatedSeats.size() + " CNF, "
                        + queuedIndices.size() + " QUEUED), minorAmount=" + totalAmountMinor)
                .createdAt(nowInstant)
                .build());

        BookingDto.BookingResponse response = mapBookingToResponse(
                savedBooking, fromStop.getDepartureTime(), toStop.getArrivalTime(), null, null, List.of());

        if (idemKey != null) {
            idempotencyRepository.saveAndFlush(BookingIdempotencyRecord.builder()
                    .actorUserId(userId)
                    .operation(OP_CONFIRM_BOOKING)
                    .idempotencyKey(idemKey)
                    .requestFingerprint(fingerprint)
                    .responseStatus(200)
                    .responseBody(serializeJson(response))
                    .resourceId(pnr)
                    .createdAt(nowInstant)
                    .build());
        }

        return response;
    }

    @Transactional(readOnly = true)
    public BookingDto.BookingResponse getUserBookingByPnr(String pnr, Long userId) {
        Booking booking = bookingRepository.findByPnrAndUserId(pnr, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        return toBookingResponse(booking);
    }

    @Transactional(readOnly = true)
    public List<BookingDto.BookingResponse> getAllBookingsForAdmin() {
        return bookingRepository.findAllByOrderByBookingDateDesc().stream()
                .map(this::toBookingResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public BookingDto.BookingResponse getAdminBookingByPnr(String pnr) {
        Booking booking = bookingRepository.findByPnr(pnr)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        return toBookingResponse(booking);
    }

    private BookingDto.BookingResponse toBookingResponse(Booking booking) {
        String depTime = booking.getSnapshotDepartureTime();
        String arrTime = booking.getSnapshotArrivalTime();
        if (depTime == null || arrTime == null) {
            TrainStop fromStop = trainStopRepository.findByTrainAndStation(booking.getTrainSchedule().getTrain(), booking.getFromStation()).orElse(null);
            TrainStop toStop = trainStopRepository.findByTrainAndStation(booking.getTrainSchedule().getTrain(), booking.getToStation()).orElse(null);
            if (depTime == null) {
                depTime = fromStop != null ? fromStop.getDepartureTime() : booking.getTrainSchedule().getTrain().getDepartureTime();
            }
            if (arrTime == null) {
                arrTime = toStop != null ? toStop.getArrivalTime() : booking.getTrainSchedule().getTrain().getArrivalTime();
            }
        }
        List<Payment> payments = paymentRepository.findByBooking(booking);
        Payment latestPayment = payments.isEmpty() ? null : payments.get(payments.size() - 1);
        List<PaymentOrder> orders = paymentOrderRepository.findByBookingOrderByCreatedAtDesc(booking);
        PaymentOrder latestOrder = orders.isEmpty() ? null : orders.get(0);
        List<Refund> refunds = refundRepository.findByBookingOrderByCreatedAtDesc(booking);

        return mapBookingToResponse(booking, depTime, arrTime, latestPayment, latestOrder, refunds);
    }

    @Transactional(readOnly = true)
    public List<BookingDto.BookingResponse> getUserBookings(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        List<Booking> bookings = bookingRepository.findByUserOrderByBookingDateDesc(user);
        return bookings.stream()
                .map(this::toBookingResponse)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public BookingDto.TripPageResponse getUserBookingsPaged(
            Long userId,
            String tab,
            String query,
            int page,
            int size) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        List<BookingDto.BookingResponse> allResponses = bookingRepository.findByUserOrderByBookingDateDesc(user).stream()
                .map(this::toBookingResponse)
                .toList();

        String normalizedQuery = query == null ? "" : query.trim().toLowerCase();
        List<BookingDto.BookingResponse> searchMatched = normalizedQuery.isEmpty()
                ? allResponses
                : allResponses.stream().filter(b -> matchesTripQuery(b, normalizedQuery)).toList();

        long upcomingCount = searchMatched.stream().filter(b -> "UPCOMING".equals(b.getTripCategory())).count();
        long completedCount = searchMatched.stream().filter(b -> "COMPLETED".equals(b.getTripCategory())).count();
        long pendingCount = searchMatched.stream().filter(b -> "PENDING".equals(b.getTripCategory())).count();
        long cancelledCount = searchMatched.stream().filter(b -> "CANCELLED".equals(b.getTripCategory())).count();
        long allCount = searchMatched.size();

        String normalizedTab = tab == null ? "ALL" : tab.trim().toUpperCase();
        List<BookingDto.BookingResponse> filtered = "ALL".equals(normalizedTab)
                ? searchMatched
                : searchMatched.stream().filter(b -> normalizedTab.equals(b.getTripCategory())).toList();

        int boundedSize = Math.max(1, Math.min(size, 50));
        int boundedPage = Math.max(0, page);
        int fromIndex = Math.min(boundedPage * boundedSize, filtered.size());
        int toIndex = Math.min(fromIndex + boundedSize, filtered.size());
        int totalPages = filtered.isEmpty() ? 0 : (int) Math.ceil((double) filtered.size() / boundedSize);

        return BookingDto.TripPageResponse.builder()
                .items(filtered.subList(fromIndex, toIndex))
                .page(boundedPage)
                .size(boundedSize)
                .totalElements(filtered.size())
                .totalPages(totalPages)
                .allCount(allCount)
                .upcomingCount(upcomingCount)
                .completedCount(completedCount)
                .pendingCount(pendingCount)
                .cancelledCount(cancelledCount)
                .build();
    }

    @Transactional
    public BookingDto.TicketVerificationResponse verifyTicketToken(String rawToken, Long actorUserId) {
        String sanitizedToken = rawToken == null ? "" : rawToken.trim();
        String tokenRef = sanitizedToken.isEmpty()
                ? "EMPTY"
                : sanitizedToken.substring(0, Math.min(12, sanitizedToken.length()));

        if (sanitizedToken.isEmpty()) {
            auditEventRepository.save(BookingAuditEvent.builder()
                    .actorUserId(actorUserId != null ? actorUserId : 0L)
                    .entityType("TICKET_VERIFY")
                    .entityRef(tokenRef)
                    .fromState("VERIFY")
                    .toState("INVALID")
                    .summary("Empty verification token rejected")
                    .createdAt(railwayTimeSupport.nowInstant())
                    .build());
            return BookingDto.TicketVerificationResponse.builder()
                    .valid(false)
                    .note("Verification token is missing")
                    .build();
        }

        Optional<Booking> matched = bookingRepository.findByVerificationToken(sanitizedToken);
        if (matched.isEmpty()) {
            auditEventRepository.save(BookingAuditEvent.builder()
                    .actorUserId(actorUserId != null ? actorUserId : 0L)
                    .entityType("TICKET_VERIFY")
                    .entityRef(tokenRef)
                    .fromState("VERIFY")
                    .toState("INVALID")
                    .summary("Unrecognized ticket verification token lookup")
                    .createdAt(railwayTimeSupport.nowInstant())
                    .build());
            return BookingDto.TicketVerificationResponse.builder()
                    .valid(false)
                    .note("Verification token not recognized")
                    .build();
        }

        Booking b = matched.get();
        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(actorUserId != null ? actorUserId : 0L)
                .entityType("TICKET_VERIFY")
                .entityRef(b.getPnr())
                .fromState("VERIFY")
                .toState(b.getStatus().name())
                .summary("Ticket QR verification lookup for PNR " + b.getPnr())
                .createdAt(railwayTimeSupport.nowInstant())
                .build());

        List<String> allocationStatuses = b.getPassengers().stream()
                .map(p -> {
                    ReservationStatus res = p.getReservationStatus() != null ? p.getReservationStatus() : ReservationStatus.CNF;
                    if (p.getStatus() == BookingStatus.CANCELLED) return "CANCELLED";
                    if (p.getAllocatedCoach() != null && p.getAllocatedSeatNumber() != null) {
                        return res.name() + " " + p.getAllocatedCoach() + "-" + p.getAllocatedSeatNumber();
                    }
                    if (p.getCurrentQueuePosition() != null) {
                        return res.name() + " " + p.getCurrentQueuePosition();
                    }
                    return res.name();
                })
                .toList();

        return BookingDto.TicketVerificationResponse.builder()
                .valid(true)
                .status(b.getStatus())
                .pnr(b.getPnr())
                .trainNumber(b.getSnapshotTrainNumber() != null ? b.getSnapshotTrainNumber() : b.getTrainSchedule().getTrain().getTrainNumber())
                .trainName(b.getSnapshotTrainName() != null ? b.getSnapshotTrainName() : b.getTrainSchedule().getTrain().getTrainName())
                .fromStationCode(b.getSnapshotFromStationCode() != null ? b.getSnapshotFromStationCode() : b.getFromStation().getCode())
                .toStationCode(b.getSnapshotToStationCode() != null ? b.getSnapshotToStationCode() : b.getToStation().getCode())
                .boardingDate(b.getBoardingDate() != null ? b.getBoardingDate() : b.getJourneyDate())
                .arrivalDate(b.getArrivalDate() != null ? b.getArrivalDate() : (b.getBoardingDate() != null ? b.getBoardingDate() : b.getJourneyDate()))
                .classCode(b.getCoachType().getCode())
                .quotaCode(b.getQuotaCode() != null ? b.getQuotaCode() : QuotaCode.GENERAL)
                .passengerCount(b.getPassengers() != null ? b.getPassengers().size() : 0)
                .allocationStatuses(allocationStatuses)
                .note("Demo verification summary (no passenger PII exposed)")
                .build();
    }

    private boolean matchesTripQuery(BookingDto.BookingResponse b, String q) {
        return containsIgnoreCase(b.getPnr(), q)
                || containsIgnoreCase(b.getTrainNumber(), q)
                || containsIgnoreCase(b.getTrainName(), q)
                || containsIgnoreCase(b.getFromStationCode(), q)
                || containsIgnoreCase(b.getFromStationName(), q)
                || containsIgnoreCase(b.getToStationCode(), q)
                || containsIgnoreCase(b.getToStationName(), q);
    }

    private boolean containsIgnoreCase(String value, String lowerQuery) {
        return value != null && value.toLowerCase().contains(lowerQuery);
    }

    @Transactional(readOnly = true)
    public BookingDto.CancellationPreviewResponse previewCancellation(String pnr, List<Long> passengerIds, Long userId) {
        Booking booking = bookingRepository.findByPnrAndUserId(pnr, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));

        Instant nowInstant = railwayTimeSupport.nowInstant();
        CancellationQuote quote = computeCancellationQuote(booking, passengerIds, true, false, nowInstant);

        List<BookingDto.PassengerResponse> eligiblePax = quote.activePassengers().stream()
                .map(this::toPassengerResponse)
                .toList();

        return BookingDto.CancellationPreviewResponse.builder()
                .pnr(booking.getPnr())
                .bookingStatus(booking.getStatus())
                .eligible(quote.eligible())
                .eligibilityReason(quote.eligibilityReason())
                .policyVersion(booking.getFarePolicyVersion() != null ? booking.getFarePolicyVersion() : fareService.getFarePolicyVersion())
                .fullCancellation(quote.fullCancellation())
                .activePassengerCount(quote.activePassengers().size())
                .selectedPassengerCount(quote.selectedPassengers().size())
                .capturedTotalMinor(quote.capturedTotalMinor())
                .capturedTotal(FareService.minorToMajorDouble(quote.capturedTotalMinor()))
                .alreadyRefundedMinor(quote.alreadyRefundedMinor())
                .alreadyRefunded(FareService.minorToMajorDouble(quote.alreadyRefundedMinor()))
                .cancellationFeeMinor(quote.feeMinor())
                .cancellationFee(FareService.minorToMajorDouble(quote.feeMinor()))
                .refundAmountMinor(quote.refundMinor())
                .refundAmount(FareService.minorToMajorDouble(quote.refundMinor()))
                .departureInstant(quote.departureInstant())
                .cancellationCutoffAt(quote.cutoffInstant())
                .eligiblePassengers(eligiblePax)
                .build();
    }

    public BookingDto.CancelBookingResponse cancelUserBooking(String pnr, Long userId) {
        return cancelUserBooking(pnr, null, null, userId);
    }

    public BookingDto.CancelBookingResponse cancelUserBooking(
            String pnr,
            BookingDto.CancelBookingRequest request,
            String headerIdempotencyKey,
            Long userId) {
        return executeCancellationWithExternalRefund(pnr, request, headerIdempotencyKey, userId, false, false, false);
    }

    public BookingDto.CancelBookingResponse cancelBookingAsAdmin(String pnr, Long adminUserId) {
        return cancelBookingAsAdmin(pnr, null, adminUserId);
    }

    public BookingDto.CancelBookingResponse cancelBookingAsAdmin(
            String pnr,
            BookingDto.CancelBookingRequest request,
            Long adminUserId) {
        log.info("Admin userId={} initiated cancellation for booking PNR={}", adminUserId, pnr);
        return executeCancellationWithExternalRefund(pnr, request, null, adminUserId, true, false, false);
    }

    public BookingDto.CancelBookingResponse cancelBookingForRunCancellation(
            String pnr,
            String reason,
            boolean waiveFee,
            String idempotencyKey,
            Long adminUserId) {
        BookingDto.CancelBookingRequest req = BookingDto.CancelBookingRequest.builder()
                .reason(reason)
                .idempotencyKey(idempotencyKey)
                .build();
        return executeCancellationWithExternalRefund(pnr, req, idempotencyKey, adminUserId, true, waiveFee, true);
    }

    @Transactional(readOnly = true)
    public long computeRemainingRefundableMinor(Booking booking, boolean waiveFee) {
        CancellationQuote quote = computeCancellationQuote(booking, null, false, waiveFee, railwayTimeSupport.nowInstant());
        return quote.eligible() ? quote.refundMinor() : 0L;
    }

    private BookingDto.CancelBookingResponse executeCancellationWithExternalRefund(
            String pnr,
            BookingDto.CancelBookingRequest request,
            String headerIdempotencyKey,
            Long actorUserId,
            boolean isAdmin,
            boolean waiveFee,
            boolean skipQueuePromotion) {

        String bodyIdem = request != null ? request.getIdempotencyKey() : null;
        String idemKey = resolveIdempotencyKey(headerIdempotencyKey, bodyIdem);
        List<Long> requestedPaxIds = request != null ? request.getPassengerIds() : null;
        String reason = request != null && request.getReason() != null && !request.getReason().isBlank()
                ? request.getReason().trim() : (isAdmin ? "Admin-initiated cancellation" : "Passenger requested cancellation");
        String fingerprint = computeCancelFingerprint(pnr, requestedPaxIds);

        if (idemKey != null) {
            Optional<BookingIdempotencyRecord> existing = idempotencyRepository
                    .findByActorUserIdAndOperationAndIdempotencyKey(actorUserId, OP_CANCEL_BOOKING, idemKey);
            if (existing.isPresent()) {
                return resolveIdempotentCancelReplay(existing.get(), fingerprint);
            }
        }

        PendingCancellationContext pending;
        try {
            pending = deadlockRetryHelper.executeWithDeadlockRetry(() ->
                    requiresNewTx.execute(tx -> prepareCancellationInTx(
                            pnr, requestedPaxIds, reason, idemKey, actorUserId, isAdmin, waiveFee, skipQueuePromotion))
            );
        } catch (DataIntegrityViolationException ex) {
            if (idemKey != null) {
                Optional<BookingIdempotencyRecord> winner = idempotencyRepository
                        .findByActorUserIdAndOperationAndIdempotencyKey(actorUserId, OP_CANCEL_BOOKING, idemKey);
                if (winner.isPresent()) {
                    return resolveIdempotentCancelReplay(winner.get(), fingerprint);
                }
            }
            throw ex;
        }

        // Execute external provider refund call strictly outside DB lock transactions
        PaymentGateway.ProviderRefundResult refundResult;
        if (pending.refundMinor() <= 0) {
            refundResult = new PaymentGateway.ProviderRefundResult(true, pending.refundId(), null);
        } else {
            PaymentGateway gateway = paymentGatewayRegistry.getByProvider(pending.provider());
            String providerRef = pending.providerPaymentId() != null ? pending.providerPaymentId() : pending.pnr();
            refundResult = gateway.initiateRefund(providerRef, pending.refundMinor(), pending.refundId());
        }

        BookingDto.CancelBookingResponse response = requiresNewTx.execute(tx ->
                finalizeRefundInTx(pending, refundResult, idemKey, fingerprint, actorUserId)
        );
        return response;
    }

    private PendingCancellationContext prepareCancellationInTx(
            String pnr,
            List<Long> requestedPaxIds,
            String reason,
            String idemKey,
            Long actorUserId,
            boolean isAdmin,
            boolean waiveFee,
            boolean skipQueuePromotion) {

        // Lock TrainSchedule FIRST (canonical deadlock-free lock order: Schedule -> Booking -> SeatLegs -> Queue)
        Booking preLookup = isAdmin
                ? bookingRepository.findByPnr(pnr)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr))
                : bookingRepository.findByPnrAndUserId(pnr, actorUserId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        TrainSchedule lockedSchedule = trainScheduleRepository.findWithLockById(preLookup.getTrainSchedule().getId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found"));

        Booking booking = isAdmin
                ? bookingRepository.findWithLockByPnr(pnr)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr))
                : bookingRepository.findWithLockByPnrAndUserId(pnr, actorUserId)
                        .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));

        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();

        CancellationQuote quote = computeCancellationQuote(booking, requestedPaxIds, !isAdmin, waiveFee, nowInstant);
        if (!quote.eligible()) {
            if (booking.getStatus() == BookingStatus.CANCELLED) {
                throw new ConflictException(quote.eligibilityReason());
            }
            throw new BadRequestException(quote.eligibilityReason());
        }

        List<Passenger> selectedPassengers = quote.selectedPassengers();
        Set<Long> cancelledSeatIds = selectedPassengers.stream()
                .map(Passenger::getSeatId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        // Lock and release ONLY this booking's BOOKED legs belonging to the cancelled CNF seat(s)
        List<SeatLegInventory> legsToRelease = new ArrayList<>();
        if (!cancelledSeatIds.isEmpty()) {
            List<SeatLegInventory> allocatedLegs = seatLegInventoryRepository.findWithLockByBookingId(booking.getId());
            for (SeatLegInventory leg : allocatedLegs) {
                if (leg.getStatus() == SeatLegStatus.BOOKED
                        && leg.getBooking() != null
                        && Objects.equals(leg.getBooking().getId(), booking.getId())
                        && cancelledSeatIds.contains(leg.getSeat().getId())) {
                    leg.setStatus(SeatLegStatus.AVAILABLE);
                    leg.setBooking(null);
                    leg.setHoldId(null);
                    leg.setLockedUntil(null);
                    leg.setLockedByUserId(null);
                    legsToRelease.add(leg);
                }
            }
            if (!legsToRelease.isEmpty()) {
                seatLegInventoryRepository.saveAll(legsToRelease);
            }
        }

        String refundId = "RFD-" + UUID.randomUUID().toString().replace("-", "").substring(0, 18).toUpperCase();
        String effectiveIdem = idemKey != null ? idemKey : "rfd-" + refundId;

        for (Passenger pax : selectedPassengers) {
            if (pax.getReservationStatus() == ReservationStatus.RAC || pax.getReservationStatus() == ReservationStatus.WL) {
                reservationQueueService.cancelQueueEntryOnPassengerCancelLocked(lockedSchedule, pax, nowInstant);
            } else {
                pax.setReservationStatus(ReservationStatus.CANCELLED);
                pax.setCurrentQueuePosition(null);
            }
            pax.setStatus(BookingStatus.CANCELLED);
            pax.setCancelledAt(nowLocal);
            pax.setRefundId(refundId);
        }

        // Promote eligible RAC / WL queue entries immediately on released seats (unless whole run was cancelled)
        int promotedCount = 0;
        if (!legsToRelease.isEmpty() && !skipQueuePromotion) {
            promotedCount = reservationQueueService.promoteEligibleEntriesForScheduleLocked(
                    lockedSchedule, booking.getCoachType(), booking.getQuotaCode(), nowInstant, false);
        }

        int remainingActiveCount = quote.activePassengers().size() - selectedPassengers.size();
        boolean fullCancellation = remainingActiveCount == 0;
        BookingStatus prevStatus = booking.getStatus();
        BookingStatus nextStatus = fullCancellation ? BookingStatus.CANCELLED : BookingStatus.CONFIRMED;
        booking.setStatus(nextStatus);
        if (fullCancellation) {
            booking.setCancelledAt(nowLocal);
        }
        long cumulativeRefundMinor = quote.alreadyRefundedMinor() + quote.refundMinor();
        booking.setCancellationRefund(FareService.minorToMajorDouble(cumulativeRefundMinor));
        bookingRepository.save(booking);

        String policyVersion = booking.getFarePolicyVersion() != null
                ? booking.getFarePolicyVersion() : fareService.getFarePolicyVersion();
        Refund refund = Refund.builder()
                .refundId(refundId)
                .booking(booking)
                .paymentOrderId(quote.paymentOrderId())
                .ownerUserId(booking.getUser().getId())
                .amountMinor(quote.refundMinor())
                .feeMinor(quote.feeMinor())
                .currency("INR")
                .paymentMethod(quote.method())
                .provider(quote.provider())
                .status(RefundStatus.REQUESTED)
                .policyVersion(policyVersion)
                .reason(reason)
                .idempotencyKey(effectiveIdem)
                .createdAt(nowInstant)
                .build();
        Refund savedRefund = refundRepository.saveAndFlush(refund);

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(actorUserId)
                .entityType("BOOKING")
                .entityRef(pnr)
                .fromState(prevStatus.name())
                .toState(nextStatus.name())
                .summary((fullCancellation ? "Cancelled booking" : "Partial-cancelled " + selectedPassengers.size() + " pax on")
                        + " PNR " + pnr + ", released " + legsToRelease.size()
                        + " leg(s), refundMinor=" + quote.refundMinor() + ", refundId=" + refundId)
                .createdAt(nowInstant)
                .build());

        List<Long> cancelledPassengerIds = selectedPassengers.stream().map(Passenger::getId).toList();
        return new PendingCancellationContext(
                booking.getId(),
                booking.getUser().getId(),
                pnr,
                savedRefund.getId(),
                refundId,
                nextStatus,
                !fullCancellation,
                cancelledPassengerIds,
                remainingActiveCount,
                booking.getTotalAmount(),
                quote.feeMinor(),
                quote.refundMinor(),
                quote.method(),
                quote.provider(),
                quote.providerPaymentId()
        );
    }

    private BookingDto.CancelBookingResponse finalizeRefundInTx(
            PendingCancellationContext pending,
            PaymentGateway.ProviderRefundResult result,
            String idemKey,
            String fingerprint,
            Long actorUserId) {

        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();

        Refund refund = refundRepository.findWithLockByRefundId(pending.refundId()).orElseThrow();
        Booking booking = bookingRepository.findById(pending.bookingId()).orElseThrow();

        if (result.succeeded()) {
            refund.setStatus(RefundStatus.SUCCEEDED);
            refund.setProviderRefundId(result.providerRefundId());
            refund.setCompletedAt(nowInstant);
        } else {
            refund.setStatus(RefundStatus.FAILED);
            refund.setFailureReason(result.failureReason());
        }
        refundRepository.save(refund);

        double feeMajor = FareService.minorToMajorDouble(pending.feeMinor());
        double refundMajor = FareService.minorToMajorDouble(pending.refundMinor());
        String msg;

        if (result.succeeded()) {
            if (pending.refundMinor() > 0) {
                paymentRepository.save(Payment.builder()
                        .booking(booking)
                        .transactionId(pending.refundId())
                        .amount(refundMajor)
                        .paymentMethod(pending.refundMethod())
                        .status(PaymentStatus.REFUNDED)
                        .paymentReference(result.providerRefundId() != null ? result.providerRefundId() : "CANCEL-" + pending.pnr())
                        .createdAt(nowLocal)
                        .build());
            }
            notificationOutboxService.enqueue(
                    booking.getUser(),
                    booking,
                    NotificationType.REFUND_PROCESSED,
                    "Booking Cancellation Refunded: PNR " + pending.pnr(),
                    (pending.partialCancellation() ? "Partial cancellation processed. " : "Your booking has been cancelled. ")
                            + "Refund of ₹" + refundMajor + " (" + pending.refundId() + ") succeeded to your "
                            + pending.refundMethod() + " account."
            );
            msg = (pending.partialCancellation() ? "Selected passenger(s) cancelled. " : "Booking successfully cancelled. ")
                    + "Refund of ₹" + refundMajor + " succeeded.";
        } else {
            reconciliationExceptionRepository.save(AdminReconciliationException.builder()
                    .exceptionType("REFUND_FAILED")
                    .bookingId(booking.getId())
                    .pnr(pending.pnr())
                    .refundId(pending.refundId())
                    .amountMinor(pending.refundMinor())
                    .details("Provider refund failed for " + pending.refundId() + ": " + result.failureReason())
                    .status(ReconciliationStatus.OPEN)
                    .createdAt(nowInstant)
                    .build());

            notificationOutboxService.enqueue(
                    booking.getUser(),
                    booking,
                    NotificationType.REFUND_PROCESSED,
                    "Cancellation Recorded — Refund Pending Review: PNR " + pending.pnr(),
                    "Your seats were released, but refund " + pending.refundId() + " (₹" + refundMajor
                            + ") failed at provider and has been queued for admin retry."
            );
            msg = "Cancellation completed and seats released, but refund " + pending.refundId()
                    + " failed at provider and is queued for admin retry.";
        }

        BookingDto.CancelBookingResponse response = BookingDto.CancelBookingResponse.builder()
                .pnr(pending.pnr())
                .status(pending.bookingStatus())
                .totalAmount(pending.bookingTotalAmount())
                .cancellationFee(feeMajor)
                .refundAmount(refundMajor)
                .message(msg)
                .refundId(pending.refundId())
                .refundStatus(refund.getStatus())
                .paymentMethod(pending.refundMethod())
                .feeMinor(pending.feeMinor())
                .refundAmountMinor(pending.refundMinor())
                .partialCancellation(pending.partialCancellation())
                .cancelledPassengerIds(pending.cancelledPassengerIds())
                .remainingActivePassengers(pending.remainingActivePassengers())
                .build();

        if (idemKey != null) {
            idempotencyRepository.saveAndFlush(BookingIdempotencyRecord.builder()
                    .actorUserId(actorUserId)
                    .operation(OP_CANCEL_BOOKING)
                    .idempotencyKey(idemKey)
                    .requestFingerprint(fingerprint)
                    .responseStatus(200)
                    .responseBody(serializeJson(response))
                    .resourceId(pending.refundId())
                    .createdAt(nowInstant)
                    .build());
        }

        return response;
    }

    private CancellationQuote computeCancellationQuote(
            Booking booking,
            List<Long> requestedPassengerIds,
            boolean enforceCutoff,
            boolean waiveFee,
            Instant nowInstant) {

        Instant depInstant = booking.getDepartureInstant();
        if (depInstant == null) {
            TrainStop fromStop = trainStopRepository.findByTrainAndStation(
                    booking.getTrainSchedule().getTrain(), booking.getFromStation()).orElse(null);
            if (fromStop != null) {
                depInstant = railwayTimeSupport.resolveDepartureInstant(booking.getTrainSchedule(), fromStop);
            } else {
                depInstant = nowInstant.plusSeconds(3600);
            }
        }
        Instant cutoffInstant = depInstant.minusSeconds(Math.max(0L, cancellationCutoffMinutes) * 60L);

        List<Passenger> allPassengers = booking.getPassengers();
        List<Passenger> activePassengers = allPassengers.stream()
                .filter(p -> p.getStatus() != BookingStatus.CANCELLED)
                .toList();

        CapturedSource capturedSource = resolveCapturedSource(booking);
        long capturedTotalMinor = capturedSource.capturedMinor();
        long alreadyRefundedMinor = refundRepository.sumNonFailedRefundMinorByBookingId(booking.getId());

        if (booking.getStatus() != BookingStatus.CONFIRMED || activePassengers.isEmpty()) {
            return new CancellationQuote(false,
                    booking.getStatus() == BookingStatus.CANCELLED
                            ? "Booking with PNR " + booking.getPnr() + " is already cancelled"
                            : "Only confirmed bookings can be cancelled for a refund (current status: " + booking.getStatus() + ")",
                    depInstant, cutoffInstant, true, activePassengers, List.of(),
                    capturedTotalMinor, alreadyRefundedMinor, 0L, 0L,
                    capturedSource.method(), capturedSource.provider(),
                    capturedSource.paymentOrderId(), capturedSource.providerPaymentId());
        }

        if (capturedTotalMinor <= 0) {
            return new CancellationQuote(false,
                    "No captured payment found for booking " + booking.getPnr(),
                    depInstant, cutoffInstant, true, activePassengers, List.of(),
                    0L, alreadyRefundedMinor, 0L, 0L,
                    capturedSource.method(), capturedSource.provider(),
                    capturedSource.paymentOrderId(), capturedSource.providerPaymentId());
        }

        if (enforceCutoff && !nowInstant.isBefore(cutoffInstant)) {
            return new CancellationQuote(false,
                    "Online cancellation closes " + cancellationCutoffMinutes + " minutes before scheduled departure",
                    depInstant, cutoffInstant, true, activePassengers, List.of(),
                    capturedTotalMinor, alreadyRefundedMinor, 0L, 0L,
                    capturedSource.method(), capturedSource.provider(),
                    capturedSource.paymentOrderId(), capturedSource.providerPaymentId());
        }

        List<Passenger> selectedPassengers;
        if (requestedPassengerIds == null || requestedPassengerIds.isEmpty()) {
            selectedPassengers = activePassengers;
        } else {
            Set<Long> uniqueReq = new LinkedHashSet<>(requestedPassengerIds);
            Map<Long, Passenger> byId = allPassengers.stream()
                    .collect(Collectors.toMap(Passenger::getId, p -> p));
            selectedPassengers = new ArrayList<>();
            for (Long pid : uniqueReq) {
                Passenger match = byId.get(pid);
                if (match == null) {
                    throw new BadRequestException("Passenger " + pid + " does not belong to booking " + booking.getPnr());
                }
                if (match.getStatus() == BookingStatus.CANCELLED) {
                    throw new ConflictException("Passenger " + match.getName() + " (#" + pid + ") is already cancelled");
                }
                selectedPassengers.add(match);
            }
        }

        int totalPax = Math.max(1, allPassengers.size());
        int selectedCount = selectedPassengers.size();
        boolean fullCancellation = selectedCount == activePassengers.size();

        long wholeBookingFeeMinor = waiveFee
                ? 0L
                : FareService.toMinorUnits(BigDecimal.valueOf(fareService.getCancellationFee(booking.getCoachType())));
        List<Refund> existingRefunds = refundRepository.findByBookingOrderByCreatedAtDesc(booking);
        long alreadyFeesMinor = existingRefunds.stream()
                .filter(r -> r.getStatus() != RefundStatus.FAILED)
                .mapToLong(Refund::getFeeMinor)
                .sum();

        long grossShareMinor;
        long feeMinor;
        if (fullCancellation && alreadyRefundedMinor == 0 && alreadyFeesMinor == 0) {
            grossShareMinor = capturedTotalMinor;
            feeMinor = Math.min(grossShareMinor, wholeBookingFeeMinor);
        } else if (fullCancellation) {
            grossShareMinor = Math.max(0L, capturedTotalMinor - alreadyRefundedMinor - alreadyFeesMinor);
            feeMinor = Math.min(grossShareMinor, Math.max(0L, wholeBookingFeeMinor - alreadyFeesMinor));
        } else {
            grossShareMinor = Math.round((double) capturedTotalMinor * selectedCount / totalPax);
            feeMinor = Math.min(grossShareMinor, Math.round((double) wholeBookingFeeMinor * selectedCount / totalPax));
        }

        long refundMinor = Math.max(0L, grossShareMinor - feeMinor);
        long maxAllowedRefundMinor = Math.max(0L, capturedTotalMinor - alreadyRefundedMinor);
        if (refundMinor > maxAllowedRefundMinor) {
            refundMinor = maxAllowedRefundMinor;
        }

        return new CancellationQuote(true, null, depInstant, cutoffInstant, fullCancellation,
                activePassengers, selectedPassengers, capturedTotalMinor, alreadyRefundedMinor,
                feeMinor, refundMinor, capturedSource.method(), capturedSource.provider(),
                capturedSource.paymentOrderId(), capturedSource.providerPaymentId());
    }

    private CapturedSource resolveCapturedSource(Booking booking) {
        List<PaymentOrder> orders = paymentOrderRepository.findByBookingOrderByCreatedAtDesc(booking);
        for (PaymentOrder order : orders) {
            if (order.getStatus() == PaymentOrderStatus.CAPTURED) {
                return new CapturedSource(order.getAmountMinor(), order.getPaymentMethod(),
                        order.getProvider(), order.getId(), order.getProviderPaymentId());
            }
        }
        List<Payment> payments = paymentRepository.findByBooking(booking);
        for (Payment p : payments) {
            if (p.getStatus() == PaymentStatus.SUCCESS) {
                long minor = FareService.toMinorUnits(BigDecimal.valueOf(p.getAmount()));
                return new CapturedSource(minor, p.getPaymentMethod(),
                        "MOCK", null, p.getPaymentReference());
            }
        }
        return new CapturedSource(0L, PaymentMethod.UPI, "MOCK", null, null);
    }

    private record CapturedSource(
            long capturedMinor,
            PaymentMethod method,
            String provider,
            Long paymentOrderId,
            String providerPaymentId
    ) {}

    private record CancellationQuote(
            boolean eligible,
            String eligibilityReason,
            Instant departureInstant,
            Instant cutoffInstant,
            boolean fullCancellation,
            List<Passenger> activePassengers,
            List<Passenger> selectedPassengers,
            long capturedTotalMinor,
            long alreadyRefundedMinor,
            long feeMinor,
            long refundMinor,
            PaymentMethod method,
            String provider,
            Long paymentOrderId,
            String providerPaymentId
    ) {}

    private record PendingCancellationContext(
            Long bookingId,
            Long ownerUserId,
            String pnr,
            Long refundDbId,
            String refundId,
            BookingStatus bookingStatus,
            boolean partialCancellation,
            List<Long> cancelledPassengerIds,
            int remainingActivePassengers,
            Double bookingTotalAmount,
            long feeMinor,
            long refundMinor,
            PaymentMethod refundMethod,
            String provider,
            String providerPaymentId
    ) {}

    @Scheduled(fixedRate = 60000)
    public void releaseExpiredLocks() {
        if (!schedulerEnabled) {
            return;
        }
        releaseExpiredLocksNow();
        notificationOutboxService.dispatchPendingBatch();
    }

    public int releaseExpiredLocksNow() {
        return reservationHoldService.expireStaleHoldsNow();
    }

    private void validatePassengerPayload(BookingDto.CreateBookingRequest request) {
        if (request.getPassengers() == null || request.getPassengers().isEmpty()) {
            throw new BadRequestException("At least one passenger is required");
        }
        if (request.getPassengers().size() > maxPassengers) {
            throw new BadRequestException("Maximum " + maxPassengers + " passengers allowed per booking");
        }
        for (BookingDto.PassengerRequest p : request.getPassengers()) {
            if (p.getName() == null || p.getName().isBlank()) {
                throw new BadRequestException("Passenger name is required");
            }
            if (p.getAge() == null || p.getAge() < 1 || p.getAge() > 120) {
                throw new BadRequestException("Passenger age must be between 1 and 120");
            }
            if (p.getGender() == null || p.getGender().isBlank()) {
                throw new BadRequestException("Passenger gender is required");
            }
        }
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

    private record StopSegment(
            TrainStop fromStop,
            TrainStop toStop,
            LocalDate boardingDate,
            LocalDate arrivalDate,
            Instant departureInstant,
            Instant arrivalInstant
    ) {}

    private StopSegment resolveAndValidateSegment(
            TrainSchedule schedule,
            Train train,
            Long fromStationId,
            Long toStationId) {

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
        LocalDate arrivalDate = railwayTimeSupport.resolveStopDate(schedule.getJourneyDate(), toStop);
        Instant departureInstant = railwayTimeSupport.resolveDepartureInstant(schedule, fromStop);
        Instant arrivalInstant = railwayTimeSupport.resolveArrivalInstant(schedule, toStop);

        railwayTimeSupport.validateDepartureWithinBookingWindow(boardingDate, departureInstant);
        return new StopSegment(fromStop, toStop, boardingDate, arrivalDate, departureInstant, arrivalInstant);
    }

    private String generateUniquePnr() {
        for (int attempt = 0; attempt < 15; attempt++) {
            long number = 1000000000L + (long) (RANDOM.nextDouble() * 9000000000L);
            String candidate = String.valueOf(number);
            if (bookingRepository.findByPnr(candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to allocate unique PNR after retries");
    }

    private String resolveIdempotencyKey(String headerKey, String bodyKey) {
        String raw = (headerKey != null && !headerKey.isBlank())
                ? headerKey.trim()
                : (bodyKey != null && !bodyKey.isBlank() ? bodyKey.trim() : null);
        if (raw != null && raw.length() > 128) {
            throw new BadRequestException("Idempotency-Key cannot exceed 128 characters");
        }
        return raw;
    }

    private String computeBookingFingerprint(BookingDto.CreateBookingRequest req) {
        String paxDesc = req.getPassengers().stream()
                .map(p -> (p.getName() == null ? "" : p.getName().trim()) + ":" + p.getAge() + ":"
                        + (p.getGender() == null ? "" : p.getGender().trim().toUpperCase()) + ":" + p.getSeatId())
                .collect(Collectors.joining(","));
        String canonical = String.format("%s|%s|%s|%s|%s|%s|%s|[%s]",
                req.getHoldId() == null ? "" : req.getHoldId().trim(),
                req.getQuotaCode() == null ? QuotaCode.GENERAL : req.getQuotaCode(),
                req.getScheduleId(), req.getFromStationId(), req.getToStationId(),
                req.getCoachType(), req.getPaymentMethod(), paxDesc);
        return ReservationHoldService.sha256Hex(canonical);
    }

    private String computeCancelFingerprint(String pnr, List<Long> passengerIds) {
        String pax = (passengerIds == null || passengerIds.isEmpty())
                ? "ALL"
                : passengerIds.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
        return ReservationHoldService.sha256Hex("CANCEL|" + pnr + "|" + pax);
    }

    private BookingDto.CancelBookingResponse resolveIdempotentCancelReplay(
            BookingIdempotencyRecord record, String fingerprint) {
        if (!Objects.equals(record.getRequestFingerprint(), fingerprint)) {
            throw new ConflictException("Idempotency-Key already used with a different cancellation payload");
        }
        try {
            return objectMapper.readValue(record.getResponseBody(), BookingDto.CancelBookingResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupted idempotency cancel response payload", e);
        }
    }

    private BookingDto.BookingResponse resolveIdempotentBookingReplay(BookingIdempotencyRecord record, String fingerprint) {
        if (!Objects.equals(record.getRequestFingerprint(), fingerprint)) {
            throw new ConflictException("Idempotency-Key already used with a different booking payload");
        }
        if (record.getResourceId() != null) {
            Optional<Booking> liveBooking = bookingRepository.findByPnr(record.getResourceId());
            if (liveBooking.isPresent()) {
                return toBookingResponse(liveBooking.get());
            }
        }
        try {
            return objectMapper.readValue(record.getResponseBody(), BookingDto.BookingResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupted idempotency booking response payload", e);
        }
    }

    private String serializeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency booking response", e);
        }
    }

    private BookingDto.PassengerResponse toPassengerResponse(Passenger p) {
        ReservationStatus resStatus = p.getReservationStatus() != null ? p.getReservationStatus() : ReservationStatus.CNF;
        String queueLabel;
        if (resStatus == ReservationStatus.CNF && p.getAllocatedCoach() != null && p.getAllocatedSeatNumber() != null) {
            queueLabel = "CNF " + p.getAllocatedCoach() + "-" + p.getAllocatedSeatNumber();
        } else if ((resStatus == ReservationStatus.RAC || resStatus == ReservationStatus.WL) && p.getCurrentQueuePosition() != null) {
            queueLabel = resStatus.name() + " " + p.getCurrentQueuePosition();
        } else {
            queueLabel = resStatus.name();
        }

        return BookingDto.PassengerResponse.builder()
                .id(p.getId())
                .name(p.getName())
                .age(p.getAge())
                .gender(p.getGender())
                .seatPreference(p.getSeatPreference())
                .coachNumber(p.getAllocatedCoach())
                .seatNumber(p.getAllocatedSeatNumber())
                .seatType(p.getAllocatedSeatType())
                .status(p.getStatus() != null ? p.getStatus() : BookingStatus.CONFIRMED)
                .reservationStatus(resStatus)
                .quotaCode(p.getQuotaCode() != null ? p.getQuotaCode() : QuotaCode.GENERAL)
                .originalQueuePosition(p.getOriginalQueuePosition())
                .currentQueuePosition(p.getCurrentQueuePosition())
                .queueLabel(queueLabel)
                .cancelledAt(p.getCancelledAt())
                .refundId(p.getRefundId())
                .build();
    }

    private BookingDto.BookingResponse mapBookingToResponse(
            Booking b,
            String depTime,
            String arrTime,
            Payment payment,
            PaymentOrder latestOrder,
            List<Refund> refunds) {
        List<BookingDto.PassengerResponse> passengerResponses = b.getPassengers().stream()
                .map(this::toPassengerResponse)
                .collect(Collectors.toList());

        BookingDto.PaymentSummary paymentSummary = payment != null ?
                BookingDto.PaymentSummary.builder()
                        .transactionId(payment.getTransactionId())
                        .paymentMethod(payment.getPaymentMethod())
                        .status(payment.getStatus().name())
                        .amount(payment.getAmount())
                        .createdAt(payment.getCreatedAt())
                        .build() : null;

        PaymentDto.PaymentOrderResponse orderResponse = latestOrder != null ?
                PaymentDto.PaymentOrderResponse.builder()
                        .orderId(latestOrder.getOrderId())
                        .pnr(b.getPnr())
                        .holdId(latestOrder.getHoldId())
                        .provider(latestOrder.getProvider())
                        .providerOrderId(latestOrder.getProviderOrderId())
                        .providerPaymentId(latestOrder.getProviderPaymentId())
                        .checkoutMode("MOCK".equalsIgnoreCase(latestOrder.getProvider()) ? "SANDBOX_SIMULATED" : "RAZORPAY_HOSTED")
                        .amountMinor(latestOrder.getAmountMinor())
                        .amount(FareService.minorToMajorDouble(latestOrder.getAmountMinor()))
                        .currency(latestOrder.getCurrency())
                        .paymentMethod(latestOrder.getPaymentMethod())
                        .status(latestOrder.getStatus())
                        .bookingStatus(b.getStatus())
                        .expiresAt(latestOrder.getExpiresAt())
                        .capturedAt(latestOrder.getCapturedAt())
                        .failureReason(latestOrder.getFailureReason())
                        .build() : null;

        List<PaymentDto.RefundRecordResponse> refundResponses = refunds == null ? List.of() :
                refunds.stream().map(r -> PaymentDto.RefundRecordResponse.builder()
                        .refundId(r.getRefundId())
                        .pnr(b.getPnr())
                        .amountMinor(r.getAmountMinor())
                        .amount(FareService.minorToMajorDouble(r.getAmountMinor()))
                        .feeMinor(r.getFeeMinor())
                        .fee(FareService.minorToMajorDouble(r.getFeeMinor()))
                        .currency(r.getCurrency())
                        .paymentMethod(r.getPaymentMethod())
                        .provider(r.getProvider())
                        .providerRefundId(r.getProviderRefundId())
                        .status(r.getStatus())
                        .policyVersion(r.getPolicyVersion())
                        .reason(r.getReason())
                        .failureReason(r.getFailureReason())
                        .createdAt(r.getCreatedAt())
                        .completedAt(r.getCompletedAt())
                        .build()).toList();

        String trainNumber = b.getSnapshotTrainNumber() != null ? b.getSnapshotTrainNumber() : b.getTrainSchedule().getTrain().getTrainNumber();
        String trainName = b.getSnapshotTrainName() != null ? b.getSnapshotTrainName() : b.getTrainSchedule().getTrain().getTrainName();
        String fromCode = b.getSnapshotFromStationCode() != null ? b.getSnapshotFromStationCode() : b.getFromStation().getCode();
        String fromName = b.getSnapshotFromStationName() != null ? b.getSnapshotFromStationName() : b.getFromStation().getName();
        String toCode = b.getSnapshotToStationCode() != null ? b.getSnapshotToStationCode() : b.getToStation().getCode();
        String toName = b.getSnapshotToStationName() != null ? b.getSnapshotToStationName() : b.getToStation().getName();

        LocalDate displayBoardingDate = b.getBoardingDate() != null ? b.getBoardingDate() : b.getJourneyDate();
        String tripCategory = classifyTripCategory(b, arrTime, railwayTimeSupport.nowInstant());
        List<BookingDto.TimelineEvent> timeline = buildBookingTimeline(b, latestOrder, refunds);

        TrainSchedule sched = b.getTrainSchedule();
        boolean hasRunAdvisory = (sched.getDelayMinutes() != null && sched.getDelayMinutes() > 0)
                || (sched.getPlatformOverride() != null && !sched.getPlatformOverride().isBlank())
                || (sched.getRescheduledDepartureTime() != null && !sched.getRescheduledDepartureTime().isBlank())
                || (sched.getOperationalReason() != null && !sched.getOperationalReason().isBlank())
                || sched.getStatus() == TrainStatus.CANCELLED;

        return BookingDto.BookingResponse.builder()
                .bookingId(b.getId())
                .pnr(b.getPnr())
                .scheduleId(sched.getId())
                .trainNumber(trainNumber)
                .trainName(trainName)
                .coachType(b.getCoachType())
                .classCode(b.getCoachType().getCode())
                .fromStationCode(fromCode)
                .fromStationName(fromName)
                .departureTime(depTime)
                .toStationCode(toCode)
                .toStationName(toName)
                .arrivalTime(arrTime)
                .journeyDate(displayBoardingDate)
                .originServiceDate(sched.getJourneyDate())
                .boardingDate(displayBoardingDate)
                .arrivalDate(b.getArrivalDate() != null ? b.getArrivalDate() : displayBoardingDate)
                .fromStopNumber(b.getFromStopNumber())
                .toStopNumber(b.getToStopNumber())
                .departureInstant(b.getDepartureInstant())
                .arrivalInstant(b.getArrivalInstant())
                .bookingDate(b.getBookingDate())
                .status(b.getStatus())
                .tripCategory(tripCategory)
                .supportReference("RG-SUP-" + b.getPnr())
                .verificationToken(b.getVerificationToken())
                .quotaCode(b.getQuotaCode() != null ? b.getQuotaCode() : QuotaCode.GENERAL)
                .chartPrepared(Boolean.TRUE.equals(sched.getChartPrepared()))
                .runStatus(sched.getStatus() != null ? sched.getStatus().name() : null)
                .delayMinutes(sched.getDelayMinutes() != null ? sched.getDelayMinutes() : 0)
                .platformOverride(sched.getPlatformOverride())
                .rescheduledDepartureTime(sched.getRescheduledDepartureTime())
                .operationalReason(sched.getOperationalReason())
                .operationalEffectiveAt(sched.getOperationalEffectiveAt())
                .operationalUpdatedAt(sched.getOperationalUpdatedAt())
                .operationalAdvisorySource(hasRunAdvisory ? "ADMIN_ENTERED" : null)
                .baseFare(b.getBaseFare())
                .reservationFee(b.getReservationFee())
                .gst(b.getGst())
                .totalAmount(b.getTotalAmount())
                .baseFareMinor(b.getBaseFareMinor())
                .reservationFeeMinor(b.getReservationFeeMinor())
                .gstMinor(b.getGstMinor())
                .totalAmountMinor(b.getTotalAmountMinor())
                .farePolicyVersion(b.getFarePolicyVersion())
                .holdId(b.getHoldId())
                .cancellationRefund(b.getCancellationRefund())
                .cancelledAt(b.getCancelledAt())
                .passengers(passengerResponses)
                .payment(paymentSummary)
                .paymentOrder(orderResponse)
                .refunds(refundResponses)
                .timeline(timeline)
                .build();
    }

    private String classifyTripCategory(Booking b, String arrTime, Instant nowInstant) {
        if (b.getStatus() == BookingStatus.PENDING) {
            return "PENDING";
        }
        if (b.getStatus() == BookingStatus.CANCELLED || b.getStatus() == BookingStatus.EXPIRED) {
            return "CANCELLED";
        }
        Instant effectiveArrival = b.getArrivalInstant();
        if (effectiveArrival == null) {
            LocalDate arrDate = b.getArrivalDate() != null
                    ? b.getArrivalDate()
                    : (b.getBoardingDate() != null ? b.getBoardingDate() : b.getJourneyDate());
            if (arrDate != null) {
                LocalTime parsedArr = LocalTime.of(23, 59);
                if (arrTime != null && arrTime.matches("\\d{2}:\\d{2}")) {
                    parsedArr = LocalTime.parse(arrTime);
                }
                effectiveArrival = ZonedDateTime.of(arrDate, parsedArr, railwayTimeSupport.railwayZone()).toInstant();
            }
        }
        if (effectiveArrival != null && nowInstant.isAfter(effectiveArrival)) {
            return "COMPLETED";
        }
        return "UPCOMING";
    }

    private List<BookingDto.TimelineEvent> buildBookingTimeline(
            Booking b,
            PaymentOrder latestOrder,
            List<Refund> refunds) {
        List<BookingDto.TimelineEvent> events = new ArrayList<>();
        if (b.getBookingDate() != null) {
            events.add(BookingDto.TimelineEvent.builder()
                    .eventType("BOOKING_CREATED")
                    .fromState(null)
                    .toState("PENDING")
                    .summary("Reservation initiated for PNR " + b.getPnr())
                    .timestamp(b.getBookingDate().atZone(railwayTimeSupport.railwayZone()).toInstant())
                    .build());
        }
        for (BookingAuditEvent audit : auditEventRepository.findByEntityRefOrderByCreatedAtAsc(b.getPnr())) {
            if ("TICKET_VERIFY".equals(audit.getEntityType())) {
                continue;
            }
            events.add(BookingDto.TimelineEvent.builder()
                    .eventType(audit.getEntityType())
                    .fromState(audit.getFromState())
                    .toState(audit.getToState())
                    .summary(audit.getSummary())
                    .timestamp(audit.getCreatedAt())
                    .build());
        }
        if (latestOrder != null && latestOrder.getCapturedAt() != null) {
            events.add(BookingDto.TimelineEvent.builder()
                    .eventType("PAYMENT_CAPTURED")
                    .fromState("PENDING")
                    .toState("CAPTURED")
                    .summary("Payment captured (" + latestOrder.getPaymentMethod() + " • " + latestOrder.getOrderId() + ")")
                    .timestamp(latestOrder.getCapturedAt())
                    .build());
        }
        if (refunds != null) {
            for (Refund r : refunds) {
                events.add(BookingDto.TimelineEvent.builder()
                        .eventType("REFUND_" + r.getStatus().name())
                        .fromState(null)
                        .toState(r.getStatus().name())
                        .summary("Refund " + r.getRefundId() + ": ₹" + Math.round(FareService.minorToMajorDouble(r.getAmountMinor())) + " (" + r.getStatus().name() + ")")
                        .timestamp(r.getCompletedAt() != null ? r.getCompletedAt() : r.getCreatedAt())
                        .build());
            }
        }
        events.sort(Comparator.comparing(BookingDto.TimelineEvent::getTimestamp, Comparator.nullsLast(Comparator.naturalOrder())));
        return events;
    }

    private static class HoldExpiredInternalException extends RuntimeException {
        final Long holdEntityId;

        HoldExpiredInternalException(Long holdEntityId) {
            this.holdEntityId = holdEntityId;
        }
    }
}
