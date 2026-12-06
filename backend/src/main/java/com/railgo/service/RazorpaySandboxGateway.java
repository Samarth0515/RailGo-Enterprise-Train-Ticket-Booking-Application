package com.railgo.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/**
 * Optional Razorpay sandbox/live PaymentGateway adapter.
 * Requires explicit PAYMENT_KEY_ID, PAYMENT_KEY_SECRET, and PAYMENT_WEBHOOK_SECRET environment configuration.
 */
@Component
public class RazorpaySandboxGateway implements PaymentGateway {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Value("${app.payment.key-id:}")
    private String keyId;

    @Value("${app.payment.key-secret:}")
    private String keySecret;

    @Value("${app.payment.webhook-secret:}")
    private String webhookSecret;

    public RazorpaySandboxGateway(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public String getProviderCode() {
        return "RAZORPAY";
    }

    @Override
    public ProviderOrderResult createOrder(String internalOrderId, long amountMinor, String currency, Map<String, String> notes) {
        assertCredentialsPresent();
        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "amount", amountMinor,
                    "currency", currency,
                    "receipt", internalOrderId,
                    "notes", notes != null ? notes : Map.of()
            ));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.razorpay.com/v1/orders"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", basicAuthHeader())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IllegalStateException("Razorpay order creation failed with HTTP " + resp.statusCode());
            }
            JsonNode json = objectMapper.readTree(resp.body());
            return new ProviderOrderResult(json.get("id").asText(), "RAZORPAY_HOSTED", keyId);
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Razorpay order creation communication error", ex);
        }
    }

    @Override
    public boolean verifyCheckoutSignature(String providerOrderId, String providerPaymentId, String signature) {
        if (!StringUtils.hasText(keySecret) || !StringUtils.hasText(providerOrderId)
                || !StringUtils.hasText(providerPaymentId) || !StringUtils.hasText(signature)) {
            return false;
        }
        String expected = MockPaymentGateway.hmacSha256Hex(
                (providerOrderId + "|" + providerPaymentId).getBytes(StandardCharsets.UTF_8),
                keySecret.getBytes(StandardCharsets.UTF_8));
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public boolean verifyWebhookSignature(byte[] rawPayloadBytes, String signatureHeader) {
        if (!StringUtils.hasText(webhookSecret) || rawPayloadBytes == null || !StringUtils.hasText(signatureHeader)) {
            return false;
        }
        String expected = MockPaymentGateway.hmacSha256Hex(rawPayloadBytes, webhookSecret.getBytes(StandardCharsets.UTF_8));
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signatureHeader.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public ProviderOrderSnapshot fetchOrderStatus(String providerOrderId) {
        assertCredentialsPresent();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.razorpay.com/v1/orders/" + providerOrderId + "/payments"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", basicAuthHeader())
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return new ProviderOrderSnapshot(providerOrderId, null, "PENDING", 0L, "INR", "HTTP " + resp.statusCode());
            }
            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode items = root.path("items");
            if (items.isArray()) {
                for (JsonNode item : items) {
                    if ("captured".equalsIgnoreCase(item.path("status").asText())) {
                        return new ProviderOrderSnapshot(
                                providerOrderId,
                                item.path("id").asText(),
                                "CAPTURED",
                                item.path("amount").asLong(),
                                item.path("currency").asText("INR"),
                                null
                        );
                    }
                }
            }
            return new ProviderOrderSnapshot(providerOrderId, null, "PENDING", 0L, "INR", null);
        } catch (Exception ex) {
            throw new IllegalStateException("Razorpay order fetch failed", ex);
        }
    }

    @Override
    public ProviderRefundResult initiateRefund(String providerPaymentId, long refundAmountMinor, String idempotencyKey) {
        assertCredentialsPresent();
        try {
            String body = objectMapper.writeValueAsString(Map.of("amount", refundAmountMinor));
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.razorpay.com/v1/payments/" + providerPaymentId + "/refund"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", basicAuthHeader())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            HttpResponse<String> resp = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                String refundId = objectMapper.readTree(resp.body()).path("id").asText();
                return new ProviderRefundResult(true, refundId, null);
            }
            return new ProviderRefundResult(false, null, "Razorpay refund failed with HTTP " + resp.statusCode());
        } catch (Exception ex) {
            return new ProviderRefundResult(false, null, ex.getMessage());
        }
    }

    private void assertCredentialsPresent() {
        if (!StringUtils.hasText(keyId) || !StringUtils.hasText(keySecret)) {
            throw new IllegalStateException("Razorpay PAYMENT_KEY_ID / PAYMENT_KEY_SECRET credentials are not configured");
        }
    }

    private String basicAuthHeader() {
        String creds = keyId.trim() + ":" + keySecret.trim();
        return "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8));
    }
}
