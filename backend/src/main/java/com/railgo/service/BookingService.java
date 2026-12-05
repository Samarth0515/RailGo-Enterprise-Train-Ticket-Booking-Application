package com.railgo.service;

import com.railgo.dto.BookingDto;
import com.railgo.dto.TrainDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.exception.SeatUnavailableException;
import com.railgo.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingService {

    private final BookingRepository bookingRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final StationRepository stationRepository;
    private final SeatRepository seatRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final PaymentRepository paymentRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final FareService fareService;
    private final TrainStopRepository trainStopRepository;
    private final RailwayTimeSupport railwayTimeSupport;

    @Value("${app.booking.seat-lock-timeout-minutes:5}")
    private int seatLockTimeoutMinutes;

    @Value("${app.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    private static final SecureRandom RANDOM = new SecureRandom();

    @Transactional
    public TrainDto.LockSeatsResponse lockSeats(TrainDto.LockSeatsRequest request, Long userId) {
        if (request.getScheduleId() == null || request.getSeatIds() == null || request.getSeatIds().isEmpty()) {
            throw new BadRequestException("scheduleId and at least one seatId are required");
        }

        List<Long> distinctSeatIds = request.getSeatIds().stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        if (distinctSeatIds.isEmpty()) {
            throw new BadRequestException("At least one valid seatId is required");
        }

        TrainSchedule schedule = trainScheduleRepository.findById(request.getScheduleId())
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + request.getScheduleId()));

        Train train = schedule.getTrain();
        validateScheduleAndTrainOpen(schedule, train);

        StopSegment segment = resolveAndValidateSegment(schedule, train, request.getFromStationId(), request.getToStationId());
        int fromSeq = segment.fromStop().getStopNumber();
        int toSeq = segment.toStop().getStopNumber();
        int requiredLegs = toSeq - fromSeq;

        List<Seat> requestedSeats = seatRepository.findAllById(distinctSeatIds);
        if (requestedSeats.size() != distinctSeatIds.size()) {
            throw new BadRequestException("Some selected seats do not exist");
        }
        for (Seat seat : requestedSeats) {
            if (!Objects.equals(seat.getCoach().getTrain().getId(), train.getId())) {
                throw new BadRequestException("Seat " + seat.getId() + " does not belong to this train");
            }
            if (request.getCoachType() != null && seat.getCoach().getCoachType() != request.getCoachType()) {
                throw new BadRequestException("Seat " + seat.getCoach().getCoachNumber() + "-" + seat.getSeatNumber() + " does not belong to requested class " + request.getCoachType().getCode());
            }
        }

        List<SeatLegInventory> legRows = seatLegInventoryRepository.findWithLockByScheduleAndSeatIdsAndLegRange(
                schedule, distinctSeatIds, fromSeq, toSeq);

        if (legRows.size() != distinctSeatIds.size() * requiredLegs) {
            throw new BadRequestException("Seat-leg inventory is incomplete for this schedule segment");
        }

        LocalDateTime now = railwayTimeSupport.nowDateTime();
        LocalDateTime lockExpiry = now.plusMinutes(seatLockTimeoutMinutes);

        for (SeatLegInventory leg : legRows) {
            if (leg.getStatus() == SeatLegStatus.BOOKED) {
                throw new SeatUnavailableException("Seat " + leg.getSeat().getCoach().getCoachNumber() + "-" + leg.getSeat().getSeatNumber() + " is already booked on leg " + leg.getLegIndex());
            }
            if (leg.getStatus() == SeatLegStatus.HELD
                    && leg.getLockedUntil() != null
                    && leg.getLockedUntil().isAfter(now)
                    && !Objects.equals(leg.getLockedByUserId(), userId)) {
                throw new SeatUnavailableException("Seat " + leg.getSeat().getCoach().getCoachNumber() + "-" + leg.getSeat().getSeatNumber() + " is currently held by another passenger. Please pick another seat or retry later.");
            }
            leg.setStatus(SeatLegStatus.HELD);
            leg.setLockedUntil(lockExpiry);
            leg.setLockedByUserId(userId);
        }

        seatLegInventoryRepository.saveAll(legRows);

        return TrainDto.LockSeatsResponse.builder()
                .success(true)
                .message("Seats temporarily locked for " + seatLockTimeoutMinutes + " minutes")
                .lockedSeatIds(distinctSeatIds)
                .lockDurationSeconds(seatLockTimeoutMinutes * 60)
                .build();
    }

    @Transactional
    public BookingDto.BookingResponse createBooking(BookingDto.CreateBookingRequest request, Long userId) {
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

        double distanceKm = Math.abs(toStop.getDistanceFromSourceKm() - fromStop.getDistanceFromSourceKm());
        FareService.FareBreakdown fare = fareService.calculateFare(distanceKm, request.getCoachType(), request.getPassengers().size());

        LocalDateTime now = railwayTimeSupport.nowDateTime();

        // Collect & validate explicit seat selections in deterministic sorted lock order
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
                    throw new BadRequestException("Seat " + s.getCoach().getCoachNumber() + "-" + s.getSeatNumber() + " belongs to class " + s.getCoach().getCoachType().getCode() + ", not " + request.getCoachType().getCode());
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
                            && leg.getLockedUntil().isAfter(now)
                            && !Objects.equals(leg.getLockedByUserId(), userId)) {
                        throw new SeatUnavailableException("Seat " + s.getCoach().getCoachNumber() + "-" + s.getSeatNumber() + " hold expired or was claimed by another passenger. Please re-select seats and retry.");
                    }
                }
                lockedLegsBySeatId.put(sid, sLegs);
            }
        }

        // Resolve auto-allocated seats deterministically if any passenger did not specify a seatId
        List<Long> candidateAutoSeatIds = null;
        int autoCursor = 0;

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
                .bookingDate(now)
                .status(BookingStatus.CONFIRMED)
                .baseFare(fare.getBaseFare())
                .reservationFee(fare.getReservationFee())
                .gst(fare.getGst())
                .totalAmount(fare.getTotalFare())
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

        List<SeatLegInventory> legsToConfirm = new ArrayList<>();
        List<Passenger> passengers = new ArrayList<>();
        Set<Long> claimedSeatIdsInTx = new HashSet<>(uniqueExplicitIds);

        for (BookingDto.PassengerRequest pReq : request.getPassengers()) {
            Seat allocatedSeat;
            List<SeatLegInventory> allocatedLegs;

            if (pReq.getSeatId() != null) {
                allocatedSeat = seatById.get(pReq.getSeatId());
                allocatedLegs = lockedLegsBySeatId.get(pReq.getSeatId());
            } else {
                if (candidateAutoSeatIds == null) {
                    candidateAutoSeatIds = seatLegInventoryRepository.findAvailableSeatIdsAcrossLegs(
                            schedule, train, request.getCoachType(), fromSeq, toSeq, requiredLegs, now);
                }

                allocatedSeat = null;
                allocatedLegs = null;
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
                                    && (leg.getLockedUntil() == null || !leg.getLockedUntil().isAfter(now))))) {
                        allocatedSeat = candSeat;
                        allocatedLegs = candLegs;
                        claimedSeatIdsInTx.add(candSeatId);
                        break;
                    }
                }

                if (allocatedSeat == null || allocatedLegs == null) {
                    throw new SeatUnavailableException("No seats available across all segments in class " + request.getCoachType().getDisplayName());
                }
            }

            legsToConfirm.addAll(allocatedLegs);

            Passenger passenger = Passenger.builder()
                    .booking(booking)
                    .name(pReq.getName().trim())
                    .age(pReq.getAge())
                    .gender(pReq.getGender().toUpperCase())
                    .seatPreference(pReq.getSeatPreference())
                    .allocatedCoach(allocatedSeat.getCoach().getCoachNumber())
                    .allocatedSeatNumber(allocatedSeat.getSeatNumber())
                    .allocatedSeatType(allocatedSeat.getSeatType())
                    .build();

            passengers.add(passenger);
        }

        booking.setPassengers(passengers);
        Booking savedBooking = bookingRepository.save(booking);

        for (SeatLegInventory leg : legsToConfirm) {
            leg.setStatus(SeatLegStatus.BOOKED);
            leg.setBooking(savedBooking);
            leg.setLockedUntil(null);
            leg.setLockedByUserId(null);
        }
        seatLegInventoryRepository.saveAll(legsToConfirm);

        String txnId = "TXN" + System.currentTimeMillis() + (100 + RANDOM.nextInt(900));
        Payment payment = Payment.builder()
                .booking(savedBooking)
                .transactionId(txnId)
                .amount(savedBooking.getTotalAmount())
                .paymentMethod(request.getPaymentMethod())
                .status(PaymentStatus.SUCCESS)
                .paymentReference(request.getPaymentReference() != null ? request.getPaymentReference() : "REF-" + pnr)
                .createdAt(now)
                .build();
        paymentRepository.save(payment);

        Notification notification = Notification.builder()
                .user(user)
                .title("Ticket Confirmed: PNR " + pnr)
                .message("Your booking for " + train.getTrainName() + " (" + train.getTrainNumber() + ") boarding on " + segment.boardingDate() + " is confirmed!")
                .type(NotificationType.BOOKING_CONFIRMED)
                .isRead(false)
                .build();
        notificationRepository.save(notification);

        return mapBookingToResponse(savedBooking, fromStop.getDepartureTime(), toStop.getArrivalTime(), payment);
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
        Booking booking = bookingRepository.findByPnrAndUserId(pnr, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        return performCancellation(booking, pnr);
    }

    @Transactional
    public BookingDto.CancelBookingResponse cancelBookingAsAdmin(String pnr, Long adminUserId) {
        Booking booking = bookingRepository.findByPnr(pnr)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + pnr));
        log.info("Admin userId={} initiated cancellation for booking PNR={}", adminUserId, pnr);
        return performCancellation(booking, pnr);
    }

    private BookingDto.CancelBookingResponse performCancellation(Booking booking, String pnr) {
        if (booking.getStatus() == BookingStatus.CANCELLED) {
            throw new BadRequestException("Booking with PNR " + pnr + " is already cancelled");
        }

        // Release strictly the legs allocated to this booking
        List<SeatLegInventory> allocatedLegs = seatLegInventoryRepository.findWithLockByBookingId(booking.getId());
        if (!allocatedLegs.isEmpty()) {
            for (SeatLegInventory leg : allocatedLegs) {
                leg.setStatus(SeatLegStatus.AVAILABLE);
                leg.setBooking(null);
                leg.setLockedUntil(null);
                leg.setLockedByUserId(null);
            }
            seatLegInventoryRepository.saveAll(allocatedLegs);
        }

        LocalDateTime now = railwayTimeSupport.nowDateTime();
        double refund = fareService.calculateCancellationRefund(booking.getTotalAmount(), booking.getCoachType());
        double cancellationFee = fareService.getCancellationFee(booking.getCoachType());

        booking.setStatus(BookingStatus.CANCELLED);
        booking.setCancelledAt(now);
        booking.setCancellationRefund(refund);
        bookingRepository.save(booking);

        String refundTxnId = "REF" + System.currentTimeMillis() + (100 + RANDOM.nextInt(900));
        Payment refundPayment = Payment.builder()
                .booking(booking)
                .transactionId(refundTxnId)
                .amount(refund)
                .paymentMethod(PaymentMethod.UPI)
                .status(PaymentStatus.REFUNDED)
                .paymentReference("CANCEL-" + pnr)
                .createdAt(now)
                .build();
        paymentRepository.save(refundPayment);

        Notification notification = Notification.builder()
                .user(booking.getUser())
                .title("Booking Cancelled: PNR " + pnr)
                .message("Your booking has been cancelled. Refund of ₹" + refund + " has been initiated to your original payment method.")
                .type(NotificationType.REFUND_PROCESSED)
                .isRead(false)
                .build();
        notificationRepository.save(notification);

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
    @Transactional
    public void releaseExpiredLocks() {
        if (!schedulerEnabled) {
            return;
        }
        releaseExpiredLocksNow();
    }

    @Transactional
    public int releaseExpiredLocksNow() {
        LocalDateTime now = railwayTimeSupport.nowDateTime();
        List<SeatLegInventory> expired = seatLegInventoryRepository.findExpiredHolds(now);
        if (!expired.isEmpty()) {
            log.info("Releasing {} expired seat-leg hold(s)", expired.size());
            for (SeatLegInventory inv : expired) {
                inv.setStatus(SeatLegStatus.AVAILABLE);
                inv.setLockedUntil(null);
                inv.setLockedByUserId(null);
            }
            seatLegInventoryRepository.saveAll(expired);
        }
        return expired.size();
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

        TrainStop fromStop;
        TrainStop toStop;
        if (fromStationId != null && toStationId != null) {
            fromStop = stops.stream()
                    .filter(s -> Objects.equals(s.getStation().getId(), fromStationId))
                    .findFirst()
                    .orElseThrow(() -> new BadRequestException("Origin stop not on train route"));
            toStop = stops.stream()
                    .filter(s -> Objects.equals(s.getStation().getId(), toStationId))
                    .findFirst()
                    .orElseThrow(() -> new BadRequestException("Destination stop not on train route"));
        } else {
            fromStop = stops.get(0);
            toStop = stops.get(stops.size() - 1);
        }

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
        String pnr;
        do {
            long number = 1000000000L + (long) (RANDOM.nextDouble() * 9000000000L);
            pnr = String.valueOf(number);
        } while (bookingRepository.findByPnr(pnr).isPresent());
        return pnr;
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
                .cancellationRefund(b.getCancellationRefund())
                .cancelledAt(b.getCancelledAt())
                .passengers(passengerResponses)
                .payment(paymentSummary)
                .build();
    }
}
