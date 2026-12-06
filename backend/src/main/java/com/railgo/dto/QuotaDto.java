package com.railgo.dto;

import com.railgo.entity.CoachType;
import com.railgo.entity.QueueEntryStatus;
import com.railgo.entity.QueueEntryType;
import com.railgo.entity.QuotaCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public class QuotaDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class QuotaConfigRequest {
        @NotNull(message = "coachType is required")
        private CoachType coachType;

        @NotNull(message = "quotaCode is required")
        private QuotaCode quotaCode;

        @Min(0)
        @Builder.Default
        private Integer allocatedSeats = 0;

        @Min(0)
        @Builder.Default
        private Integer racCapacity = 0;

        @Min(0)
        @Builder.Default
        private Integer waitlistCapacity = 0;

        private Instant salesWindowStart;
        private Instant salesWindowEnd;
        private Integer maxPassengersPerBooking;
        private BigDecimal tatkalFeeRate;

        @Builder.Default
        private Boolean enabled = true;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateScheduleQuotasRequest {
        @NotEmpty(message = "At least one quota config entry is required")
        @Valid
        private List<QuotaConfigRequest> quotas;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class QuotaConfigResponse {
        private Long id;
        private Long scheduleId;
        private CoachType coachType;
        private String classCode;
        private QuotaCode quotaCode;
        private Integer allocatedSeats;
        private Integer racCapacity;
        private Integer waitlistCapacity;
        private long activeRacCount;
        private long activeWaitlistCount;
        private Instant salesWindowStart;
        private Instant salesWindowEnd;
        private Integer maxPassengersPerBooking;
        private BigDecimal tatkalFeeRate;
        private Boolean enabled;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class QueueEntryResponse {
        private String queueRef;
        private String pnr;
        private Long passengerId;
        private String passengerName;
        private CoachType coachType;
        private String classCode;
        private QuotaCode quotaCode;
        private Integer fromStopNumber;
        private Integer toStopNumber;
        private QueueEntryType queueType;
        private Integer originalQueueNumber;
        private Integer currentPosition;
        private QueueEntryStatus status;
        private String allocatedCoach;
        private Integer allocatedSeatNumber;
        private Instant createdAt;
        private Instant promotedAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ScheduleQueueOverviewResponse {
        private Long scheduleId;
        private String trainNumber;
        private String trainName;
        private LocalDate journeyDate;
        private boolean chartPrepared;
        private Instant chartPreparedAt;
        private List<QuotaConfigResponse> quotas;
        private List<QueueEntryResponse> entries;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ChartPrepareResponse {
        private Long scheduleId;
        private boolean chartPrepared;
        private Instant chartPreparedAt;
        private boolean alreadyPrepared;
        private int promotedBeforeFreeze;
        private int activeRacRemaining;
        private int expiredWaitlistCount;
        private int refundsInitiated;
        private int refundsSucceeded;
        private int refundsFailed;
        private String message;
    }
}
