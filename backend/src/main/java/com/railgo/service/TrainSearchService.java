package com.railgo.service;

import com.railgo.dto.StationDto;
import com.railgo.dto.TrainDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TrainSearchService {

    private final TrainRepository trainRepository;
    private final TrainStopRepository trainStopRepository;
    private final StationRepository stationRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final CoachRepository coachRepository;
    private final SeatRepository seatRepository;
    private final SeatLegInventoryRepository seatLegInventoryRepository;
    private final ReservationQueueService reservationQueueService;
    private final FareService fareService;
    private final RailwayTimeSupport railwayTimeSupport;

    public record SearchPage(List<TrainDto.SearchResult> content, long totalElements, int page, int size) {}

    @Transactional(readOnly = true)
    public List<TrainDto.SearchResult> searchTrains(
            String originCode,
            String destCode,
            LocalDate journeyDate,
            CoachType requestedCoachType) {
        return searchTrainsPaged(originCode, destCode, journeyDate, requestedCoachType, null, null, QuotaCode.GENERAL, 0, 100).content();
    }

    @Transactional(readOnly = true)
    public SearchPage searchTrainsPaged(
            String originCode,
            String destCode,
            LocalDate passengerBoardingDate,
            CoachType requestedCoachType,
            TrainType requestedTrainType,
            String timeSlot,
            int page,
            int size) {
        return searchTrainsPaged(originCode, destCode, passengerBoardingDate, requestedCoachType,
                requestedTrainType, timeSlot, QuotaCode.GENERAL, page, size);
    }

    @Transactional(readOnly = true)
    public SearchPage searchTrainsPaged(
            String originCode,
            String destCode,
            LocalDate passengerBoardingDate,
            CoachType requestedCoachType,
            TrainType requestedTrainType,
            String timeSlot,
            QuotaCode requestedQuota,
            int page,
            int size) {

        railwayTimeSupport.validateSearchDateWindow(passengerBoardingDate);

        if (originCode == null || originCode.isBlank() || destCode == null || destCode.isBlank()) {
            throw new BadRequestException("Origin and destination station codes are required");
        }
        if (originCode.trim().equalsIgnoreCase(destCode.trim())) {
            throw new BadRequestException("Origin and destination stations must be different");
        }

        Station origin = stationRepository.findByCodeIgnoreCase(originCode.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Origin station not found with code: " + originCode));
        Station destination = stationRepository.findByCodeIgnoreCase(destCode.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Destination station not found with code: " + destCode));

        if (!Boolean.TRUE.equals(origin.getActive()) || !Boolean.TRUE.equals(destination.getActive())) {
            throw new BadRequestException("Selected origin or destination station is inactive");
        }

        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);

        List<Train> candidateTrains = trainStopRepository.findTrainsConnectingStations(origin.getId(), destination.getId());
        if (candidateTrains.isEmpty()) {
            return new SearchPage(List.of(), 0, safePage, safeSize);
        }

        if (requestedTrainType != null) {
            candidateTrains = candidateTrains.stream()
                    .filter(t -> t.getTrainType() == requestedTrainType)
                    .toList();
        }

        if (candidateTrains.isEmpty()) {
            return new SearchPage(List.of(), 0, safePage, safeSize);
        }

        Instant nowInstant = railwayTimeSupport.nowInstant();
        LocalDateTime nowLocalDateTime = railwayTimeSupport.nowDateTime();
        Instant cutoffLimit = nowInstant.plus(Duration.ofMinutes(railwayTimeSupport.getBookingCutoffMinutes()));

        List<TrainDto.SearchResult> results = new ArrayList<>();

        for (Train train : candidateTrains) {
            if (train.getStatus() != TrainStatus.ACTIVE) {
                continue;
            }

            List<TrainStop> routeStops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
            TrainStop originStop = routeStops.stream()
                    .filter(s -> Objects.equals(s.getStation().getId(), origin.getId()))
                    .findFirst().orElse(null);
            TrainStop destStop = routeStops.stream()
                    .filter(s -> Objects.equals(s.getStation().getId(), destination.getId()))
                    .findFirst().orElse(null);

            if (originStop == null || destStop == null || originStop.getStopNumber() >= destStop.getStopNumber()) {
                continue;
            }

            if (!matchesTimeSlot(originStop.getDepartureTime(), timeSlot)) {
                continue;
            }

            LocalDate originServiceDate = railwayTimeSupport.resolveOriginServiceDate(passengerBoardingDate, originStop);
            if (!railwayTimeSupport.isTrainRunningOnOriginDate(train, originServiceDate)) {
                continue;
            }

            Optional<TrainSchedule> scheduleOpt = trainScheduleRepository.findByTrainAndJourneyDate(train, originServiceDate);
            if (scheduleOpt.isEmpty()) {
                continue;
            }
            TrainSchedule schedule = scheduleOpt.get();
            if (schedule.getStatus() != TrainStatus.ACTIVE) {
                continue;
            }
            if (!Objects.equals(schedule.getRouteVersion(), train.getRouteVersion())) {
                continue;
            }

            Instant departureInstant = railwayTimeSupport.resolveDepartureInstant(schedule, originStop);
            Instant arrivalInstant = railwayTimeSupport.resolveArrivalInstant(schedule, destStop);

            // Hide trains that have already departed or crossed booking cutoff
            if (!departureInstant.isAfter(cutoffLimit)) {
                continue;
            }

            LocalDate arrivalDate = railwayTimeSupport.resolveStopDate(originServiceDate, destStop);
            double distanceKm = Math.abs(destStop.getDistanceFromSourceKm() - originStop.getDistanceFromSourceKm());
            int stopsCount = Math.max(0, destStop.getStopNumber() - originStop.getStopNumber() - 1);
            String duration = railwayTimeSupport.formatDuration(departureInstant, arrivalInstant);

            int fromSeq = originStop.getStopNumber();
            int toSeq = destStop.getStopNumber();
            long requiredLegs = toSeq - fromSeq;

            List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);
            Set<CoachType> trainCoachTypes = coaches.stream()
                    .map(Coach::getCoachType)
                    .collect(Collectors.toCollection(LinkedHashSet::new));

            List<TrainDto.ClassOption> classOptions = new ArrayList<>();
            QuotaCode targetQuota = requestedQuota != null ? requestedQuota : QuotaCode.GENERAL;
            for (CoachType coachType : trainCoachTypes) {
                if (requestedCoachType != null && requestedCoachType != coachType) {
                    continue;
                }

                ReservationQueueService.QuotaAvailabilitySnapshot snap = reservationQueueService
                        .computeSegmentAvailability(schedule, train, coachType, targetQuota, fromSeq, toSeq, nowInstant, nowLocalDateTime);

                FareService.FareBreakdown fare = fareService.calculateFare(
                        distanceKm, coachType, 1, targetQuota, snap.tatkalFeeRate());

                classOptions.add(TrainDto.ClassOption.builder()
                        .coachType(coachType)
                        .classCode(coachType.getCode())
                        .displayName(coachType.getDisplayName())
                        .baseFare(fare.getBaseFare())
                        .totalFare(fare.getTotalFare())
                        .availableSeats(snap.availableCnfSeats())
                        .statusBadge(snap.statusBadge())
                        .quotaCode(targetQuota)
                        .availabilityState(snap.availabilityState())
                        .racAvailable(snap.racAvailable())
                        .waitlistAvailable(snap.waitlistAvailable())
                        .waitlistCount(snap.waitlistActiveCount())
                        .maxPassengersAllowed(snap.maxPassengersAllowed())
                        .hasConfiguredQuotas(snap.hasConfiguredQuotas())
                        .salesWindowStart(snap.salesWindowStart())
                        .salesWindowEnd(snap.salesWindowEnd())
                        .build());
            }

            if (classOptions.isEmpty()) {
                continue;
            }

            List<TrainDto.TrainStopDto> stopDtos = routeStops.stream().map(this::mapStopToDto).toList();

            boolean hasAdvisory = (schedule.getDelayMinutes() != null && schedule.getDelayMinutes() > 0)
                    || (schedule.getPlatformOverride() != null && !schedule.getPlatformOverride().isBlank())
                    || (schedule.getRescheduledDepartureTime() != null && !schedule.getRescheduledDepartureTime().isBlank())
                    || (schedule.getOperationalReason() != null && !schedule.getOperationalReason().isBlank())
                    || schedule.getStatus() == TrainStatus.CANCELLED;

            results.add(TrainDto.SearchResult.builder()
                    .scheduleId(schedule.getId())
                    .trainId(train.getId())
                    .trainNumber(train.getTrainNumber())
                    .trainName(train.getTrainName())
                    .trainType(train.getTrainType())
                    .status(train.getStatus())
                    .fromStationId(origin.getId())
                    .fromStationCode(origin.getCode())
                    .fromStationName(origin.getName())
                    .departureTime(originStop.getDepartureTime())
                    .toStationId(destination.getId())
                    .toStationCode(destination.getCode())
                    .toStationName(destination.getName())
                    .arrivalTime(destStop.getArrivalTime())
                    .duration(duration)
                    .distanceKm(distanceKm)
                    .stopsCount(stopsCount)
                    .journeyDate(passengerBoardingDate)
                    .originServiceDate(originServiceDate)
                    .boardingDate(passengerBoardingDate)
                    .arrivalDate(arrivalDate)
                    .boardingDayOffset(Math.max(0, originStop.getDayNumber() - 1))
                    .departureInstant(departureInstant)
                    .arrivalInstant(arrivalInstant)
                    .routeVersion(schedule.getRouteVersion())
                    .runsOnDays(train.getRunsOnDays())
                    .chartPrepared(Boolean.TRUE.equals(schedule.getChartPrepared()))
                    .runStatus(schedule.getStatus())
                    .delayMinutes(schedule.getDelayMinutes() != null ? schedule.getDelayMinutes() : 0)
                    .platformOverride(schedule.getPlatformOverride())
                    .rescheduledDepartureTime(schedule.getRescheduledDepartureTime())
                    .operationalReason(schedule.getOperationalReason())
                    .operationalUpdatedAt(schedule.getOperationalUpdatedAt())
                    .operationalAdvisorySource(hasAdvisory ? "ADMIN_ENTERED" : null)
                    .routeStops(stopDtos)
                    .classes(classOptions)
                    .build());
        }

        results.sort(Comparator.comparing(TrainDto.SearchResult::getDepartureInstant));

        long total = results.size();
        int fromIdx = Math.min(safePage * safeSize, results.size());
        int toIdx = Math.min(fromIdx + safeSize, results.size());
        return new SearchPage(results.subList(fromIdx, toIdx), total, safePage, safeSize);
    }

    @Transactional(readOnly = true)
    public TrainDto.TrainDetails getTrainDetails(Long trainId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));

        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);

        List<TrainDto.TrainStopDto> stopDtos = stops.stream().map(this::mapStopToDto).collect(Collectors.toList());

        List<TrainDto.CoachSummary> coachSummaries = coaches.stream().map(c -> TrainDto.CoachSummary.builder()
                .id(c.getId())
                .coachNumber(c.getCoachNumber())
                .coachType(c.getCoachType())
                .totalSeats(c.getTotalSeats())
                .build()).collect(Collectors.toList());

        return TrainDto.TrainDetails.builder()
                .id(train.getId())
                .trainNumber(train.getTrainNumber())
                .trainName(train.getTrainName())
                .trainType(train.getTrainType())
                .status(train.getStatus())
                .sourceStation(mapStationToDto(train.getSourceStation()))
                .destinationStation(mapStationToDto(train.getDestinationStation()))
                .departureTime(train.getDepartureTime())
                .arrivalTime(train.getArrivalTime())
                .totalDistanceKm(train.getTotalDistanceKm())
                .runsOnDays(train.getRunsOnDays())
                .stops(stopDtos)
                .coaches(coachSummaries)
                .build();
    }

    @Transactional(readOnly = true)
    public TrainDto.CoachSeatMapResponse getCoachSeatMap(
            Long scheduleId,
            Long fromStationId,
            Long toStationId,
            Long currentUserId) {
        TrainSchedule schedule = trainScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Train schedule not found with id: " + scheduleId));

        Train train = schedule.getTrain();
        if (train.getStatus() != TrainStatus.ACTIVE || schedule.getStatus() != TrainStatus.ACTIVE) {
            throw new BadRequestException("Seat map unavailable because this train or dated schedule is not active");
        }
        if (!Objects.equals(schedule.getRouteVersion(), train.getRouteVersion())) {
            throw new BadRequestException("Schedule route version is stale for current train configuration");
        }
        if (!railwayTimeSupport.isTrainRunningOnOriginDate(train, schedule.getJourneyDate())) {
            throw new BadRequestException("Train does not operate on origin service date " + schedule.getJourneyDate());
        }

        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
        if (stops.size() < 2) {
            throw new BadRequestException("Train route has fewer than 2 stops");
        }

        TrainStop fromStop;
        TrainStop toStop;
        if (fromStationId != null && toStationId != null) {
            fromStop = stops.stream()
                    .filter(s -> Objects.equals(s.getStation().getId(), fromStationId))
                    .findFirst()
                    .orElseThrow(() -> new BadRequestException("Origin stop not found on train route"));
            toStop = stops.stream()
                    .filter(s -> Objects.equals(s.getStation().getId(), toStationId))
                    .findFirst()
                    .orElseThrow(() -> new BadRequestException("Destination stop not found on train route"));
        } else {
            fromStop = stops.get(0);
            toStop = stops.get(stops.size() - 1);
        }

        if (fromStop.getStopNumber() >= toStop.getStopNumber()) {
            throw new BadRequestException("Origin stop must precede destination stop");
        }

        LocalDate boardingDate = railwayTimeSupport.resolveStopDate(schedule.getJourneyDate(), fromStop);
        LocalDate arrivalDate = railwayTimeSupport.resolveStopDate(schedule.getJourneyDate(), toStop);
        Instant departureInstant = railwayTimeSupport.resolveDepartureInstant(schedule, fromStop);
        railwayTimeSupport.validateDepartureWithinBookingWindow(boardingDate, departureInstant);

        int fromSeq = fromStop.getStopNumber();
        int toSeq = toStop.getStopNumber();
        int requiredLegs = toSeq - fromSeq;

        List<SeatLegInventory> legRows = seatLegInventoryRepository.findByScheduleAndLegRange(schedule, fromSeq, toSeq);
        Map<Long, List<SeatLegInventory>> legsBySeatId = legRows.stream()
                .collect(Collectors.groupingBy(sli -> sli.getSeat().getId()));

        LocalDateTime now = railwayTimeSupport.nowDateTime();
        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);
        List<TrainDto.CoachSeatDetail> coachDetails = new ArrayList<>();

        for (Coach coach : coaches) {
            List<Seat> seats = seatRepository.findByCoachOrderBySeatNumberAsc(coach);
            List<TrainDto.SeatDetail> seatDetails = seats.stream().map(seat -> {
                List<SeatLegInventory> seatLegs = legsBySeatId.getOrDefault(seat.getId(), List.of());
                String sanitizedStatus = resolveSanitizedSeatStatus(seatLegs, requiredLegs, now, currentUserId);

                return TrainDto.SeatDetail.builder()
                        .seatId(seat.getId())
                        .seatNumber(seat.getSeatNumber())
                        .seatType(seat.getSeatType())
                        .status(sanitizedStatus)
                        .build();
            }).collect(Collectors.toList());

            coachDetails.add(TrainDto.CoachSeatDetail.builder()
                    .coachId(coach.getId())
                    .coachNumber(coach.getCoachNumber())
                    .coachType(coach.getCoachType())
                    .classCode(coach.getCoachType().getCode())
                    .seats(seatDetails)
                    .build());
        }

        return TrainDto.CoachSeatMapResponse.builder()
                .scheduleId(schedule.getId())
                .trainNumber(train.getTrainNumber())
                .trainName(train.getTrainName())
                .journeyDate(boardingDate)
                .originServiceDate(schedule.getJourneyDate())
                .boardingDate(boardingDate)
                .arrivalDate(arrivalDate)
                .fromStationId(fromStop.getStation().getId())
                .fromStationCode(fromStop.getStation().getCode())
                .toStationId(toStop.getStation().getId())
                .toStationCode(toStop.getStation().getCode())
                .fromStopNumber(fromSeq)
                .toStopNumber(toSeq)
                .routeVersion(schedule.getRouteVersion())
                .coaches(coachDetails)
                .build();
    }

    private String resolveSanitizedSeatStatus(
            List<SeatLegInventory> seatLegs,
            int requiredLegs,
            LocalDateTime now,
            Long currentUserId) {
        // Never mark missing or incomplete inventory as available
        if (seatLegs.size() < requiredLegs) {
            return SeatLegStatus.BOOKED.name();
        }

        boolean heldByOther = false;
        boolean heldByMe = false;

        for (SeatLegInventory leg : seatLegs) {
            if (leg.getStatus() == SeatLegStatus.BOOKED) {
                return SeatLegStatus.BOOKED.name();
            }
            if (leg.getStatus() == SeatLegStatus.HELD
                    && leg.getLockedUntil() != null
                    && leg.getLockedUntil().isAfter(now)) {
                if (currentUserId != null && Objects.equals(leg.getLockedByUserId(), currentUserId)) {
                    heldByMe = true;
                } else {
                    heldByOther = true;
                }
            }
        }

        if (heldByOther) {
            return SeatLegStatus.HELD.name();
        }
        if (heldByMe) {
            return "HELD_BY_ME";
        }
        return SeatLegStatus.AVAILABLE.name();
    }

    private boolean matchesTimeSlot(String depTimeStr, String timeSlot) {
        if (timeSlot == null || timeSlot.isBlank()) {
            return true;
        }
        LocalTime dep = LocalTime.parse(depTimeStr);
        int hour = dep.getHour();
        return switch (timeSlot.trim().toUpperCase()) {
            case "EARLY_MORNING" -> hour < 6;
            case "MORNING" -> hour >= 6 && hour < 12;
            case "AFTERNOON" -> hour >= 12 && hour < 18;
            case "NIGHT" -> hour >= 18;
            default -> throw new BadRequestException("Unsupported timeSlot filter: " + timeSlot);
        };
    }

    private TrainDto.TrainStopDto mapStopToDto(TrainStop stop) {
        return TrainDto.TrainStopDto.builder()
                .id(stop.getId())
                .stationId(stop.getStation().getId())
                .stationCode(stop.getStation().getCode())
                .stationName(stop.getStation().getName())
                .city(stop.getStation().getCity())
                .stopNumber(stop.getStopNumber())
                .arrivalTime(stop.getArrivalTime())
                .departureTime(stop.getDepartureTime())
                .distanceFromSourceKm(stop.getDistanceFromSourceKm())
                .dayNumber(stop.getDayNumber())
                .haltMinutes(stop.getHaltMinutes())
                .platform(stop.getPlatform())
                .build();
    }

    private StationDto mapStationToDto(Station station) {
        return StationDto.builder()
                .id(station.getId())
                .code(station.getCode())
                .name(station.getName())
                .city(station.getCity())
                .state(station.getState())
                .active(Boolean.TRUE.equals(station.getActive()))
                .build();
    }
}
