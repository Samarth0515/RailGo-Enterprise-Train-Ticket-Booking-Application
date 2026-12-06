package com.railgo.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.dto.BookingDto;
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

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class BookingService {

    public static final String OP_CONFIRM_BOOKING = "CONFIRM_BOOKING";

    private final BookingRepository bookingRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final StationRepository stationRepository;
    private final SeatRepository seatRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final ReservationHoldRepository reservationHoldRepository;
    private final BookingIdempotencyRecordRepository idempotencyRepository;
    private final BookingAuditEventRepository auditEventRepository;
    private final PaymentRepository paymentRepository;
    private final UserRepository userRepository;
    private final FareService fareService;
    private final TrainStopRepository trainStopRepository;
    private final RailwayTimeSupport railwayTimeSupport;
    private final ReservationHoldService reservationHoldService;
    private final BookingPaymentAdapter bookingPaymentAdapter;
    private final NotificationOutboxService notificationOutboxService;
    private final DeadlockRetryHelper deadlockRetryHelper;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTx;

    @Value("${app.booking.seat-lock-timeout-minutes:5}")
    private int seatLockTimeoutMinutes;

    @Value("${app.booking.max-passengers:6}")
    private int maxPassengers;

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
            UserRepository userRepository,
            FareService fareService,
            TrainStopRepository trainStopRepository,
            RailwayTimeSupport railwayTimeSupport,
            ReservationHoldService reservationHoldService,
            BookingPaymentAdapter bookingPaymentAdapter,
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
        this.userRepository = userRepository;
        this.fareService = fareService;
        this.trainStopRepository = trainStopRepository;
        this.railwayTimeSupport = railwayTimeSupport;
        this.reservationHoldService = reservationHoldService;
        this.bookingPaymentAdapter = bookingPaymentAdapter;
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
                return resolveIdempotentBookingReplay(existing.get(), fingerprint);
            }
        }

        try {
            return deadlockRetryHelper.executeWithDeadlockRetry(() ->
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
                    return resolveIdempotentBookingReplay(winner.get(), fingerprint);
                }
            }
            throw ex;
        }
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

        TrainSchedule schedule = trainScheduleRepository.findById(request.getScheduleId())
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

        ReservationHold lockedHold = null;
        List<Seat> allocatedSeatsForPassengers;
        List<SeatLegInventory> legsToConfirm = new ArrayList<>();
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
            // Backward-compatible direct booking path enforcing the exact same transactional invariants
            double distanceKm = Math.abs(toStop.getDistanceFromSourceKm() - fromStop.getDistanceFromSourceKm());
            FareService.FareBreakdown fare = fareService.calculateFare(distanceKm, request.getCoachType(), request.getPassengers().size());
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

            for (BookingDto.PassengerRequest pReq : request.getPassengers()) {
                if (pReq.getSeatId() != null) {
                    allocatedSeatsForPassengers.add(seatById.get(pReq.getSeatId()));
                    legsToConfirm.addAll(lockedLegsBySeatId.get(pReq.getSeatId()));
                } else {
                    if (candidateAutoSeatIds == null) {
                        candidateAutoSeatIds = seatLegInventoryRepository.findAvailableSeatIdsAcrossLegs(
                                schedule, train, request.getCoachType(), fromSeq, toSeq, requiredLegs, nowLocal);
                    }
                    Seat chosen = null;
                    List<SeatLegInventory> chosenLegs = null;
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
                            break;
                        }
                    }
                    if (chosen == null || chosenLegs == null) {
                        throw new SeatUnavailableException("No seats available across all segments in class " + request.getCoachType().getDisplayName());
                    }
                    allocatedSeatsForPassengers.add(chosen);
                    legsToConfirm.addAll(chosenLegs);
                }
            }
        }

        String pnr = generateUniquePnr();
        Booking booking = Booking.builder()
                .pnr(pnr)
                .user(user)
                .trainSchedule(schedule)
                .fromStation(fromStation)
                .toStation(toStation)
                .coachType(request.getCoachType())
                .journeyDate(schedule.getJourneyDate())
                .boardingDate(segment.boardingDate())
                .arrivalDate(segment.arrivalDate())
                .fromStopNumber(fromSeq)
                .toStopNumber(toSeq)
                .departureInstant(segment.departureInstant())
                .arrivalInstant(segment.arrivalInstant())
                .bookingDate(nowLocal)
                .status(BookingStatus.CONFIRMED)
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
        for (int i = 0; i < request.getPassengers().size(); i++) {
            BookingDto.PassengerRequest pReq = request.getPassengers().get(i);
            Seat allocatedSeat = allocatedSeatsForPassengers.get(i);
            passengers.add(Passenger.builder()
                    .booking(booking)
                    .name(pReq.getName().trim())
                    .age(pReq.getAge())
                    .gender(pReq.getGender().trim().toUpperCase())
                    .seatPreference(pReq.getSeatPreference())
                    .allocatedCoach(allocatedSeat.getCoach().getCoachNumber())
                    .allocatedSeatNumber(allocatedSeat.getSeatNumber())
                    .allocatedSeatType(allocatedSeat.getSeatType())
                    .seatId(allocatedSeat.getId())
                    .build());
        }

        booking.setPassengers(passengers);
        Booking savedBooking = bookingRepository.saveAndFlush(booking);

        if (lockedHold != null) {
            lockedHold.setStatus(HoldStatus.CONFIRMED);
            lockedHold.setConfirmedBookingId(savedBooking.getId());
            lockedHold.setUpdatedAt(nowInstant);
            reservationHoldRepository.saveAndFlush(lockedHold);

            auditEventRepository.save(BookingAuditEvent.builder()
                    .actorUserId(userId)
                    .entityType("RESERVATION_HOLD")
                    .entityRef(lockedHold.getHoldId())
                    .fromState(HoldStatus.ACTIVE.name())
                    .toState(HoldStatus.CONFIRMED.name())
                    .summary("Hold confirmed into PNR " + pnr)
                    .createdAt(nowInstant)
                    .build());
        }

        for (SeatLegInventory leg : legsToConfirm) {
            leg.setStatus(SeatLegStatus.BOOKED);
            leg.setBooking(savedBooking);
            leg.setHoldId(null);
            leg.setLockedUntil(null);
            leg.setLockedByUserId(null);
        }
        seatLegInventoryRepository.saveAll(legsToConfirm);

        BookingPaymentAdapter.PaymentCaptureResult captureResult = bookingPaymentAdapter.authorizeAndCapture(
                userId, pnr, totalAmountMinor, request.getPaymentMethod(), request.getPaymentReference());

        Payment payment = Payment.builder()
                .booking(savedBooking)
                .transactionId(captureResult.transactionId())
                .amount(FareService.minorToMajorDouble(captureResult.capturedAmountMinor()))
                .paymentMethod(request.getPaymentMethod())
                .status(captureResult.status())
                .paymentReference(captureResult.paymentReference())
                .createdAt(nowLocal)
                .build();
        paymentRepository.save(payment);

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(userId)
                .entityType("BOOKING")
                .entityRef(pnr)
                .fromState(null)
                .toState(BookingStatus.CONFIRMED.name())
                .summary("Confirmed booking PNR " + pnr + " for " + passengers.size() + " passenger(s) ["
                        + fromStation.getCode() + "->" + toStation.getCode() + "], minorAmount=" + totalAmountMinor)
                .createdAt(nowInstant)
                .build());

        notificationOutboxService.enqueue(
                user,
                savedBooking,
                NotificationType.BOOKING_CONFIRMED,
                "Ticket Confirmed: PNR " + pnr,
                "Your booking for " + train.getTrainName() + " (" + train.getTrainNumber() + ") boarding on "
                        + segment.boardingDate() + " is confirmed!"
        );

        BookingDto.BookingResponse response = mapBookingToResponse(savedBooking, fromStop.getDepartureTime(), toStop.getArrivalTime(), payment);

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

        return mapBookingToResponse(booking, depTime, arrTime, latestPayment);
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

    @Transactional
    public BookingDto.CancelBookingResponse cancelUserBooking(String pnr, Long userId) {
        Booking booking = bookingRepository.findWithLockByPnrAndUserId(pnr, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        return performCancellation(booking, pnr, userId);
    }

    @Transactional
    public BookingDto.CancelBookingResponse cancelBookingAsAdmin(String pnr, Long adminUserId) {
        Booking booking = bookingRepository.findWithLockByPnr(pnr)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        log.info("Admin userId={} initiated cancellation for booking PNR={}", adminUserId, pnr);
        return performCancellation(booking, pnr, adminUserId);
    }

    private BookingDto.CancelBookingResponse performCancellation(Booking booking, String pnr, Long actorUserId) {
        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw new BadRequestException("Booking with PNR " + pnr + " is already cancelled");
        }

        List<SeatLegInventory> allocatedLegs = seatLegInventoryRepository.findWithLockByBookingId(booking.getId());
        if (!allocatedLegs.isEmpty()) {
            for (SeatLegInventory leg : allocatedLegs) {
                leg.setStatus(SeatLegStatus.AVAILABLE);
                leg.setBooking(null);
                leg.setHoldId(null);
                leg.setLockedUntil(null);
                leg.setLockedByUserId(null);
            }
            seatLegInventoryRepository.saveAll(allocatedLegs);
        }

        LocalDateTime nowLocal = railwayTimeSupport.nowDateTime();
        Instant nowInstant = railwayTimeSupport.nowInstant();
        double refund = fareService.calculateCancellationRefund(booking.getTotalAmount(), booking.getCoachType());
        double cancellationFee = fareService.getCancellationFee(booking.getCoachType());

        BookingStatus prevStatus = booking.getStatus();
        booking.setStatus(BookingStatus.CANCELLED);
        booking.setCancelledAt(nowLocal);
        booking.setCancellationRefund(refund);
        bookingRepository.save(booking);

        String refundTxnId = "REF" + nowInstant.toEpochMilli() + (100 + RANDOM.nextInt(900));
        Payment refundPayment = Payment.builder()
                .booking(booking)
                .transactionId(refundTxnId)
                .amount(refund)
                .paymentMethod(PaymentMethod.UPI)
                .status(PaymentStatus.REFUNDED)
                .paymentReference("CANCEL-" + pnr)
                .createdAt(nowLocal)
                .build();
        paymentRepository.save(refundPayment);

        auditEventRepository.save(BookingAuditEvent.builder()
                .actorUserId(actorUserId)
                .entityType("BOOKING")
                .entityRef(pnr)
                .fromState(prevStatus.name())
                .toState(BookingStatus.CANCELLED.name())
                .summary("Cancelled booking PNR " + pnr + ", released " + allocatedLegs.size() + " leg(s), refund=" + refund)
                .createdAt(nowInstant)
                .build());

        notificationOutboxService.enqueue(
                booking.getUser(),
                booking,
                NotificationType.REFUND_PROCESSED,
                "Booking Cancelled: PNR " + pnr,
                "Your booking has been cancelled. Refund of ₹" + refund + " has been initiated to your original payment method."
        );

        return BookingDto.CancelBookingResponse.builder()
                .pnr(pnr)
                .status(BookingStatus.CANCELLED)
                .totalAmount(booking.getTotalAmount())
                .cancellationFee(cancellationFee)
                .refundAmount(refund)
                .message("Booking successfully cancelled. Refund of ₹" + refund + " initiated.")
                .build();
    }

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
        String canonical = String.format("%s|%s|%s|%s|%s|%s|[%s]",
                req.getHoldId() == null ? "" : req.getHoldId().trim(),
                req.getScheduleId(), req.getFromStationId(), req.getToStationId(),
                req.getCoachType(), req.getPaymentMethod(), paxDesc);
        return ReservationHoldService.sha256Hex(canonical);
    }

    private BookingDto.BookingResponse resolveIdempotentBookingReplay(BookingIdempotencyRecord record, String fingerprint) {
        if (!Objects.equals(record.getRequestFingerprint(), fingerprint)) {
            throw new ConflictException("Idempotency-Key already used with a different booking payload");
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

    private BookingDto.BookingResponse mapBookingToResponse(Booking b, String depTime, String arrTime, Payment payment) {
        List<BookingDto.PassengerResponse> passengerResponses = b.getPassengers().stream().map(p ->
                BookingDto.PassengerResponse.builder()
                        .id(p.getId())
                        .name(p.getName())
                        .age(p.getAge())
                        .gender(p.getGender())
                        .seatPreference(p.getSeatPreference())
                        .coachNumber(p.getAllocatedCoach())
                        .seatNumber(p.getAllocatedSeatNumber())
                        .seatType(p.getAllocatedSeatType())
                        .build()
        ).collect(Collectors.toList());

        BookingDto.PaymentSummary paymentSummary = payment != null ?
                BookingDto.PaymentSummary.builder()
                        .transactionId(payment.getTransactionId())
                        .paymentMethod(payment.getPaymentMethod())
                        .status(payment.getStatus().name())
                        .amount(payment.getAmount())
                        .createdAt(payment.getCreatedAt())
                        .build() : null;

        String trainNumber = b.getSnapshotTrainNumber() != null ? b.getSnapshotTrainNumber() : b.getTrainSchedule().getTrain().getTrainNumber();
        String trainName = b.getSnapshotTrainName() != null ? b.getSnapshotTrainName() : b.getTrainSchedule().getTrain().getTrainName();
        String fromCode = b.getSnapshotFromStationCode() != null ? b.getSnapshotFromStationCode() : b.getFromStation().getCode();
        String fromName = b.getSnapshotFromStationName() != null ? b.getSnapshotFromStationName() : b.getFromStation().getName();
        String toCode = b.getSnapshotToStationCode() != null ? b.getSnapshotToStationCode() : b.getToStation().getCode();
        String toName = b.getSnapshotToStationName() != null ? b.getSnapshotToStationName() : b.getToStation().getName();

        LocalDate displayBoardingDate = b.getBoardingDate() != null ? b.getBoardingDate() : b.getJourneyDate();

        return BookingDto.BookingResponse.builder()
                .bookingId(b.getId())
                .pnr(b.getPnr())
                .scheduleId(b.getTrainSchedule().getId())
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
                .originServiceDate(b.getTrainSchedule().getJourneyDate())
                .boardingDate(displayBoardingDate)
                .arrivalDate(b.getArrivalDate() != null ? b.getArrivalDate() : displayBoardingDate)
                .fromStopNumber(b.getFromStopNumber())
                .toStopNumber(b.getToStopNumber())
                .departureInstant(b.getDepartureInstant())
                .arrivalInstant(b.getArrivalInstant())
                .bookingDate(b.getBookingDate())
                .status(b.getStatus())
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
                .build();
    }

    private static class HoldExpiredInternalException extends RuntimeException {
        final Long holdEntityId;

        HoldExpiredInternalException(Long holdEntityId) {
            this.holdEntityId = holdEntityId;
        }
    }
}
