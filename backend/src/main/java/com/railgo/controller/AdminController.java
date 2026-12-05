package com.railgo.controller;

import com.railgo.dto.AdminDto;
import com.railgo.dto.BookingDto;
import com.railgo.dto.UserDto;
import com.railgo.entity.Train;
import com.railgo.entity.TrainStatus;
import com.railgo.entity.User;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.TrainRepository;
import com.railgo.repository.UserRepository;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.AdminService;
import com.railgo.service.BookingService;
import com.railgo.service.PdfTicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Slf4j
@Tag(name = "Admin Operations", description = "Audited admin dashboard KPIs, booking management, train status, and user monitoring")
public class AdminController {

    private final AdminService adminService;
    private final BookingService bookingService;
    private final PdfTicketService pdfTicketService;
    private final TrainRepository trainRepository;
    private final UserRepository userRepository;

    @GetMapping("/dashboard")
    @Operation(summary = "Get admin dashboard KPI metrics, trends, and occupancy rates")
    public ResponseEntity<AdminDto.DashboardStats> getDashboardStats() {
        return ResponseEntity.ok(adminService.getDashboardStats());
    }

    @GetMapping("/bookings")
    @Operation(summary = "Get all platform bookings (Admin)")
    public ResponseEntity<List<BookingDto.BookingResponse>> getAllBookings(
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        log.info("Admin userId={} listed all platform bookings", adminUser.getId());
        return ResponseEntity.ok(bookingService.getAllBookingsForAdmin());
    }

    @GetMapping("/bookings/{pnr}")
    @Operation(summary = "Inspect booking by PNR (Admin)")
    public ResponseEntity<BookingDto.BookingResponse> getBookingByPnr(
            @PathVariable String pnr,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        log.info("Admin userId={} inspected booking PNR={}", adminUser.getId(), pnr);
        return ResponseEntity.ok(bookingService.getAdminBookingByPnr(pnr));
    }

    @GetMapping("/bookings/{pnr}/ticket-pdf")
    @Operation(summary = "Download booking E-Ticket PDF (Admin)")
    public ResponseEntity<byte[]> downloadBookingPdf(
            @PathVariable String pnr,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        log.info("Admin userId={} downloaded ticket PDF for PNR={}", adminUser.getId(), pnr);
        BookingDto.BookingResponse booking = bookingService.getAdminBookingByPnr(pnr);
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

    @PostMapping("/bookings/{pnr}/cancel")
    @Operation(summary = "Cancel any booking as Admin")
    public ResponseEntity<BookingDto.CancelBookingResponse> cancelBooking(
            @PathVariable String pnr,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(bookingService.cancelBookingAsAdmin(pnr, adminUser.getId()));
    }

    @GetMapping("/trains")
    @Operation(summary = "Get all trains for management")
    public ResponseEntity<List<Train>> getAllTrains() {
        return ResponseEntity.ok(trainRepository.findAll());
    }

    @PutMapping("/trains/{id}/status")
    @Operation(summary = "Update train active/inactive status")
    @Transactional
    public ResponseEntity<Map<String, String>> updateTrainStatus(
            @PathVariable Long id,
            @RequestParam TrainStatus status,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        Train train = trainRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + id));
        train.setStatus(status);
        trainRepository.save(train);
        log.info("Admin userId={} updated trainId={} status={}", adminUser.getId(), id, status);
        return ResponseEntity.ok(Map.of("message", "Train status updated to " + status));
    }

    @GetMapping("/users")
    @Operation(summary = "Get list of registered users")
    public ResponseEntity<List<UserDto.ProfileResponse>> getAllUsers() {
        List<User> users = userRepository.findAll();
        List<UserDto.ProfileResponse> responses = users.stream().map(u ->
                UserDto.ProfileResponse.builder()
                        .id(u.getId())
                        .name(u.getName())
                        .email(u.getEmail())
                        .mobile(u.getMobile())
                        .dateOfBirth(u.getDateOfBirth())
                        .gender(u.getGender())
                        .address(u.getAddress())
                        .role(u.getRole().name())
                        .createdAt(u.getCreatedAt())
                        .build()
        ).collect(Collectors.toList());
        return ResponseEntity.ok(responses);
    }
}
