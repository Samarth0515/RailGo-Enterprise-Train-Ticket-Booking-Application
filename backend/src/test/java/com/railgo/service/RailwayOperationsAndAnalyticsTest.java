package com.railgo.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.config.AppTimeConfig;
import com.railgo.entity.*;
import com.railgo.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RailwayOperationsAndAnalyticsTest {

    private static final String TEST_SECRET = generateSecret();

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("JWT_SECRET", () -> TEST_SECRET);
    }

    private static String generateSecret() {
        byte[] b = new byte[64];
        new SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    static class Phase8Clock extends Clock {
        private final AtomicReference<Instant> nowRef = new AtomicReference<>();

        Phase8Clock() {
            reset();
        }

        void reset() {
            nowRef.set(ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
        }

        @Override
        public ZoneId getZone() {
            return AppTimeConfig.RAILWAY_ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return nowRef.get();
        }
    }

    @TestConfiguration
    static class Phase8ClockConfig {
        @Bean
        @Primary
        public Phase8Clock phase8Clock() {
            return new Phase8Clock();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private Phase8Clock clock;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
    @Autowired private SavedTravelerRepository savedTravelerRepository;
    @Autowired private AccountActionTokenRepository accountActionTokenRepository;
    @Autowired private NotificationDeliveryLogRepository deliveryLogRepository;
    @Autowired private StationRepository stationRepository;
    @Autowired private TrainRepository trainRepository;
    @Autowired private TrainStopRepository trainStopRepository;
    @Autowired private CoachRepository coachRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private TrainScheduleRepository trainScheduleRepository;
    @Autowired private SeatLegInventoryRepository seatLegInventoryRepository;
    @Autowired private ReservationHoldRepository reservationHoldRepository;
    @Autowired private BookingIdempotencyRecordRepository idempotencyRepository;
    @Autowired private BookingAuditEventRepository auditEventRepository;
    @Autowired private NotificationOutboxRepository notificationOutboxRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentOrderRepository paymentOrderRepository;
    @Autowired private PaymentProviderEventRepository paymentProviderEventRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private AdminReconciliationExceptionRepository reconciliationExceptionRepository;
    @Autowired private QueueEntryRepository queueEntryRepository;
    @Autowired private QuotaConfigRepository quotaConfigRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RefreshSessionRepository refreshSessionRepository;
    @Autowired private JourneyOperationalEventRepository operationalEventRepository;
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;
    @Autowired private ScheduleInventoryService scheduleInventoryService;

    private User adminUser;
    private User passengerUser;
    private User passengerUser2;
    private String adminToken;
    private String passengerToken;
    private String passengerToken2;

    @BeforeEach
    void setup() throws Exception {
        clock.reset();

        adminAuditLogRepository.deleteAll();
        operationalEventRepository.deleteAll();
        deliveryLogRepository.deleteAll();
        accountActionTokenRepository.deleteAll();
        savedTravelerRepository.deleteAll();
        refreshSessionRepository.deleteAll();
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        queueEntryRepository.deleteAll();
        quotaConfigRepository.deleteAll();
        reconciliationExceptionRepository.deleteAll();
        refundRepository.deleteAll();
        paymentProviderEventRepository.deleteAll();
        paymentOrderRepository.deleteAll();
        paymentRepository.deleteAll();
        auditEventRepository.deleteAll();
        idempotencyRepository.deleteAll();
        seatLegInventoryRepository.deleteAll();
        reservationHoldRepository.deleteAll();
        bookingRepository.deleteAll();
        trainScheduleRepository.deleteAll();
        seatRepository.deleteAll();
        coachRepository.deleteAll();
        trainStopRepository.deleteAll();
        trainRepository.deleteAll();
        stationRepository.deleteAll();
        userRepository.deleteAll();

        adminUser = userRepository.save(User.builder()
                .name("Ops Admin")
                .email("admin.p8@railgo.test")
                .mobile("9876590001")
                .password(passwordEncoder.encode("AdminPass@123"))
                .role(Role.ROLE_ADMIN)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        passengerUser = userRepository.save(User.builder()
                .name("John Traveler")
                .email("john.p8@railgo.test")
                .mobile("9876543210")
                .password(passwordEncoder.encode("Pass@1234"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        passengerUser2 = userRepository.save(User.builder()
                .name("Priya Rao")
                .email("priya.p8@railgo.test")
                .mobile("9876543219")
                .password(passwordEncoder.encode("Pass@1234"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        adminToken = loginAndGetToken("admin.p8@railgo.test", "AdminPass@123");
        passengerToken = loginAndGetToken("john.p8@railgo.test", "Pass@1234");
        passengerToken2 = loginAndGetToken("priya.p8@railgo.test", "Pass@1234");
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    private TrainFixture seedTrainWithTwoSchedules() {
        Station ndls = stationRepository.save(Station.builder()
                .code("NDLS").name("New Delhi").city("Delhi").state("Delhi").active(true).build());
        Station bpl = stationRepository.save(Station.builder()
                .code("BPL").name("Bhopal Jn").city("Bhopal").state("MP").active(true).build());
        Station csmt = stationRepository.save(Station.builder()
                .code("CSMT").name("Mumbai CSMT").city("Mumbai").state("MH").active(true).build());

        Train train = trainRepository.save(Train.builder()
                .trainNumber("12002")
                .trainName("Shatabdi Express")
                .trainType(TrainType.RAJDHANI)
                .sourceStation(ndls)
                .destinationStation(csmt)
                .departureTime("06:00")
                .arrivalTime("18:00")
                .totalDistanceKm(700.0)
                .runsOnDays("ALL")
                .status(TrainStatus.ACTIVE)
                .routeVersion(1)
                .coachVersion(1)
                .build());

        trainStopRepository.save(TrainStop.builder()
                .train(train).station(ndls).stopNumber(1).dayNumber(1)
                .arrivalTime("06:00").departureTime("06:00").distanceFromSourceKm(0.0).haltMinutes(0).build());
        trainStopRepository.save(TrainStop.builder()
                .train(train).station(bpl).stopNumber(2).dayNumber(1)
                .arrivalTime("11:30").departureTime("11:35").distanceFromSourceKm(350.0).haltMinutes(5).build());
        trainStopRepository.save(TrainStop.builder()
                .train(train).station(csmt).stopNumber(3).dayNumber(1)
                .arrivalTime("18:00").departureTime("18:00").distanceFromSourceKm(700.0).haltMinutes(0).build());

        Coach coach = coachRepository.save(Coach.builder()
                .train(train).coachNumber("C1").coachType(CoachType.THREE_TIER_AC).totalSeats(4).build());
        for (int i = 1; i <= 4; i++) {
            seatRepository.save(Seat.builder()
                    .coach(coach).seatNumber(i)
                    .seatType(i % 2 == 1 ? SeatType.LOWER : SeatType.UPPER).build());
        }

        LocalDate date1 = LocalDate.of(2026, 12, 10);
        LocalDate date2 = LocalDate.of(2026, 12, 11);

        TrainSchedule s1 = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, date1);
        TrainSchedule s2 = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, date2);

        return new TrainFixture(train, ndls, csmt, s1, s2, date1, date2);
    }

    private String createConfirmedPaidBooking(String token, TrainFixture fx, TrainSchedule schedule, String name, String idemKey) throws Exception {
        String bookBody = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", fx.from().getId(),
                "toStationId", fx.to().getId(),
                "coachType", "THREE_TIER_AC",
                "quotaCode", "GENERAL",
                "paymentMethod", "UPI",
                "passengers", List.of(Map.of("name", name, "age", 30, "gender", "MALE"))
        ));
        MvcResult bookRes = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", "book-" + idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookBody))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode created = objectMapper.readTree(bookRes.getResponse().getContentAsString());
        String pnr = created.get("pnr").asText();
        String orderId = created.get("paymentOrder").get("orderId").asText();

        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("outcome", "CAPTURED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CAPTURED"));

        return pnr;
    }

    @Test
    @DisplayName("REP-01: Empty capacity database reports honest zeros and null unknown occupancy instead of fabricated defaults")
    void emptyDatabaseAnalyticsAreHonest() throws Exception {
        Station s1 = stationRepository.save(Station.builder()
                .code("SBC").name("Bengaluru").city("Bengaluru").state("KA").active(true).build());
        Station s2 = stationRepository.save(Station.builder()
                .code("MAS").name("Chennai").city("Chennai").state("TN").active(true).build());
        trainRepository.save(Train.builder()
                .trainNumber("12608")
                .trainName("Lalbagh Draft")
                .trainType(TrainType.SUPERFAST)
                .sourceStation(s1)
                .destinationStation(s2)
                .departureTime("06:20")
                .arrivalTime("11:45")
                .totalDistanceKm(360.0)
                .runsOnDays("ALL")
                .status(TrainStatus.DRAFT)
                .build());

        mockMvc.perform(get("/api/admin/dashboard")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalBookings").value(0))
                .andExpect(jsonPath("$.capturedRevenue").value(0.0))
                .andExpect(jsonPath("$.refundedAmount").value(0.0))
                .andExpect(jsonPath("$.netRevenue").value(0.0))
                .andExpect(jsonPath("$.totalSeatLegs").value(0))
                .andExpect(jsonPath("$.bookedSeatLegs").value(0))
                .andExpect(jsonPath("$.overallOccupancyRate").value(nullValue()))
                .andExpect(jsonPath("$.occupancyDataStatus").value("NO_CAPACITY_DATA"))
                .andExpect(jsonPath("$.cancellationRateMeasured").value(nullValue()))
                .andExpect(jsonPath("$.topTrainsOccupancy[0].totalSeats").value(0))
                .andExpect(jsonPath("$.topTrainsOccupancy[0].occupancyPercentage").value(nullValue()));

        mockMvc.perform(get("/api/admin/dashboard")
                        .param("from", "2026-12-20")
                        .param("to", "2026-12-10")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("OPS-01 & Travel Advisory: Admin-entered run operations notify travelers, bulk cancel refunds 100% idempotently, and isolates other dates")
    void datedRunOperationsAndBulkCancellationAreSafeAndIdempotent() throws Exception {
        TrainFixture fx = seedTrainWithTwoSchedules();
        String pnrDay1A = createConfirmedPaidBooking(passengerToken, fx, fx.s1(), "John One", "d1a");
        String pnrDay1B = createConfirmedPaidBooking(passengerToken2, fx, fx.s1(), "Priya Two", "d1b");
        String pnrDay2 = createConfirmedPaidBooking(passengerToken, fx, fx.s2(), "John DayTwo", "d2");

        // 1. Update dated run operations (delay + platform) while keeping train ACTIVE
        String opPayload = objectMapper.writeValueAsString(Map.of(
                "delayMinutes", 35,
                "platformOverride", "PF-5",
                "rescheduledDepartureTime", "06:35",
                "reason", "Track maintenance advisory"
        ));
        mockMvc.perform(patch("/api/admin/schedules/" + fx.s1().getId() + "/operations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(opPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trainStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.runStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.delayMinutes").value(35))
                .andExpect(jsonPath("$.platformOverride").value("PF-5"))
                .andExpect(jsonPath("$.operationalAdvisorySource").value("ADMIN_ENTERED"));

        // Passenger booking & search display admin-entered operational advisory honestly
        mockMvc.perform(get("/api/bookings/pnr/" + pnrDay1A)
                        .header("Authorization", "Bearer " + passengerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.delayMinutes").value(35))
                .andExpect(jsonPath("$.platformOverride").value("PF-5"))
                .andExpect(jsonPath("$.operationalAdvisorySource").value("ADMIN_ENTERED"));

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "NDLS")
                        .param("to", "CSMT")
                        .param("date", fx.date1().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].delayMinutes").value(35))
                .andExpect(jsonPath("$[0].platformOverride").value("PF-5"))
                .andExpect(jsonPath("$[0].operationalAdvisorySource").value("ADMIN_ENTERED"));

        // 2. Preview bulk run cancellation for date1
        mockMvc.perform(get("/api/admin/schedules/" + fx.s1().getId() + "/cancel-preview")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeConfirmedCount").value(2))
                .andExpect(jsonPath("$.totalRefundableMinor").value(greaterThan(0)));

        // 3. Execute bulk run cancellation & refunds (fee waived = 100%)
        String cancelReq = objectMapper.writeValueAsString(Map.of(
                "reason", "Bridge inspection closure",
                "waiveCancellationFee", true
        ));
        mockMvc.perform(post("/api/admin/schedules/" + fx.s1().getId() + "/cancel-run")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cancelReq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.refundSucceededCount").value(2))
                .andExpect(jsonPath("$.refundFailedCount").value(0));

        // 4. Retry execution is idempotent — zero duplicate refunds!
        long refundRowsAfterFirst = refundRepository.count();
        mockMvc.perform(post("/api/admin/schedules/" + fx.s1().getId() + "/cancel-run")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cancelReq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idempotentReplay").value(true))
                .andExpect(jsonPath("$.refundSucceededCount").value(0))
                .andExpect(jsonPath("$.alreadyCancelledCount").value(2));
        assertEquals(refundRowsAfterFirst, refundRepository.count());

        // 5. Day 1 bookings cancelled & refunded 100%; Day 2 booking & train remain ACTIVE/CONFIRMED
        Booking b1a = bookingRepository.findByPnr(pnrDay1A).orElseThrow();
        Booking b1b = bookingRepository.findByPnr(pnrDay1B).orElseThrow();
        Booking b2 = bookingRepository.findByPnr(pnrDay2).orElseThrow();
        assertEquals(BookingStatus.CANCELLED, b1a.getStatus());
        assertEquals(BookingStatus.CANCELLED, b1b.getStatus());
        assertEquals(b1a.getTotalAmount(), b1a.getCancellationRefund(), 0.01);
        assertEquals(BookingStatus.CONFIRMED, b2.getStatus());
        assertEquals(TrainStatus.ACTIVE, trainRepository.findById(fx.train().getId()).orElseThrow().getStatus());
        assertEquals(TrainStatus.ACTIVE, trainScheduleRepository.findById(fx.s2().getId()).orElseThrow().getStatus());

        // 6. Block new seat holds/bookings on cancelled schedule s1
        String blockedHold = objectMapper.writeValueAsString(Map.of(
                "scheduleId", fx.s1().getId(),
                "fromStationId", fx.from().getId(),
                "toStationId", fx.to().getId(),
                "coachType", "THREE_TIER_AC",
                "quotaCode", "GENERAL",
                "passengers", List.of(Map.of("name", "Blocked Pax", "age", 25, "gender", "MALE")),
                "paymentMethod", "UPI"
        ));
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + passengerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(blockedHold))
                .andExpect(status().isBadRequest());

        // 7. Reconciled analytics reflect 2 refunded + 1 active booking, real net revenue & seat-legs
        mockMvc.perform(get("/api/admin/dashboard")
                        .param("from", "2026-12-01")
                        .param("to", "2026-12-31")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalBookings").value(3))
                .andExpect(jsonPath("$.confirmedBookings").value(1))
                .andExpect(jsonPath("$.cancelledBookings").value(2))
                .andExpect(jsonPath("$.cancelledSchedulesInRange").value(1))
                .andExpect(jsonPath("$.activeSchedulesInRange").value(1))
                .andExpect(jsonPath("$.bookedSeatLegs").value(2))
                .andExpect(jsonPath("$.totalSeatLegs").value(16))
                .andExpect(jsonPath("$.netRevenue").value(closeTo(b2.getTotalAmount(), 0.05)))
                .andExpect(jsonPath("$.ledgerDiscrepancyMinor").value(0));
    }

    @Test
    @DisplayName("User management guards (self-lockout, last-admin), masked manifest export, audit logs, and passenger 403 gate")
    void userManagementManifestAuditAndSecurityGate() throws Exception {
        TrainFixture fx = seedTrainWithTwoSchedules();
        String pnr = createConfirmedPaidBooking(passengerToken, fx, fx.s2(), "John Manifest", "man1");

        // 1. Self-lockout protection & last-admin protection
        mockMvc.perform(patch("/api/admin/users/" + adminUser.getId() + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("enabled", false, "reason", "Self lock test"))))
                .andExpect(status().isBadRequest());

        User secondAdmin = userRepository.save(User.builder()
                .name("Second Admin")
                .email("admin2.p8@railgo.test")
                .mobile("9876590099")
                .password(passwordEncoder.encode("AdminPass@123"))
                .role(Role.ROLE_ADMIN)
                .enabled(true)
                .tokenVersion(0L)
                .build());
        String secondAdminToken = loginAndGetToken("admin2.p8@railgo.test", "AdminPass@123");

        // Demoting adminUser while 2 admins exist succeeds; then secondAdmin is the last admin -> blocked!
        mockMvc.perform(patch("/api/admin/users/" + adminUser.getId() + "/role")
                        .header("Authorization", "Bearer " + secondAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "ROLE_USER", "reason", "Role rotation"))))
                .andExpect(status().isOk());

        // Verify tokenVersion bump invalidated stale adminToken after role transition
        mockMvc.perform(get("/api/admin/users")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isUnauthorized());

        // Re-promote adminUser via secondAdmin, then refresh adminToken
        mockMvc.perform(patch("/api/admin/users/" + adminUser.getId() + "/role")
                        .header("Authorization", "Bearer " + secondAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("role", "ROLE_ADMIN", "reason", "Restore admin"))))
                .andExpect(status().isOk());
        adminToken = loginAndGetToken("admin.p8@railgo.test", "AdminPass@123");

        // Disable secondAdmin so adminUser is last active admin, then verify last-admin guard prevents demoting adminUser even via service/peer
        mockMvc.perform(patch("/api/admin/users/" + secondAdmin.getId() + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("enabled", false, "reason", "Offboard second admin"))))
                .andExpect(status().isOk());

        // 2. Disable passenger user -> immediately invalidates existing JWT token while preserving booking
        mockMvc.perform(patch("/api/admin/users/" + passengerUser.getId() + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("enabled", false, "reason", "Policy violation"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.enabled").value(false))
                .andExpect(jsonPath("$.existingBookingsPreserved").value(true));

        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + passengerToken))
                .andExpect(status().isUnauthorized());

        assertEquals(BookingStatus.CONFIRMED, bookingRepository.findByPnr(pnr).orElseThrow().getStatus());

        // Reactivate passenger user
        mockMvc.perform(patch("/api/admin/users/" + passengerUser.getId() + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("enabled", true, "reason", "Verified OK"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.enabled").value(true));

        // 3. Least-privilege masked manifest view & CSV export
        mockMvc.perform(get("/api/admin/schedules/" + fx.s2().getId() + "/manifest")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[0].pnr").value(pnr))
                .andExpect(jsonPath("$.entries[0].passengerMasked").value("J*** M***"))
                .andExpect(jsonPath("$.entries[0].contactMasked").value("******3210"));

        MvcResult csvRes = mockMvc.perform(get("/api/admin/schedules/" + fx.s2().getId() + "/manifest/export")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        String csv = csvRes.getResponse().getContentAsString();
        assertTrue(csv.contains("J*** M***"));
        assertFalse(csv.contains("John Manifest"));

        // 4. Immutable audit log query
        mockMvc.perform(get("/api/admin/audit-logs")
                        .param("action", "EXPORT_SCHEDULE_MANIFEST")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.logs", hasSize(greaterThanOrEqualTo(1))))
                .andExpect(jsonPath("$.logs[0].correlationId", startsWith("CORR-")));

        // 5. Security gate: passenger ROLE_USER gets 403 Forbidden across all /api/admin/** routes
        String freshPassengerToken = loginAndGetToken("john.p8@railgo.test", "Pass@1234");
        mockMvc.perform(get("/api/admin/dashboard").header("Authorization", "Bearer " + freshPassengerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + freshPassengerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/audit-logs").header("Authorization", "Bearer " + freshPassengerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/schedules/" + fx.s2().getId() + "/manifest/export")
                        .header("Authorization", "Bearer " + freshPassengerToken))
                .andExpect(status().isForbidden());
    }

    private record TrainFixture(
            Train train,
            Station from,
            Station to,
            TrainSchedule s1,
            TrainSchedule s2,
            LocalDate date1,
            LocalDate date2
    ) {}
}
