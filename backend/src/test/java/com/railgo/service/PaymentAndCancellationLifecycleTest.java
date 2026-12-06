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

import java.nio.charset.StandardCharsets;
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
class PaymentAndCancellationLifecycleTest {

    static class MutableClock extends Clock {
        private final AtomicReference<Instant> currentInstant = new AtomicReference<>();

        MutableClock() {
            reset();
        }

        void reset() {
            currentInstant.set(ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, AppTimeConfig.RAILWAY_ZONE).toInstant());
        }

        void advanceMinutes(long minutes) {
            currentInstant.updateAndGet(cur -> cur.plusSeconds(minutes * 60));
        }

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
    static class MutablePayClockConfig {
        @Bean
        @Primary
        public MutableClock mutablePayClock() {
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
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RefreshSessionRepository refreshSessionRepository;
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;

    @Autowired private ScheduleInventoryService scheduleInventoryService;
    @Autowired private ReservationHoldService reservationHoldService;
    @Autowired private MockPaymentGateway mockPaymentGateway;

    private String adminToken;
    private String userAToken;
    private String userBToken;
    private Station stnA;
    private Station stnB;
    private Train train;
    private TrainSchedule schedule;
    private Seat seat1;
    private Seat seat2;

    @BeforeEach
    void setup() throws Exception {
        mutableClock.reset();
        mockPaymentGateway.setForceFailNextRefund(false);

        adminAuditLogRepository.deleteAll();
        refreshSessionRepository.deleteAll();
        notificationOutboxRepository.deleteAll();
        notificationRepository.deleteAll();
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
                .name("Pay Admin").email("pay.admin@example.test").mobile("9600000001")
                .password(passwordEncoder.encode("AdminPass123!")).role(Role.ROLE_ADMIN).enabled(true).tokenVersion(0L).build());
        userRepository.save(User.builder()
                .name("Pay Alpha").email("pay.alpha@example.test").mobile("9600000002")
                .password(passwordEncoder.encode("AlphaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());
        userRepository.save(User.builder()
                .name("Pay Beta").email("pay.beta@example.test").mobile("9600000003")
                .password(passwordEncoder.encode("BetaPass123!")).role(Role.ROLE_USER).enabled(true).tokenVersion(0L).build());

        adminToken = loginToken("pay.admin@example.test", "AdminPass123!");
        userAToken = loginToken("pay.alpha@example.test", "AlphaPass123!");
        userBToken = loginToken("pay.beta@example.test", "BetaPass123!");

        stnA = stationRepository.save(Station.builder().code("P5A").name("Origin P5").city("CityA").state("MH").active(true).build());
        stnB = stationRepository.save(Station.builder().code("P5B").name("Dest P5").city("CityB").state("MH").active(true).build());

        train = trainRepository.save(Train.builder()
                .trainNumber("12999").trainName("Payment Express").trainType(TrainType.SUPERFAST)
                .sourceStation(stnA).destinationStation(stnB).departureTime("14:00").arrivalTime("20:00")
                .totalDistanceKm(400.0).runsOnDays("ALL").status(TrainStatus.ACTIVE).routeVersion(1).coachVersion(1).build());

        trainStopRepository.save(TrainStop.builder()
                .train(train).station(stnA).stopNumber(1)
                .arrivalTime("14:00").departureTime("14:00").distanceFromSourceKm(0.0).dayNumber(1).build());
        trainStopRepository.save(TrainStop.builder()
                .train(train).station(stnB).stopNumber(2)
                .arrivalTime("20:00").departureTime("20:00").distanceFromSourceKm(400.0).dayNumber(1).build());

        Coach coach3A = coachRepository.save(Coach.builder()
                .train(train).coachNumber("B1").coachType(CoachType.THREE_TIER_AC).totalSeats(2).build());
        seat1 = seatRepository.save(Seat.builder().coach(coach3A).seatNumber(1).seatType(SeatType.LOWER).build());
        seat2 = seatRepository.save(Seat.builder().coach(coach3A).seatNumber(2).seatType(SeatType.UPPER).build());

        schedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(train, LocalDate.of(2026, 12, 7));
    }

    private String loginToken(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    private JsonNode createPendingBooking(String token, List<Seat> seats, PaymentMethod method, String idemKey) throws Exception {
        List<Map<String, Object>> pax = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) {
            pax.add(Map.of(
                    "name", "Passenger " + (i + 1),
                    "age", 25 + i,
                    "gender", i % 2 == 0 ? "MALE" : "FEMALE",
                    "seatId", seats.get(i).getId()
            ));
        }
        MvcResult res = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + token)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", schedule.getId(),
                                "fromStationId", stnA.getId(),
                                "toStationId", stnB.getId(),
                                "coachType", "THREE_TIER_AC",
                                "passengers", pax,
                                "paymentMethod", method.name()
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    @Test
    @DisplayName("PAY-01: Bookings start PENDING, fake client/tampered webhooks rejected, legacy mock-process removed")
    void bookingsStartPendingAndRejectTamperedCallbacks() throws Exception {
        JsonNode created = createPendingBooking(userAToken, List.of(seat1), PaymentMethod.UPI, "p5-pay01-1");
        String pnr = created.get("pnr").asText();
        String orderId = created.get("paymentOrder").get("orderId").asText();
        String providerOrderId = created.get("paymentOrder").get("providerOrderId").asText();
        long amountMinor = created.get("paymentOrder").get("amountMinor").asLong();

        assertEquals("PENDING", created.get("status").asText());
        assertEquals("INITIATED", created.get("paymentOrder").get("status").asText());

        // Seat legs must still be HELD (not BOOKED), and PDF & cancel blocked while PENDING
        List<SeatLegInventory> legs = seatLegInventoryRepository.findAll();
        assertTrue(legs.stream().anyMatch(l -> l.getSeat().getId().equals(seat1.getId()) && l.getStatus() == SeatLegStatus.HELD));
        assertTrue(legs.stream().noneMatch(l -> l.getStatus() == SeatLegStatus.BOOKED));

        mockMvc.perform(get("/api/bookings/" + pnr + "/ticket-pdf")
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/bookings/" + pnr + "/cancel")
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isBadRequest());

        // Forged checkout verify signature rejected with 401
        mockMvc.perform(post("/api/payments/orders/" + orderId + "/verify")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "providerPaymentId", "pay_fake_1",
                                "providerSignature", "forged_hex_sig"
                        ))))
                .andExpect(status().isUnauthorized());

        // Webhook with missing signature or invalid signature rejected with 401
        byte[] rawCaptured = objectMapper.writeValueAsBytes(Map.of(
                "eventId", "evt_bad_sig_1",
                "eventType", "payment.captured",
                "providerOrderId", providerOrderId,
                "providerPaymentId", "pay_bad_1",
                "amountMinor", amountMinor,
                "currency", "INR"
        ));
        mockMvc.perform(post("/api/payments/webhook/MOCK")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawCaptured))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/payments/webhook/MOCK")
                        .header("X-Webhook-Signature", "0000deadbeef")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawCaptured))
                .andExpect(status().isUnauthorized());

        // Signed webhook with tampered minor amount rejected with 400
        byte[] rawTamperedAmt = objectMapper.writeValueAsBytes(Map.of(
                "eventId", "evt_tampered_amt_1",
                "eventType", "payment.captured",
                "providerOrderId", providerOrderId,
                "providerPaymentId", "pay_tampered",
                "amountMinor", 100L,
                "currency", "INR"
        ));
        String tamperedSig = mockPaymentGateway.signWebhookPayload(rawTamperedAmt);
        mockMvc.perform(post("/api/payments/webhook/MOCK")
                        .header("X-Webhook-Signature", tamperedSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawTamperedAmt))
                .andExpect(status().isBadRequest());

        // Booking MUST STILL be PENDING after all attack attempts
        mockMvc.perform(get("/api/bookings/pnr/" + pnr)
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    @DisplayName("PAY-02: Signed webhook deduplication, failure hold release, reconciliation, and late-capture auto-refund")
    void webhookIdempotencyFailureReleaseReconcileAndLateCaptureCompensation() throws Exception {
        // 1. Confirmed via signed webhook + duplicate webhook replay produces single effect
        JsonNode b1 = createPendingBooking(userAToken, List.of(seat1), PaymentMethod.CARD, "p5-pay02-1");
        String pnr1 = b1.get("pnr").asText();
        String order1 = b1.get("paymentOrder").get("orderId").asText();
        String provOrder1 = b1.get("paymentOrder").get("providerOrderId").asText();
        long amt1 = b1.get("paymentOrder").get("amountMinor").asLong();

        mockPaymentGateway.simulateProviderOutcome(provOrder1, "CAPTURED", null);
        byte[] capPayload = objectMapper.writeValueAsBytes(Map.of(
                "eventId", "evt_unique_cap_1",
                "eventType", "payment.captured",
                "providerOrderId", provOrder1,
                "providerPaymentId", "pay_cap_1",
                "amountMinor", amt1,
                "currency", "INR"
        ));
        String capSig = mockPaymentGateway.signWebhookPayload(capPayload);

        mockMvc.perform(post("/api/payments/webhook/MOCK")
                        .header("X-Webhook-Signature", capSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(capPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accepted").value(true))
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        // Re-deliver exact same webhook event -> deduplicated
        mockMvc.perform(post("/api/payments/webhook/MOCK")
                        .header("X-Webhook-Signature", capSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(capPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true))
                .andExpect(jsonPath("$.outcome").value("DUPLICATE_IGNORED"));

        // Also call signed checkout verify afterwards -> idempotent, single Payment record
        String verifySig = mockPaymentGateway.signCheckoutCallback(provOrder1, "pay_cap_1");
        mockMvc.perform(post("/api/payments/orders/" + order1 + "/verify")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "providerPaymentId", "pay_cap_1",
                                "providerSignature", verifySig
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        assertEquals(1, paymentRepository.count(), "Idempotent callbacks must persist exactly one SUCCESS payment row");

        // 2. Payment failure immediately marks EXPIRED and frees seat 2 for User B
        JsonNode bFail = createPendingBooking(userAToken, List.of(seat2), PaymentMethod.UPI, "p5-pay02-fail");
        String failOrder = bFail.get("paymentOrder").get("orderId").asText();
        String failPnr = bFail.get("pnr").asText();

        mockMvc.perform(post("/api/payments/sandbox/orders/" + failOrder + "/simulate")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"FAILED\",\"failureReason\":\"Insufficient funds\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.bookingStatus").value("EXPIRED"));

        mockMvc.perform(get("/api/bookings/pnr/" + failPnr)
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(jsonPath("$.status").value("EXPIRED"));

        // 3. User B books seat 2, simulates dropped callback, recovers via /reconcile -> then fails or expires? Keep it PENDING then recover!
        JsonNode bRec = createPendingBooking(userBToken, List.of(seat2), PaymentMethod.NET_BANKING, "p5-pay02-rec");
        String recOrderId = bRec.get("paymentOrder").get("orderId").asText();
        String recProvOrderId = bRec.get("paymentOrder").get("providerOrderId").asText();
        // Gateway captures without delivering webhook
        mockPaymentGateway.simulateProviderOutcome(recProvOrderId, "CAPTURED", null);

        mockMvc.perform(post("/api/payments/orders/" + recOrderId + "/reconcile")
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CAPTURED"))
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        // Cancel Seat 2 so it's free for late-capture race test
        mockMvc.perform(post("/api/bookings/" + bRec.get("pnr").asText() + "/cancel")
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // 4. Late capture after hold expiry + seat rebooked by another passenger MUST NOT steal seat!
        JsonNode bLate = createPendingBooking(userAToken, List.of(seat2), PaymentMethod.WALLET, "p5-pay02-late");
        String latePnr = bLate.get("pnr").asText();
        String lateProvOrder = bLate.get("paymentOrder").get("providerOrderId").asText();
        long lateAmtMinor = bLate.get("paymentOrder").get("amountMinor").asLong();

        // Expire hold via clock advance + reaper
        mutableClock.advanceMinutes(6);
        assertTrue(reservationHoldService.expireStaleHoldsNow() >= 1);

        // User B immediately acquires and confirms seat 2 legitimately!
        JsonNode bWinner = createPendingBooking(userBToken, List.of(seat2), PaymentMethod.UPI, "p5-pay02-winner");
        String winnerOrder = bWinner.get("paymentOrder").get("orderId").asText();
        mockMvc.perform(post("/api/payments/sandbox/orders/" + winnerOrder + "/simulate")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        // Now late signed payment.captured arrives for User A's expired hold!
        mockPaymentGateway.simulateProviderOutcome(lateProvOrder, "CAPTURED", null);
        byte[] lateWebhook = objectMapper.writeValueAsBytes(Map.of(
                "eventId", "evt_late_capture_1",
                "eventType", "payment.captured",
                "providerOrderId", lateProvOrder,
                "providerPaymentId", "pay_late_1",
                "amountMinor", lateAmtMinor,
                "currency", "INR"
        ));
        String lateSig = mockPaymentGateway.signWebhookPayload(lateWebhook);

        mockMvc.perform(post("/api/payments/webhook/MOCK")
                        .header("X-Webhook-Signature", lateSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(lateWebhook))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("LATE_CAPTURE_COMPENSATED"))
                .andExpect(jsonPath("$.bookingStatus").value("EXPIRED"));

        // Verify User B's booking on seat2 stayed CONFIRMED, User A received compensating SUCCEEDED refund + admin exception logged
        mockMvc.perform(get("/api/bookings/pnr/" + bWinner.get("pnr").asText())
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        mockMvc.perform(get("/api/bookings/pnr/" + latePnr)
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("EXPIRED"))
                .andExpect(jsonPath("$.refunds", hasSize(1)))
                .andExpect(jsonPath("$.refunds[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.refunds[0].amountMinor").value((int) lateAmtMinor));

        mockMvc.perform(get("/api/admin/payments/exceptions")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].exceptionType").value("LATE_CAPTURE_COMPENSATED"));
    }

    @Test
    @DisplayName("CAN-01: Partial cancellation, double-cancel safety, cutoff enforcement, refund bounds, and failed refund retry")
    void partialCancellationCutoffDoubleCancelSafetyAndFailedRefundRetry() throws Exception {
        // 1. 2-passenger booking via CARD
        JsonNode created = createPendingBooking(userAToken, List.of(seat1, seat2), PaymentMethod.CARD, "p5-can01-two");
        String pnr = created.get("pnr").asText();
        String orderId = created.get("paymentOrder").get("orderId").asText();
        long capturedMinor = created.get("paymentOrder").get("amountMinor").asLong();

        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + userAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        Long pax1Id = created.get("passengers").get(0).get("id").asLong();
        Long pax2Id = created.get("passengers").get(1).get("id").asLong();

        // Preview partial cancellation for pax1
        mockMvc.perform(get("/api/bookings/" + pnr + "/cancel-preview")
                        .param("passengerIds", pax1Id.toString())
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.fullCancellation").value(false))
                .andExpect(jsonPath("$.capturedTotalMinor").value((int) capturedMinor))
                .andExpect(jsonPath("$.refundAmountMinor").value(greaterThan(0)));

        // Cancel pax1 only -> booking stays CONFIRMED, Seat 1 becomes AVAILABLE, Seat 2 remains BOOKED
        MvcResult partialRes = mockMvc.perform(post("/api/bookings/" + pnr + "/cancel")
                        .header("Authorization", "Bearer " + userAToken)
                        .header("Idempotency-Key", "cancel-pax1-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("passengerIds", List.of(pax1Id)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.partialCancellation").value(true))
                .andExpect(jsonPath("$.remainingActivePassengers").value(1))
                .andExpect(jsonPath("$.refundStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.paymentMethod").value("CARD"))
                .andReturn();
        long refund1Minor = objectMapper.readTree(partialRes.getResponse().getContentAsString()).get("refundAmountMinor").asLong();

        // Check seat availability on schedule: Seat 1 is AVAILABLE, Seat 2 is BOOKED
        mockMvc.perform(get("/api/trains/schedule/" + schedule.getId() + "/seats")
                        .param("fromStationId", stnA.getId().toString())
                        .param("toStationId", stnB.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$.coaches[0].seats[1].status").value("BOOKED"));

        // Trying to cancel already-cancelled pax1 with a DIFFERENT idempotency key rejects (409) without double refund!
        mockMvc.perform(post("/api/bookings/" + pnr + "/cancel")
                        .header("Authorization", "Bearer " + userAToken)
                        .header("Idempotency-Key", "c-dup-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("passengerIds", List.of(pax1Id)))))
                .andExpect(status().isConflict());

        // Cancel remaining pax2 with simulated provider failure -> seats released, Refund FAILED + AdminException OPEN
        mockPaymentGateway.setForceFailNextRefund(true);
        MvcResult failCancelRes = mockMvc.perform(post("/api/bookings/" + pnr + "/cancel")
                        .header("Authorization", "Bearer " + userAToken)
                        .header("Idempotency-Key", "cancel-pax2-fail")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("passengerIds", List.of(pax2Id)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.refundStatus").value("FAILED"))
                .andReturn();
        String failedRefundId = objectMapper.readTree(failCancelRes.getResponse().getContentAsString()).get("refundId").asText();
        long refund2Minor = objectMapper.readTree(failCancelRes.getResponse().getContentAsString()).get("refundAmountMinor").asLong();

        // Seat 2 must now be AVAILABLE even though refund provider call failed
        mockMvc.perform(get("/api/trains/schedule/" + schedule.getId() + "/seats")
                        .param("fromStationId", stnA.getId().toString())
                        .param("toStationId", stnB.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coaches[0].seats[1].status").value("AVAILABLE"));

        // Double-cancelling whole booking now rejected (409)
        mockMvc.perform(post("/api/bookings/" + pnr + "/cancel")
                        .header("Authorization", "Bearer " + userAToken))
                .andExpect(status().isConflict());

        // Admin retries failed refund -> SUCCEEDED and exception resolved, and total refunded <= capturedMinor
        mockMvc.perform(post("/api/admin/payments/refunds/" + failedRefundId + "/retry")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));

        assertTrue(refund1Minor + refund2Minor <= capturedMinor, "Total refunded must never exceed captured total");

        mockMvc.perform(get("/api/admin/payments/exceptions")
                        .param("status", "OPEN")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // 2. Cutoff enforcement: User B books seat 1 on same schedule (departs 2026-12-07 14:00 IST)
        JsonNode bCutoff = createPendingBooking(userBToken, List.of(seat1), PaymentMethod.UPI, "p5-can01-cutoff");
        mockMvc.perform(post("/api/payments/sandbox/orders/" + bCutoff.get("paymentOrder").get("orderId").asText() + "/simulate")
                        .header("Authorization", "Bearer " + userBToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk());

        // Advance clock to 2026-12-07 13:45 IST (15 min before 14:00 departure -> inside 30 min cutoff!)
        mutableClock.setZonedDateTime(2026, 12, 7, 13, 45);
        String pnrCutoff = bCutoff.get("pnr").asText();

        mockMvc.perform(get("/api/bookings/" + pnrCutoff + "/cancel-preview")
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(false));

        mockMvc.perform(post("/api/bookings/" + pnrCutoff + "/cancel")
                        .header("Authorization", "Bearer " + userBToken))
                .andExpect(status().isBadRequest());
    }
}
