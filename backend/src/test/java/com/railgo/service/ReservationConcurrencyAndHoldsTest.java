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
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ReservationConcurrencyAndHoldsTest.MutableHoldClockConfig.class)
class ReservationConcurrencyAndHoldsTest {

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> currentInstant =
                new AtomicReference<>(ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());

        void advanceMinutes(long mins) {
            currentInstant.updateAndGet(cur -> cur.plusSeconds(mins * 60));
        }

        void reset() {
            currentInstant.set(ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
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
            return currentInstant.get();
        }
    }

    @TestConfiguration
    static class MutableHoldClockConfig {
        @Bean
        @Primary
        public MutableClock mutableHoldClock() {
            return new MutableClock();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private MutableClock mutableClock;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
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
    @Autowired private AdminReconciliationExceptionRepository adminReconciliationExceptionRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RefreshSessionRepository refreshSessionRepository;
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;

    @Autowired private ScheduleInventoryService scheduleInventoryService;
    @Autowired private ReservationHoldService reservationHoldService;
    @Autowired private RailwayTimeSupport railwayTimeSupport;

    private String userAToken;
    private String userBToken;
    private Station stnA;
    private Station stnB;
    private Station stnC;
    private Train train;
    private TrainSchedule schedule;
    private Seat seat3A_1;
    private Seat seat3A_2;
    private Seat seat2A_1;

    @BeforeEach
    void setup() throws Exception {
        mutableClock.reset();

        adminAuditLogRepository.deleteAll();
        refreshSessionRepository.deleteAll();
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        adminReconciliationExceptionRepository.deleteAll();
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

        userRepository.save(User.builder()
                .name("Hold Alpha").email("hold.alpha@example.test").mobile("9711111111")
                .password(passwordEncoder.encode("AlphaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());
        userRepository.save(User.builder()
                .name("Hold Beta").email("hold.beta@example.test").mobile("9722222222")
                .password(passwordEncoder.encode("BetaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());

        userAToken = loginToken("hold.alpha@example.test", "AlphaPass123!");
        userBToken = loginToken("hold.beta@example.test", "BetaPass123!");

        stnA = stationRepository.save(Station.builder().code("STNA").name("Origin A").city("CityA").state("MH").active(true).build());
        stnB = stationRepository.save(Station.builder().code("STNB").name("Mid B").city("CityB").state("MH").active(true).build());
        stnC = stationRepository.save(Station.builder().code("STNC").name("Dest C").city("CityC").state("MH").active(true).build());

        train = trainRepository.save(Train.builder()
                .trainNumber("12401").trainName("Concurrency Express").trainType(TrainType.SUPERFAST)
                .sourceStation(stnA).destinationStation(stnC).departureTime("14:00").arrivalTime("20:00")
                .totalDistanceKm(420.0).runsOnDays("ALL").status(TrainStatus.ACTIVE).routeVersion(1).coachVersion(1).build());

        trainStopRepository.save(TrainStop.builder().train(train).station(stnA).stopNumber(1).arrivalTime("14:00").departureTime("14:00").distanceFromSourceKm(0.0).dayNumber(1).haltMinutes(0).build());
        trainStopRepository.save(TrainStop.builder().train(train).station(stnB).stopNumber(2).arrivalTime("16:45").departureTime("16:50").distanceFromSourceKm(200.0).dayNumber(1).haltMinutes(5).build());
        trainStopRepository.save(TrainStop.builder().train(train).station(stnC).stopNumber(3).arrivalTime("20:00").departureTime("20:00").distanceFromSourceKm(420.0).dayNumber(1).haltMinutes(0).build());

        Coach c3A = coachRepository.save(Coach.builder().train(train).coachNumber("B1").coachType(CoachType.THREE_TIER_AC).totalSeats(2).build());
        seat3A_1 = seatRepository.save(Seat.builder().coach(c3A).seatNumber(1).seatType(SeatType.LOWER).build());
        seat3A_2 = seatRepository.save(Seat.builder().coach(c3A).seatNumber(2).seatType(SeatType.UPPER).build());

        Coach c2A = coachRepository.save(Coach.builder().train(train).coachNumber("A1").coachType(CoachType.TWO_TIER_AC).totalSeats(1).build());
        seat2A_1 = seatRepository.save(Seat.builder().coach(c2A).seatNumber(1).seatType(SeatType.LOWER).build());

        schedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, LocalDate.of(2026, 12, 8));
    }

    private String loginToken(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("INV-02 & Idempotency: 50 concurrent competing attempts allow at most 1 holder; 10 repeated identical requests produce 1 booking")
    void fiftyConcurrentSeatAttemptsAndTenIdenticalIdempotentRetries() throws Exception {
        int threads = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();

        String holdPayload = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", stnA.getId(),
                "toStationId", stnC.getId(),
                "coachType", "THREE_TIER_AC",
                "seatIds", List.of(seat3A_1.getId())
        ));

        for (int i = 0; i < threads; i++) {
            final String token = (i % 2 == 0) ? userAToken : userBToken;
            final String idemKey = "race-hold-" + i;
            statuses.add(pool.submit(() -> {
                ready.countDown();
                assertTrue(go.await(10, TimeUnit.SECONDS));
                return mockMvc.perform(post("/api/bookings/holds")
                                .header("Authorization", "Bearer " + token)
                                .header("Idempotency-Key", idemKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(holdPayload))
                        .andReturn().getResponse().getStatus();
            }));
        }

        assertTrue(ready.await(10, TimeUnit.SECONDS));
        go.countDown();

        int successCount = 0;
        int conflictCount = 0;
        for (Future<Integer> f : statuses) {
            int code = f.get(20, TimeUnit.SECONDS);
            if (code == 200) successCount++;
            else if (code == 409) conflictCount++;
            else fail("Unexpected HTTP status during 50-way race: " + code);
        }
        assertEquals(1, successCount, "Exactly ONE active overlapping hold may succeed across 50 threads");
        assertEquals(49, conflictCount, "Remaining 49 threads must receive 409 Conflict");
        assertEquals(1, reservationHoldRepository.findAll().stream()
                .filter(h -> h.getStatus() == HoldStatus.ACTIVE).count());

        // Find winning hold & owner
        ReservationHold winningHold = reservationHoldRepository.findAll().stream()
                .filter(h -> h.getStatus() == HoldStatus.ACTIVE).findFirst().orElseThrow();
        User owner = userRepository.findById(winningHold.getOwnerUserId()).orElseThrow();
        String winnerToken = owner.getEmail().equals("hold.alpha@example.test") ? userAToken : userBToken;

        // 10 simultaneous repeated identical booking requests with same Idempotency-Key -> ALL return same PNR, 1 Booking created
        int replayThreads = 10;
        CountDownLatch rReady = new CountDownLatch(replayThreads);
        CountDownLatch rGo = new CountDownLatch(1);
        List<Future<MvcResult>> replayResults = new ArrayList<>();

        String confirmPayload = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", stnA.getId(),
                "toStationId", stnC.getId(),
                "coachType", "THREE_TIER_AC",
                "holdId", winningHold.getHoldId(),
                "passengers", List.of(Map.of("name", "Race Winner", "age", 30, "gender", "MALE", "seatId", seat3A_1.getId())),
                "paymentMethod", "UPI",
                "paymentReference", "SYNTH-IDEM"
        ));

        for (int i = 0; i < replayThreads; i++) {
            replayResults.add(pool.submit(() -> {
                rReady.countDown();
                assertTrue(rGo.await(10, TimeUnit.SECONDS));
                return mockMvc.perform(post("/api/bookings")
                                .header("Authorization", "Bearer " + winnerToken)
                                .header("Idempotency-Key", "confirm-idem-shared-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(confirmPayload))
                        .andReturn();
            }));
        }

        assertTrue(rReady.await(10, TimeUnit.SECONDS));
        rGo.countDown();

        Set<String> pnrs = new HashSet<>();
        for (Future<MvcResult> f : replayResults) {
            MvcResult res = f.get(20, TimeUnit.SECONDS);
            assertEquals(200, res.getResponse().getStatus(), "Idempotent retry should return 200: " + res.getResponse().getContentAsString());
            pnrs.add(objectMapper.readTree(res.getResponse().getContentAsString()).get("pnr").asText());
        }
        assertEquals(1, pnrs.size(), "All 10 identical requests must yield the exact same PNR");
        assertEquals(1, bookingRepository.count(), "Only 1 Booking row may be persisted");

        // Reusing same Idempotency-Key with DIFFERENT payload must reject with 409 Conflict
        String differentPayload = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", stnA.getId(),
                "toStationId", stnC.getId(),
                "coachType", "THREE_TIER_AC",
                "holdId", winningHold.getHoldId(),
                "passengers", List.of(Map.of("name", "Tampered Payload Name", "age", 30, "gender", "MALE", "seatId", seat3A_1.getId())),
                "paymentMethod", "CARD",
                "paymentReference", "SYNTH-DIFF"
        ));
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + winnerToken)
                        .header("Idempotency-Key", "confirm-idem-shared-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(differentPayload))
                .andExpect(status().isConflict());

        pool.shutdownNow();
    }

    @Test
    @DisplayName("INV-03: Hold expiry cannot confirm, reaper vs confirmation race is safe, and explicit release frees legs")
    void holdExpiryReaperRaceAndExplicitRelease() throws Exception {
        // 1. User A creates hold on Seat 1 for A -> C
        MvcResult holdRes = mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_1.getId())
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.fareQuote.policyVersion").value("2026.1"))
                .andReturn();
        String holdId1 = objectMapper.readTree(holdRes.getResponse().getContentAsString()).get("holdId").asText();

        // Advance clock 6 minutes past 5-min hold expiry
        mutableClock.advanceMinutes(6);

        // Attempt to confirm expired hold MUST fail (409) and mark hold EXPIRED cleanly
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userAToken)
                        .header("Idempotency-Key", "confirm-expired-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "holdId", holdId1,
                                "passengers", List.of(Map.of("name", "Too Late", "age", 25, "gender", "MALE")),
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isConflict());

        // Seat 1 is free again after expiration
        mockMvc.perform(get("/api/bookings/holds/" + holdId1)
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"))
                .andExpect(jsonPath("$.remainingSeconds").value(0));

        // 2. Reaper vs Confirmation race: User B acquires fresh hold on Seat 1 -> clock expires right as reaper & confirm race!
        MvcResult holdRes2 = mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_1.getId())
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String holdId2 = objectMapper.readTree(holdRes2.getResponse().getContentAsString()).get("holdId").asText();

        mutableClock.advanceMinutes(6);
        ExecutorService racePool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> reaperTask = () -> {
            assertTrue(go.await(5, TimeUnit.SECONDS));
            return reservationHoldService.expireStaleHoldsNow();
        };
        Callable<Integer> confirmTask = () -> {
            assertTrue(go.await(5, TimeUnit.SECONDS));
            return mockMvc.perform(post("/api/bookings")
                            .header("Authorization", "Bearer " + userBToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "scheduleId", schedule.getId(),
                                    "fromStationId", stnA.getId(),
                                    "toStationId", stnC.getId(),
                                    "coachType", "THREE_TIER_AC",
                                    "holdId", holdId2,
                                    "passengers", List.of(Map.of("name", "Race Confirm", "age", 30, "gender", "FEMALE")),
                                    "paymentMethod", "CARD"
                            ))))
                    .andReturn().getResponse().getStatus();
        };

        Future<Integer> reaperFuture = racePool.submit(reaperTask);
        Future<Integer> confirmFuture = racePool.submit(confirmTask);
        go.countDown();
        reaperFuture.get(10, TimeUnit.SECONDS);
        assertEquals(409, confirmFuture.get(10, TimeUnit.SECONDS));
        assertEquals(0, bookingRepository.count(), "Expired hold raced with reaper must NEVER confirm");

        // 3. Explicit release endpoint frees Seat 2 immediately for another user
        MvcResult holdRes3 = mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_2.getId())
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String holdId3 = objectMapper.readTree(holdRes3.getResponse().getContentAsString()).get("holdId").asText();

        mockMvc.perform(delete("/api/bookings/holds/" + holdId3)
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED"));

        // User B can now hold Seat 2 right away
        mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_2.getId())
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        racePool.shutdownNow();
    }

    @Test
    @DisplayName("INV-04: Reject foreign holds, multi-seat rollback, duplicate seats, wrong coach class, and prod mock payment")
    void foreignHoldMultiSeatRollbackValidationAndProdPaymentGuard() throws Exception {
        // User A holds Seat 1 in 3A
        MvcResult holdA = mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_1.getId())
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String holdIdA = objectMapper.readTree(holdA.getResponse().getContentAsString()).get("holdId").asText();

        // Foreign inspect, release, and confirm by User B -> ALL rejected (404 owner-scoped)
        mockMvc.perform(get("/api/bookings/holds/" + holdIdA)
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/bookings/holds/" + holdIdA)
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "holdId", holdIdA,
                                "passengers", List.of(Map.of("name", "Hijack", "age", 30, "gender", "MALE")),
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isNotFound());

        // Multi-seat all-or-nothing rollback: Seat 2 is free, Seat 1 is already held -> holding [Seat 2, Seat 1] fails 409 AND leaves Seat 2 AVAILABLE!
        mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_2.getId(), seat3A_1.getId())
                        ))))
                .andExpect(status().isConflict());

        // Seat 2 MUST remain AVAILABLE in seat map (rolled back completely)
        mockMvc.perform(get("/api/trains/schedule/" + schedule.getId() + "/seats")
                        .param("fromStationId", stnA.getId().toString())
                        .param("toStationId", stnC.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[1].seats[1].status").value("AVAILABLE"));

        // Wrong coach class (requesting 3A with a 2A seatId) -> 400
        mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat2A_1.getId())
                        ))))
                .andExpect(status().isBadRequest());

        // Duplicate seatIds -> 400
        mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat3A_2.getId(), seat3A_2.getId())
                        ))))
                .andExpect(status().isBadRequest());

        // Exceed max passengers (7 seats > 6 limit) -> 400
        mockMvc.perform(post("/api/bookings/quotes")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC",
                                "passengerCount", 7
                        ))))
                .andExpect(status().isBadRequest());

        // Sandbox payment gateway strictly blocked in prod profile
        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("prod");
        MockPaymentGateway prodGateway = new MockPaymentGateway(prodEnv);
        ReflectionTestUtils.setField(prodGateway, "paymentMode", "mock");
        assertThrows(IllegalStateException.class, () ->
                prodGateway.createOrder("ORD-TEST", 50000L, "INR", Map.of()));
    }
}
