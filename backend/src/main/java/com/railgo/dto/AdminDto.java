package com.railgo.dto;

import com.railgo.entity.Role;
import com.railgo.entity.TrainStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public class AdminDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class DashboardStats {
        private LocalDate filterFrom;
        private LocalDate filterTo;

        private long totalUsers;
        private long activeUsers;
        private long disabledUsers;
        private long totalTrains;
        private long activeTrains;
        private long activeSchedulesInRange;
        private long cancelledSchedulesInRange;

        private long totalBookings;
        private long todayBookings;
        private long confirmedBookings;
        private long pendingBookings;
        private long cancelledBookings;
        private long expiredBookings;

        private double totalRevenue; // net revenue major INR
        private double capturedRevenue;
        private double refundedAmount;
        private double netRevenue;
        private double pendingRefundAmount;
        private long failedRefundCount;

        private long capturedRevenueMinor;
        private long refundedAmountMinor;
        private long netRevenueMinor;
        private long bookingGrossMinor;
        private long ledgerDiscrepancyMinor;

        private double cancellationRate;
        private Double cancellationRateMeasured; // null when zero totalBookings
        private long totalSeatLegs;
        private long bookedSeatLegs;
        private Double overallOccupancyRate; // null when totalSeatLegs == 0 (never fabricated!)
        private String occupancyDataStatus; // MEASURED or NO_CAPACITY_DATA

        private long totalHoldsCount;
        private long confirmedHoldsCount;
        private Double holdConversionRatePercent; // null when totalHoldsCount == 0
        private long activeRacCount;
        private long activeWaitlistCount;
        private long openReconciliationExceptions;

        private List<DailyBookingMetric> recentBookingsTrend;
        private List<TrainOccupancyMetric> topTrainsOccupancy;
        private Map<String, Double> revenueByClass;
        private List<ClassRevenueMetric> classMetrics;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class DailyBookingMetric {
        private String date; // e.g. "2026-12-07"
        private long bookingsCount;
        private long confirmedBookings;
        private long cancelledBookings;
        private double revenue;
        private double refundedAmount;
        private double netRevenue;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ClassRevenueMetric {
        private String coachType;
        private long bookingsCount;
        private double grossRevenue;
        private double refundedAmount;
        private double netRevenue;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TrainOccupancyMetric {
        private Long trainId;
        private String trainNumber;
        private String trainName;
        private TrainStatus trainStatus;
        private int totalCoaches;
        private int totalSeats;
        private long totalSeatLegs;
        private long bookedSeatLegs;
        private int bookedSeats;
        private Double occupancyPercentage; // null when totalSeatLegs == 0
        private long schedulesCount;
        private long cancelledSchedulesCount;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AdminUserSummary {
        private Long id;
        private String name;
        private String email;
        private String mobile;
        private Role role;
        private boolean enabled;
        private boolean emailVerified;
        private long bookingCount;
        private long activeBookingsCount;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateUserStatusRequest {
        @NotNull(message = "Enabled status is required")
        private Boolean enabled;

        @NotBlank(message = "Reason is required for user status changes")
        @Size(max = 500)
        private String reason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateUserRoleRequest {
        @NotNull(message = "Role is required")
        private Role role;

        @NotBlank(message = "Reason is required for role changes")
        @Size(max = 500)
        private String reason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AdminUserActionResponse {
        private AdminUserSummary user;
        private String correlationId;
        private boolean existingBookingsPreserved;
        private String advisoryMessage;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AuditLogEntry {
        private Long id;
        private Long actorUserId;
        private String actorEmail;
        private String action;
        private String entityType;
        private Long entityId;
        private String summary;
        private String reason;
        private String redactedDiff;
        private String correlationId;
        private LocalDateTime createdAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AuditLogPageResponse {
        private List<AuditLogEntry> logs;
        private int page;
        private int size;
        private long totalElements;
        private int totalPages;
    }
}
