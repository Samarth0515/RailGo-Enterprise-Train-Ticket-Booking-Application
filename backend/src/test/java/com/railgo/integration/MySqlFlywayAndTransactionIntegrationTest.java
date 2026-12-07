package com.railgo.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.entity.*;
import com.railgo.repository.*;
import com.railgo.service.ScheduleInventoryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "spring.flyway.locations=classpath:db/migration",
        "spring.flyway.baseline-on-migrate=false",
        "app.rate-limit.auth.enabled=false",
        "app.seed.demo=false",
        "app.scheduler.enabled=false",
        "app.payment.mode=mock",
        "app.auth.cookie-secure=false"
})
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class MySqlFlywayAndTransactionIntegrationTest {

    private static final String TEST_SECRET = generateSecret();

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("railgo_tc")
            .withUsername("railgo_test")
            .withPassword("railgo_test_pass");

    @DynamicPropertySource
    static void registerMySqlProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () ->
                MYSQL.getJdbcUrl() + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("JWT_SECRET", () -> TEST_SECRET);
    }

    private static String generateSecret() {
        byte[] b = new byte[64];
        new SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private UserRepository userRepository;
    @Autowired private StationRepository stationRepository;
    @Autowired private TrainRepository trainRepository;
    @Autowired private TrainStopRepository trainStopRepository;
    @Autowired private CoachRepository coachRepository;
    @Autowired private SeatRepository seatRepository;
    @Autowired private SeatLegInventoryRepository seatLegInventoryRepository;
    @Autowired private ReservationHoldRepository reservationHoldRepository;
    @Autowired private ScheduleInventoryService scheduleInventoryService;

    @Test
    @DisplayName("MySQL 8.0 Testcontainer applies V1-V9 Flyway migrations, validates schema, and prevents double-booking under InnoDB row locks")
    void flywayV9ValidationAndRealMySqlRowLockingWork() throws Exception {
        Integer appliedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 1",
                Integer.class
        );
        assertNotNull(appliedCount);
        assertEquals(9, appliedCount);

        User pax = userRepository.save(User.builder()
                .name("MySQL Tester")
                .email("mysql.pax@railgo.test")
                .mobile("9811112222")
                .password(passwordEncoder.encode("Pass@1234"))
                .role(Role.ROLE_USER)
                .enabled(true)
                .build());

        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "mysql.pax@railgo.test",
                                "password", "Pass@1234"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        String token = objectMapper.readTree(loginRes.getResponse().getContentAsString()).get("token").asText();

        Station s1 = stationRepository.save(Station.builder().code("TC1").name("TC Origin").city("A").state("MH").active(true).build());
        Station s2 = stationRepository.save(Station.builder().code("TC2").name("TC Dest").city("B").state("MH").active(true).build());
        Train train = trainRepository.save(Train.builder()
                .trainNumber("19999").trainName("MySQL TC Exp").trainType(TrainType.EXPRESS)
                .sourceStation(s1).destinationStation(s2).departureTime("09:00").arrivalTime("13:00")
                .totalDistanceKm(250.0).runsOnDays("ALL").status(TrainStatus.ACTIVE).build());
        trainStopRepository.save(TrainStop.builder().train(train).station(s1).stopNumber(1).dayNumber(1)
                .arrivalTime("09:00").departureTime("09:00").distanceFromSourceKm(0.0).haltMinutes(0).build());
        trainStopRepository.save(TrainStop.builder().train(train).station(s2).stopNumber(2).dayNumber(1)
                .arrivalTime("13:00").departureTime("13:00").distanceFromSourceKm(250.0).haltMinutes(0).build());
        Coach coach = coachRepository.save(Coach.builder().train(train).coachNumber("S1").coachType(CoachType.SLEEPER).totalSeats(1).build());
        Seat singleSeat = seatRepository.save(Seat.builder().coach(coach).seatNumber(1).seatType(SeatType.LOWER).build());

        TrainSchedule schedule = scheduleInventoryService.ensureScheduleWithCompleteInventory(
                train, LocalDate.now().plusDays(3));

        // Fire 20 simultaneous requests to hold the single seat against real MySQL 8.0 InnoDB locks
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String holdPayload = objectMapper.writeValueAsString(Map.of(
                "scheduleId", schedule.getId(),
                "fromStationId", s1.getId(),
                "toStationId", s2.getId(),
                "coachType", "SLEEPER",
                "quotaCode", "GENERAL",
                "seatIds", List.of(singleSeat.getId()),
                "seatCount", 1
        ));

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                gate.await();
                MvcResult res = mockMvc.perform(post("/api/bookings/holds")
                                .header("Authorization", "Bearer " + token)
                                .header("Idempotency-Key", "tc-hold-" + idx)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(holdPayload))
                        .andReturn();
                return res.getResponse().getStatus();
            }));
        }
        gate.countDown();

        int ok200 = 0;
        int conflict409 = 0;
        for (Future<Integer> f : futures) {
            int st = f.get(30, TimeUnit.SECONDS);
            if (st == 200 || st == 201) ok200++;
            else if (st == 409) conflict409++;
            else fail("Unexpected HTTP status during MySQL concurrent hold race: " + st);
        }
        pool.shutdownNow();

        assertEquals(1, ok200, "Exactly one thread may acquire the single MySQL seat hold");
        assertEquals(threads - 1, conflict409, "All remaining threads must fail cleanly with 409 Conflict");
        assertEquals(1L, reservationHoldRepository.count());
        assertEquals(1L, seatLegInventoryRepository.countByTrainScheduleAndStatus(schedule, SeatLegStatus.HELD));
    }
}
