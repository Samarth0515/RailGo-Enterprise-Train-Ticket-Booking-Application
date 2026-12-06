package com.railgo.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deterministic controlled mock/sandbox PaymentGateway for dev and test profiles.
 * Blocked automatically when prod profile is active or APP_PAYMENT_MODE != mock.
 */
@Component
@Slf4j
public class MockPaymentGateway implements PaymentGateway {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final Environment environment;
    private final byte[] ephemeralRuntimeSecret;

    @Value("${app.payment.mode:mock}")
    private String paymentMode;

    @Value("${app.payment.webhook-secret:}")
    private String configuredWebhookSecret;

    @Value("${app.payment.key-secret:}")
    private String configuredKeySecret;

    private final Map<String, MockOrderState> orders = new ConcurrentHashMap<>();
    private final Set<String> refundedPayments = ConcurrentHashMap.newKeySet();
    private volatile boolean forceFailNextRefund = false;

    private static class MockOrderState {
        final String providerOrderId;
        final long amountMinor;
        final String currency;
        volatile String status; // CREATED, PENDING, CAPTURED, FAILED
        volatile String providerPaymentId;
        volatile String failureReason;

        MockOrderState(String providerOrderId, long amountMinor, String currency) {
            this.providerOrderId = providerOrderId;
            this.amountMinor = amountMinor;
            this.currency = currency;
            this.status = "CREATED";
        }
    }

    public MockPaymentGateway(Environment environment) {
        this.environment = environment;
        byte[] rnd = new byte[32];
        RANDOM.nextBytes(rnd);
        this.ephemeralRuntimeSecret = rnd;
    }

    @Override
    public String getProviderCode() {
        return "MOCK";
    }

    public void setForceFailNextRefund(boolean fail) {
        this.forceFailNextRefund = fail;
    }

    @Override
    public ProviderOrderResult createOrder(String internalOrderId, long amountMinor, String currency, Map<String, String> notes) {
        assertMockAllowed();
        String providerOrderId = "order_mock_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        orders.put(providerOrderId, new MockOrderState(providerOrderId, amountMinor, currency));
        return new ProviderOrderResult(providerOrderId, "SANDBOX_SIMULATED", "mock_key_sandbox");
    }

    public ProviderOrderSnapshot simulateProviderOutcome(String providerOrderId, String targetStatus, String failureReason) {
        assertMockAllowed();
        MockOrderState state = orders.get(providerOrderId);
        if (state == null) {
            throw new IllegalArgumentException("Unknown mock provider order: " + providerOrderId);
        }
        String normalized = targetStatus == null ? "CAPTURED" : targetStatus.trim().toUpperCase();
        if ("CAPTURED".equals(normalized)) {
            if (state.providerPaymentId == null) {
                state.providerPaymentId = "pay_mock_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            }
            state.status = "CAPTURED";
            state.failureReason = null;
        } else if ("PENDING".equals(normalized)) {
            state.status = "PENDING";
            state.failureReason = null;
        } else if ("FAILED".equals(normalized)) {
            state.status = "FAILED";
            state.failureReason = (failureReason != null && !failureReason.isBlank()) ? failureReason : "Simulated bank authorization decline";
        } else {
            throw new IllegalArgumentException("Unsupported mock outcome: " + targetStatus);
        }
        return toSnapshot(state);
    }

    public String signCheckoutCallback(String providerOrderId, String providerPaymentId) {
        assertMockAllowed();
        return hmacSha256Hex((providerOrderId + "|" + providerPaymentId).getBytes(StandardCharsets.UTF_8), resolveKeySecretBytes());
    }

    public String signWebhookPayload(byte[] rawPayloadBytes) {
        assertMockAllowed();
        return hmacSha256Hex(rawPayloadBytes, resolveWebhookSecretBytes());
    }

    @Override
    public boolean verifyCheckoutSignature(String providerOrderId, String providerPaymentId, String signature) {
        assertMockAllowed();
        if (!StringUtils.hasText(providerOrderId) || !StringUtils.hasText(providerPaymentId) || !StringUtils.hasText(signature)) {
            return false;
        }
        String expected = hmacSha256Hex((providerOrderId + "|" + providerPaymentId).getBytes(StandardCharsets.UTF_8), resolveKeySecretBytes());
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean verifyWebhookSignature(byte[] rawPayloadBytes, String signatureHeader) {
        assertMockAllowed();
        if (rawPayloadBytes == null || !StringUtils.hasText(signatureHeader)) {
            return false;
        }
        String expected = hmacSha256Hex(rawPayloadBytes, resolveWebhookSecretBytes());
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signatureHeader.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public ProviderOrderSnapshot fetchOrderStatus(String providerOrderId) {
        assertMockAllowed();
        MockOrderState state = orders.get(providerOrderId);
        if (state == null) {
            return new ProviderOrderSnapshot(providerOrderId, null, "UNKNOWN", 0L, "INR", "Order not registered on mock gateway");
        }
        return toSnapshot(state);
    }

    @Override
    public ProviderRefundResult initiateRefund(String providerPaymentId, long refundAmountMinor, String idempotencyKey) {
        assertMockAllowed();
        if (forceFailNextRefund) {
            forceFailNextRefund = false;
            return new ProviderRefundResult(false, null, "Simulated provider refund gateway timeout");
        }
        if (refundAmountMinor < 0) {
            return new ProviderRefundResult(false, null, "Invalid refund amount");
        }
        String refKey = idempotencyKey != null ? idempotencyKey : (providerPaymentId + ":" + refundAmountMinor);
        refundedPayments.add(refKey);
        String providerRefundId = "rfnd_mock_" + UUID.nameUUIDFromBytes(refKey.getBytes(StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 16);
        return new ProviderRefundResult(true, providerRefundId, null);
    }

    private ProviderOrderSnapshot toSnapshot(MockOrderState s) {
        return new ProviderOrderSnapshot(s.providerOrderId, s.providerPaymentId, s.status, s.amountMinor, s.currency, s.failureReason);
    }

    private void assertMockAllowed() {
        boolean isProd = Arrays.asList(environment.getActiveProfiles()).contains("prod");
        if (isProd || !"mock".equalsIgnoreCase(paymentMode)) {
            throw new IllegalStateException("MockPaymentGateway is disabled when prod profile is active or APP_PAYMENT_MODE != mock");
        }
    }

    private byte[] resolveWebhookSecretBytes() {
        return StringUtils.hasText(configuredWebhookSecret)
                ? configuredWebhookSecret.getBytes(StandardCharsets.UTF_8)
                : ephemeralRuntimeSecret;
    }

    private byte[] resolveKeySecretBytes() {
        return StringUtils.hasText(configuredKeySecret)
                ? configuredKeySecret.getBytes(StandardCharsets.UTF_8)
                : resolveWebhookSecretBytes();
    }

    public static String hmacSha256Hex(byte[] data, byte[] keyBytes) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
            byte[] rawHmac = mac.doFinal(data);
            StringBuilder sb = new StringBuilder(rawHmac.length * 2);
            for (byte b : rawHmac) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 verification error", e);
        }
    }
}
