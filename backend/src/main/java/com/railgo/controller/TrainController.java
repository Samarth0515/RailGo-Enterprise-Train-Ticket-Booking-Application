package com.railgo.controller;

import com.railgo.dto.TrainDto;
import com.railgo.entity.CoachType;
import com.railgo.entity.QuotaCode;
import com.railgo.entity.TrainType;
import com.railgo.exception.BadRequestException;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.TrainSearchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/trains")
@RequiredArgsConstructor
@Tag(name = "Trains", description = "Date-aware train search, schedules, route stops timeline, and segment seat maps")
public class TrainController {

    private final TrainSearchService trainSearchService;

    @GetMapping("/search")
    @Operation(summary = "Search trains connecting two stations on a passenger boarding date")
    public ResponseEntity<List<TrainDto.SearchResult>> searchTrains(
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) String coachType,
            @RequestParam(required = false) String trainType,
            @RequestParam(required = false) String timeSlot,
            @RequestParam(required = false, defaultValue = "GENERAL") String quota,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {

        CoachType requestedCoachType = null;
        if (coachType != null && !coachType.trim().isEmpty()) {
            requestedCoachType = CoachType.fromCode(coachType.trim());
        }

        TrainType requestedTrainType = null;
        if (trainType != null && !trainType.trim().isEmpty()) {
            try {
                requestedTrainType = TrainType.valueOf(trainType.trim().toUpperCase());
            } catch (IllegalArgumentException ex) {
                throw new BadRequestException("Invalid trainType: " + trainType);
            }
        }

        QuotaCode requestedQuota = QuotaCode.fromInput(quota);

        TrainSearchService.SearchPage resultPage = trainSearchService.searchTrainsPaged(
                from, to, date, requestedCoachType, requestedTrainType, timeSlot, requestedQuota, page, size);

        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(resultPage.totalElements()))
                .header("X-Page", String.valueOf(resultPage.page()))
                .header("X-Size", String.valueOf(resultPage.size()))
                .body(resultPage.content());
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get detailed train itinerary, stops timeline, and coaches")
    public ResponseEntity<TrainDto.TrainDetails> getTrainDetails(@PathVariable Long id) {
        return ResponseEntity.ok(trainSearchService.getTrainDetails(id));
    }

    @GetMapping("/schedule/{scheduleId}/seats")
    @Operation(summary = "Get read-only segment-aware coach seat map and sanitized availability")
    public ResponseEntity<TrainDto.CoachSeatMapResponse> getCoachSeatMap(
            @PathVariable Long scheduleId,
            @RequestParam(required = false) Long fromStationId,
            @RequestParam(required = false) Long toStationId,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        Long currentUserId = userDetails != null ? userDetails.getId() : null;
        return ResponseEntity.ok(trainSearchService.getCoachSeatMap(scheduleId, fromStationId, toStationId, currentUserId));
    }
}
