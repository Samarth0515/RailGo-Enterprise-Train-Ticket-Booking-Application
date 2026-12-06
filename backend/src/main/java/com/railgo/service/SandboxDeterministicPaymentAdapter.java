package com.railgo.service;

import com.railgo.entity.PaymentMethod;
import com.railgo.entity.PaymentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Server-owned deterministic sandbox payment adapter isolated to dev/test profiles.
 * Explicitly refuses execution in prod profile or non-mock mode until Phase 5 provider integration.
 */
@Component
@RequiredArgsConstructor
public class SandboxDeterministicPaymentAdapter implements BookingPaymentAdapter {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Environment environment;
    private final RailwayTimeSupport railwayTimeSupport;

    @Value("${app.payment.mode:mock}")
    private String paymentMode;

    @Override
    public PaymentCaptureResult authorizeAndCapture(
            Long userId,
            String pnr,
            long expectedAmountMinor,
            PaymentMethod method,
            String clientReference) {

        boolean isProd = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (isProd || !"mock".equalsIgnoreCase(paymentMode)) {
            throw new IllegalStateException(
                    "Sandbox mock payment adapter is blocked when prod profile is active or APP_PAYMENT_MODE != mock");
        }
        if (expectedAmountMinor <= 0) {
            throw new IllegalArgumentException("Expected payable minor amount must be strictly positive");
        }

        String txnId = "TXN" + railwayTimeSupport.nowInstant().toEpochMilli() + (100 + RANDOM.nextInt(900));
        String safeRef = (clientReference != null && !clientReference.isBlank())
                ? clientReference.trim().substring(0, Math.min(clientReference.trim().length(), 120))
                : "REF-" + pnr;

        return new PaymentCaptureResult(txnId, PaymentStatus.SUCCESS, expectedAmountMinor, safeRef);
    }
}
