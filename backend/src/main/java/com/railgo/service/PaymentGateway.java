package com.railgo.service;

import java.util.Map;

/**
 * Trusted server-side payment provider boundary.
 * Never trusts client amounts, client booleans, or unverified callbacks.
 */
public interface PaymentGateway {

    String getProviderCode();

    ProviderOrderResult createOrder(String internalOrderId, long amountMinor, String currency, Map<String, String> notes);

    boolean verifyCheckoutSignature(String providerOrderId, String providerPaymentId, String signature);

    boolean verifyWebhookSignature(byte[] rawPayloadBytes, String signatureHeader);

    ProviderOrderSnapshot fetchOrderStatus(String providerOrderId);

    ProviderRefundResult initiateRefund(String providerPaymentId, long refundAmountMinor, String idempotencyKey);

    record ProviderOrderResult(
            String providerOrderId,
            String checkoutMode,
            String keyId
    ) {}

    record ProviderOrderSnapshot(
            String providerOrderId,
            String providerPaymentId,
            String status, // CREATED, PENDING, CAPTURED, FAILED
            long amountMinor,
            String currency,
            String failureReason
    ) {}

    record ProviderRefundResult(
            boolean succeeded,
            String providerRefundId,
            String failureReason
    ) {}
}
