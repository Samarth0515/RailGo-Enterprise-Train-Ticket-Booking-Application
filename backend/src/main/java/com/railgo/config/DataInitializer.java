package com.railgo.config;

import com.railgo.entity.*;
import com.railgo.repository.*;
import com.railgo.service.RailwayTimeSupport;
import com.railgo.service.ScheduleInventoryService;
import com.railgo.service.SeatLayoutHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Component
@Profile("!prod")
@ConditionalOnProperty(name = "app.seed.demo", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final StationRepository stationRepository;
    private final TrainRepository trainRepository;
    private final TrainStopRepository trainStopRepository;
    private final CoachRepository coachRepository;
    private final SeatRepository seatRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final QuotaConfigRepository quotaConfigRepository;
    private final ScheduleInventoryService scheduleInventoryService;
    private final RailwayTimeSupport railwayTimeSupport;
    private final BookingRepository bookingRepository;
    private final PassengerRepository passengerRepository;
    private final PaymentRepository paymentRepository;
    private final NotificationRepository notificationRepository;
    private final PasswordEncoder passwordEncoder;
    private final PlatformTransactionManager transactionManager;

    @Value("${app.seed.admin-email:}")
    private String adminEmail;

    @Value("${app.seed.admin-password:}")
    private String adminPassword;

    @Value("${app.seed.user-email:}")
    private String userEmail;

    @Value("${app.seed.user-password:}")
    private String userPassword;

    @Override
    public void run(String... args) {
        log.info("Opt-in dev seeding active (idempotent per entity)...");

        seedAdminUserIfConfigured();
        User demoUser = seedDemoUserIfConfigured();

        // 2. Seed Stations idempotently
        Station csmt = getOrCreateStation("CSMT", "Chhatrapati Shivaji Maharaj Terminus", "Mumbai", "Maharashtra");
        Station pune = getOrCreateStation("PUNE", "Pune Junction", "Pune", "Maharashtra");
        Station kyn  = getOrCreateStation("KYN", "Kalyan Junction", "Kalyan", "Maharashtra");
        Station lnl  = getOrCreateStation("LNL", "Lonavala", "Lonavala", "Maharashtra");
        Station bct  = getOrCreateStation("BCT", "Mumbai Central", "Mumbai", "Maharashtra");
        Station st   = getOrCreateStation("ST", "Surat", "Surat", "Gujarat");
        Station brc  = getOrCreateStation("BRC", "Vadodara Junction", "Vadodara", "Gujarat");
        Station kota = getOrCreateStation("KOTA", "Kota Junction", "Kota", "Rajasthan");
        Station ndls = getOrCreateStation("NDLS", "New Delhi", "New Delhi", "Delhi");
        Station sbc  = getOrCreateStation("SBC", "KSR Bengaluru City", "Bengaluru", "Karnataka");
        Station mas  = getOrCreateStation("MAS", "MGR Chennai Central", "Chennai", "Tamil Nadu");
        getOrCreateStation("HWH", "Howrah Junction", "Kolkata", "West Bengal");
        getOrCreateStation("KOP", "Chhatrapati Shahu Maharaj Terminus", "Kolhapur", "Maharashtra");

        // 3. Seed Trains idempotently
        Train deccan = getOrCreateTrain(
                "12123", "Deccan Express", TrainType.EXPRESS,
                csmt, pune, "07:00", "10:30", 192.0, "ALL",
                List.of(
                        new StopSpec(csmt, 1, "07:00", "07:00", 0.0, 1, 0, "18"),
                        new StopSpec(kyn,  2, "07:42", "07:45", 54.0, 1, 3, "4"),
                        new StopSpec(lnl,  3, "09:00", "09:02", 128.0, 1, 2, "1"),
                        new StopSpec(pune, 4, "10:30", "10:30", 192.0, 1, 0, "1")
                ),
                List.of(
                        new CoachSpec("A1", CoachType.FIRST_AC, 24),
                        new CoachSpec("B1", CoachType.THREE_TIER_AC, 64),
                        new CoachSpec("B2", CoachType.THREE_TIER_AC, 64),
                        new CoachSpec("S1", CoachType.SLEEPER, 72),
                        new CoachSpec("S2", CoachType.SLEEPER, 72),
                        new CoachSpec("D1", CoachType.SECOND_SEATING, 108)
                )
        );

        Train deccanQueen = getOrCreateTrain(
                "12124", "Deccan Queen Superfast", TrainType.SUPERFAST,
                pune, csmt, "07:15", "10:25", 192.0, "ALL",
                List.of(
                        new StopSpec(pune, 1, "07:15", "07:15", 0.0, 1, 0, "5"),
                        new StopSpec(lnl,  2, "08:14", "08:15", 64.0, 1, 1, "2"),
                        new StopSpec(kyn,  3, "09:33", "09:35", 138.0, 1, 2, "6"),
                        new StopSpec(csmt, 4, "10:25", "10:25", 192.0, 1, 0, "8")
                ),
                List.of(
                        new CoachSpec("CC1", CoachType.CHAIR_CAR, 75),
                        new CoachSpec("CC2", CoachType.CHAIR_CAR, 75),
                        new CoachSpec("D1", CoachType.SECOND_SEATING, 108),
                        new CoachSpec("D2", CoachType.SECOND_SEATING, 108)
                )
        );

        Train pragati = getOrCreateTrain(
                "12125", "Pragati Superfast Express", TrainType.SUPERFAST,
                csmt, pune, "16:25", "19:50", 192.0, "ALL",
                List.of(
                        new StopSpec(csmt, 1, "16:25", "16:25", 0.0, 1, 0, "12"),
                        new StopSpec(kyn,  2, "17:18", "17:20", 54.0, 1, 2, "5"),
                        new StopSpec(lnl,  3, "18:40", "18:42", 128.0, 1, 2, "1"),
                        new StopSpec(pune, 4, "19:50", "19:50", 192.0, 1, 0, "2")
                ),
                List.of(
                        new CoachSpec("B1", CoachType.THREE_TIER_AC, 64),
                        new CoachSpec("CC1", CoachType.CHAIR_CAR, 75),
                        new CoachSpec("S1", CoachType.SLEEPER, 72)
                )
        );

        Train rajdhani = getOrCreateTrain(
                "12951", "Mumbai Tejas Rajdhani Express", TrainType.RAJDHANI,
                bct, ndls, "17:00", "08:32", 1386.0, "ALL",
                List.of(
                        new StopSpec(bct,  1, "17:00", "17:00", 0.0, 1, 0, "1"),
                        new StopSpec(st,   2, "19:43", "19:48", 263.0, 1, 5, "1"),
                        new StopSpec(brc,  3, "21:06", "21:16", 392.0, 1, 10, "2"),
                        new StopSpec(kota, 4, "03:15", "03:20", 920.0, 2, 5, "1"),
                        new StopSpec(ndls, 5, "08:32", "08:32", 1386.0, 2, 0, "1")
                ),
                List.of(
                        new CoachSpec("H1", CoachType.FIRST_AC, 24),
                        new CoachSpec("A1", CoachType.TWO_TIER_AC, 48),
                        new CoachSpec("A2", CoachType.TWO_TIER_AC, 48),
                        new CoachSpec("B1", CoachType.THREE_TIER_AC, 64),
                        new CoachSpec("B2", CoachType.THREE_TIER_AC, 64)
                )
        );

        Train vandeBharat = getOrCreateTrain(
                "20608", "Vande Bharat Express", TrainType.VANDE_BHARAT,
                sbc, mas, "05:45", "10:10", 359.0, "ALL",
                List.of(
                        new StopSpec(sbc, 1, "05:45", "05:45", 0.0, 1, 0, "1"),
                        new StopSpec(mas, 2, "10:10", "10:10", 359.0, 1, 0, "2")
                ),
                List.of(
                        new CoachSpec("EC1", CoachType.FIRST_AC, 24),
                        new CoachSpec("C1", CoachType.CHAIR_CAR, 75),
                        new CoachSpec("C2", CoachType.CHAIR_CAR, 75),
                        new CoachSpec("C3", CoachType.CHAIR_CAR, 75)
                )
        );

        // 4. Seed Schedules and Canonical Per-Leg Seat Inventories idempotently for today + 14 days
        LocalDate today = railwayTimeSupport.today();
        List<Train> allTrains = List.of(deccan, deccanQueen, pragati, rajdhani, vandeBharat);
        TrainSchedule sampleDeccanSchedule = null;

        for (Train train : allTrains) {
            for (int day = 0; day <= 14; day++) {
                LocalDate journeyDate = today.plusDays(day);
                TrainSchedule schedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, journeyDate);
                if (train.equals(deccan) && day == 6) {
                    sampleDeccanSchedule = schedule;
                }
            }
        }

        // 5. Seed a Sample Booking only if demoUser exists and sample PNR is not present
        final TrainSchedule finalSampleDeccanSchedule = sampleDeccanSchedule;
        if (demoUser != null && finalSampleDeccanSchedule != null && bookingRepository.findByPnr("4527819234").isEmpty()) {
            new TransactionTemplate(transactionManager).executeWithoutResult(txStatus -> {
                if (bookingRepository.findByPnr("4527819234").isPresent()) {
                    return;
                }
                List<TrainStop> deccanStops = trainStopRepository.findByTrainOrderByStopNumberAsc(deccan);
                int deccanFromSeq = deccanStops.isEmpty() ? 1 : deccanStops.get(0).getStopNumber();
                int deccanToSeq = deccanStops.isEmpty() ? 2 : deccanStops.get(deccanStops.size() - 1).getStopNumber();

                Booking sampleBooking = Booking.builder()
                        .pnr("4527819234")
                        .user(demoUser)
                        .trainSchedule(finalSampleDeccanSchedule)
                        .fromStation(csmt)
                        .toStation(pune)
                        .coachType(CoachType.THREE_TIER_AC)
                        .journeyDate(finalSampleDeccanSchedule.getJourneyDate())
                        .boardingDate(finalSampleDeccanSchedule.getJourneyDate())
                        .arrivalDate(finalSampleDeccanSchedule.getJourneyDate())
                        .fromStopNumber(deccanFromSeq)
                        .toStopNumber(deccanToSeq)
                        .bookingDate(railwayTimeSupport.nowDateTime().minusDays(1))
                        .status(BookingStatus.CONFIRMED)
                        .baseFare(1500.0)
                        .reservationFee(40.0)
                        .gst(75.0)
                        .totalAmount(1615.0)
                        .snapshotTrainNumber(deccan.getTrainNumber())
                        .snapshotTrainName(deccan.getTrainName())
                        .snapshotFromStationCode(csmt.getCode())
                        .snapshotFromStationName(csmt.getName())
                        .snapshotToStationCode(pune.getCode())
                        .snapshotToStationName(pune.getName())
                        .snapshotDepartureTime("07:00")
                        .snapshotArrivalTime("10:30")
                        .snapshotRouteVersion(deccan.getRouteVersion())
                        .build();
                Booking savedSampleBooking = bookingRepository.save(sampleBooking);

                Passenger p1 = Passenger.builder()
                        .booking(savedSampleBooking)
                        .name("Demo Passenger One")
                        .age(24)
                        .gender("MALE")
                        .seatPreference("WINDOW")
                        .allocatedCoach("B2")
                        .allocatedSeatNumber(41)
                        .allocatedSeatType(SeatType.LOWER)
                        .build();

                Passenger p2 = Passenger.builder()
                        .booking(savedSampleBooking)
                        .name("Demo Passenger Two")
                        .age(22)
                        .gender("FEMALE")
                        .seatPreference("AISLE")
                        .allocatedCoach("B2")
                        .allocatedSeatNumber(42)
                        .allocatedSeatType(SeatType.MIDDLE)
                        .build();

                passengerRepository.saveAll(List.of(p1, p2));

                Coach b2 = coachRepository.findByTrainAndCoachNumber(deccan, "B2").orElse(null);
                if (b2 != null) {
                    markSeatBookedForSegment(finalSampleDeccanSchedule, b2, 41, deccanFromSeq, deccanToSeq, savedSampleBooking);
                    markSeatBookedForSegment(finalSampleDeccanSchedule, b2, 42, deccanFromSeq, deccanToSeq, savedSampleBooking);
                }

                Payment payment = Payment.builder()
                        .booking(savedSampleBooking)
                        .transactionId("TXN9842109842")
                        .amount(1615.0)
                        .paymentMethod(PaymentMethod.UPI)
                        .status(PaymentStatus.SUCCESS)
                        .paymentReference("SYNTH-SEED-09842")
                        .createdAt(railwayTimeSupport.nowDateTime().minusDays(1))
                        .build();
                paymentRepository.save(payment);

                Notification notification = Notification.builder()
                        .user(demoUser)
                        .title("Ticket Confirmed: PNR 4527819234")
                        .message("Your booking for Deccan Express (12123) from CSMT to PUNE is confirmed for " + finalSampleDeccanSchedule.getJourneyDate())
                        .type(NotificationType.BOOKING_CONFIRMED)
                        .isRead(false)
                        .build();
                notificationRepository.save(notification);
            });
        }

        seedDefaultQuotasForDemoSchedules();

        log.info("Opt-in dev seeding completed.");
    }

    private void seedDefaultQuotasForDemoSchedules() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            java.time.Instant now = railwayTimeSupport.nowInstant();
            for (TrainSchedule schedule : trainScheduleRepository.findAll()) {
                if (!quotaConfigRepository.findByTrainSchedule(schedule).isEmpty()) {
                    continue;
                }
                java.util.Set<CoachType> classTypes = new java.util.LinkedHashSet<>();
                for (Coach c : coachRepository.findByTrainOrderByCoachNumberAsc(schedule.getTrain())) {
                    classTypes.add(c.getCoachType());
                }
                for (CoachType ct : classTypes) {
                    int racCap = (ct == CoachType.SLEEPER || ct == CoachType.THREE_TIER_AC) ? 2 : 0;
                    quotaConfigRepository.save(QuotaConfig.builder()
                            .trainSchedule(schedule)
                            .coachType(ct)
                            .quotaCode(QuotaCode.GENERAL)
                            .allocatedSeats(0)
                            .racCapacity(racCap)
                            .waitlistCapacity(15)
                            .enabled(true)
                            .createdAt(now)
                            .updatedAt(now)
                            .build());

                    quotaConfigRepository.save(QuotaConfig.builder()
                            .trainSchedule(schedule)
                            .coachType(ct)
                            .quotaCode(QuotaCode.TATKAL)
                            .allocatedSeats(4)
                            .racCapacity(0)
                            .waitlistCapacity(6)
                            .maxPassengersPerBooking(4)
                            .tatkalFeeRate(new java.math.BigDecimal("0.25"))
                            .enabled(true)
                            .createdAt(now)
                            .updatedAt(now)
                            .build());
                }
            }
        });
    }

    private void seedAdminUserIfConfigured() {
        if (!StringUtils.hasText(adminEmail) || !StringUtils.hasText(adminPassword)) {
            log.info("Skipping demo admin user creation (APP_DEMO_ADMIN_EMAIL / APP_DEMO_ADMIN_PASSWORD not set).");
            return;
        }
        String normalizedEmail = adminEmail.trim().toLowerCase();
        if (userRepository.findByEmail(normalizedEmail).isPresent()) {
            return;
        }
        User admin = User.builder()
                .name("RailGo Dev Admin")
                .email(normalizedEmail)
                .mobile("9000000000")
                .password(passwordEncoder.encode(adminPassword))
                .role(Role.ROLE_ADMIN)
                .dateOfBirth(LocalDate.of(1990, 1, 1))
                .gender("Other")
                .address("Dev Environment")
                .build();
        userRepository.save(admin);
    }

    private User seedDemoUserIfConfigured() {
        if (!StringUtils.hasText(userEmail) || !StringUtils.hasText(userPassword)) {
            log.info("Skipping demo passenger user creation (APP_DEMO_USER_EMAIL / APP_DEMO_USER_PASSWORD not set).");
            return null;
        }
        String normalizedEmail = userEmail.trim().toLowerCase();
        return userRepository.findByEmail(normalizedEmail).orElseGet(() ->
                userRepository.save(User.builder()
                        .name("RailGo Dev Passenger")
                        .email(normalizedEmail)
                        .mobile("9000000001")
                        .password(passwordEncoder.encode(userPassword))
                        .role(Role.ROLE_USER)
                        .dateOfBirth(LocalDate.of(1998, 5, 15))
                        .gender("Other")
                        .address("Dev Environment")
                        .build()));
    }

    private void markSeatBookedForSegment(
            TrainSchedule schedule,
            Coach coach,
            int seatNumber,
            int fromSeq,
            int toSeq,
            Booking booking) {
        seatRepository.findByCoachAndSeatNumber(coach, seatNumber).ifPresent(seat -> {
            List<SeatLegInventory> legs = seatLegInventoryRepository.findWithLockByScheduleAndSeatAndLegRange(
                    schedule, seat, fromSeq, toSeq);
            for (SeatLegInventory leg : legs) {
                leg.setStatus(SeatLegStatus.BOOKED);
                leg.setBooking(booking);
                leg.setLockedUntil(null);
                leg.setLockedByUserId(null);
            }
            seatLegInventoryRepository.saveAll(legs);
        });
    }

    private Station getOrCreateStation(String code, String name, String city, String state) {
        return stationRepository.findByCodeIgnoreCase(code)
                .orElseGet(() -> stationRepository.save(Station.builder()
                        .code(code)
                        .name(name)
                        .city(city)
                        .state(state)
                        .build()));
    }

    private record StopSpec(Station station, int stopNumber, String arr, String dep, double dist, int day, int halt, String platform) {}

    private record CoachSpec(String coachNumber, CoachType coachType, int totalSeats) {}

    private Train getOrCreateTrain(
            String trainNumber, String trainName, TrainType trainType,
            Station source, Station destination, String dep, String arr,
            double totalDist, String runsOnDays,
            List<StopSpec> stops, List<CoachSpec> coaches) {
        return trainRepository.findByTrainNumber(trainNumber).orElseGet(() -> {
            Train train = trainRepository.save(Train.builder()
                    .trainNumber(trainNumber)
                    .trainName(trainName)
                    .trainType(trainType)
                    .sourceStation(source)
                    .destinationStation(destination)
                    .departureTime(dep)
                    .arrivalTime(arr)
                    .totalDistanceKm(totalDist)
                    .runsOnDays(runsOnDays)
                    .status(TrainStatus.ACTIVE)
                    .build());

            for (StopSpec s : stops) {
                trainStopRepository.save(TrainStop.builder()
                        .train(train)
                        .station(s.station)
                        .stopNumber(s.stopNumber)
                        .arrivalTime(s.arr)
                        .departureTime(s.dep)
                        .distanceFromSourceKm(s.dist)
                        .dayNumber(s.day)
                        .haltMinutes(s.halt)
                        .platform(s.platform)
                        .build());
            }

            createCoachesForTrain(train, coaches);
            return train;
        });
    }

    private void createCoachesForTrain(Train train, List<CoachSpec> specs) {
        for (CoachSpec spec : specs) {
            Coach coach = coachRepository.save(Coach.builder()
                    .train(train)
                    .coachNumber(spec.coachNumber)
                    .coachType(spec.coachType)
                    .totalSeats(spec.totalSeats)
                    .build());

            seatRepository.saveAll(SeatLayoutHelper.buildSeatsForCoach(coach));
        }
    }
}
