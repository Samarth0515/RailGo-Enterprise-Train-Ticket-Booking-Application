package com.railgo.controller;

import com.railgo.dto.BookingDto;
import com.railgo.dto.TrainDto;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.BookingService;
import com.railgo.service.PdfTicketService;
import com.railgo.service.ReservationHoldService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
@Tag(name = "Bookings", description = "Owner-scoped seat holds, server fare quotes, idempotent reservations, cancellations, and PDF slips")
public class BookingController {

    private final BookingService bookingService;
    private final ReservationHoldService reservationHoldService;
    private final PdfTicketService pdfTicketService;

    @PostMapping("/quotes")
    @Operation(summary = "Compute server-authoritative itemized fare quote for a journey segment")
    public ResponseEntity<BookingDto.FareQuoteResponse> calculateQuote(
            @Valid @RequestBody BookingDto.FareQuoteRequest request) {
        return ResponseEntity.ok(reservationHoldService.calculateQuote(request));
    }

    @PostMapping("/holds")
    @Operation(summary = "Create an authoritative temporary seat-leg reservation hold with server quote")
    public ResponseEntity<BookingDto.HoldResponse> createHold(
            @Valid @RequestBody BookingDto.CreateHoldRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(reservationHoldService.createHold(request, userDetails.getId(), idempotencyKey));
    }

    @GetMapping("/holds/{holdId}")
    @Operation(summary = "Inspect an owned reservation hold and remaining countdown")
    public ResponseEntity<BookingDto.HoldResponse> getHold(
            @PathVariable String holdId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(reservationHoldService.getHold(holdId, userDetails.getId()));
    }

    @DeleteMapping("/holds/{holdId}")
    @Operation(summary = "Release an owned reservation hold and free held seat legs")
    public ResponseEntity<BookingDto.HoldResponse> releaseHold(
            @PathVariable String holdId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(reservationHoldService.releaseHold(holdId, userDetails.getId()));
    }

    @PostMapping("/lock-seats")
    @Operation(summary = "Backward-compatible seat lock adapter creating an authoritative reservation hold")
    public ResponseEntity<TrainDto.LockSeatsResponse> lockSeats(
            @Valid @RequestBody TrainDto.LockSeatsRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.lockSeats(request, userDetails.getId()));
    }

    @PostMapping
    @Operation(summary = "Idempotently confirm a ticket booking from a reservation hold or direct selection")
    public ResponseEntity<BookingDto.BookingResponse> createBooking(
            @Valid @RequestBody BookingDto.CreateBookingRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.createBooking(request, userDetails.getId(), idempotencyKey));
    }

    @GetMapping("/pnr/{pnr}")
    @Operation(summary = "Look up authenticated owner's booking details by PNR")
    public ResponseEntity<BookingDto.BookingResponse> getBookingByPnr(
            @PathVariable String pnr,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.getUserBookingByPnr(pnr, userDetails.getId()));
    }

    @GetMapping("/my-bookings")
    @Operation(summary = "Get list of all bookings for the authenticated user")
    public ResponseEntity<List<BookingDto.BookingResponse>> getMyBookings(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.getUserBookings(userDetails.getId()));
    }

    @GetMapping("/my-bookings/paged")
    @Operation(summary = "Get paginated and categorized bookings with trip counts for the authenticated user")
    public ResponseEntity<BookingDto.TripPageResponse> getMyBookingsPaged(
            @RequestParam(defaultValue = "ALL") String tab,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.getUserBookingsPaged(userDetails.getId(), tab, q, page, size));
    }

    @GetMapping("/{pnr}/cancel-preview")
    @Operation(summary = "Preview authoritative server-side cancellation eligibility, cutoff, fee, and refund amount")
    public ResponseEntity<BookingDto.CancellationPreviewResponse> previewCancellation(
            @PathVariable String pnr,
            @RequestParam(value = "passengerIds", required = false) List<Long> passengerIds,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.previewCancellation(pnr, passengerIds, userDetails.getId()));
    }

    @PostMapping("/{pnr}/cancel")
    @Operation(summary = "Cancel full booking or selected passengers inside policy cutoff and initiate refund")
    public ResponseEntity<BookingDto.CancelBookingResponse> cancelBooking(
            @PathVariable String pnr,
            @RequestBody(required = false) BookingDto.CancelBookingRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(bookingService.cancelUserBooking(pnr, request, idempotencyKey, userDetails.getId()));
    }

    @GetMapping("/{pnr}/ticket-pdf")
    @Operation(summary = "Download official E-Ticket reservation slip in PDF format for confirmed owned booking")
    public ResponseEntity<byte[]> downloadTicketPdf(
            @PathVariable String pnr,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        BookingDto.BookingResponse booking = bookingService.getUserBookingByPnr(pnr, userDetails.getId());
        if (booking.getStatus() == com.railgo.entity.BookingStatus.PENDING
                || booking.getStatus() == com.railgo.entity.BookingStatus.EXPIRED) {
            throw new com.railgo.exception.BadRequestException(
                    "E-Ticket PDF is only available after payment confirmation (current status: " + booking.getStatus() + ")");
        }
        byte[] pdfBytes = pdfTicketService.generateTicketPdf(booking);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDispositionFormData("attachment", "RailGo_Ticket_" + pnr + ".pdf");
        headers.setContentLength(pdfBytes.length);
        headers.setCacheControl(CacheControl.noStore().cachePrivate());

        return ResponseEntity.ok()
                .headers(headers)
                .body(pdfBytes);
    }
}
