package com.railgo.service;

import com.railgo.config.AppTimeConfig;
import com.railgo.entity.Train;
import com.railgo.entity.TrainSchedule;
import com.railgo.entity.TrainStop;
import com.railgo.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;

/**
 * Canonical date, time-zone, day-offset, and booking cutoff calculator in Asia/Kolkata.
 */
@Component
@RequiredArgsConstructor
public class RailwayTimeSupport {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final Clock clock;

    @Value("${app.booking.cutoff-minutes:15}")
    private int bookingCutoffMinutes;

    @Value("${app.booking.max-advance-days:60}")
    private int maxAdvanceDays;

    public ZoneId railwayZone() {
        return AppTimeConfig.RAILWAY_ZONE;
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(AppTimeConfig.RAILWAY_ZONE));
    }

    public Instant nowInstant() {
        return clock.instant();
    }

    public LocalDateTime nowDateTime() {
        return LocalDateTime.ofInstant(clock.instant(), AppTimeConfig.RAILWAY_ZONE);
    }

    public int getBookingCutoffMinutes() {
        return bookingCutoffMinutes;
    }

    public int getMaxAdvanceDays() {
        return maxAdvanceDays;
    }

    public LocalDate resolveOriginServiceDate(LocalDate passengerBoardingDate, TrainStop originStop) {
        int dayOffset = Math.max(0, originStop.getDayNumber() - 1);
        return passengerBoardingDate.minusDays(dayOffset);
    }

    public LocalDate resolveStopDate(LocalDate originServiceDate, TrainStop stop) {
        int dayOffset = Math.max(0, stop.getDayNumber() - 1);
        return originServiceDate.plusDays(dayOffset);
    }

    public Instant resolveDepartureInstant(TrainSchedule schedule, TrainStop originStop) {
        LocalDate boardingDate = resolveStopDate(schedule.getJourneyDate(), originStop);
        LocalTime depTime = parseTimeStrict(originStop.getDepartureTime(), "departureTime", originStop.getStopNumber());
        return ZonedDateTime.of(boardingDate, depTime, AppTimeConfig.RAILWAY_ZONE).toInstant();
    }

    public Instant resolveArrivalInstant(TrainSchedule schedule, TrainStop destStop) {
        LocalDate arrivalDate = resolveStopDate(schedule.getJourneyDate(), destStop);
        LocalTime arrTime = parseTimeStrict(destStop.getArrivalTime(), "arrivalTime", destStop.getStopNumber());
        return ZonedDateTime.of(arrivalDate, arrTime, AppTimeConfig.RAILWAY_ZONE).toInstant();
    }

    public Instant resolveInstant(LocalDate originServiceDate, int dayNumber, String hhmm, String fieldLabel, int stopNumber) {
        LocalDate stopDate = originServiceDate.plusDays(Math.max(0, dayNumber - 1L));
        LocalTime time = parseTimeStrict(hhmm, fieldLabel, stopNumber);
        return ZonedDateTime.of(stopDate, time, AppTimeConfig.RAILWAY_ZONE).toInstant();
    }

    public String formatDuration(Instant departure, Instant arrival) {
        long minutes = Duration.between(departure, arrival).toMinutes();
        if (minutes <= 0) {
            throw new BadRequestException("Arrival instant must be strictly after departure instant");
        }
        long hours = minutes / 60;
        long mins = minutes % 60;
        return String.format("%dh %02dm", hours, mins);
    }

    public void validateSearchDateWindow(LocalDate passengerBoardingDate) {
        if (passengerBoardingDate == null) {
            throw new BadRequestException("Journey date is required");
        }
        LocalDate today = today();
        if (passengerBoardingDate.isBefore(today)) {
            throw new BadRequestException("Journey date cannot be in the past (" + passengerBoardingDate + ")");
        }
        LocalDate maxAllowed = today.plusDays(maxAdvanceDays);
        if (passengerBoardingDate.isAfter(maxAllowed)) {
            throw new BadRequestException("Journey date cannot exceed " + maxAdvanceDays + " days in advance");
        }
    }

    public void validateDepartureWithinBookingWindow(LocalDate passengerBoardingDate, Instant departureInstant) {
        LocalDate today = today();
        if (passengerBoardingDate.isBefore(today)) {
            throw new BadRequestException("Journey date cannot be in the past (" + passengerBoardingDate + ")");
        }
        LocalDate maxAllowed = today.plusDays(maxAdvanceDays);
        if (passengerBoardingDate.isAfter(maxAllowed)) {
            throw new BadRequestException("Booking window exceeded: maximum advance booking is " + maxAdvanceDays + " days");
        }
        Instant now = nowInstant();
        if (!departureInstant.isAfter(now)) {
            throw new BadRequestException("Train has already departed for this station");
        }
        Instant cutoffInstant = departureInstant.minus(Duration.ofMinutes(bookingCutoffMinutes));
        if (!now.isBefore(cutoffInstant)) {
            throw new BadRequestException("Booking closed within " + bookingCutoffMinutes + " minutes of scheduled departure");
        }
    }

    public boolean isTrainRunningOnOriginDate(Train train, LocalDate originServiceDate) {
        String mask = train.getRunsOnDays();
        if (mask == null || mask.isBlank()) {
            return false;
        }
        if ("ALL".equalsIgnoreCase(mask.trim())) {
            return true;
        }
        String dayCode = originServiceDate.getDayOfWeek().name().substring(0, 3);
        return Arrays.stream(mask.split(","))
                .map(String::trim)
                .anyMatch(code -> code.equalsIgnoreCase(dayCode));
    }

    private LocalTime parseTimeStrict(String raw, String fieldName, int stopNumber) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("Missing " + fieldName + " on stop #" + stopNumber);
        }
        try {
            return LocalTime.parse(raw.trim(), HH_MM);
        } catch (DateTimeParseException ex) {
            throw new IllegalStateException("Invalid time '" + raw + "' for " + fieldName + " on stop #" + stopNumber, ex);
        }
    }
}
