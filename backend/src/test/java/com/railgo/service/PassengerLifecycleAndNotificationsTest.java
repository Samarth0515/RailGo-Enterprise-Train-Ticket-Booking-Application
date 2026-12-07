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

import java.nio.charset.StandardCharsets;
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
        "app.notifications.email.enabled=true",
        "app.notifications.email.mode=sandbox",
        "app.notifications.sms.enabled=true",
        "app.notifications.sms.mode=sandbox"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PassengerLifecycleAndNotificationsTest {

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

    static class Phase7Clock extends Clock {
        private final AtomicReference<Instant> nowRef = new AtomicReference<>();

        Phase7Clock() {
            reset();
        }

        void reset() {
            nowRef.set(ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
        }

        void setInstant(Instant instant) {
            nowRef.set(instant);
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
    static class Phase7ClockConfig {
        @Bean
        @Primary
        public Phase7Clock phase7Clock() {
            return new Phase7Clock();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private Phase7Clock clock;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private ExternalNotificationService externalNotificationService;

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
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;
    @Autowired private ScheduleInventoryService scheduleInventoryService;

    private User userA;
    private User userB;
    private String tokenA;
    private String tokenB;
    private Station stnA;
    private Station stnB;
    private TrainSchedule futureSchedule;

    @BeforeEach
    void setup() throws Exception {
        clock.reset();
        externalNotificationService.clearSandboxMessages();

        adminAuditLogRepository.deleteAll();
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

        userA = userRepository.save(User.builder()
                .name("Alice Passenger")
                .email("alice.p7@railgo.test")
                .mobile("9876500001")
                .password(passwordEncoder.encode("Pass1234!"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .build());
        userB = userRepository.save(User.builder()
                .name("Bob Traveler")
                .email("bob.p7@railgo.test")
                .mobile("9876500002")
                .password(passwordEncoder.encode("Pass1234!"))
                .notifyEmailOptIn(true)
                .notifySmsOptIn(true)
                .role(Role.ROLE_USER)
                .enabled(true)
                .build());

        tokenA = loginAndGetToken("alice.p7@railgo.test", "Pass1234!");
        tokenB = loginAndGetToken("bob.p7@railgo.test", "Pass1234!");

        stnA = stationRepository.save(Station.builder().code("CSMT").name("Mumbai CSMT").city("Mumbai").state("MH").build());
        stnB = stationRepository.save(Station.builder().code("PUNE").name("Pune Jn").city("Pune").state("MH").build());

        Train train = trainRepository.save(Train.builder()
                .trainNumber("17007")
                .trainName("Sahyadri Lifecycle Express")
                .trainType(TrainType.EXPRESS)
                .sourceStation(stnA)
                .destinationStation(stnB)
                .departureTime("08:00")
                .arrivalTime("12:00")
                .totalDistanceKm(192.0)
                .runsOnDays("ALL")
                .status(TrainStatus.ACTIVE)
                .routeVersion(1)
                .coachVersion(1)
                .build());

        trainStopRepository.saveAll(List.of(
                TrainStop.builder().train(train).station(stnA).stopNumber(1).arrivalTime("08:00").departureTime("08:00").haltMinutes(0).dayNumber(1).distanceFromSourceKm(0.0).platform("1").build(),
                TrainStop.builder().train(train).station(stnB).stopNumber(2).arrivalTime("12:00").departureTime("12:00").haltMinutes(0).dayNumber(1).distanceFromSourceKm(192.0).platform("2").build()
        ));

        Coach coach = coachRepository.save(Coach.builder()
                .train(train)
                .coachNumber("B1")
                .coachType(CoachType.THREE_TIER_AC)
                .totalSeats(4)
                .build());
        seatRepository.saveAll(SeatLayoutHelper.buildSeatsForCoach(coach));

        futureSchedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, LocalDate.of(2026, 12, 8));
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    @Test
    @DisplayName("Saved travelers enforce explicit consent, minimal data, and strict owner isolation")
    void savedTravelersConsentAndIsolation() throws Exception {
        // Without consent -> rejected 400
        mockMvc.perform(post("/api/users/travelers")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fullName", "Aarav Passenger",
                                "age", 31,
                                "gender", "MALE",
                                "seatPreference", "LOWER",
                                "consentGiven", false
                        ))))
                .andExpect(status().isBadRequest());

        // User A creates saved traveler with consent
        MvcResult createRes = mockMvc.perform(post("/api/users/travelers")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fullName", "Aarav Passenger",
                                "age", 31,
                                "gender", "MALE",
                                "seatPreference", "LOWER",
                                "consentGiven", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Aarav Passenger"))
                .andExpect(jsonPath("$.consentGiven").value(true))
                .andReturn();
        long travelerId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();

        // User B cannot see, update, or delete User A's traveler
        mockMvc.perform(get("/api/users/travelers")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(put("/api/users/travelers/" + travelerId)
                        .header("Authorization", "Bearer " + tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fullName", "Tampered",
                                "age", 40,
                                "gender", "MALE",
                                "consentGiven", true
                        ))))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/api/users/travelers/" + travelerId)
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        // User A updates then deletes own saved traveler
        mockMvc.perform(put("/api/users/travelers/" + travelerId)
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "fullName", "Aarav Updated",
                                "age", 32,
                                "gender", "MALE",
                                "seatPreference", "SIDE_LOWER",
                                "consentGiven", true
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Aarav Updated"))
                .andExpect(jsonPath("$.seatPreference").value("SIDE_LOWER"));

        mockMvc.perform(delete("/api/users/travelers/" + travelerId)
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isNoContent());

        assertTrue(savedTravelerRepository.findByUserIdOrderByCreatedAtDesc(userA.getId()).isEmpty());
    }

    @Test
    @DisplayName("Trips paginate & classify Completed vs Upcoming by journey instant, and PDF/QR verification excludes PII & crosses no accounts")
    void tripsClassificationPaginationAndQrVerification() throws Exception {
        // Complete a real booking for User A via hold + booking + mock payment capture
        MvcResult seatRes = mockMvc.perform(get("/api/trains/schedule/" + futureSchedule.getId() + "/seats")
                        .param("fromStationId", String.valueOf(stnA.getId()))
                        .param("toStationId", String.valueOf(stnB.getId())))
                .andExpect(status().isOk())
                .andReturn();
        long seatId = objectMapper.readTree(seatRes.getResponse().getContentAsString())
                .get("coaches").get(0).get("seats").get(0).get("seatId").asLong();

        MvcResult holdRes = mockMvc.perform(post("/api/bookings/holds")
                        .header("Authorization", "Bearer " + tokenA)
                        .header("Idempotency-Key", "p7-hold-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", futureSchedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnB.getId(),
                                "coachType", "THREE_TIER_AC",
                                "seatIds", List.of(seatId)
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String holdId = objectMapper.readTree(holdRes.getResponse().getContentAsString()).get("holdId").asText();

        MvcResult bookRes = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + tokenA)
                        .header("Idempotency-Key", "p7-book-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", futureSchedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnB.getId(),
                                "coachType", "THREE_TIER_AC",
                                "holdId", holdId,
                                "paymentMethod", "UPI",
                                "passengers", List.of(Map.of(
                                        "name", "Alice\r\nTest",
                                        "age", 29,
                                        "gender", "FEMALE",
                                        "seatPreference", "LOWER",
                                        "seatId", seatId
                                ))
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode created = objectMapper.readTree(bookRes.getResponse().getContentAsString());
        String pnr = created.get("pnr").asText();
        String orderId = created.get("paymentOrder").get("orderId").asText();
        String verificationToken = created.get("verificationToken").asText();
        assertNotNull(verificationToken);
        assertFalse(verificationToken.isBlank());

        // Simulate payment capture
        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("outcome", "CAPTURED"))))
                .andExpect(status().isOk());

        // Before journey arrival: UPCOMING = 1, COMPLETED = 0
        mockMvc.perform(get("/api/bookings/my-bookings/paged")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("tab", "UPCOMING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.upcomingCount").value(1))
                .andExpect(jsonPath("$.completedCount").value(0))
                .andExpect(jsonPath("$.items[0].pnr").value(pnr))
                .andExpect(jsonPath("$.items[0].tripCategory").value("UPCOMING"))
                .andExpect(jsonPath("$.items[0].supportReference").value("RG-SUP-" + pnr))
                .andExpect(jsonPath("$.items[0].timeline", not(empty())));

        // Owner downloads PDF cleanly (with QR, demo notice, and sanitized input)
        MvcResult pdfRes = mockMvc.perform(get("/api/bookings/" + pnr + "/ticket-pdf")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn();
        byte[] pdfBytes = pdfRes.getResponse().getContentAsByteArray();
        assertTrue(pdfBytes.length > 500);
        assertEquals("%PDF", new String(pdfBytes, 0, 4, StandardCharsets.US_ASCII));

        // User B cannot access User A's PNR or PDF
        mockMvc.perform(get("/api/bookings/" + pnr + "/ticket-pdf")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        // Verify opaque QR token returns valid non-PII summary & logs audit event
        MvcResult verifyRes = mockMvc.perform(get("/api/tickets/verify/" + verificationToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.pnr").value(pnr))
                .andExpect(jsonPath("$.passengerCount").value(1))
                .andReturn();
        String verifyBody = verifyRes.getResponse().getContentAsString();
        assertFalse(verifyBody.contains("Alice"));
        assertFalse(verifyBody.contains("alice.p7@railgo.test"));
        assertFalse(verifyBody.contains("9876500001"));
        assertFalse(auditEventRepository.findByEntityRefOrderByCreatedAtAsc(pnr).stream()
                .filter(e -> "TICKET_VERIFY".equals(e.getEntityType())).toList().isEmpty());

        // Unknown token returns valid=false
        mockMvc.perform(get("/api/tickets/verify/nonexistent-token-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));

        // Advance clock past journey arrival (2026-12-08 15:00 IST) -> shifts into COMPLETED
        clock.setInstant(ZonedDateTime.of(2026, 12, 8, 15, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
        mockMvc.perform(get("/api/bookings/my-bookings/paged")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("tab", "COMPLETED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completedCount").value(1))
                .andExpect(jsonPath("$.upcomingCount").value(0))
                .andExpect(jsonPath("$.items[0].tripCategory").value("COMPLETED"));

        // Reset clock and cancel booking -> CANCELLED PDF with watermark generates cleanly & trip moves to CANCELLED
        clock.reset();
        mockMvc.perform(post("/api/bookings/" + pnr + "/cancel")
                        .header("Authorization", "Bearer " + tokenA)
                        .header("Idempotency-Key", "p7-cancel-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/bookings/my-bookings/paged")
                        .header("Authorization", "Bearer " + tokenA)
                        .param("tab", "CANCELLED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelledCount").value(1));

        MvcResult cancelledPdf = mockMvc.perform(get("/api/bookings/" + pnr + "/ticket-pdf")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andReturn();
        assertEquals("%PDF", new String(cancelledPdf.getResponse().getContentAsByteArray(), 0, 4, StandardCharsets.US_ASCII));
    }

    @Test
    @DisplayName("Notification ownership, opt-in email/SMS dispatch rules, password reset, email verification, and logout-all")
    void notificationsOptInAndAccountTokensLifecycle() throws Exception {
        // Opted-out User A vs Opted-in User B outbox behavior
        Booking dummyBookingA = bookingRepository.save(Booking.builder()
                .pnr("9100000001")
                .user(userA)
                .trainSchedule(futureSchedule)
                .fromStation(stnA)
                .toStation(stnB)
                .coachType(CoachType.THREE_TIER_AC)
                .journeyDate(LocalDate.of(2026, 12, 8))
                .baseFare(400.0).reservationFee(40.0).gst(22.0).totalAmount(462.0)
                .status(BookingStatus.CONFIRMED)
                .build());
        Booking dummyBookingB = bookingRepository.save(Booking.builder()
                .pnr("9100000002")
                .user(userB)
                .trainSchedule(futureSchedule)
                .fromStation(stnA)
                .toStation(stnB)
                .coachType(CoachType.THREE_TIER_AC)
                .journeyDate(LocalDate.of(2026, 12, 8))
                .baseFare(400.0).reservationFee(40.0).gst(22.0).totalAmount(462.0)
                .status(BookingStatus.CONFIRMED)
                .build());

        NotificationOutboxService outboxService = applicationContextBeanOutbox();
        NotificationOutbox outA = outboxService.enqueue(userA, dummyBookingA, NotificationType.BOOKING_CONFIRMED, "PNR Confirmed", "Alice alert");
        NotificationOutbox outB = outboxService.enqueue(userB, dummyBookingB, NotificationType.BOOKING_CONFIRMED, "PNR Confirmed", "Bob alert");
        outboxService.dispatchById(outA.getId());
        outboxService.dispatchById(outB.getId());

        NotificationOutbox reloadedA = notificationOutboxRepository.findById(outA.getId()).orElseThrow();
        NotificationOutbox reloadedB = notificationOutboxRepository.findById(outB.getId()).orElseThrow();

        // Opt-out respected: User A skipped external Email & SMS; User B dispatched sandbox Email & SMS
        assertEquals(OutboxStatus.DISPATCHED, reloadedA.getStatus());
        assertEquals(DeliveryStatus.SKIPPED, reloadedA.getEmailStatus());
        assertEquals(DeliveryStatus.SKIPPED, reloadedA.getSmsStatus());

        assertEquals(OutboxStatus.DISPATCHED, reloadedB.getStatus());
        assertEquals(DeliveryStatus.SENT, reloadedB.getEmailStatus());
        assertEquals(DeliveryStatus.SENT, reloadedB.getSmsStatus());

        // User B cannot mark User A's notification read
        Notification notifA = notificationRepository.findByUserOrderByCreatedAtDesc(userA).get(0);
        mockMvc.perform(put("/api/users/notifications/" + notifA.getId() + "/read")
                        .header("Authorization", "Bearer " + tokenB))
                .andExpect(status().isNotFound());

        // User A marks all read
        mockMvc.perform(put("/api/users/notifications/read-all")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markedRead").value(1));

        // Email verification flow via hashed single-use token
        externalNotificationService.clearSandboxMessages();
        mockMvc.perform(post("/api/auth/request-email-verification")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issued").value(true));

        String verifyMsgBody = externalNotificationService.getSandboxMessagesSnapshot().stream()
                .filter(m -> "EMAIL_VERIFICATION".equals(m.category()) && userA.getId().equals(m.userId()))
                .findFirst().orElseThrow().body();
        String verifyToken = verifyMsgBody.substring(verifyMsgBody.indexOf("token=") + 6).trim();

        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", verifyToken))))
                .andExpect(status().isOk());

        assertTrue(Boolean.TRUE.equals(userRepository.findById(userA.getId()).orElseThrow().getEmailVerified()));
        // Replay rejected
        mockMvc.perform(post("/api/auth/verify-email")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("token", verifyToken))))
                .andExpect(status().isBadRequest());

        // Password reset flow: anti-enumeration, single-use token, revokes existing access token
        externalNotificationService.clearSandboxMessages();
        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "nobody@railgo.test"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "alice.p7@railgo.test"))))
                .andExpect(status().isOk());

        String resetMsgBody = externalNotificationService.getSandboxMessagesSnapshot().stream()
                .filter(m -> "PASSWORD_RESET".equals(m.category()) && userA.getId().equals(m.userId()))
                .findFirst().orElseThrow().body();
        String resetToken = resetMsgBody.substring(resetMsgBody.indexOf("token=") + 6).trim();

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "token", resetToken,
                                "newPassword", "NewSecurePass99!"
                        ))))
                .andExpect(status().isOk());

        // Replay reset token rejected
        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "token", resetToken,
                                "newPassword", "AnotherPass99!"
                        ))))
                .andExpect(status().isBadRequest());

        // Prior access token A is revoked immediately due to tokenVersion increment
        mockMvc.perform(get("/api/users/profile")
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isUnauthorized());

        // New password works, then logout-all revokes new token immediately too
        String freshTokenA = loginAndGetToken("alice.p7@railgo.test", "NewSecurePass99!");
        mockMvc.perform(post("/api/auth/logout-all")
                        .header("Authorization", "Bearer " + freshTokenA))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/users/profile")
                        .header("Authorization", "Bearer " + freshTokenA))
                .andExpect(status().isUnauthorized());
    }

    @Autowired private NotificationOutboxService notificationOutboxService;

    private NotificationOutboxService applicationContextBeanOutbox() {
        return notificationOutboxService;
    }
}
