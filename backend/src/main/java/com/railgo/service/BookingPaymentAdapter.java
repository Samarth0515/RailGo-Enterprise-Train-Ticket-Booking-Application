package com.railgo.service;

import com.railgo.entity.PaymentMethod;
import com.railgo.entity.PaymentStatus;

/**
 * Phase-5-compatible server-side payment authorization boundary.
 * Ensures amounts and outcomes are verified server-side, never trusted from clients.
 */
public interface BookingPaymentAdapter {

    PaymentCaptureResult authorizeAndCapture(
            Long userId,
            String pnr,
            long expectedAmountMinor,
            PaymentMethod method,
            String clientReference
    );

    record PaymentCaptureResult(
            String transactionId,
            PaymentStatus status,
            long capturedAmountMinor,
            String paymentReference
    ) {}
}
