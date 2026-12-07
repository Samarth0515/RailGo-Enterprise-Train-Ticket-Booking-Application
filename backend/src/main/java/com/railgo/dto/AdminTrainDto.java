package com.railgo.dto;

import com.railgo.entity.CoachType;
import com.railgo.entity.TrainStatus;
import com.railgo.entity.TrainType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.*;

import java.time.LocalDate;
import java.util.List;

public class AdminTrainDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class StopRequest {
        @NotNull(message = "Station ID is required")
        private Long stationId;

        @NotNull(message = "Stop number is required")
        @Min(value = 1, message = "Stop number must be at least 1")
        private Integer stopNumber;

        @NotBlank(message = "Arrival time is required")
        private String arrivalTime;

        @NotBlank(message = "Departure time is required")
        private String departureTime;

        @NotNull(message = "Distance from source is required")
        @Min(value = 0, message = "Distance cannot be negative")
        private Double distanceFromSourceKm;

        @NotNull(message = "Day number is required")
        @Min(value = 1, message = "Day number must be at least 1")
        private Integer dayNumber;

        private Integer haltMinutes;
        private String platform;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CoachRequest {
        @NotBlank(message = "Coach number is required")
        @Size(max = 10, message = "Coach number must be at most 10 characters")
        private String coachNumber;

        @NotNull(message = "Coach type is required")
        private CoachType coachType;

        @Min(value = 1, message = "Coach must have at least 1 seat")
        @Max(value = 120, message = "Coach cannot exceed 120 seats")
        private Integer totalSeats;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreateTrainRequest {
        @NotBlank(message = "Train number is required")
        @Size(min = 3, max = 10, message = "Train number must be between 3 and 10 characters")
        private String trainNumber;

        @NotBlank(message = "Train name is required")
        @Size(max = 255, message = "Train name is too long")
        private String trainName;

        @NotNull(message = "Train type is required")
        private TrainType trainType;

        @NotBlank(message = "Running days mask is required")
        private String runsOnDays;

        @NotEmpty(message = "At least two stops are required")
        @Valid
        private List<StopRequest> stops;

        @NotEmpty(message = "At least one coach is required")
        @Valid
        private List<CoachRequest> coaches;

        @Builder.Default
        private boolean publishNow = false;

        @Min(value = 1, message = "Schedule window must be at least 1 day")
        @Max(value = 60, message = "Schedule window cannot exceed 60 days")
        private Integer scheduleDaysAhead;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateTrainRequest {
        @Size(min = 3, max = 10, message = "Train number must be between 3 and 10 characters")
        private String trainNumber;

        @Size(max = 255, message = "Train name is too long")
        private String trainName;

        private TrainType trainType;
        private String runsOnDays;
        private TrainStatus status;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateRouteRequest {
        @NotEmpty(message = "At least two stops are required")
        @Valid
        private List<StopRequest> stops;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateCoachesRequest {
        @NotEmpty(message = "At least one coach is required")
        @Valid
        private List<CoachRequest> coaches;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PublishTrainRequest {
        @Min(value = 1, message = "Schedule window must be at least 1 day")
        @Max(value = 60, message = "Schedule window cannot exceed 60 days")
        @Builder.Default
        private Integer daysAhead = 14;

        private List<LocalDate> dates;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class GenerateSchedulesRequest {
        private LocalDate startDate;
        private LocalDate endDate;
        private List<LocalDate> dates;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateScheduleStatusRequest {
        @NotNull(message = "Schedule status is required")
        private TrainStatus status;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class PatchStationRequest {
        @Size(min = 2, max = 10, message = "Station code must be 2 to 10 characters")
        private String code;
        private String name;
        private String city;
        private String state;
        private Boolean active;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class StatusCounts {
        private long total;
        private long active;
        private long draft;
        private long inactive;
        private long retired;
        private long cancelled;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TrainSummary {
        private Long id;
        private String trainNumber;
        private String trainName;
        private TrainType trainType;
        private TrainStatus status;
        private StationDto sourceStation;
        private StationDto destinationStation;
        private String departureTime;
        private String arrivalTime;
        private Double totalDistanceKm;
        private String runsOnDays;
        private Integer routeVersion;
        private Integer coachVersion;
        private int stopCount;
        private int coachCount;
        private int totalSeats;
        private long activeScheduleCount;
        private boolean hasBookings;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TrainPageResponse {
        private List<TrainSummary> trains;
        private int page;
        private int size;
        private long totalElements;
        private int totalPages;
        private StatusCounts counts;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ScheduleSummary {
        private Long id;
        private Long trainId;
        private LocalDate journeyDate;
        private TrainStatus status;
        private long totalSeats;
        private long availableSeats;
        private long bookedSeats;
        private boolean hasBookings;
        private Integer delayMinutes;
        private String platformOverride;
        private String rescheduledDepartureTime;
        private String operationalReason;
        private boolean chartPrepared;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TrainDetailResponse {
        private Long id;
        private String trainNumber;
        private String trainName;
        private TrainType trainType;
        private TrainStatus status;
        private StationDto sourceStation;
        private StationDto destinationStation;
        private String departureTime;
        private String arrivalTime;
        private Double totalDistanceKm;
        private String runsOnDays;
        private Integer routeVersion;
        private Integer coachVersion;
        private boolean hasBookings;
        private List<TrainDto.TrainStopDto> stops;
        private List<TrainDto.CoachSummary> coaches;
        private List<ScheduleSummary> schedules;
    }
}
