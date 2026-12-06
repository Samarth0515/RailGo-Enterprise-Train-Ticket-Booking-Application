package com.railgo.controller;

import com.railgo.dto.AdminDto;
import com.railgo.dto.AdminTrainDto;
import com.railgo.dto.BookingDto;
import com.railgo.dto.PaymentDto;
import com.railgo.dto.QuotaDto;
import com.railgo.dto.StationDto;
import com.railgo.dto.UserDto;
import com.railgo.entity.ReconciliationStatus;
import com.railgo.entity.TrainStatus;
import com.railgo.entity.User;
import com.railgo.repository.UserRepository;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Slf4j
@Tag(name = "Admin Operations", description = "Audited admin dashboard KPIs, booking management, fleet/route/schedule management, and user monitoring")
public class AdminController {

    private final AdminService adminService;
    private final AdminFleetService adminFleetService;
    private final StationService stationService;
    private final BookingService bookingService;
    private final PaymentLifecycleService paymentLifecycleService;
    private final ReservationQueueService reservationQueueService;
    private final PdfTicketService pdfTicketService;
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

    // --- Station Administration ---

    @GetMapping("/stations")
    @Operation(summary = "List all stations including inactive and reference counts (Admin)")
    public ResponseEntity<List<StationDto>> getAllStationsForAdmin() {
        return ResponseEntity.ok(stationService.getAllStationsForAdmin());
    }

    @PatchMapping("/stations/{id}")
    @Operation(summary = "Edit station details or active status with dependency validation (Admin)")
    public ResponseEntity<StationDto> patchStation(
            @PathVariable Long id,
            @Valid @RequestBody AdminTrainDto.PatchStationRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(stationService.patchStation(id, request, adminUser.getId()));
    }

    // --- Fleet, Route, Coach & Schedule Management ---

    @GetMapping("/trains")
    @Operation(summary = "List trains with search, status filter, pagination, and status counts")
    public ResponseEntity<AdminTrainDto.TrainPageResponse> getAllTrains(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) TrainStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(adminFleetService.listTrains(q, status, page, size));
    }

    @PostMapping("/trains")
    @Operation(summary = "Create a new train with validated route stops and coaches (draft or publish)")
    public ResponseEntity<AdminTrainDto.TrainDetailResponse> createTrain(
            @Valid @RequestBody AdminTrainDto.CreateTrainRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(adminFleetService.createTrain(request, adminUser.getId()));
    }

    @GetMapping("/trains/{id}")
    @Operation(summary = "Get full train details including stops, coaches, and dated schedules")
    public ResponseEntity<AdminTrainDto.TrainDetailResponse> getTrainDetail(@PathVariable Long id) {
        return ResponseEntity.ok(adminFleetService.getTrainDetail(id));
    }

    @PatchMapping("/trains/{id}")
    @Operation(summary = "Update train metadata or operating days")
    public ResponseEntity<AdminTrainDto.TrainDetailResponse> updateTrainMetadata(
            @PathVariable Long id,
            @Valid @RequestBody AdminTrainDto.UpdateTrainRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminFleetService.updateTrainMetadata(id, request, adminUser.getId()));
    }

    @PutMapping("/trains/{id}/route")
    @Operation(summary = "Replace ordered route stops for an unbooked train")
    public ResponseEntity<AdminTrainDto.TrainDetailResponse> updateRoute(
            @PathVariable Long id,
            @Valid @RequestBody AdminTrainDto.UpdateRouteRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminFleetService.updateRoute(id, request, adminUser.getId()));
    }

    @PutMapping("/trains/{id}/coaches")
    @Operation(summary = "Replace coach configuration for an unbooked train")
    public ResponseEntity<AdminTrainDto.TrainDetailResponse> updateCoaches(
            @PathVariable Long id,
            @Valid @RequestBody AdminTrainDto.UpdateCoachesRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminFleetService.updateCoaches(id, request, adminUser.getId()));
    }

    @PostMapping("/trains/{id}/publish")
    @Operation(summary = "Validate train, publish active status, and idempotently generate schedules & inventory")
    public ResponseEntity<AdminTrainDto.TrainDetailResponse> publishTrain(
            @PathVariable Long id,
            @RequestBody(required = false) AdminTrainDto.PublishTrainRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminFleetService.publishTrain(id, request, adminUser.getId()));
    }

    @GetMapping("/trains/{id}/schedules")
    @Operation(summary = "List dated schedules and inventory counts for a train")
    public ResponseEntity<List<AdminTrainDto.ScheduleSummary>> listSchedules(@PathVariable Long id) {
        return ResponseEntity.ok(adminFleetService.listSchedules(id));
    }

    @PostMapping("/trains/{id}/schedules")
    @Operation(summary = "Generate schedules and seat inventories idempotently for date range or explicit dates")
    public ResponseEntity<List<AdminTrainDto.ScheduleSummary>> generateSchedules(
            @PathVariable Long id,
            @Valid @RequestBody AdminTrainDto.GenerateSchedulesRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminFleetService.generateSchedules(id, request, adminUser.getId()));
    }

    @PatchMapping("/schedules/{id}")
    @Operation(summary = "Update status of a specific dated train schedule")
    public ResponseEntity<AdminTrainDto.ScheduleSummary> updateScheduleStatus(
            @PathVariable Long id,
            @Valid @RequestBody AdminTrainDto.UpdateScheduleStatusRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminFleetService.updateScheduleStatus(id, request.getStatus(), adminUser.getId()));
    }

    @PutMapping("/trains/{id}/status")
    @Operation(summary = "Update train lifecycle status (legacy compatible)")
    public ResponseEntity<Map<String, String>> updateTrainStatus(
            @PathVariable Long id,
            @RequestParam TrainStatus status,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        AdminTrainDto.TrainSummary summary = adminFleetService.updateTrainStatus(id, status, adminUser.getId());
        return ResponseEntity.ok(Map.of("message", "Train status updated to " + summary.getStatus()));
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

    @GetMapping("/payments/exceptions")
    @Operation(summary = "List payment & refund reconciliation exceptions for admin review")
    public ResponseEntity<List<PaymentDto.ReconciliationExceptionResponse>> listReconciliationExceptions(
            @RequestParam(value = "status", required = false) ReconciliationStatus status) {
        return ResponseEntity.ok(paymentLifecycleService.listReconciliationExceptions(status));
    }

    @PostMapping("/payments/exceptions/{id}/resolve")
    @Operation(summary = "Mark an admin reconciliation exception as RESOLVED")
    public ResponseEntity<PaymentDto.ReconciliationExceptionResponse> resolveReconciliationException(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(paymentLifecycleService.resolveReconciliationException(id, adminUser.getId()));
    }

    @PostMapping("/payments/refunds/{refundId}/retry")
    @Operation(summary = "Retry a FAILED refund against the payment gateway")
    public ResponseEntity<PaymentDto.RefundRecordResponse> retryFailedRefund(
            @PathVariable String refundId,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(paymentLifecycleService.retryFailedRefund(refundId, adminUser.getId()));
    }

    @PostMapping("/payments/orders/{orderId}/reconcile")
    @Operation(summary = "Reconcile a payment order directly against the payment provider")
    public ResponseEntity<PaymentDto.PaymentOrderResponse> reconcileOrderAsAdmin(
            @PathVariable String orderId,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(paymentLifecycleService.reconcileOrder(orderId, adminUser.getId(), true));
    }

    @GetMapping("/schedules/{scheduleId}/quotas")
    @Operation(summary = "Inspect per-class quota configurations and RAC/WL queue entries for a dated schedule")
    public ResponseEntity<QuotaDto.ScheduleQueueOverviewResponse> getScheduleQuotas(@PathVariable Long scheduleId) {
        return ResponseEntity.ok(reservationQueueService.getScheduleQueueOverview(scheduleId));
    }

    @PutMapping("/schedules/{scheduleId}/quotas")
    @Operation(summary = "Configure per-class quotas (GENERAL, TATKAL, LADIES), RAC/WL capacities, and sales windows")
    public ResponseEntity<QuotaDto.ScheduleQueueOverviewResponse> updateScheduleQuotas(
            @PathVariable Long scheduleId,
            @Valid @RequestBody QuotaDto.UpdateScheduleQuotasRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(reservationQueueService.updateScheduleQuotas(scheduleId, request, adminUser.getId()));
    }

    @PostMapping("/schedules/{scheduleId}/chart-prepare")
    @Operation(summary = "Finalize reservation chart, promote eligible entries, drop & auto-refund unconfirmed WL")
    public ResponseEntity<QuotaDto.ChartPrepareResponse> prepareScheduleChart(
            @PathVariable Long scheduleId,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(reservationQueueService.prepareChartForSchedule(scheduleId, adminUser.getId()));
    }
}
