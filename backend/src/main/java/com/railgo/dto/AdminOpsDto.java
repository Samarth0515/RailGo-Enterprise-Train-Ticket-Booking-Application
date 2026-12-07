package com.railgo.dto;

import com.railgo.entity.*;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public class AdminOpsDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RunOperationRequest {
        @Min(value = 0, message = "Delay minutes cannot be negative")
        @Max(value = 1440, message = "Delay minutes cannot exceed 1440")
        private Integer delayMinutes;

        @Size(max = 24, message = "Platform override cannot exceed 24 characters")
        private String platformOverride;

        @Size(max = 16, message = "Rescheduled departure time must use HH:mm format")
        private String rescheduledDepartureTime;

        private TrainStatus status;

        private Instant effectiveAt;

        @NotBlank(message = "Operational reason is required for audit compliance")
        @Size(max = 500, message = "Reason cannot exceed 500 characters")
        private String reason;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class OperationalEventResponse {
        private Long id;
        private JourneyOperationalEventType eventType;
        private Integer delayMinutes;
        private String platformOverride;
        private String rescheduledDepartureTime;
        private String reason;
        private Instant effectiveAt;
        private int affectedBookingsCount;
        private int refundedBookingsCount;
        private int failedRefundBookingsCount;
        private Long actorUserId;
        private String correlationId;
        private Instant createdAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ScheduleOperationsResponse {
        private Long scheduleId;
        private Long trainId;
        private String trainNumber;
        private String trainName;
        private TrainStatus trainStatus;
        private LocalDate journeyDate;
        private TrainStatus runStatus;
        private int delayMinutes;
        private String platformOverride;
        private String rescheduledDepartureTime;
        private String operationalReason;
        private Instant operationalEffectiveAt;
        private Instant operationalUpdatedAt;
        private Long operationalUpdatedBy;
        private String operationalAdvisorySource;
        private boolean chartPrepared;
        private long confirmedBookingsCount;
        private long pendingBookingsCount;
        private long cancelledBookingsCount;
        private List<OperationalEventResponse> events;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class AffectedBookingSummary {
        private String pnr;
        private BookingStatus status;
        private String coachType;
        private QuotaCode quotaCode;
        private int passengerCount;
        private double totalAmount;
        private long refundableMinor;
        private double refundableAmount;
        private String accountHolderMasked;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class BulkCancelPreviewResponse {
        private Long scheduleId;
        private String trainNumber;
        private String trainName;
        private LocalDate journeyDate;
        private TrainStatus currentRunStatus;
        private int activeConfirmedCount;
        private int pendingCount;
        private int alreadyCancelledCount;
        private long totalRefundableMinor;
        private double totalRefundableAmount;
        private List<AffectedBookingSummary> bookings;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class BulkCancelRunRequest {
        @NotBlank(message = "Cancellation reason is required")
        @Size(max = 500, message = "Reason cannot exceed 500 characters")
        private String reason;

        private Instant effectiveAt;

        @Builder.Default
        private Boolean waiveCancellationFee = true;

        private String idempotencyKey;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class BulkCancelBookingOutcome {
        private String pnr;
        private String outcome; // REFUND_SUCCEEDED, REFUND_FAILED, EXPIRED_PENDING, ALREADY_CANCELLED, SKIPPED
        private String refundId;
        private double refundedAmount;
        private String message;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class BulkCancelExecutionResponse {
        private Long scheduleId;
        private String trainNumber;
        private String trainName;
        private LocalDate journeyDate;
        private TrainStatus runStatus;
        private String correlationId;
        private boolean idempotentReplay;
        private int cancelledConfirmedCount;
        private int expiredPendingCount;
        private int alreadyCancelledCount;
        private int refundSucceededCount;
        private int refundFailedCount;
        private long totalRefundedMinor;
        private double totalRefundedAmount;
        private List<BulkCancelBookingOutcome> outcomes;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ManifestPassengerRow {
        private String pnr;
        private String passengerMasked;
        private Integer age;
        private String gender;
        private String segment;
        private String coachType;
        private QuotaCode quotaCode;
        private ReservationStatus reservationStatus;
        private String allocatedCoach;
        private Integer allocatedSeatNumber;
        private String seatType;
        private Integer queuePosition;
        private String contactMasked;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ScheduleManifestResponse {
        private Long scheduleId;
        private String trainNumber;
        private String trainName;
        private LocalDate journeyDate;
        private TrainStatus runStatus;
        private boolean chartPrepared;
        private Instant generatedAt;
        private int totalEntries;
        private int confirmedCount;
        private int racCount;
        private int waitlistCount;
        private List<ManifestPassengerRow> entries;
    }
}
