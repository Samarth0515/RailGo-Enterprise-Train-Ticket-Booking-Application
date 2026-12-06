package com.railgo.dto;

import com.railgo.entity.BookingStatus;
import com.railgo.entity.PaymentMethod;
import com.railgo.entity.PaymentOrderStatus;
import com.railgo.entity.ReconciliationStatus;
import com.railgo.entity.RefundStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.Instant;
import java.time.LocalDateTime;

public class PaymentDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PaymentOrderResponse {
        private String orderId;
        private String pnr;
        private String holdId;
        private String provider;
        private String providerOrderId;
        private String providerPaymentId;
        private String checkoutMode;
        private String providerKeyId;
        private Long amountMinor;
        private Double amount;
        private String currency;
        private PaymentMethod paymentMethod;
        private PaymentOrderStatus status;
        private BookingStatus bookingStatus;
        private Instant expiresAt;
        private Instant capturedAt;
        private String failureReason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreateOrderRequest {
        @NotBlank(message = "PNR is required")
        private String pnr;

        @NotNull(message = "Payment method is required")
        private PaymentMethod paymentMethod;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class VerifyCheckoutRequest {
        @NotBlank(message = "providerPaymentId is required")
        private String providerPaymentId;

        @NotBlank(message = "providerSignature is required")
        private String providerSignature;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class SandboxSimulateRequest {
        @NotBlank(message = "outcome is required (CAPTURED, FAILED, PENDING)")
        private String outcome;

        private String failureReason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class WebhookAckResponse {
        private boolean accepted;
        private boolean duplicate;
        private String outcome;
        private String orderId;
        private BookingStatus bookingStatus;
        private PaymentOrderStatus orderStatus;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RefundRecordResponse {
        private String refundId;
        private String pnr;
        private Long amountMinor;
        private Double amount;
        private Long feeMinor;
        private Double fee;
        private String currency;
        private PaymentMethod paymentMethod;
        private String provider;
        private String providerRefundId;
        private RefundStatus status;
        private String policyVersion;
        private String reason;
        private String failureReason;
        private Instant createdAt;
        private Instant completedAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ReconciliationExceptionResponse {
        private Long id;
        private String exceptionType;
        private Long bookingId;
        private String pnr;
        private String paymentOrderId;
        private String refundId;
        private Long amountMinor;
        private Double amount;
        private String details;
        private ReconciliationStatus status;
        private Instant createdAt;
        private Instant resolvedAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PaymentResponse {
        private Long paymentId;
        private String transactionId;
        private String pnr;
        private Double amount;
        private PaymentMethod paymentMethod;
        private String status;
        private LocalDateTime timestamp;
        private String message;
    }
}
