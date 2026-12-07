package com.railgo.controller;

import com.railgo.dto.BookingDto;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.BookingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tickets")
@RequiredArgsConstructor
@Tag(name = "Ticket Verification", description = "Rate-limited, audited opaque QR token verification without PII disclosure")
public class TicketVerificationController {

    private final BookingService bookingService;

    @GetMapping("/verify/{token}")
    @Operation(summary = "Verify an opaque ticket QR token without returning passenger PII")
    public ResponseEntity<BookingDto.TicketVerificationResponse> verifyTicket(
            @PathVariable String token,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long actorId = userDetails != null ? userDetails.getId() : null;
        return ResponseEntity.ok(bookingService.verifyTicketToken(token, actorId));
    }
}
