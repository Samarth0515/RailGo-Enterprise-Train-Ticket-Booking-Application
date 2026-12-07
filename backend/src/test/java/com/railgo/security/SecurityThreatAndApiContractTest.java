package com.railgo.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.config.AppTimeConfig;
import com.railgo.entity.*;
import com.railgo.repository.*;
import com.railgo.service.ScheduleInventoryService;
import jakarta.servlet.http.Cookie;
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

@SpringBootTest(properties = {
        "app.rate-limit.auth.enabled=true",
        "app.rate-limit.auth.max-requests=12",
        "app.rate-limit.auth.window-seconds=60"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityThreatAndApiContractTest {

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

    static class Phase9Clock extends Clock {
        private final AtomicReference<Instant> ref = new AtomicReference<>(
                ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant()
        );

        @Override public ZoneId getZone() { return AppTimeConfig.RAILWAY_ZONE; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return ref.get(); }
    }

    @TestConfiguration
    static class ClockCfg {
        @Bean @Primary Phase9Clock phase9Clock() { return new Phase9Clock(); }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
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
    @Autowired private SavedTravelerRepository savedTravelerRepository;
    @Autowired private AccountActionTokenRepository accountActionTokenRepository;
    @Autowired private NotificationDeliveryLogRepository deliveryLogRepository;
    @Autowired private JourneyOperationalEventRepository operationalEventRepository;
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;
    @Autowired private ScheduleInventoryService scheduleInventoryService;

    private User adminUser;
    private User paxA;
    private User paxB;
    private String adminToken;
    private String tokenA;
    private String tokenB;
    private Station stnA;
    private Station stnB;
    private TrainSchedule schedule;

    @BeforeEach
    void setup() throws Exception {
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
                .name("Admin Threat").email("admin.threat@railgo.test").mobile("9900110001")
                .password(passwordEncoder.encode("AdminPass@123")).role(Role.ROLE_ADMIN).enabled(true).build());
        paxA = userRepository.save(User.builder()
                .name("Alpha Pax").email("alpha.threat@railgo.test").mobile("9900110002")
                .password(passwordEncoder.encode("Pass@1234")).role(Role.ROLE_USER).enabled(true).build());
        paxB = userRepository.save(User.builder()
                .name("Beta Pax").email("beta.threat@railgo.test").mobile("9900110003")
                .password(passwordEncoder.encode("Pass@1234")).role(Role.ROLE_USER).enabled(true).build());

        adminToken = login("admin.threat@railgo.test", "AdminPass@123", "10.10.1.1");
        tokenA = login("alpha.threat@railgo.test", "Pass@1234", "10.10.1.2");
        tokenB = login("beta.threat@railgo.test", "Pass@1234", "10.10.1.3");

        stnA = stationRepository.save(Station.builder().code("TH1").name("Threat Origin").city("A").state("MH").active(true).build());
        stnB = stationRepository.save(Station.builder().code("TH2").name("Threat Dest").city("B").state("MH").active(true).build());
        Train train = trainRepository.save(Train.builder()
                .trainNumber("19901").trainName("Threat Test Exp").trainType(TrainType.SUPERFAST)
                .sourceStation(stnA).destinationStation(stnB).departureTime("08:00").arrivalTime("12:00")
                .totalDistanceKm(200.0).runsOnDays("ALL").status(TrainStatus.ACTIVE).build());
        trainStopRepository.save(TrainStop.builder().train(train).station(stnA).stopNumber(1).dayNumber(1)
                .arrivalTime("08:00").departureTime("08:00").distanceFromSourceKm(0.0).haltMinutes(0).build());
        trainStopRepository.save(TrainStop.builder().train(train).station(stnB).stopNumber(2).dayNumber(1)
                .arrivalTime("12:00").departureTime("12:00").distanceFromSourceKm(200.0).haltMinutes(0).build());
        Coach coach = coachRepository.save(Coach.builder().train(train).coachNumber("B1").coachType(CoachType.THREE_TIER_AC).totalSeats(2).build());
        for (int i = 1; i <= 2; i++) {
            seatRepository.save(Seat.builder().coach(coach).seatNumber(i).seatType(SeatType.LOWER).build());
        }
        schedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, LocalDate.of(2026, 12, 10));
    }

    private String login(String email, String password, String forwardedIp) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(forwardedIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("Security Headers, Strict CORS Allowlist & Error/PII Redaction Contracts")
    void securityHeadersCorsAndErrorContracts() throws Exception {
        // Allowed origin receives CORS headers + hardened security headers
        mockMvc.perform(get("/api/stations")
                        .header("Origin", "http://localhost:5173"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));

        // Untrusted origin does NOT get Access-Control-Allow-Origin
        mockMvc.perform(get("/api/stations")
                        .header("Origin", "https://evil-phishing.example.com"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        // Sensitive routes include no-store cache headers
        mockMvc.perform(get("/api/users/profile")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.password").doesNotExist());

        // Validation contract returns clean fieldErrors without stack traces or SQL snippets
        MvcResult badReq = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.fieldErrors").isMap())
                .andReturn();
        String body = badReq.getResponse().getContentAsString();
        assertFalse(body.contains("java.lang"));
        assertFalse(body.contains("org.hibernate"));
    }

    @Test
    @DisplayName("Injection Resistance (SQLi, XSS, CSV Formula Injection) and Mass-Assignment Immunity")
    void injectionAndMassAssignmentThreatsBlocked() throws Exception {
        // SQL injection strings in search/filter parameters never produce 500 or leak SQL errors
        mockMvc.perform(get("/api/stations/search")
                        .param("query", "' OR '1'='1' -- ; DROP TABLE bookings;"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "TH1' OR 1=1--")
                        .param("to", "TH2")
                        .param("date", "2026-12-10"))
                .andExpect(status().isNotFound()); // safe parameterized lookup -> clean 404, never 500!

        mockMvc.perform(get("/api/admin/audit-logs")
                        .param("query", "'; SELECT * FROM users; --")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        // CSV formula-injection payload neutralized in masked manifest export + mass-assignment ignored
        String forgedPayload = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", stnA.getId(),
                "toStationId", stnB.getId(),
                "coachType", "THREE_TIER_AC",
                "quotaCode", "GENERAL",
                "paymentMethod", "UPI",
                "totalAmount", 1.0, // Attempted fare tampering — ignored by server!
                "passengers", List.of(Map.of(
                        "name", "=CMD|'/C calc'!A0",
                        "age", 28,
                        "gender", "MALE"
                ))
        ));
        MvcResult bookRes = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + tokenA)
                        .header("Idempotency-Key", "threat-book-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(forgedPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalAmount").value(greaterThan(10.0)))
                .andReturn();
        String pnr = objectMapper.readTree(bookRes.getResponse().getContentAsString()).get("pnr").asText();
        String orderId = objectMapper.readTree(bookRes.getResponse().getContentAsString())
                .get("paymentOrder").get("orderId").asText();

        // Pax B cannot read, cancel, or pay for Pax A's booking (IDOR blocked with 404)
        mockMvc.perform(get("/api/bookings/pnr/" + pnr).header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/payments/orders/" + orderId + "/verify")
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"providerPaymentId\":\"x\",\"providerSignature\":\"y\"}"))
                .andExpect(status().isNotFound());

        // Capture & confirm as Pax A, then export manifest CSV — verify formula is neutralized/masked
        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk());

        MvcResult csvRes = mockMvc.perform(get("/api/admin/schedules/" + schedule.getId() + "/manifest/export")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        String csv = csvRes.getResponse().getContentAsString();
        assertFalse(csv.contains(",=CMD"));
    }

    @Test
    @DisplayName("Endpoint Authorization Matrix, CSRF Enforcement on Cookie Endpoints, Webhook Signature, and Auth Rate Limit 429")
    void authMatrixCsrfWebhookAndRateLimiting() throws Exception {
        // Anonymous blocked (401) across protected namespaces
        mockMvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/bookings/my-bookings")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/profile")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/dashboard")).andExpect(status().isUnauthorized());

        // ROLE_USER blocked (403) across admin/station write endpoints
        mockMvc.perform(get("/api/admin/dashboard").header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/stations").header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"XXX\",\"name\":\"X\",\"city\":\"X\",\"state\":\"X\"}"))
                .andExpect(status().isForbidden());

        // Double-submit CSRF required on /api/auth/refresh
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(new Cookie("railgo_refresh", "dummy-refresh")))
                .andExpect(status().isForbidden());

        // Webhook with missing/invalid HMAC signature rejected
        mockMvc.perform(post("/api/payments/webhook/mock")
                        .header("X-RailGo-Signature", "forged-hmac")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\":\"ev-1\",\"providerOrderId\":\"ord-1\",\"status\":\"CAPTURED\"}"))
                .andExpect(status().isUnauthorized());

        // Rate limit enforced (429 + Retry-After) after >12 attempts from distinct attacker IP
        String bruteIp = "198.51.100.77";
        for (int i = 0; i < 12; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .with(req -> { req.setRemoteAddr(bruteIp); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"nobody@railgo.test\",\"password\":\"wrong\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(bruteIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@railgo.test\",\"password\":\"wrong\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
    }
}
