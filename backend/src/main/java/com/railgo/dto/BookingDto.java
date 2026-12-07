package com.railgo.dto;

import com.railgo.entity.BookingStatus;
import com.railgo.entity.CoachType;
import com.railgo.entity.HoldStatus;
import com.railgo.entity.PaymentMethod;
import com.railgo.entity.QuotaCode;
import com.railgo.entity.ReservationStatus;
import com.railgo.entity.SeatType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public class BookingDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreateBookingRequest {
        @NotNull(message = "Schedule ID is required")
        private Long scheduleId;

        @NotNull(message = "Origin station ID is required")
        private Long fromStationId;

        @NotNull(message = "Destination station ID is required")
        private Long toStationId;

        @NotNull(message = "Coach type is required")
        private CoachType coachType;

        @NotEmpty(message = "At least one passenger is required")
        @Valid
        private List<PassengerRequest> passengers;

        @NotNull(message = "Payment method is required")
        private PaymentMethod paymentMethod;

        private String paymentReference;

        private String holdId;

        private QuotaCode quotaCode;

        private Boolean allowQueueBooking;

        private String idempotencyKey;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PassengerRequest {
        @NotBlank(message = "Passenger name is required")
        private String name;

        @NotNull(message = "Age is required")
        @Min(value = 1, message = "Age must be at least 1")
        @Max(value = 120, message = "Age cannot exceed 120")
        private Integer age;

        @NotBlank(message = "Gender is required")
        private String gender;

        private String seatPreference;

        // Either user selects a specific seatId or system allocates
        private Long seatId;
        private String coachNumber;
        private Integer seatNumber;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class BookingResponse {
        private Long bookingId;
        private String pnr;
        private Long scheduleId;
        private String trainNumber;
        private String trainName;
        private CoachType coachType;
        private String classCode;

        private String fromStationCode;
        private String fromStationName;
        private String departureTime;

        private String toStationCode;
        private String toStationName;
        private String arrivalTime;

        private LocalDate journeyDate;
        private LocalDate originServiceDate;
        private LocalDate boardingDate;
        private LocalDate arrivalDate;
        private Integer fromStopNumber;
        private Integer toStopNumber;
        private Instant departureInstant;
        private Instant arrivalInstant;
        private LocalDateTime bookingDate;
        private BookingStatus status;
        private String tripCategory;
        private String supportReference;
        private String verificationToken;
        private QuotaCode quotaCode;
        private Boolean chartPrepared;

        private String runStatus;
        private Integer delayMinutes;
        private String platformOverride;
        private String rescheduledDepartureTime;
        private String operationalReason;
        private Instant operationalEffectiveAt;
        private Instant operationalUpdatedAt;
        private String operationalAdvisorySource;

        private Double baseFare;
        private Double reservationFee;
        private Double gst;
        private Double totalAmount;
        private Long baseFareMinor;
        private Long reservationFeeMinor;
        private Long gstMinor;
        private Long totalAmountMinor;
        private String farePolicyVersion;
        private String holdId;
        private Double cancellationRefund;
        private LocalDateTime cancelledAt;

        private List<PassengerResponse> passengers;
        private PaymentSummary payment;
        private PaymentDto.PaymentOrderResponse paymentOrder;
        private List<PaymentDto.RefundRecordResponse> refunds;
        private List<TimelineEvent> timeline;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TimelineEvent {
        private String eventType;
        private String fromState;
        private String toState;
        private String summary;
        private Instant timestamp;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TripPageResponse {
        private List<BookingResponse> items;
        private int page;
        private int size;
        private long totalElements;
        private int totalPages;
        private long allCount;
        private long upcomingCount;
        private long completedCount;
        private long pendingCount;
        private long cancelledCount;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TicketVerificationResponse {
        private boolean valid;
        private BookingStatus status;
        private String pnr;
        private String trainNumber;
        private String trainName;
        private String fromStationCode;
        private String toStationCode;
        private LocalDate boardingDate;
        private LocalDate arrivalDate;
        private String classCode;
        private QuotaCode quotaCode;
        private int passengerCount;
        private List<String> allocationStatuses;
        private String note;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PassengerResponse {
        private Long id;
        private String name;
        private Integer age;
        private String gender;
        private String seatPreference;
        private String coachNumber;
        private Integer seatNumber;
        private SeatType seatType;
        private BookingStatus status;
        private ReservationStatus reservationStatus;
        private QuotaCode quotaCode;
        private Integer originalQueuePosition;
        private Integer currentQueuePosition;
        private String queueLabel;
        private LocalDateTime cancelledAt;
        private String refundId;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PaymentSummary {
        private String transactionId;
        private PaymentMethod paymentMethod;
        private String status;
        private Double amount;
        private LocalDateTime createdAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CancelBookingRequest {
        private List<Long> passengerIds;
        private String reason;
        private String idempotencyKey;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CancellationPreviewResponse {
        private String pnr;
        private BookingStatus bookingStatus;
        private boolean eligible;
        private String eligibilityReason;
        private String policyVersion;
        private boolean fullCancellation;
        private int activePassengerCount;
        private int selectedPassengerCount;
        private long capturedTotalMinor;
        private Double capturedTotal;
        private long alreadyRefundedMinor;
        private Double alreadyRefunded;
        private long cancellationFeeMinor;
        private Double cancellationFee;
        private long refundAmountMinor;
        private Double refundAmount;
        private Instant departureInstant;
        private Instant cancellationCutoffAt;
        private List<PassengerResponse> eligiblePassengers;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CancelBookingResponse {
        private String pnr;
        private BookingStatus status;
        private Double totalAmount;
        private Double cancellationFee;
        private Double refundAmount;
        private String message;
        private String refundId;
        private com.railgo.entity.RefundStatus refundStatus;
        private PaymentMethod paymentMethod;
        private Long feeMinor;
        private Long refundAmountMinor;
        private Boolean partialCancellation;
        private List<Long> cancelledPassengerIds;
        private Integer remainingActivePassengers;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class FareQuoteRequest {
        @NotNull(message = "Schedule ID is required")
        private Long scheduleId;

        @NotNull(message = "Origin station ID is required")
        private Long fromStationId;

        @NotNull(message = "Destination station ID is required")
        private Long toStationId;

        @NotNull(message = "Coach type is required")
        private CoachType coachType;

        @NotNull(message = "Passenger count is required")
        @Min(value = 1, message = "At least 1 passenger is required")
        private Integer passengerCount;

        private QuotaCode quotaCode;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class FareQuoteResponse {
        private Long scheduleId;
        private String trainNumber;
        private String fromStationCode;
        private String toStationCode;
        private CoachType coachType;
        private String classCode;
        private QuotaCode quotaCode;
        private Integer passengerCount;
        private Double distanceKm;
        private String policyVersion;
        private Double baseFare;
        private Double reservationFee;
        private Double gst;
        private Double totalAmount;
        private Long baseFareMinor;
        private Long reservationFeeMinor;
        private Long gstMinor;
        private Long totalAmountMinor;
        private Instant quotedAt;
        private Instant validUntil;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreateHoldRequest {
        @NotNull(message = "Schedule ID is required")
        private Long scheduleId;

        @NotNull(message = "Origin station ID is required")
        private Long fromStationId;

        @NotNull(message = "Destination station ID is required")
        private Long toStationId;

        @NotNull(message = "Coach type is required")
        private CoachType coachType;

        private List<Long> seatIds;

        private Integer seatCount;

        private String seatPreference;

        private QuotaCode quotaCode;

        private String idempotencyKey;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class HoldItemResponse {
        private Long seatId;
        private String coachNumber;
        private Integer seatNumber;
        private SeatType seatType;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class HoldResponse {
        private String holdId;
        private Long scheduleId;
        private Long trainId;
        private String trainNumber;
        private String trainName;
        private Long fromStationId;
        private String fromStationCode;
        private Long toStationId;
        private String toStationCode;
        private Integer fromStopNumber;
        private Integer toStopNumber;
        private CoachType coachType;
        private String classCode;
        private QuotaCode quotaCode;
        private Integer routeVersion;
        private Integer seatCount;
        private HoldStatus status;
        private Instant expiresAt;
        private long remainingSeconds;
        private List<HoldItemResponse> seats;
        private FareQuoteResponse fareQuote;
    }
}
