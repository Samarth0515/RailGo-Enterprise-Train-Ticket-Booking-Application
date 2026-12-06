package com.railgo.controller;

import com.railgo.dto.PaymentDto;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.PaymentLifecycleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Tag(name = "Payments", description = "Server-side payment orders, provider verification, signed webhooks, and reconciliation")
public class PaymentController {

    private final PaymentLifecycleService paymentLifecycleService;

    @PostMapping("/orders")
    @Operation(summary = "Create or retrieve an authoritative server-side payment order for a PENDING booking")
    public ResponseEntity<PaymentDto.PaymentOrderResponse> createOrder(
            @Valid @RequestBody PaymentDto.CreateOrderRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(paymentLifecycleService.createOrGetOrderForBooking(
                request.getPnr(), request.getPaymentMethod(), userDetails.getId()));
    }

    @GetMapping("/orders/{orderId}")
    @Operation(summary = "Inspect owned payment order state")
    public ResponseEntity<PaymentDto.PaymentOrderResponse> getOrder(
            @PathVariable String orderId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(paymentLifecycleService.getOwnedOrder(orderId, userDetails.getId()));
    }

    @PostMapping("/orders/{orderId}/verify")
    @Operation(summary = "Verify provider checkout signature and reconcile authoritative provider capture")
    public ResponseEntity<PaymentDto.PaymentOrderResponse> verifyCheckout(
            @PathVariable String orderId,
            @Valid @RequestBody PaymentDto.VerifyCheckoutRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(paymentLifecycleService.verifyCheckoutAndFinalize(
                orderId, request, userDetails.getId()));
    }

    @PostMapping("/orders/{orderId}/reconcile")
    @Operation(summary = "Query authoritative payment provider status and reconcile pending booking state")
    public ResponseEntity<PaymentDto.PaymentOrderResponse> reconcileOrder(
            @PathVariable String orderId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(paymentLifecycleService.reconcileOrder(
                orderId, userDetails.getId(), false));
    }

    @PostMapping("/sandbox/orders/{orderId}/simulate")
    @Operation(summary = "Controlled dev/test sandbox simulation firing a signed provider webhook")
    public ResponseEntity<PaymentDto.PaymentOrderResponse> simulateSandboxOrder(
            @PathVariable String orderId,
            @Valid @RequestBody PaymentDto.SandboxSimulateRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(paymentLifecycleService.simulateSandboxWebhookOutcome(
                orderId, request, userDetails.getId()));
    }

    @PostMapping("/webhook/{provider}")
    @Operation(summary = "Verify raw-byte HMAC signature and idempotently process provider payment webhook")
    public ResponseEntity<PaymentDto.WebhookAckResponse> receiveWebhook(
            @PathVariable String provider,
            @RequestHeader(value = "X-RailGo-Signature", required = false) String railgoSignature,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String razorpaySignature,
            @RequestHeader(value = "X-Webhook-Signature", required = false) String webhookSignature,
            HttpServletRequest servletRequest) throws IOException {
        byte[] rawBody = servletRequest.getInputStream().readAllBytes();
        String sig = (razorpaySignature != null && !razorpaySignature.isBlank()) ? razorpaySignature
                : ((railgoSignature != null && !railgoSignature.isBlank()) ? railgoSignature : webhookSignature);
        return ResponseEntity.ok(paymentLifecycleService.processWebhook(provider, rawBody, sig));
    }
}
