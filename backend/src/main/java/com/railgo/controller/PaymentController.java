package com.railgo.controller;

import com.railgo.dto.PaymentDto;
import com.railgo.entity.Booking;
import com.railgo.entity.PaymentStatus;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.BookingRepository;
import com.railgo.security.CustomUserDetails;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.UUID;

@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
@Tag(name = "Payments", description = "Owner-scoped mock payment simulation (replaced by verified gateway in Phase 5)")
public class PaymentController {

    private final BookingRepository bookingRepository;

    @PostMapping("/mock-process")
    @Operation(summary = "Simulate payment transaction for an owned booking")
    public ResponseEntity<PaymentDto.PaymentResponse> processMockPayment(
            @RequestBody PaymentDto.ProcessPaymentRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (!StringUtils.hasText(request.getPnr())) {
            throw new BadRequestException("PNR is required");
        }

        Booking booking = bookingRepository.findByPnrAndUserId(request.getPnr().trim(), userDetails.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found with PNR: " + request.getPnr()));

        String txnId = "TXN_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        return ResponseEntity.ok(PaymentDto.PaymentResponse.builder()
                .transactionId(txnId)
                .pnr(booking.getPnr())
                .amount(booking.getTotalAmount())
                .paymentMethod(request.getPaymentMethod())
                .status(PaymentStatus.SUCCESS)
                .timestamp(LocalDateTime.now())
                .message("Payment authorized and captured successfully via " + request.getPaymentMethod())
                .build());
    }
}
