package com.railgo.controller;

import com.railgo.dto.AdminDto;
import com.railgo.dto.AdminOpsDto;
import com.railgo.dto.AdminTrainDto;
import com.railgo.dto.BookingDto;
import com.railgo.dto.PaymentDto;
import com.railgo.dto.QuotaDto;
import com.railgo.dto.StationDto;
import com.railgo.entity.ReconciliationStatus;
import com.railgo.entity.Role;
import com.railgo.entity.TrainStatus;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.*;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Slf4j
@Tag(name = "Admin Operations", description = "Audited admin dashboard KPIs, booking management, fleet/route/schedule management, and user monitoring")
public class AdminController {

    private final AdminService adminService;
    private final AdminFleetService adminFleetService;
    private final AdminOperationsService adminOperationsService;
    private final AdminUserService adminUserService;
    private final AdminAuditService adminAuditService;
    private final StationService stationService;
    private final BookingService bookingService;
    private final PaymentLifecycleService paymentLifecycleService;
    private final ReservationQueueService reservationQueueService;
    private final PdfTicketService pdfTicketService;

    @GetMapping("/dashboard")
    @Operation(summary = "Get reconciled admin dashboard KPI metrics, date-filtered trends, and real seat-leg occupancy")
    public ResponseEntity<AdminDto.DashboardStats> getDashboardStats(
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok(adminService.getDashboardStats(from, to));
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
    @Operation(summary = "List registered users with booking counts, role, and account status")
    public ResponseEntity<List<AdminDto.AdminUserSummary>> getAllUsers(
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "role", required = false) Role role,
            @RequestParam(value = "enabled", required = false) Boolean enabled) {
        return ResponseEntity.ok(adminUserService.listUsers(query, role, enabled));
    }

    @PatchMapping("/users/{userId}/status")
    @Operation(summary = "Enable or disable a user account with self-lockout and last-admin protection")
    public ResponseEntity<AdminDto.AdminUserActionResponse> updateUserStatus(
            @PathVariable Long userId,
            @Valid @RequestBody AdminDto.UpdateUserStatusRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminUserService.updateUserStatus(userId, request, adminUser.getId()));
    }

    @PatchMapping("/users/{userId}/role")
    @Operation(summary = "Update user role with self-lockout and last-admin protection")
    public ResponseEntity<AdminDto.AdminUserActionResponse> updateUserRole(
            @PathVariable Long userId,
            @Valid @RequestBody AdminDto.UpdateUserRoleRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminUserService.updateUserRole(userId, request, adminUser.getId()));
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

    // --- Dated Train-Run Operations, Bulk Run Cancellation & Least-Privilege Chart Manifest ---

    @GetMapping("/schedules/{scheduleId}/operations")
    @Operation(summary = "Inspect dated schedule operational state, delay/platform updates, and operational event history")
    public ResponseEntity<AdminOpsDto.ScheduleOperationsResponse> getScheduleOperations(@PathVariable Long scheduleId) {
        return ResponseEntity.ok(adminOperationsService.getScheduleOperations(scheduleId));
    }

    @PatchMapping("/schedules/{scheduleId}/operations")
    @Operation(summary = "Update admin-entered dated train-run delay, platform override, reschedule time, or run status and notify travelers")
    public ResponseEntity<AdminOpsDto.ScheduleOperationsResponse> updateScheduleOperations(
            @PathVariable Long scheduleId,
            @Valid @RequestBody AdminOpsDto.RunOperationRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminOperationsService.updateRunOperation(scheduleId, request, adminUser.getId()));
    }

    @GetMapping("/schedules/{scheduleId}/cancel-preview")
    @Operation(summary = "Preview active/confirmed bookings and refundable amount for cancelling a dated train run")
    public ResponseEntity<AdminOpsDto.BulkCancelPreviewResponse> previewBulkRunCancellation(
            @PathVariable Long scheduleId) {
        return ResponseEntity.ok(adminOperationsService.previewBulkRunCancellation(scheduleId));
    }

    @PostMapping("/schedules/{scheduleId}/cancel-run")
    @Operation(summary = "Cancel a dated train run and execute idempotent bulk refunds for affected bookings")
    public ResponseEntity<AdminOpsDto.BulkCancelExecutionResponse> executeBulkRunCancellation(
            @PathVariable Long scheduleId,
            @Valid @RequestBody AdminOpsDto.BulkCancelRunRequest request,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        return ResponseEntity.ok(adminOperationsService.executeBulkRunCancellation(scheduleId, request, adminUser.getId()));
    }

    @GetMapping("/schedules/{scheduleId}/manifest")
    @Operation(summary = "View least-privilege masked reservation chart manifest for a dated schedule")
    public ResponseEntity<AdminOpsDto.ScheduleManifestResponse> getScheduleManifest(@PathVariable Long scheduleId) {
        return ResponseEntity.ok(adminOperationsService.getScheduleManifest(scheduleId));
    }

    @GetMapping("/schedules/{scheduleId}/manifest/export")
    @Operation(summary = "Export least-privilege masked reservation chart manifest CSV (audited)")
    public ResponseEntity<byte[]> exportScheduleManifestCsv(
            @PathVariable Long scheduleId,
            @AuthenticationPrincipal CustomUserDetails adminUser) {
        byte[] csvBytes = adminOperationsService.exportScheduleManifestCsv(scheduleId, adminUser.getId());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType("text/csv; charset=UTF-8"));
        headers.setContentDispositionFormData("attachment", "RailGo_Manifest_Schedule_" + scheduleId + ".csv");
        headers.setContentLength(csvBytes.length);
        headers.setCacheControl(CacheControl.noStore().cachePrivate());
        return ResponseEntity.ok().headers(headers).body(csvBytes);
    }

    // --- Immutable Admin Audit Logs ---

    @GetMapping("/audit-logs")
    @Operation(summary = "Query immutable append-only admin audit logs by action, entity type, actor, search query, or date range")
    public ResponseEntity<AdminDto.AuditLogPageResponse> queryAuditLogs(
            @RequestParam(value = "action", required = false) String action,
            @RequestParam(value = "entityType", required = false) String entityType,
            @RequestParam(value = "actorUserId", required = false) Long actorUserId,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(value = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "25") int size) {
        return ResponseEntity.ok(adminAuditService.queryAuditLogs(action, entityType, actorUserId, query, from, to, page, size));
    }
}
