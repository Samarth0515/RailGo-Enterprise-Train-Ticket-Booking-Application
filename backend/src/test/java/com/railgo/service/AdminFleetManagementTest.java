package com.railgo.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.entity.*;
import com.railgo.repository.*;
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
class AdminFleetManagementTest {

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
    @Autowired private AdminAuditLogRepository adminAuditLogRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private String adminToken;
    private String passengerToken;
    private Long stn1Id;
    private Long stn2Id;
    private Long stn3Id;

    @BeforeEach
    void setup() throws Exception {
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
                .name("Fleet Admin")
                .email("fleet.admin@example.test")
                .mobile("9800000001")
                .password(passwordEncoder.encode("AdminPass123!"))
                .role(Role.ROLE_ADMIN)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        userRepository.save(User.builder()
                .name("Fleet Passenger")
                .email("fleet.user@example.test")
                .mobile("9800000002")
                .password(passwordEncoder.encode("UserPass123!"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .tokenVersion(0L)
                .build());

        adminToken = loginAndGetToken("fleet.admin@example.test", "AdminPass123!");
        passengerToken = loginAndGetToken("fleet.user@example.test", "UserPass123!");

        stn1Id = createStation("STN1", "Origin Terminal", "Mumbai", "MH");
        stn2Id = createStation("STN2", "Midway Junction", "Lonavala", "MH");
        stn3Id = createStation("STN3", "Final Terminus", "Pune", "MH");
    }

    private String loginAndGetToken(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }

    private Long createStation(String code, String name, String city, String state) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", name, "city", city, "state", state))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asLong();
    }

    private Map<String, Object> validCreateTrainPayload(String trainNumber, boolean publishNow) {
        return Map.of(
                "trainNumber", trainNumber,
                "trainName", "Sahyadri Intercity",
                "trainType", "SUPERFAST",
                "runsOnDays", "ALL",
                "publishNow", publishNow,
                "scheduleDaysAhead", 5,
                "stops", List.of(
                        Map.of("stationId", stn1Id, "stopNumber", 1, "arrivalTime", "06:30", "departureTime", "06:30", "distanceFromSourceKm", 0.0, "dayNumber", 1, "platform", "1"),
                        Map.of("stationId", stn2Id, "stopNumber", 2, "arrivalTime", "08:10", "departureTime", "08:15", "distanceFromSourceKm", 120.0, "dayNumber", 1, "platform", "2"),
                        Map.of("stationId", stn3Id, "stopNumber", 3, "arrivalTime", "09:45", "departureTime", "09:45", "distanceFromSourceKm", 195.0, "dayNumber", 1, "platform", "3")
                ),
                "coaches", List.of(
                        Map.of("coachNumber", "A1", "coachType", "TWO_TIER_AC", "totalSeats", 48),
                        Map.of("coachNumber", "B1", "coachType", "THREE_TIER_AC", "totalSeats", 64)
                )
        );
    }

    @Test
    @DisplayName("ADM-01: Create station/train/route/coaches, publish transactionally, search immediately, and cancel single run")
    void createPublishSearchAndScheduleControl() throws Exception {
        String tomorrow = LocalDate.now().plusDays(1).toString();
        String dayAfter = LocalDate.now().plusDays(2).toString();

        // Duplicate station code rejected case-insensitively
        mockMvc.perform(post("/api/stations")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"stn1\",\"name\":\"Dup\",\"city\":\"X\",\"state\":\"Y\"}"))
                .andExpect(status().isBadRequest());

        // Create train as DRAFT first
        MvcResult createRes = mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateTrainPayload("22105", false))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.stops", hasSize(3)))
                .andExpect(jsonPath("$.coaches", hasSize(2)))
                .andReturn();
        Long trainId = objectMapper.readTree(createRes.getResponse().getContentAsString()).get("id").asLong();

        // DRAFT train must NOT appear in passenger search
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "STN1")
                        .param("to", "STN3")
                        .param("date", tomorrow))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Publish train -> generates schedules & inventories idempotently
        mockMvc.perform(post("/api/admin/trains/" + trainId + "/publish")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"daysAhead\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.schedules", hasSize(6)));

        // Passenger immediately finds newly published train on full & intermediate route without restart
        mockMvc.perform(get("/api/trains/search")
                        .param("from", "STN1")
                        .param("to", "STN2")
                        .param("date", tomorrow))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].trainNumber").value("22105"))
                .andExpect(jsonPath("$[0].duration").value("1h 40m"))
                .andExpect(jsonPath("$[0].classes[0].availableSeats").value(48))
                .andExpect(jsonPath("$[0].classes[1].availableSeats").value(64));

        // Generating schedules again for overlapping dates is idempotent (no duplicates)
        MvcResult schedRes = mockMvc.perform(post("/api/admin/trains/" + trainId + "/schedules")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startDate", tomorrow, "endDate", dayAfter))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(6)))
                .andReturn();

        JsonNode schedArr = objectMapper.readTree(schedRes.getResponse().getContentAsString());
        Long tomorrowScheduleId = null;
        for (JsonNode s : schedArr) {
            if (tomorrow.equals(s.get("journeyDate").asText())) {
                tomorrowScheduleId = s.get("id").asLong();
                break;
            }
        }
        assertNotNull(tomorrowScheduleId);

        // Cancel specific run (tomorrow) without affecting dayAfter
        mockMvc.perform(patch("/api/admin/schedules/" + tomorrowScheduleId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "STN1")
                        .param("to", "STN3")
                        .param("date", tomorrow))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/trains/search")
                        .param("from", "STN1")
                        .param("to", "STN3")
                        .param("date", dayAfter))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        assertFalse(adminAuditLogRepository.findTop50ByOrderByCreatedAtDesc().isEmpty());
    }

    @Test
    @DisplayName("ADM-02: Non-admin writes forbidden; invalid routes/coaches/duplicates rejected atomically")
    void validationAndAuthorizationGuards() throws Exception {
        // Non-admin passenger forbidden on all admin train/station/schedule write endpoints
        mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + passengerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateTrainPayload("22106", true))))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/admin/stations/" + stn1Id)
                        .header("Authorization", "Bearer " + passengerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Hacked\"}"))
                .andExpect(status().isForbidden());

        // Create one valid train first
        mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateTrainPayload("22107", false))))
                .andExpect(status().isCreated());

        // Duplicate train number rejected
        mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateTrainPayload("22107", false))))
                .andExpect(status().isBadRequest());

        // Invalid repeated station on route leaves no partial train
        Map<String, Object> repeatedStationPayload = new HashMap<>(validCreateTrainPayload("22108", true));
        repeatedStationPayload.put("stops", List.of(
                Map.of("stationId", stn1Id, "stopNumber", 1, "arrivalTime", "06:00", "departureTime", "06:00", "distanceFromSourceKm", 0.0, "dayNumber", 1),
                Map.of("stationId", stn1Id, "stopNumber", 2, "arrivalTime", "08:00", "departureTime", "08:00", "distanceFromSourceKm", 50.0, "dayNumber", 1)
        ));
        mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(repeatedStationPayload)))
                .andExpect(status().isBadRequest());
        assertTrue(trainRepository.findByTrainNumber("22108").isEmpty());

        // Non-monotonic distance rejected
        Map<String, Object> badDistancePayload = new HashMap<>(validCreateTrainPayload("22109", true));
        badDistancePayload.put("stops", List.of(
                Map.of("stationId", stn1Id, "stopNumber", 1, "arrivalTime", "06:00", "departureTime", "06:00", "distanceFromSourceKm", 0.0, "dayNumber", 1),
                Map.of("stationId", stn2Id, "stopNumber", 2, "arrivalTime", "08:00", "departureTime", "08:05", "distanceFromSourceKm", 100.0, "dayNumber", 1),
                Map.of("stationId", stn3Id, "stopNumber", 3, "arrivalTime", "09:00", "departureTime", "09:00", "distanceFromSourceKm", 90.0, "dayNumber", 1)
        ));
        mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badDistancePayload)))
                .andExpect(status().isBadRequest());
        assertTrue(trainRepository.findByTrainNumber("22109").isEmpty());

        // Invalid chronology (stop 2 arrival before stop 1 departure on same day) rejected
        Map<String, Object> badTimePayload = new HashMap<>(validCreateTrainPayload("22110", true));
        badTimePayload.put("stops", List.of(
                Map.of("stationId", stn1Id, "stopNumber", 1, "arrivalTime", "10:00", "departureTime", "10:00", "distanceFromSourceKm", 0.0, "dayNumber", 1),
                Map.of("stationId", stn2Id, "stopNumber", 2, "arrivalTime", "09:30", "departureTime", "09:35", "distanceFromSourceKm", 50.0, "dayNumber", 1)
        ));
        mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badTimePayload)))
                .andExpect(status().isBadRequest());
        assertTrue(trainRepository.findByTrainNumber("22110").isEmpty());
    }

    @Test
    @DisplayName("ADM-03: Preserve historical booking snapshots, block booked route/coach overwrites, and block sales on retired/inactive trains")
    void snapshotPreservationAndDependencyGuards() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/admin/trains")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validCreateTrainPayload("22111", true))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();
        JsonNode trainJson = objectMapper.readTree(created.getResponse().getContentAsString());
        Long trainId = trainJson.get("id").asLong();
        Long scheduleId = trainJson.get("schedules").get(1).get("id").asLong();

        // Passenger creates booking
        MvcResult bookRes = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + passengerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", scheduleId,
                                "fromStationId", stn1Id,
                                "toStationId", stn3Id,
                                "coachType", "THREE_TIER_AC",
                                "passengers", List.of(Map.of("name", "Snapshot Passenger", "age", 30, "gender", "MALE")),
                                "paymentMethod", "UPI",
                                "paymentReference", "SYNTH-SNAP"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode bookJson = objectMapper.readTree(bookRes.getResponse().getContentAsString());
        String pnr = bookJson.get("pnr").asText();
        String orderId = bookJson.get("paymentOrder").get("orderId").asText();

        mockMvc.perform(post("/api/payments/sandbox/orders/" + orderId + "/simulate")
                        .header("Authorization", "Bearer " + passengerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outcome\":\"CAPTURED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookingStatus").value("CONFIRMED"));

        // Destructive route/coach replacement blocked once bookings exist
        mockMvc.perform(put("/api/admin/trains/" + trainId + "/route")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("stops", validCreateTrainPayload("22111", false).get("stops")))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(put("/api/admin/trains/" + trainId + "/coaches")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"coaches\":[{\"coachNumber\":\"B1\",\"coachType\":\"THREE_TIER_AC\",\"totalSeats\":64}]}"))
                .andExpect(status().isBadRequest());

        // Rename train via PATCH metadata; booked ticket snapshot must remain unchanged
        mockMvc.perform(patch("/api/admin/trains/" + trainId)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trainName\":\"Renamed Express\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trainName").value("Renamed Express"));

        mockMvc.perform(get("/api/bookings/pnr/" + pnr)
                        .header("Authorization", "Bearer " + passengerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trainName").value("Sahyadri Intercity"));

        // Referenced active station cannot be deactivated or hard-deleted
        mockMvc.perform(patch("/api/admin/stations/" + stn1Id)
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/api/stations/" + stn1Id)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isBadRequest());

        // Retire train -> blocks new bookings, cannot reactivate, yet existing ticket & PDF remain accessible
        mockMvc.perform(put("/api/admin/trains/" + trainId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("status", "RETIRED"))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/admin/trains/" + trainId + "/status")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("status", "ACTIVE"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/bookings")
                        .header("Authorization", "Bearer " + passengerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scheduleId", scheduleId,
                                "fromStationId", stn1Id,
                                "toStationId", stn3Id,
                                "coachType", "THREE_TIER_AC",
                                "passengers", List.of(Map.of("name", "Blocked Passenger", "age", 25, "gender", "FEMALE")),
                                "paymentMethod", "UPI"
                        ))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/bookings/pnr/" + pnr)
                        .header("Authorization", "Bearer " + passengerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pnr").value(pnr));

        mockMvc.perform(get("/api/bookings/" + pnr + "/ticket-pdf")
                        .header("Authorization", "Bearer " + passengerToken))
                .andExpect(status().isOk());
    }
}
