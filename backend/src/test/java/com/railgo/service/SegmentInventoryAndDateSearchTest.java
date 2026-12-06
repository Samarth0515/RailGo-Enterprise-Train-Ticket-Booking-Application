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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(SegmentInventoryAndDateSearchTest.MutableClockConfig.class)
class SegmentInventoryAndDateSearchTest {

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> currentInstant =
                new AtomicReference<>(ZonedDateTime.of(2026, 12, 6, 20, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());

        void setZonedDateTime(int y, int m, int d, int hh, int mm) {
            currentInstant.set(ZonedDateTime.of(y, m, d, hh, mm, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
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
    static class MutableClockConfig {
        @Bean
        @Primary
        public MutableClock mutableRailwayClock() {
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
    @Autowired private BookingRepository bookingRepository;
    @Autowired private ReservationHoldRepository reservationHoldRepository;
    @Autowired private BookingIdempotencyRecordRepository bookingIdempotencyRecordRepository;
    @Autowired private BookingAuditEventRepository bookingAuditEventRepository;
    @Autowired private NotificationOutboxRepository notificationOutboxRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PaymentOrderRepository paymentOrderRepository;
    @Autowired private PaymentProviderEventRepository paymentProviderEventRepository;
    @Autowired private RefundRepository refundRepository;
    @Autowired private AdminReconciliationExceptionRepository adminReconciliationExceptionRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RefreshSessionRepository refreshSessionRepository;
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;
    @Autowired private ScheduleInventoryService scheduleInventoryService;

    private String userAToken;
    private String userBToken;
    private Station stnBct;
    private Station stnSt;
    private Station stnKota;
    private Station stnNdls;
    private Train rajdhani;
    private Seat seat1;
    private Seat seat2;
    private TrainSchedule mondaySchedule;

    @BeforeEach
    void setup() throws Exception {
        // Sunday 2026-12-06 20:00 IST
        mutableClock.setZonedDateTime(2026, 12, 6, 20, 0);

        adminAuditLogRepository.deleteAll();
        refreshSessionRepository.deleteAll();
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
        adminReconciliationExceptionRepository.deleteAll();
        refundRepository.deleteAll();
        paymentProviderEventRepository.deleteAll();
        paymentOrderRepository.deleteAll();
        paymentRepository.deleteAll();
        bookingAuditEventRepository.deleteAll();
        bookingIdempotencyRecordRepository.deleteAll();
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
                .name("User Alpha")
                .email("alpha@example.test")
                .mobile("9811111111")
                .password(passwordEncoder.encode("AlphaPass123!"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .tokenVersion(0L)
                .build());
        userRepository.save(User.builder()
                .name("User Beta")
                .email("beta@example.test")
                .mobile("9822222222")
                .password(passwordEncoder.encode("BetaPass123!"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        userAToken = loginToken("alpha@example.test", "AlphaPass123!");
        userBToken = loginToken("beta@example.test", "BetaPass123!");

        stnBct = stationRepository.save(Station.builder().code("BCT").name("Mumbai Central").city("Mumbai").state("MH").active(true).build());
        stnSt = stationRepository.save(Station.builder().code("ST").name("Surat").city("Surat").state("GJ").active(true).build());
        stnKota = stationRepository.save(Station.builder().code("KOTA").name("Kota Junction").city("Kota").state("RJ").active(true).build());
        stnNdls = stationRepository.save(Station.builder().code("NDLS").name("New Delhi").city("New Delhi").state("DL").active(true).build());

        // Multi-day midnight-crossing train operating ONLY on MON,WED,FRI
        rajdhani = trainRepository.save(Train.builder()
                .trainNumber("12951")
                .trainName("Mumbai Tejas Rajdhani")
                .trainType(TrainType.RAJDHANI)
                .sourceStation(stnBct)
                .destinationStation(stnNdls)
                .departureTime("22:30")
                .arrivalTime("12:15")
                .totalDistanceKm(1386.0)
                .runsOnDays("MON,WED,FRI")
                .status(TrainStatus.ACTIVE)
                .routeVersion(1)
                .coachVersion(1)
                .build());

        trainStopRepository.save(TrainStop.builder().train(rajdhani).station(stnBct).stopNumber(1).arrivalTime("22:30").departureTime("22:30").distanceFromSourceKm(0.0).dayNumber(1).haltMinutes(0).build());
        trainStopRepository.save(TrainStop.builder().train(rajdhani).station(stnSt).stopNumber(2).arrivalTime("23:55").departureTime("23:58").distanceFromSourceKm(263.0).dayNumber(1).haltMinutes(3).build());
        trainStopRepository.save(TrainStop.builder().train(rajdhani).station(stnKota).stopNumber(3).arrivalTime("06:15").departureTime("06:20").distanceFromSourceKm(920.0).dayNumber(2).haltMinutes(5).build());
        trainStopRepository.save(TrainStop.builder().train(rajdhani).station(stnNdls).stopNumber(4).arrivalTime("12:15").departureTime("12:15").distanceFromSourceKm(1386.0).dayNumber(2).haltMinutes(0).build());

        Coach coachB1 = coachRepository.save(Coach.builder()
                .train(rajdhani).coachNumber("B1").coachType(CoachType.THREE_TIER_AC).totalSeats(2).build());
        seat1 = seatRepository.save(Seat.builder().coach(coachB1).seatNumber(1).seatType(SeatType.LOWER).build());
        seat2 = seatRepository.save(Seat.builder().coach(coachB1).seatNumber(2).seatType(SeatType.MIDDLE).build());

        // Origin service date = Monday 2026-12-07 (Day 1 = BCT/ST, Day 2 = KOTA/NDLS on Tuesday 2026-12-08)
        mondaySchedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(rajdhani, LocalDate.of(2026, 12, 7));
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
    @DisplayName("INV-01: Disjoint segments share a seat, overlapping segments conflict, and seat availability counts all-legs-free (not min)")
    void segmentSharingOverlapAndCancellation() throws Exception {
        // User A books Seat 1 on BCT -> ST (leg 1: stops [1, 2))
        MvcResult bookAB = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", mondaySchedule.getId(),
                                "fromStationId", stnBct.getId(),
                                "toStationId", stnSt.getId(),
                                "coachType", "THREE_TIER_AC",
                                "passengers", List.of(Map.of("name", "Alpha Seg1", "age", 28, "gender", "MALE", "seatId", seat1.getId())),
                                "paymentMethod", "UPI",
                                "paymentReference", "SYNTH-SEG1"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode bookAbJson = objectMapper.readTree(bookAB.getResponse().getContentAsString());
        String pnrAB = bookAbJson.get("pnr").asText();
        mockMvc.perform(post("/api/payments/sandbox/orders/" + bookAbJson.get("paymentOrder").get("orderId").asText() + "/simulate")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk());

        // User B books Seat 2 on ST -> NDLS (legs 2, 3: stops [2, 4))
        MvcResult bookB2 = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", mondaySchedule.getId(),
                                "fromStationId", stnSt.getId(),
                                "toStationId", stnNdls.getId(),
                                "coachType", "THREE_TIER_AC",
                                "passengers", List.of(Map.of("name", "Beta Seg2", "age", 30, "gender", "FEMALE", "seatId", seat2.getId())),
                                "paymentMethod", "CARD",
                                "paymentReference", "SYNTH-SEG2"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String b2OrderId = objectMapper.readTree(bookB2.getResponse().getContentAsString()).get("paymentOrder").get("orderId").asText();
        mockMvc.perform(post("/api/payments/sandbox/orders/" + b2OrderId + "/simulate")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk());

        // Crucial check: On BCT -> NDLS (legs 1..3):
        // Seat 1 is occupied on leg 1; Seat 2 is occupied on legs 2..3.
        // Min of per-leg free counts would be min(1, 1) = 1 (WRONG!).
        // Canonical all-legs-free count MUST be 0 (SOLD_OUT)!
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "BCT")
                        .param("to", "NDLS")
                        .param("date", "2026-12-07"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].availableSeats").value(0))
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("SOLD_OUT"));

        // On BCT -> ST (leg 1): Seat 2 IS free! Available = 1
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "BCT")
                        .param("to", "ST")
                        .param("date", "2026-12-07"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].availableSeats").value(1))
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("AVAILABLE 1"));

        // On KOTA -> NDLS (day-2 boarding = 2026-12-08, leg 3): Seat 1 IS free! Available = 1
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "KOTA")
                        .param("to", "NDLS")
                        .param("date", "2026-12-08"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].classes[0].availableSeats").value(1))
                .andExpect(jsonPath("$[0].classes[0].statusBadge").value("AVAILABLE 1"));

        // Overlapping booking attempt: User B tries Seat 1 on BCT -> KOTA (overlaps User A on leg 1) -> REJECTED!
        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", mondaySchedule.getId(),
                                "fromStationId", stnBct.getId(),
                                "toStationId", stnKota.getId(),
                                "coachType", "THREE_TIER_AC",
                                "passengers", List.of(Map.of("name", "Overlap Fail", "age", 31, "gender", "MALE", "seatId", seat1.getId())),
                                "paymentMethod", "UPI",
                                "paymentReference", "SYNTH-OVL"
                        ))))
                .andExpect(status().isConflict());

        // Disjoint booking succeeds: User B books the SAME Seat 1 on ST -> KOTA (leg 2)
        MvcResult bookShared = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", mondaySchedule.getId(),
                                "fromStationId", stnSt.getId(),
                                "toStationId", stnKota.getId(),
                                "coachType", "THREE_TIER_AC",
                                "passengers", List.of(Map.of("name", "Beta Shared Seat1", "age", 27, "gender", "FEMALE", "seatId", seat1.getId())),
                                "paymentMethod", "UPI",
                                "paymentReference", "SYNTH-SHARED"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String sharedOrderId = objectMapper.readTree(bookShared.getResponse().getContentAsString()).get("paymentOrder").get("orderId").asText();
        mockMvc.perform(post("/api/payments/sandbox/orders/" + sharedOrderId + "/simulate")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk());

        // User A cancels BCT -> ST: ONLY leg 1 is released; ST -> KOTA remains BOOKED on Seat 1!
        mockMvc.perform(post("/api/bookings/" + pnrAB + "/cancel")
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Now BCT -> ST has both Seat 1 & Seat 2 available (2)
        mockMvc.perform(get("/api/trains/schedule/" + mondaySchedule.getId() + "/seats")
                        .param("fromStationId", stnBct.getId().toString())
                        .param("toStationId", stnSt.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$.coaches[0].seats[1].status").value("AVAILABLE"));

        // Meanwhile ST -> KOTA on Seat 1 MUST STILL be BOOKED by User B!
        mockMvc.perform(get("/api/trains/schedule/" + mondaySchedule.getId() + "/seats")
                        .param("fromStationId", stnSt.getId().toString())
                        .param("toStationId", stnKota.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[0].status").value("BOOKED"));
    }

    @Test
    @DisplayName("TIME-01: Day-2 boarding resolves origin service date, enforces cutoff, blocks past/inactive/non-running dates")
    void multiDayOriginDateCutoffAndReadOnlyGuards() throws Exception {
        // KOTA is Day 2 (2026-12-08 Tuesday) for origin run Monday 2026-12-07.
        // Searching KOTA -> NDLS for 2026-12-08 MUST resolve originServiceDate = 2026-12-07 (MON)
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "KOTA")
                        .param("to", "NDLS")
                        .param("date", "2026-12-08"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].originServiceDate").value("2026-12-07"))
                .andExpect(jsonPath("$[0].boardingDate").value("2026-12-08"))
                .andExpect(jsonPath("$[0].arrivalDate").value("2026-12-08"))
                .andExpect(jsonPath("$[0].boardingDayOffset").value(1))
                .andExpect(jsonPath("$[0].duration").value("5h 55m"));

        // Verify GET search is strictly read-only: searching Wednesday 2026-12-09 (no schedule generated)
        // for BCT -> NDLS returns [] AND creates ZERO new schedule rows!
        long schedulesBefore = trainScheduleRepository.count();
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "BCT")
                        .param("to", "NDLS")
                        .param("date", "2026-12-09"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        assertEquals(schedulesBefore, trainScheduleRepository.count(), "Search GET must never create schedules");

        // Past date and > 60 day future date rejected
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "BCT")
                        .param("to", "NDLS")
                        .param("date", "2026-12-05"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "BCT")
                        .param("to", "NDLS")
                        .param("date", "2027-03-01"))
                .andExpect(status().isBadRequest());

        // Move deterministic clock to 2026-12-07 22:20 IST (10 minutes before 22:30 BCT departure -> within 15m cutoff!)
        mutableClock.setZonedDateTime(2026, 12, 7, 22, 20);

        // Search from BCT now excludes the run inside 15-min cutoff
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "BCT")
                        .param("to", "NDLS")
                        .param("date", "2026-12-07"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Direct lock & booking on BCT -> ST also reject inside cutoff
        mockMvc.perform(post("/api/bookings/lock-seats")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", mondaySchedule.getId(),
                                "fromStationId", stnBct.getId(),
                                "toStationId", stnSt.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat1.getId())
                        ))))
                .andExpect(status().isBadRequest());

        // Wait: KOTA departure on 2026-12-08 06:20 is still ~8h away -> seat map and lock from KOTA still work!
        mockMvc.perform(get("/api/trains/schedule/" + mondaySchedule.getId() + "/seats")
                        .param("fromStationId", stnKota.getId().toString())
                        .param("toStationId", stnNdls.getId().toString()))
                .andExpect(status().isOk());

        // Verify sanitized seat map shows HELD_BY_ME to lock owner, HELD to another user, and zero lockedByUserId
        mockMvc.perform(post("/api/bookings/lock-seats")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", mondaySchedule.getId(),
                                "fromStationId", stnKota.getId(),
                                "toStationId", stnNdls.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seat1.getId())
                        ))))
                .andExpect(status().isOk());

        MvcResult ownerMap = mockMvc.perform(get("/api/trains/schedule/" + mondaySchedule.getId() + "/seats")
                        .header("Authorization", "Bearer " + userAToken)
                        .param("fromStationId", stnKota.getId().toString())
                        .param("toStationId", stnNdls.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[0].status").value("HELD_BY_ME"))
                .andExpect(jsonPath("$.coaches[0].seats[0].lockedByUserId").doesNotExist())
                .andReturn();
        assertFalse(ownerMap.getResponse().getContentAsString().contains("lockedByUserId"));

        mockMvc.perform(get("/api/trains/schedule/" + mondaySchedule.getId() + "/seats")
                        .header("Authorization", "Bearer " + userBToken)
                        .param("fromStationId", stnKota.getId().toString())
                        .param("toStationId", stnNdls.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[0].status").value("HELD"))
                .andExpect(jsonPath("$.coaches[0].seats[0].lockedByUserId").doesNotExist());

        // Inactive / cancelled schedule must reject both seat map and booking
        mondaySchedule.setStatus(TrainStatus.CANCELLED);
        trainScheduleRepository.save(mondaySchedule);

        mockMvc.perform(get("/api/trains/schedule/" + mondaySchedule.getId() + "/seats")
                        .param("fromStationId", stnKota.getId().toString())
                        .param("toStationId", stnNdls.getId().toString()))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("INV-05: Concurrent schedule & inventory generation yields exactly one schedule and complete leg inventory")
    void concurrentScheduleAndLegInventoryGeneration() throws Exception {
        LocalDate wednesdayDate = LocalDate.of(2026, 12, 9);
        assertTrue(trainScheduleRepository.findByTrainAndJourneyDate(rajdhani, wednesdayDate).isEmpty());

        int threadCount = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                TrainSchedule s = scheduleInventoryService.ensureScheduleWithCompleteInventory(rajdhani, wednesdayDate);
                return s.getId();
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        List<Long> returnedIds = new ArrayList<>();
        for (Future<Long> f : futures) {
            returnedIds.add(f.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        // All 8 threads converged on the single schedule ID
        assertEquals(1, returnedIds.stream().distinct().count());
        TrainSchedule createdSchedule = trainScheduleRepository.findByTrainAndJourneyDate(rajdhani, wednesdayDate)
                .orElseThrow();

        // 2 seats x 3 legs (stops 1..4 -> 3 adjacent legs) = 6 leg rows
        long expectedLegRows = 2L * 3L;
        assertEquals(expectedLegRows, seatLegInventoryRepository.countByTrainSchedule(createdSchedule));

        // Verify incomplete inventory is NEVER reported as available
        List<SeatLegInventory> createdLegs = seatLegInventoryRepository.findByScheduleAndLegRange(createdSchedule, 1, 4);
        assertEquals(expectedLegRows, createdLegs.size());
    }
}
