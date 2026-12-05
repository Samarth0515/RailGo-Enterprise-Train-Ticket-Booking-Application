package com.railgo.config;

import com.railgo.security.JwtTokenProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.SecureRandom;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ConfigurationSecurityTest {

    private static final String EPHEMERAL_TEST_SECRET = generateEphemeralBase64Secret();

    @DynamicPropertySource
    static void registerDynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("JWT_SECRET", () -> EPHEMERAL_TEST_SECRET);
    }

    private static String generateEphemeralBase64Secret() {
        byte[] bytes = new byte[64];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("H2 test profile loads without demo seeding and protects private endpoints")
    void testProfileSecurityBoundaries() throws Exception {
        mockMvc.perform(get("/api/stations"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/bookings/my-bookings"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/h2-console"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("JwtTokenProvider rejects blank or weak secrets")
    void jwtProviderRejectsWeakSecrets() {
        assertThrows(IllegalStateException.class, () -> new JwtTokenProvider("", 900000, 604800000));
        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes());
        assertThrows(IllegalStateException.class, () -> new JwtTokenProvider(shortSecret, 900000, 604800000));
    }

    @Test
    @DisplayName("RuntimeSecurityValidator fails fast on insecure prod settings")
    void prodValidatorFailsFastOnInsecureConfiguration() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.seed.demo", "false")
                .withProperty("app.payment.mode", "sandbox")
                .withProperty("spring.h2.console.enabled", "false")
                .withProperty("springdoc.swagger-ui.enabled", "false")
                .withProperty("springdoc.api-docs.enabled", "false")
                .withProperty("app.cors.allowed-origins", "https://railgo.example.com")
                .withProperty("spring.datasource.username", "railgo_app")
                .withProperty("app.auth.cookie-secure", "true");
        env.setActiveProfiles("prod");

        RuntimeSecurityValidator validator = new RuntimeSecurityValidator(env);
        assertDoesNotThrow(validator::validateConfiguration);

        MockEnvironment badSeedEnv = cloneProdEnv();
        badSeedEnv.setProperty("app.seed.demo", "true");
        assertThrows(IllegalStateException.class, () -> new RuntimeSecurityValidator(badSeedEnv).validateConfiguration());

        MockEnvironment badPayEnv = cloneProdEnv();
        badPayEnv.setProperty("app.payment.mode", "mock");
        assertThrows(IllegalStateException.class, () -> new RuntimeSecurityValidator(badPayEnv).validateConfiguration());

        MockEnvironment badCorsEnv = cloneProdEnv();
        badCorsEnv.setProperty("app.cors.allowed-origins", "*");
        assertThrows(IllegalStateException.class, () -> new RuntimeSecurityValidator(badCorsEnv).validateConfiguration());

        MockEnvironment badUserEnv = cloneProdEnv();
        badUserEnv.setProperty("spring.datasource.username", "root");
        assertThrows(IllegalStateException.class, () -> new RuntimeSecurityValidator(badUserEnv).validateConfiguration());

        MockEnvironment badSwaggerEnv = cloneProdEnv();
        badSwaggerEnv.setProperty("springdoc.swagger-ui.enabled", "true");
        assertThrows(IllegalStateException.class, () -> new RuntimeSecurityValidator(badSwaggerEnv).validateConfiguration());
    }

    private MockEnvironment cloneProdEnv() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("app.seed.demo", "false")
                .withProperty("app.payment.mode", "sandbox")
                .withProperty("spring.h2.console.enabled", "false")
                .withProperty("springdoc.swagger-ui.enabled", "false")
                .withProperty("springdoc.api-docs.enabled", "false")
                .withProperty("app.cors.allowed-origins", "https://railgo.example.com")
                .withProperty("spring.datasource.username", "railgo_app")
                .withProperty("app.auth.cookie-secure", "true");
        env.setActiveProfiles("prod");
        return env;
    }
}
