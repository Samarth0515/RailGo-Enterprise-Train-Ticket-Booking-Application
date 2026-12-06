package com.railgo.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.entity.*;
import com.railgo.repository.*;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.*;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PassengerIsolationSecurityTest {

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

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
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
    @Autowired private PasswordEncoder passwordEncoder;

    private TrainSchedule schedule;
    private Station fromStation;
    private Station toStation;
    private Seat seat1;
    private Seat seat2;

    @BeforeEach
    void setupFixture() {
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

        fromStation = stationRepository.save(Station.builder().code("CSMT").name("CSMT").city("Mumbai").state("MH").build());
        toStation = stationRepository.save(Station.builder().code("PUNE").name("Pune").city("Pune").state("MH").build());

        Train train = trainRepository.save(Train.builder()
                .trainNumber("12123")
                .trainName("Deccan Express")
                .trainType(TrainType.EXPRESS)
                .sourceStation(fromStation)
                .destinationStation(toStation)
                .departureTime("07:00")
                .arrivalTime("10:30")
                .totalDistanceKm(192.0)
                .runsOnDays("ALL")
                .status(TrainStatus.ACTIVE)
                .build());

        trainStopRepository.save(TrainStop.builder()
                .train(train).station(fromStation).stopNumber(1)
                .arrivalTime("07:00").departureTime("07:00").distanceFromSourceKm(0.0).dayNumber(1).build());
        trainStopRepository.save(TrainStop.builder()
                .train(train).station(toStation).stopNumber(2)
                .arrivalTime("10:30").departureTime("10:30").distanceFromSourceKm(192.0).dayNumber(1).build());

        Coach coach = coachRepository.save(Coach.builder()
                .train(train).coachNumber("B1").coachType(CoachType.THREE_TIER_AC).totalSeats(2).build());

        seat1 = seatRepository.save(Seat.builder().coach(coach).seatNumber(1).seatType(SeatType.LOWER).build());
        seat2 = seatRepository.save(Seat.builder().coach(coach).seatNumber(2).seatType(SeatType.MIDDLE).build());

        schedule = trainScheduleRepository.save(TrainSchedule.builder()
                .train(train).journeyDate(LocalDate.now().plusDays(2)).status(TrainStatus.ACTIVE).build());

        seatLegInventoryRepository.save(SeatLegInventory.builder()
                .trainSchedule(schedule).seat(seat1).legIndex(1).fromStopNumber(1).toStopNumber(2).status(SeatLegStatus.AVAILABLE).build());
        seatLegInventoryRepository.save(SeatLegInventory.builder()
                .trainSchedule(schedule).seat(seat2).legIndex(1).fromStopNumber(1).toStopNumber(2).status(SeatLegStatus.AVAILABLE).build());
    }

    private record AuthSession(String accessToken, Cookie refreshCookie, Cookie csrfCookie, Long userId) {}

    private AuthSession registerUser(String name, String email, String mobile, String password) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "name", name,
                "email", email,
                "mobile", mobile,
                "password", password
        ));
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn();

        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        Cookie refresh = res.getResponse().getCookie("railgo_refresh_token");
        Cookie csrf = res.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(refresh);
        assertTrue(refresh.isHttpOnly());
        assertNotNull(csrf);
        assertFalse(csrf.isHttpOnly());
        return new AuthSession(json.get("token").asText(), refresh, csrf, json.get("id").asLong());
    }

    private String createBookingAs(AuthSession session, String passengerName) throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", fromStation.getId(),
                "toStationId", toStation.getId(),
                "coachType", "THREE_TIER_AC",
                "passengers", List.of(Map.of(
                        "name", passengerName,
                        "age", 28,
                        "gender", "MALE",
                        "seatPreference", "LOWER"
                )),
                "paymentMethod", "UPI",
                "paymentReference", "SYNTH-TEST"
        ));
        MvcResult res = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
        String pnr = root.get("pnr").asText();
        String orderId = root.get("paymentOrder").get("orderId").asText();

        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + session.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        return pnr;
    }

    @Test
    @DisplayName("AUTH-01 & AUTH-02: Strict passenger isolation across bookings, PNR, PDF, cancel, payment, and notifications")
    void strictCrossUserOwnershipIsolation() throws Exception {
        AuthSession userA = registerUser("User A", "a@example.test", "9100000001", "PassA123!");
        AuthSession userB = registerUser("User B", "b@example.test", "9100000002", "PassB123!");

        String pnrA = createBookingAs(userA, "Passenger Alpha");

        // User A sees own booking; User B starts completely empty
        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + userA.accessToken()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].pnr").value(pnrA));

        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + userB.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/users/notifications")
                        .header("Authorization", "Bearer " + userB.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Negative tests: User B cannot read PNR, download PDF, cancel, mock-pay, or read User A's notification
        mockMvc.perform(get("/api/bookings/pnr/" + pnrA)
                        .header("Authorization", "Bearer " + userB.accessToken()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/bookings/" + pnrA + "/ticket-pdf")
                        .header("Authorization", "Bearer " + userB.accessToken()))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/bookings/" + pnrA + "/cancel")
                        .header("Authorization", "Bearer " + userB.accessToken()))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/payments/orders")
                        .header("Authorization", "Bearer " + userB.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"pnr\":\"" + pnrA + "\",\"paymentMethod\":\"UPI\"}"))
                .andExpect(status().isNotFound());

        Long notifIdA = notificationRepository.findAll().get(0).getId();
        mockMvc.perform(put("/api/users/notifications/" + notifIdA + "/read")
                        .header("Authorization", "Bearer " + userB.accessToken()))
                .andExpect(status().isNotFound());

        // User A's booking remains CONFIRMED and PDF succeeds with private/no-store cache control
        mockMvc.perform(get("/api/bookings/pnr/" + pnrA)
                        .header("Authorization", "Bearer " + userA.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        mockMvc.perform(get("/api/bookings/" + pnrA + "/ticket-pdf")
                        .header("Authorization", "Bearer " + userA.accessToken()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")));

        // Public seat map hides lockedByUserId
        mockMvc.perform(post("/api/bookings/lock-seats")
                        .header("Authorization", "Bearer " + userA.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleId\":" + schedule.getId() + ",\"seatIds\":[" + seat2.getId() + "]}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/trains/schedule/" + schedule.getId() + "/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[1].status").value("HELD"))
                .andExpect(jsonPath("$.coaches[0].seats[1].lockedByUserId").doesNotExist());
    }

    @Test
    @DisplayName("AUTH-04: Admin route separation, role enforcement, and no admin bypass on passenger routes")
    void adminRouteSeparationAndRoleChecks() throws Exception {
        AuthSession userA = registerUser("User A", "a@example.test", "9100000001", "PassA123!");
        String pnrA = createBookingAs(userA, "Passenger Alpha");

        User admin = userRepository.save(User.builder()
                .name("Admin")
                .email("admin@example.test")
                .mobile("9900000001")
                .password(passwordEncoder.encode("AdminPass123!"))
                .role(Role.ROLE_ADMIN)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ADMIN@example.test\",\"password\":\"AdminPass123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = objectMapper.readTree(adminLogin.getResponse().getContentAsString()).get("token").asText();

        // Passenger forbidden on admin endpoints (403)
        mockMvc.perform(get("/api/admin/bookings")
                        .header("Authorization", "Bearer " + userA.accessToken()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/bookings/" + pnrA + "/ticket-pdf")
                        .header("Authorization", "Bearer " + userA.accessToken()))
                .andExpect(status().isForbidden());

        // Admin cannot bypass passenger ownership on /api/bookings/pnr/{pnr}
        mockMvc.perform(get("/api/bookings/pnr/" + pnrA)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Admin can access audited /api/admin/bookings routes
        mockMvc.perform(get("/api/admin/bookings")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        mockMvc.perform(get("/api/admin/bookings/" + pnrA + "/ticket-pdf")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")));

        mockMvc.perform(post("/api/admin/bookings/" + pnrA + "/cancel")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertNotNull(admin.getId());
    }

    @Test
    @DisplayName("AUTH-04: Reject expired, tampered, wrong-type, CSRF-missing, reused-refresh, logged-out, password-changed, and disabled user tokens")
    void tokenLifecycleAndNegativeValidation() throws Exception {
        AuthSession userA = registerUser("User A", "a@example.test", "9100000001", "PassA123!");

        // 1. Tampered token rejected (401)
        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + userA.accessToken() + "tamper"))
                .andExpect(status().isUnauthorized());

        // 2. Expired token rejected (401)
        String expiredToken = Jwts.builder()
                .subject(String.valueOf(userA.userId()))
                .issuer("railgo-api")
                .audience().add("railgo-client").and()
                .claim("purpose", "access")
                .claim("userId", userA.userId())
                .claim("tv", 0L)
                .claim("fam", "any")
                .issuedAt(new Date(System.currentTimeMillis() - 60_000))
                .expiration(new Date(System.currentTimeMillis() - 10_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(TEST_SECRET)))
                .compact();
        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());

        // 3. Wrong token type: refresh token used as Bearer access token -> 401
        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + userA.refreshCookie().getValue()))
                .andExpect(status().isUnauthorized());

        // 4. Wrong token type: access token sent in refresh cookie -> 401
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(new Cookie("railgo_refresh_token", userA.accessToken()), userA.csrfCookie())
                        .header("X-XSRF-TOKEN", userA.csrfCookie().getValue()))
                .andExpect(status().isUnauthorized());

        // 5. Missing CSRF header on cookie-auth endpoints -> 403
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(userA.refreshCookie(), userA.csrfCookie()))
                .andExpect(status().isForbidden());

        // 6. Valid refresh rotates token; reusing old refresh token triggers reuse detection & revokes session family
        MvcResult refreshRes = mockMvc.perform(post("/api/auth/refresh")
                        .cookie(userA.refreshCookie(), userA.csrfCookie())
                        .header("X-XSRF-TOKEN", userA.csrfCookie().getValue()))
                .andExpect(status().isOk())
                .andReturn();
        String rotatedAccess = objectMapper.readTree(refreshRes.getResponse().getContentAsString()).get("token").asText();
        Cookie rotatedRefresh = refreshRes.getResponse().getCookie("railgo_refresh_token");
        Cookie rotatedCsrf = refreshRes.getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(rotatedRefresh);
        assertNotEquals(userA.refreshCookie().getValue(), rotatedRefresh.getValue());

        // Reuse old refresh token -> 401 and revokes entire family
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(userA.refreshCookie(), rotatedCsrf)
                        .header("X-XSRF-TOKEN", rotatedCsrf.getValue()))
                .andExpect(status().isUnauthorized());

        // Rotated access token in same revoked family is now rejected -> 401
        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + rotatedAccess))
                .andExpect(status().isUnauthorized());

        // 7. Re-login, then change password -> revokes all sessions
        MvcResult login2 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@example.test\",\"password\":\"PassA123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String access2 = objectMapper.readTree(login2.getResponse().getContentAsString()).get("token").asText();
        Cookie refresh2 = login2.getResponse().getCookie("railgo_refresh_token");
        Cookie csrf2 = login2.getResponse().getCookie("XSRF-TOKEN");

        mockMvc.perform(post("/api/users/change-password")
                        .header("Authorization", "Bearer " + access2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"PassA123!\",\"newPassword\":\"NewPassA123!\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + access2))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh")
                        .cookie(refresh2, csrf2)
                        .header("X-XSRF-TOKEN", csrf2.getValue()))
                .andExpect(status().isUnauthorized());

        // 8. Login with new password, logout revokes session, disabled user denied
        MvcResult login3 = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@example.test\",\"password\":\"NewPassA123!\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String access3 = objectMapper.readTree(login3.getResponse().getContentAsString()).get("token").asText();
        Cookie refresh3 = login3.getResponse().getCookie("railgo_refresh_token");
        Cookie csrf3 = login3.getResponse().getCookie("XSRF-TOKEN");

        mockMvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer " + access3)
                        .cookie(refresh3, csrf3)
                        .header("X-XSRF-TOKEN", csrf3.getValue()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/bookings/my-bookings")
                        .header("Authorization", "Bearer " + access3))
                .andExpect(status().isUnauthorized());

        User u = userRepository.findByEmailIgnoreCase("a@example.test").orElseThrow();
        u.setEnabled(false);
        userRepository.save(u);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"a@example.test\",\"password\":\"NewPassA123!\"}"))
                .andExpect(status().isUnauthorized());
    }
}
