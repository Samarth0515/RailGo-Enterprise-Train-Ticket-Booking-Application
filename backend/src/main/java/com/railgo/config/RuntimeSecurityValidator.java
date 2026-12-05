package com.railgo.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
public class RuntimeSecurityValidator {

    private final Environment environment;

    @PostConstruct
    public void validateConfiguration() {
        boolean isProd = environment.acceptsProfiles(Profiles.of("prod"));
        if (!isProd) {
            return;
        }

        if (environment.getProperty("app.seed.demo", Boolean.class, false)) {
            throw new IllegalStateException("Production profile forbids app.seed.demo=true");
        }

        String paymentMode = environment.getProperty("app.payment.mode", "");
        if (!StringUtils.hasText(paymentMode) || "mock".equalsIgnoreCase(paymentMode.trim())) {
            throw new IllegalStateException("Production profile forbids mock payment mode (APP_PAYMENT_MODE)");
        }

        if (environment.getProperty("spring.h2.console.enabled", Boolean.class, false)) {
            throw new IllegalStateException("Production profile forbids spring.h2.console.enabled=true");
        }

        if (environment.getProperty("springdoc.swagger-ui.enabled", Boolean.class, false)
                || environment.getProperty("springdoc.api-docs.enabled", Boolean.class, false)) {
            throw new IllegalStateException("Production profile forbids public Swagger/OpenAPI endpoints");
        }

        String allowedOrigins = environment.getProperty("app.cors.allowed-origins", "");
        if (!StringUtils.hasText(allowedOrigins) || allowedOrigins.contains("*")) {
            throw new IllegalStateException("Production profile requires explicit APP_CORS_ALLOWED_ORIGINS without wildcard '*'");
        }

        String dbUsername = environment.getProperty("spring.datasource.username", "");
        if ("root".equalsIgnoreCase(dbUsername.trim())) {
            throw new IllegalStateException("Production profile forbids running datasource as MySQL 'root'");
        }

        if (!environment.getProperty("app.auth.cookie-secure", Boolean.class, false)) {
            throw new IllegalStateException("Production profile requires app.auth.cookie-secure=true");
        }
    }
}
