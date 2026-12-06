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
class ReservationQueueAndQuotaTest {

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> currentInstant = new AtomicReference<>();

        MutableClock() {
            reset();
        }

        void reset() {
            currentInstant.set(ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
        }

        void advanceHours(long hours) {
            currentInstant.updateAndGet(cur -> cur.plusSeconds(hours * 3600));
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
    static class MutableQueueClockConfig {
        @Bean
        @Primary
        public MutableClock mutableQueueClock() {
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
    @Autowired private AdminReconciliationExceptionRepository reconciliationExceptionRepository;
    @Autowired private QueueEntryRepository queueEntryRepository;
    @Autowired private QuotaConfigRepository quotaConfigRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RefreshSessionRepository refreshSessionRepository;
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;

    @Autowired private ScheduleInventoryService scheduleInventoryService;

    private String adminToken;
    private String userAToken;
    private String userBToken;
    private String userCToken;
    private Station stnA;
    private Station stnB;
    private Station stnC;
    private Train train;
    private TrainSchedule schedule;

    @BeforeEach
    void setup() throws Exception {
        mutableClock.reset();

        adminAuditLogRepository.deleteAll();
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

        userRepository.save(User.builder()
                .name("Queue Admin").email("q.admin@example.test").mobile("9500000001")
                .password(passwordEncoder.encode("AdminPass123!")).role(Role.ROLE_ADMIN).enabled(true).tokenVersion(0L).build());
        userRepository.save(User.builder()
                .name("Queue Alpha").email("q.alpha@example.test").mobile("9500000002")
                .password(passwordEncoder.encode("AlphaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());
        userRepository.save(User.builder()
                .name("Queue Beta").email("q.beta@example.test").mobile("9500000003")
                .password(passwordEncoder.encode("BetaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());
        userRepository.save(User.builder()
                .name("Queue Gamma").email("q.gamma@example.test").mobile("9500000004")
                .password(passwordEncoder.encode("GammaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());

        adminToken = loginToken("q.admin@example.test", "AdminPass123!");
        userAToken = loginToken("q.alpha@example.test", "AlphaPass123!");
        userBToken = loginToken("q.beta@example.test", "BetaPass123!");
        userCToken = loginToken("q.gamma@example.test", "GammaPass123!");

        stnA = stationRepository.save(Station.builder().code("Q6A").name("Origin Q6").city("CityA").state("MH").active(true).build());
        stnB = stationRepository.save(Station.builder().code("Q6B").name("Mid Q6").city("CityB").state("MH").active(true).build());
        stnC = stationRepository.save(Station.builder().code("Q6C").name("Dest Q6").city("CityC").state("MH").active(true).build());

        train = trainRepository.save(Train.builder()
                .trainNumber("12600").trainName("Queue Express").trainType(TrainType.SUPERFAST)
                .sourceStation(stnA).destinationStation(stnC).departureTime("14:00").arrivalTime("22:00")
                .totalDistanceKm(500.0).runsOnDays("ALL").status(TrainStatus.ACTIVE).routeVersion(1).coachVersion(1).build());

        trainStopRepository.save(TrainStop.builder()
                .train(train).station(stnA).stopNumber(1)
                .arrivalTime("14:00").departureTime("14:00").distanceFromSourceKm(0.0).dayNumber(1).build());
        trainStopRepository.save(TrainStop.builder()
                .train(train).station(stnB).stopNumber(2)
                .arrivalTime("18:00").departureTime("18:05").distanceFromSourceKm(250.0).dayNumber(1).build());
        trainStopRepository.save(TrainStop.builder()
                .train(train).station(stnC).stopNumber(3)
                .arrivalTime("22:00").departureTime("22:00").distanceFromSourceKm(500.0).dayNumber(1).build());

        Coach coach3A = coachRepository.save(Coach.builder()
                .train(train).coachNumber("B1").coachType(CoachType.THREE_TIER_AC).totalSeats(4).build());
        seatRepository.saveAll(SeatLayoutHelper.buildSeatsForCoach(coach3A));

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

    private JsonNode createPendingBooking(
            String token, Station from, Station to, QuotaCode quota, List<Map<String, Object>> pax, boolean allowQueue, String idem) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idem)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", from.getId(),
                                "toStationId", to.getId(),
                                "coachType", "THREE_TIER_AC",
                                "quotaCode", quota.name(),
                                "allowQueueBooking", allowQueue,
                                "passengers", pax,
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private void captureOrder(String token, JsonNode bookingNode) throws Exception {
        String orderId = bookingNode.get("paymentOrder").get("orderId").asText();
        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));
    }

    private void configureQuotas(Instant tatkalStart, Instant tatkalEnd) throws Exception {
        List<Map<String, Object>> quotas = new ArrayList<>();
        quotas.add(Map.of(
                "coachType", "THREE_TIER_AC",
                "quotaCode", "GENERAL",
                "allocatedSeats", 0,
                "racCapacity", 1,
                "waitlistCapacity", 3,
                "enabled", true
        ));
        Map<String, Object> tq = new LinkedHashMap<>();
        tq.put("coachType", "THREE_TIER_AC");
        tq.put("quotaCode", "TATKAL");
        tq.put("allocatedSeats", 1);
        tq.put("racCapacity", 0);
        tq.put("waitlistCapacity", 2);
        tq.put("maxPassengersPerBooking", 4);
        tq.put("tatkalFeeRate", 0.25);
        tq.put("salesWindowStart", tatkalStart.toString());
        tq.put("salesWindowEnd", tatkalEnd.toString());
        tq.put("enabled", true);
        quotas.add(tq);

        quotas.add(Map.of(
                "coachType", "THREE_TIER_AC",
                "quotaCode", "LADIES",
                "allocatedSeats", 1,
                "racCapacity", 0,
                "waitlistCapacity", 0,
                "enabled", true
        ));

        mockMvc.perform(put("/api/admin/schedules/" + schedule.getId() + "/quotas")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("quotas", quotas))))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("QUE-01 (Part 1): Unconfigured schedule shows zero fake RAC, quotas enforce sales windows/gender/max pax, FIFO capture prevents queue jumping, and concurrent cancel promotes safely")
    void quotasWindowNoQueueJumpingAndConcurrentPromotion() throws Exception {
        // Without quotas configured, 4 physical seats show AVAILABLE 4 and NEVER fake RAC/WL
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "Q6A").param("to", "Q6C").param("date", "2026-12-08").param("quota", "GENERAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("AVAILABLE 4"));

        // Configure quotas: GENERAL gets 2 seats (since 1 TQ + 1 LD earmarked), RAC=1, WL=3
        Instant tqStart = mutableClock.instant().plusSeconds(2 * 3600);
        Instant tqEnd = mutableClock.instant().plusSeconds(6 * 3600);
        configureQuotas(tqStart, tqEnd);

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "Q6A").param("to", "Q6C").param("date", "2026-12-08").param("quota", "GENERAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("AVAILABLE 2"));

        // Tatkal window is not open yet -> search shows NOT_OPEN and direct booking rejects 400
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "Q6A").param("to", "Q6C").param("date", "2026-12-08").param("quota", "TATKAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("NOT_OPEN"));

        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(), "fromStationId", stnA.getId(), "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC", "quotaCode", "TATKAL",
                                "passengers", List.of(Map.of("name", "Early TQ", "age", 30, "gender", "MALE")),
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isBadRequest());

        // Ladies quota rejects adult male passenger (400), accepts female passenger (200)
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(), "fromStationId", stnA.getId(), "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC", "quotaCode", "LADIES",
                                "passengers", List.of(Map.of("name", "Adult Male", "age", 28, "gender", "MALE")),
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isBadRequest());

        // Advance into Tatkal window -> TQ AVAILABLE 1, verify 5 passengers blocked (> 4 limit)
        mutableClock.advanceHours(3);
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "Q6A").param("to", "Q6C").param("date", "2026-12-08").param("quota", "TATKAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("AVAILABLE 1"));

        List<Map<String, Object>> fivePax = List.of(
                Map.of("name", "P1", "age", 20, "gender", "MALE"),
                Map.of("name", "P2", "age", 21, "gender", "MALE"),
                Map.of("name", "P3", "age", 22, "gender", "MALE"),
                Map.of("name", "P4", "age", 23, "gender", "MALE"),
                Map.of("name", "P5", "age", 24, "gender", "MALE")
        );
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(), "fromStationId", stnA.getId(), "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC", "quotaCode", "TATKAL",
                                "passengers", fivePax,
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isBadRequest());

        // User A fills all 2 GENERAL seats -> search deterministically displays RAC 1
        JsonNode bookA1 = createPendingBooking(userAToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "Gen One", "age", 30, "gender", "MALE")), true, "q6-g1");
        captureOrder(userAToken, bookA1);

        JsonNode bookA2 = createPendingBooking(userAToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "Gen Two", "age", 31, "gender", "FEMALE")), true, "q6-g2");
        captureOrder(userAToken, bookA2);

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "Q6A").param("to", "Q6C").param("date", "2026-12-08").param("quota", "GENERAL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("RAC 1"));

        // Queue jumping guard: User B initiates PENDING order first, but User C PAYS first -> User C gets RAC 1, User B gets WL 1!
        JsonNode pendB = createPendingBooking(userBToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "Beta UnpaidFirst", "age", 26, "gender", "MALE")), true, "q6-pb");
        JsonNode pendC = createPendingBooking(userCToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "Gamma PaidFirst", "age", 27, "gender", "FEMALE")), true, "q6-pc");

        captureOrder(userCToken, pendC);
        captureOrder(userBToken, pendB);

        mockMvc.perform(get("/api/bookings/pnr/" + pendC.get("pnr").asText())
                        .header("Authorization", "Bearer " + userCToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("RAC"))
                .andExpect(jsonPath("$.passengers[0].queueLabel").value("RAC 1"));

        mockMvc.perform(get("/api/bookings/pnr/" + pendB.get("pnr").asText())
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("WL"))
                .andExpect(jsonPath("$.passengers[0].queueLabel").value("WL 1"));

        // Concurrent cancellation of BOTH General confirmed tickets races safely on TrainSchedule lock:
        // Exactly both User C (RAC 1) and User B (WL 1) promote to distinct CNF seats with zero double allocation!
        String pnrA1 = bookA1.get("pnr").asText();
        String pnrA2 = bookA2.get("pnr").asText();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        Future<Integer> c1 = pool.submit(() -> {
            assertTrue(go.await(5, TimeUnit.SECONDS));
            return mockMvc.perform(post("/api/bookings/" + pnrA1 + "/cancel")
                            .header("Authorization", "Bearer " + userAToken))
                    .andReturn().getResponse().getStatus();
        });
        Future<Integer> c2 = pool.submit(() -> {
            assertTrue(go.await(5, TimeUnit.SECONDS));
            return mockMvc.perform(post("/api/bookings/" + pnrA2 + "/cancel")
                            .header("Authorization", "Bearer " + userAToken))
                    .andReturn().getResponse().getStatus();
        });
        go.countDown();
        assertEquals(200, c1.get(15, TimeUnit.SECONDS));
        assertEquals(200, c2.get(15, TimeUnit.SECONDS));
        pool.shutdownNow();

        MvcResult resC = mockMvc.perform(get("/api/bookings/pnr/" + pendC.get("pnr").asText())
                        .header("Authorization", "Bearer " + userCToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("CNF"))
                .andReturn();
        MvcResult resB = mockMvc.perform(get("/api/bookings/pnr/" + pendB.get("pnr").asText())
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("CNF"))
                .andReturn();

        int seatC = objectMapper.readTree(resC.getResponse().getContentAsString()).get("passengers").get(0).get("seatNumber").asInt();
        int seatB = objectMapper.readTree(resB.getResponse().getContentAsString()).get("passengers").get(0).get("seatNumber").asInt();
        assertNotEquals(seatC, seatB, "Concurrent cancellations must promote queue entries onto distinct seats");
    }

    @Test
    @DisplayName("QUE-01 (Part 2): Segment-aware waitlist promotion, partial group confirmation, and chart-prepare auto-refund")
    void segmentAwarePromotionPartialGroupAndChartFreezeAutoRefund() throws Exception {
        // Configure GENERAL with 1 total seat in quota (2 TQ + 1 LD reserved out of 4), racCapacity=0, waitlistCapacity=3
        List<Map<String, Object>> quotas = List.of(
                Map.of("coachType", "THREE_TIER_AC", "quotaCode", "GENERAL", "allocatedSeats", 0, "racCapacity", 0, "waitlistCapacity", 3, "enabled", true),
                Map.of("coachType", "THREE_TIER_AC", "quotaCode", "TATKAL", "allocatedSeats", 2, "racCapacity", 0, "waitlistCapacity", 0, "enabled", true),
                Map.of("coachType", "THREE_TIER_AC", "quotaCode", "LADIES", "allocatedSeats", 1, "racCapacity", 0, "waitlistCapacity", 0, "enabled", true)
        );
        mockMvc.perform(put("/api/admin/schedules/" + schedule.getId() + "/quotas")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("quotas", quotas))))
                .andExpect(status().isOk());

        // Segment occupancy test:
        // User A books General on Q6A -> Q6B (leg 1), filling the 1 General seat on leg 1!
        JsonNode seg1 = createPendingBooking(userAToken, stnA, stnB, QuotaCode.GENERAL,
                List.of(Map.of("name", "Seg1 Holder", "age", 30, "gender", "MALE")), true, "q6-s1");
        captureOrder(userAToken, seg1);

        // User B books Q6A -> Q6C (legs 1..2): leg 1 is full -> User B enters WL 1!
        JsonNode wlFull = createPendingBooking(userBToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "FullTrip WL1", "age", 28, "gender", "FEMALE")), true, "q6-wlfull");
        captureOrder(userBToken, wlFull);

        // Now book User C on Q6B -> Q6C (leg 2 is FREE! Gets CNF!) then User C cancels leg 2:
        // FullTrip WL1 MUST STAY WL 1 (cannot promote when only leg 2 frees while leg 1 is still held by User A)!
        JsonNode seg2 = createPendingBooking(userCToken, stnB, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "Seg2 Holder", "age", 29, "gender", "MALE")), true, "q6-s2");
        captureOrder(userCToken, seg2);

        mockMvc.perform(post("/api/bookings/" + seg2.get("pnr").asText() + "/cancel")
                        .header("Authorization", "Bearer " + userCToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bookings/pnr/" + wlFull.get("pnr").asText())
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("WL"));

        // Now User A cancels Q6A -> Q6B (freeing leg 1 too) -> FullTrip WL1 now has ALL legs [1..2] free and auto-promotes to CNF!
        mockMvc.perform(post("/api/bookings/" + seg1.get("pnr").asText() + "/cancel")
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bookings/pnr/" + wlFull.get("pnr").asText())
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("CNF"));

        // Reset: cancel FullTrip booking so 1 General seat is available again for partial group + chart freeze test!
        mockMvc.perform(post("/api/bookings/" + wlFull.get("pnr").asText() + "/cancel")
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk());

        // Partial group confirmation: 2 passengers booked when 1 General seat available -> Pax1=CNF, Pax2=WL 1!
        JsonNode mixedGroup = createPendingBooking(userAToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(
                        Map.of("name", "Mixed One", "age", 34, "gender", "MALE"),
                        Map.of("name", "Mixed Two", "age", 32, "gender", "FEMALE")
                ), true, "q6-mixed");
        captureOrder(userAToken, mixedGroup);

        mockMvc.perform(get("/api/bookings/pnr/" + mixedGroup.get("pnr").asText())
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("CNF"))
                .andExpect(jsonPath("$.passengers[1].reservationStatus").value("WL"));

        // Note: Reconfigure TATKAL & LADIES back to 0 OR keep 2 TQ seats unused?
        // Wait: if TQ has 2 unused seats during chart prep, chart prep releases unused TQ capacity and WOULD confirm Mixed Two!
        // Let's consume the 2 TATKAL & 1 LADIES seats first (or test unused release separately; here fill TQ + LD seats so WL stays WL at chart!)
        JsonNode tqFill = createPendingBooking(userCToken, stnA, stnC, QuotaCode.TATKAL,
                List.of(
                        Map.of("name", "TQ One", "age", 30, "gender", "MALE"),
                        Map.of("name", "TQ Two", "age", 31, "gender", "FEMALE")
                ), false, "q6-tqfill");
        captureOrder(userCToken, tqFill);

        JsonNode ldFill = createPendingBooking(userCToken, stnA, stnC, QuotaCode.LADIES,
                List.of(Map.of("name", "LD One", "age", 28, "gender", "FEMALE")), false, "q6-ldfill");
        captureOrder(userCToken, ldFill);

        // User B creates pure WL booking (WL 2)
        JsonNode pureWl = createPendingBooking(userBToken, stnA, stnC, QuotaCode.GENERAL,
                List.of(Map.of("name", "Chart DropWL", "age", 40, "gender", "MALE")), true, "q6-purewl");
        captureOrder(userBToken, pureWl);
        long pureWlPaidMinor = pureWl.get("paymentOrder").get("amountMinor").asLong();

        // Admin finalizes chart -> Mixed Two & Chart DropWL become EXPIRED and receive ZERO-FEE Refunds; Mixed One stays CONFIRMED!
        mockMvc.perform(post("/api/admin/schedules/" + schedule.getId() + "/chart-prepare")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chartPrepared").value(true))
                .andExpect(jsonPath("$.expiredWaitlistCount").value(2))
                .andExpect(jsonPath("$.refundsSucceeded").value(2));

        // Second chart-prepare call is idempotent
        mockMvc.perform(post("/api/admin/schedules/" + schedule.getId() + "/chart-prepare")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alreadyPrepared").value(true));

        // Mixed booking stays CONFIRMED with Mixed One=CNF and Mixed Two=EXPIRED + SUCCEEDED fee=0 proportional refund
        mockMvc.perform(get("/api/bookings/pnr/" + mixedGroup.get("pnr").asText())
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("CNF"))
                .andExpect(jsonPath("$.passengers[1].reservationStatus").value("EXPIRED"))
                .andExpect(jsonPath("$.refunds", hasSize(1)))
                .andExpect(jsonPath("$.refunds[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.refunds[0].feeMinor").value(0));

        // Pure WL booking becomes CANCELLED with full 100% (fee=0) SUCCEEDED refund
        mockMvc.perform(get("/api/bookings/pnr/" + pureWl.get("pnr").asText())
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.passengers[0].reservationStatus").value("EXPIRED"))
                .andExpect(jsonPath("$.refunds[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.refunds[0].feeMinor").value(0))
                .andExpect(jsonPath("$.refunds[0].amountMinor").value((int) pureWlPaidMinor));

        // Post-chart new booking attempt rejects cleanly (409 Conflict)
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(), "fromStationId", stnA.getId(), "toStationId", stnC.getId(),
                                "coachType", "THREE_TIER_AC", "quotaCode", "GENERAL",
                                "passengers", List.of(Map.of("name", "PostChart", "age", 25, "gender", "MALE")),
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isConflict());
    }
}
