package com.railgo.service;

import com.railgo.dto.AdminTrainDto;
import com.railgo.dto.StationDto;
import com.railgo.dto.TrainDto;
import com.railgo.entity.*;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminFleetService {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final List<String> VALID_DAYS = List.of("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN");

    private final TrainRepository trainRepository;
    private final StationRepository stationRepository;
    private final TrainStopRepository trainStopRepository;
    private final CoachRepository coachRepository;
    private final SeatRepository seatRepository;
    private final TrainScheduleRepository trainScheduleRepository;
    private final SeatInventoryRepository seatInventoryRepository;
    private final BookingRepository bookingRepository;
    private final AdminAuditLogRepository adminAuditLogRepository;

    @Transactional(readOnly = true)
    public AdminTrainDto.TrainPageResponse listTrains(String query, TrainStatus statusFilter, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);

        List<Train> all = trainRepository.findAll().stream()
                .sorted(Comparator.comparing(Train::getTrainNumber))
                .toList();

        AdminTrainDto.StatusCounts counts = AdminTrainDto.StatusCounts.builder()
                .total(all.size())
                .active(all.stream().filter(t -> t.getStatus() == TrainStatus.ACTIVE).count())
                .draft(all.stream().filter(t -> t.getStatus() == TrainStatus.DRAFT).count())
                .inactive(all.stream().filter(t -> t.getStatus() == TrainStatus.INACTIVE).count())
                .retired(all.stream().filter(t -> t.getStatus() == TrainStatus.RETIRED).count())
                .cancelled(all.stream().filter(t -> t.getStatus() == TrainStatus.CANCELLED).count())
                .build();

        String normalizedQ = query == null ? "" : query.trim().toLowerCase();
        List<Train> filtered = all.stream()
                .filter(t -> statusFilter == null || t.getStatus() == statusFilter)
                .filter(t -> normalizedQ.isEmpty()
                        || t.getTrainNumber().toLowerCase().contains(normalizedQ)
                        || t.getTrainName().toLowerCase().contains(normalizedQ)
                        || t.getSourceStation().getCode().toLowerCase().contains(normalizedQ)
                        || t.getSourceStation().getName().toLowerCase().contains(normalizedQ)
                        || t.getDestinationStation().getCode().toLowerCase().contains(normalizedQ)
                        || t.getDestinationStation().getName().toLowerCase().contains(normalizedQ))
                .toList();

        int fromIdx = Math.min(safePage * safeSize, filtered.size());
        int toIdx = Math.min(fromIdx + safeSize, filtered.size());
        List<AdminTrainDto.TrainSummary> pageItems = filtered.subList(fromIdx, toIdx).stream()
                .map(this::toTrainSummary)
                .toList();

        int totalPages = filtered.isEmpty() ? 1 : (int) Math.ceil((double) filtered.size() / safeSize);

        return AdminTrainDto.TrainPageResponse.builder()
                .trains(pageItems)
                .page(safePage)
                .size(safeSize)
                .totalElements(filtered.size())
                .totalPages(totalPages)
                .counts(counts)
                .build();
    }

    @Transactional(readOnly = true)
    public AdminTrainDto.TrainDetailResponse getTrainDetail(Long trainId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));
        return toTrainDetail(train);
    }

    @Transactional
    public AdminTrainDto.TrainDetailResponse createTrain(AdminTrainDto.CreateTrainRequest req, Long actorUserId) {
        String trainNumber = req.getTrainNumber().trim().toUpperCase();
        if (trainRepository.existsByTrainNumberIgnoreCase(trainNumber)) {
            throw new BadRequestException("Train number " + trainNumber + " already exists");
        }

        String normalizedDays = normalizeAndValidateDays(req.getRunsOnDays());
        ValidatedRoute route = validateAndResolveRoute(req.getStops());
        List<ValidatedCoach> coaches = validateCoaches(req.getCoaches());

        TrainStop firstStop = route.stops().get(0);
        TrainStop lastStop = route.stops().get(route.stops().size() - 1);

        Train train = Train.builder()
                .trainNumber(trainNumber)
                .trainName(req.getTrainName().trim())
                .trainType(req.getTrainType())
                .sourceStation(firstStop.getStation())
                .destinationStation(lastStop.getStation())
                .departureTime(firstStop.getDepartureTime())
                .arrivalTime(lastStop.getArrivalTime())
                .totalDistanceKm(lastStop.getDistanceFromSourceKm())
                .runsOnDays(normalizedDays)
                .status(TrainStatus.DRAFT)
                .routeVersion(1)
                .coachVersion(1)
                .build();
        train = trainRepository.save(train);

        saveStops(train, route.stops());
        saveCoachesAndSeats(train, coaches);

        recordAudit(actorUserId, "CREATE_TRAIN", train.getId(),
                "Created train #" + train.getTrainNumber() + " (" + train.getTrainName() + ") as DRAFT");

        if (req.isPublishNow()) {
            int daysAhead = req.getScheduleDaysAhead() != null ? req.getScheduleDaysAhead() : 14;
            return publishTrain(train.getId(), AdminTrainDto.PublishTrainRequest.builder().daysAhead(daysAhead).build(), actorUserId);
        }

        return toTrainDetail(train);
    }

    @Transactional
    public AdminTrainDto.TrainDetailResponse updateTrainMetadata(Long trainId, AdminTrainDto.UpdateTrainRequest req, Long actorUserId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));

        boolean hasBookings = bookingRepository.existsByTrainScheduleTrainId(trainId);

        if (StringUtils.hasText(req.getTrainNumber())) {
            String normalizedNumber = req.getTrainNumber().trim().toUpperCase();
            if (!normalizedNumber.equalsIgnoreCase(train.getTrainNumber())) {
                if (hasBookings) {
                    throw new BadRequestException("Cannot change train number after bookings exist; historical snapshots are preserved, create a new train instead.");
                }
                if (trainRepository.existsByTrainNumberIgnoreCaseAndIdNot(normalizedNumber, trainId)) {
                    throw new BadRequestException("Train number " + normalizedNumber + " already exists");
                }
                train.setTrainNumber(normalizedNumber);
            }
        }
        if (StringUtils.hasText(req.getTrainName())) {
            train.setTrainName(req.getTrainName().trim());
        }
        if (req.getTrainType() != null) {
            train.setTrainType(req.getTrainType());
        }
        if (StringUtils.hasText(req.getRunsOnDays())) {
            train.setRunsOnDays(normalizeAndValidateDays(req.getRunsOnDays()));
        }
        if (req.getStatus() != null && req.getStatus() != train.getStatus()) {
            applyStatusTransition(train, req.getStatus());
        }

        Train saved = trainRepository.save(train);
        recordAudit(actorUserId, "UPDATE_TRAIN", saved.getId(),
                "Updated metadata for train #" + saved.getTrainNumber() + " (status=" + saved.getStatus() + ")");
        return toTrainDetail(saved);
    }

    @Transactional
    public AdminTrainDto.TrainDetailResponse updateRoute(Long trainId, AdminTrainDto.UpdateRouteRequest req, Long actorUserId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));

        if (train.getStatus() == TrainStatus.RETIRED) {
            throw new BadRequestException("Retired trains cannot be edited");
        }
        if (bookingRepository.existsByTrainScheduleTrainId(trainId)) {
            throw new BadRequestException("Cannot replace route on a train with existing bookings. Create a new train or retire this service.");
        }

        ValidatedRoute route = validateAndResolveRoute(req.getStops());

        trainStopRepository.deleteByTrain(train);
        trainStopRepository.flush();
        saveStops(train, route.stops());

        TrainStop firstStop = route.stops().get(0);
        TrainStop lastStop = route.stops().get(route.stops().size() - 1);
        train.setSourceStation(firstStop.getStation());
        train.setDestinationStation(lastStop.getStation());
        train.setDepartureTime(firstStop.getDepartureTime());
        train.setArrivalTime(lastStop.getArrivalTime());
        train.setTotalDistanceKm(lastStop.getDistanceFromSourceKm());
        train.setRouteVersion((train.getRouteVersion() != null ? train.getRouteVersion() : 1) + 1);
        trainRepository.save(train);

        recordAudit(actorUserId, "UPDATE_ROUTE", train.getId(),
                "Updated route for train #" + train.getTrainNumber() + " to routeVersion=" + train.getRouteVersion());
        return toTrainDetail(train);
    }

    @Transactional
    public AdminTrainDto.TrainDetailResponse updateCoaches(Long trainId, AdminTrainDto.UpdateCoachesRequest req, Long actorUserId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));

        if (train.getStatus() == TrainStatus.RETIRED) {
            throw new BadRequestException("Retired trains cannot be edited");
        }
        if (bookingRepository.existsByTrainScheduleTrainId(trainId)) {
            throw new BadRequestException("Cannot replace coach configuration on a train with existing bookings.");
        }

        List<ValidatedCoach> coaches = validateCoaches(req.getCoaches());

        List<TrainSchedule> existingSchedules = trainScheduleRepository.findByTrain(train);
        if (!existingSchedules.isEmpty()) {
            seatInventoryRepository.deleteByTrainScheduleIn(existingSchedules);
            seatInventoryRepository.flush();
        }

        coachRepository.deleteByTrain(train);
        coachRepository.flush();
        saveCoachesAndSeats(train, coaches);

        train.setCoachVersion((train.getCoachVersion() != null ? train.getCoachVersion() : 1) + 1);
        trainRepository.save(train);

        // Re-initialize inventory for unbooked existing schedules
        for (TrainSchedule schedule : existingSchedules) {
            initializeSeatInventoryIdempotently(train, schedule);
        }

        recordAudit(actorUserId, "UPDATE_COACHES", train.getId(),
                "Updated coaches for train #" + train.getTrainNumber() + " to coachVersion=" + train.getCoachVersion());
        return toTrainDetail(train);
    }

    @Transactional
    public AdminTrainDto.TrainDetailResponse publishTrain(Long trainId, AdminTrainDto.PublishTrainRequest req, Long actorUserId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));

        if (train.getStatus() == TrainStatus.RETIRED) {
            throw new BadRequestException("Retired trains cannot be published");
        }

        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);
        if (stops.size() < 2) {
            throw new BadRequestException("Train must have at least 2 validated route stops before publishing");
        }
        if (coaches.isEmpty()) {
            throw new BadRequestException("Train must have at least 1 coach before publishing");
        }

        validateExistingStops(stops);
        normalizeAndValidateDays(train.getRunsOnDays());

        train.setStatus(TrainStatus.ACTIVE);
        trainRepository.save(train);

        List<LocalDate> targetDates;
        if (req != null && req.getDates() != null && !req.getDates().isEmpty()) {
            targetDates = validateRequestedDates(req.getDates(), train.getRunsOnDays());
        } else {
            int daysAhead = (req != null && req.getDaysAhead() != null) ? req.getDaysAhead() : 14;
            targetDates = buildMatchingDates(LocalDate.now(), LocalDate.now().plusDays(daysAhead), train.getRunsOnDays());
        }

        generateSchedulesIdempotently(train, targetDates);

        recordAudit(actorUserId, "PUBLISH_TRAIN", train.getId(),
                "Published train #" + train.getTrainNumber() + " with " + targetDates.size() + " schedule date(s)");
        return toTrainDetail(train);
    }

    @Transactional
    public AdminTrainDto.TrainSummary updateTrainStatus(Long trainId, TrainStatus newStatus, Long actorUserId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));
        applyStatusTransition(train, newStatus);
        Train saved = trainRepository.save(train);
        recordAudit(actorUserId, "UPDATE_TRAIN_STATUS", saved.getId(),
                "Changed train #" + saved.getTrainNumber() + " status to " + newStatus);
        return toTrainSummary(saved);
    }

    @Transactional(readOnly = true)
    public List<AdminTrainDto.ScheduleSummary> listSchedules(Long trainId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));
        return trainScheduleRepository.findByTrain(train).stream()
                .sorted(Comparator.comparing(TrainSchedule::getJourneyDate))
                .map(this::toScheduleSummary)
                .toList();
    }

    @Transactional
    public List<AdminTrainDto.ScheduleSummary> generateSchedules(Long trainId, AdminTrainDto.GenerateSchedulesRequest req, Long actorUserId) {
        Train train = trainRepository.findById(trainId)
                .orElseThrow(() -> new ResourceNotFoundException("Train not found with id: " + trainId));

        if (train.getStatus() != TrainStatus.ACTIVE) {
            throw new BadRequestException("Schedules can only be generated for ACTIVE published trains");
        }

        List<LocalDate> targetDates;
        if (req.getDates() != null && !req.getDates().isEmpty()) {
            targetDates = validateRequestedDates(req.getDates(), train.getRunsOnDays());
        } else {
            LocalDate start = req.getStartDate() != null ? req.getStartDate() : LocalDate.now();
            LocalDate end = req.getEndDate() != null ? req.getEndDate() : start.plusDays(14);
            if (start.isBefore(LocalDate.now())) {
                throw new BadRequestException("Cannot generate schedules for past dates");
            }
            if (end.isBefore(start)) {
                throw new BadRequestException("endDate must be on or after startDate");
            }
            if (start.plusDays(60).isBefore(end)) {
                throw new BadRequestException("Schedule generation range cannot exceed 60 days");
            }
            targetDates = buildMatchingDates(start, end, train.getRunsOnDays());
        }

        generateSchedulesIdempotently(train, targetDates);

        recordAudit(actorUserId, "CREATE_SCHEDULES", train.getId(),
                "Ensured " + targetDates.size() + " schedule(s) for train #" + train.getTrainNumber());
        return listSchedules(trainId);
    }

    @Transactional
    public AdminTrainDto.ScheduleSummary updateScheduleStatus(Long scheduleId, TrainStatus newStatus, Long actorUserId) {
        TrainSchedule schedule = trainScheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Schedule not found with id: " + scheduleId));

        if (newStatus != TrainStatus.ACTIVE && newStatus != TrainStatus.INACTIVE && newStatus != TrainStatus.CANCELLED) {
            throw new BadRequestException("Schedule status must be ACTIVE, INACTIVE, or CANCELLED");
        }
        if (newStatus == TrainStatus.ACTIVE && schedule.getTrain().getStatus() != TrainStatus.ACTIVE) {
            throw new BadRequestException("Cannot activate schedule while parent train is " + schedule.getTrain().getStatus());
        }

        schedule.setStatus(newStatus);
        TrainSchedule saved = trainScheduleRepository.save(schedule);
        recordAudit(actorUserId, "UPDATE_SCHEDULE_STATUS", saved.getId(),
                "Updated schedule #" + saved.getId() + " (" + saved.getJourneyDate() + ") status to " + newStatus);
        return toScheduleSummary(saved);
    }

    private void applyStatusTransition(Train train, TrainStatus target) {
        if (train.getStatus() == TrainStatus.RETIRED && target != TrainStatus.RETIRED) {
            throw new BadRequestException("Retired trains cannot be reactivated");
        }
        if (target == TrainStatus.DRAFT && train.getStatus() != TrainStatus.DRAFT) {
            throw new BadRequestException("Published trains cannot transition back to DRAFT");
        }
        if (target == TrainStatus.ACTIVE) {
            List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(train);
            List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);
            if (stops.size() < 2 || coaches.isEmpty()) {
                throw new BadRequestException("Train must have at least 2 stops and 1 coach before activation");
            }
            validateExistingStops(stops);
        }
        train.setStatus(target);
    }

    private void generateSchedulesIdempotently(Train train, List<LocalDate> dates) {
        for (LocalDate date : dates) {
            TrainSchedule schedule = trainScheduleRepository.findByTrainAndJourneyDate(train, date)
                    .orElseGet(() -> trainScheduleRepository.save(TrainSchedule.builder()
                            .train(train)
                            .journeyDate(date)
                            .status(TrainStatus.ACTIVE)
                            .build()));
            initializeSeatInventoryIdempotently(train, schedule);
        }
    }

    private void initializeSeatInventoryIdempotently(Train train, TrainSchedule schedule) {
        List<SeatInventory> existing = seatInventoryRepository.findByTrainSchedule(schedule);
        Set<Long> existingSeatIds = existing.stream()
                .map(si -> si.getSeat().getId())
                .collect(Collectors.toSet());

        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(train);
        List<SeatInventory> toCreate = new ArrayList<>();
        for (Coach coach : coaches) {
            List<Seat> seats = seatRepository.findByCoachOrderBySeatNumberAsc(coach);
            for (Seat seat : seats) {
                if (!existingSeatIds.contains(seat.getId())) {
                    toCreate.add(SeatInventory.builder()
                            .trainSchedule(schedule)
                            .seat(seat)
                            .status(SeatInventoryStatus.AVAILABLE)
                            .build());
                }
            }
        }
        if (!toCreate.isEmpty()) {
            seatInventoryRepository.saveAll(toCreate);
        }
    }

    private List<LocalDate> validateRequestedDates(List<LocalDate> dates, String runsOnDays) {
        LocalDate today = LocalDate.now();
        List<LocalDate> unique = dates.stream().distinct().sorted().toList();
        for (LocalDate d : unique) {
            if (d.isBefore(today)) {
                throw new BadRequestException("Cannot generate schedule for past date: " + d);
            }
            if (!isRunningOnDate(runsOnDays, d)) {
                throw new BadRequestException("Train does not operate on " + d.getDayOfWeek() + " (" + d + ")");
            }
        }
        return unique;
    }

    private List<LocalDate> buildMatchingDates(LocalDate start, LocalDate end, String runsOnDays) {
        List<LocalDate> result = new ArrayList<>();
        LocalDate cursor = start;
        while (!cursor.isAfter(end)) {
            if (isRunningOnDate(runsOnDays, cursor)) {
                result.add(cursor);
            }
            cursor = cursor.plusDays(1);
        }
        return result;
    }

    private boolean isRunningOnDate(String runsOnDays, LocalDate date) {
        if ("ALL".equalsIgnoreCase(runsOnDays)) {
            return true;
        }
        DayOfWeek dow = date.getDayOfWeek();
        String code = dow.name().substring(0, 3);
        return Arrays.stream(runsOnDays.split(","))
                .map(String::trim)
                .anyMatch(d -> d.equalsIgnoreCase(code));
    }

    private String normalizeAndValidateDays(String runsOnDays) {
        if (!StringUtils.hasText(runsOnDays)) {
            throw new BadRequestException("Running days mask is required");
        }
        String trimmed = runsOnDays.trim().toUpperCase();
        if ("ALL".equals(trimmed)) {
            return "ALL";
        }
        List<String> tokens = Arrays.stream(trimmed.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
        if (tokens.isEmpty()) {
            throw new BadRequestException("Running days mask must specify ALL or at least one weekday (MON..SUN)");
        }
        for (String token : tokens) {
            if (!VALID_DAYS.contains(token)) {
                throw new BadRequestException("Invalid day code '" + token + "'. Expected MON,TUE,WED,THU,FRI,SAT,SUN or ALL");
            }
        }
        if (tokens.size() == 7) {
            return "ALL";
        }
        return String.join(",", tokens);
    }

    private record ValidatedRoute(List<TrainStop> stops) {}
    private record ValidatedCoach(String coachNumber, CoachType coachType, int totalSeats) {}

    private ValidatedRoute validateAndResolveRoute(List<AdminTrainDto.StopRequest> stopRequests) {
        if (stopRequests == null || stopRequests.size() < 2) {
            throw new BadRequestException("A train route must have at least 2 stops");
        }

        List<AdminTrainDto.StopRequest> sorted = stopRequests.stream()
                .sorted(Comparator.comparing(AdminTrainDto.StopRequest::getStopNumber))
                .toList();

        Set<Long> seenStationIds = new HashSet<>();
        List<TrainStop> stops = new ArrayList<>();

        long prevDepMinutes = -1;
        double prevDist = -1;

        for (int i = 0; i < sorted.size(); i++) {
            AdminTrainDto.StopRequest sr = sorted.get(i);
            int expectedSeq = i + 1;
            if (!Objects.equals(sr.getStopNumber(), expectedSeq)) {
                throw new BadRequestException("Stop numbers must be unique and contiguous starting at 1 (expected " + expectedSeq + ", got " + sr.getStopNumber() + ")");
            }

            if (!seenStationIds.add(sr.getStationId())) {
                throw new BadRequestException("Duplicate station in route is not allowed (stationId=" + sr.getStationId() + ")");
            }

            Station station = stationRepository.findById(sr.getStationId())
                    .orElseThrow(() -> new BadRequestException("Station not found with id: " + sr.getStationId()));
            if (!Boolean.TRUE.equals(station.getActive())) {
                throw new BadRequestException("Station " + station.getCode() + " is inactive and cannot be added to a route");
            }

            LocalTime arr = parseTime(sr.getArrivalTime(), "arrivalTime", expectedSeq);
            LocalTime dep = parseTime(sr.getDepartureTime(), "departureTime", expectedSeq);

            if (dep.isBefore(arr)) {
                throw new BadRequestException("Stop #" + expectedSeq + " (" + station.getCode() + "): departureTime cannot be earlier than arrivalTime on the same stop");
            }

            int day = sr.getDayNumber();
            long arrAbsMinutes = ((long) (day - 1) * 24L * 60L) + (arr.getHour() * 60L + arr.getMinute());
            long depAbsMinutes = ((long) (day - 1) * 24L * 60L) + (dep.getHour() * 60L + dep.getMinute());

            if (i == 0) {
                if (day != 1) {
                    throw new BadRequestException("Origin stop #1 must start on dayNumber=1");
                }
                if (sr.getDistanceFromSourceKm() != 0.0) {
                    throw new BadRequestException("Origin stop #1 distanceFromSourceKm must be 0");
                }
            } else {
                if (sr.getDistanceFromSourceKm() <= prevDist) {
                    throw new BadRequestException("Stop #" + expectedSeq + " (" + station.getCode() + ") distanceFromSourceKm must be strictly greater than previous stop (" + prevDist + " km)");
                }
                if (arrAbsMinutes <= prevDepMinutes) {
                    throw new BadRequestException("Stop #" + expectedSeq + " (" + station.getCode() + ") arrival must be chronologically after previous stop departure");
                }
            }

            int halt = sr.getHaltMinutes() != null ? sr.getHaltMinutes() : (int) (depAbsMinutes - arrAbsMinutes);
            if (halt < 0) {
                throw new BadRequestException("Stop #" + expectedSeq + " haltMinutes cannot be negative");
            }

            prevDepMinutes = depAbsMinutes;
            prevDist = sr.getDistanceFromSourceKm();

            stops.add(TrainStop.builder()
                    .station(station)
                    .stopNumber(expectedSeq)
                    .arrivalTime(arr.format(HH_MM))
                    .departureTime(dep.format(HH_MM))
                    .distanceFromSourceKm(sr.getDistanceFromSourceKm())
                    .dayNumber(day)
                    .haltMinutes(halt)
                    .platform(StringUtils.hasText(sr.getPlatform()) ? sr.getPlatform().trim() : null)
                    .build());
        }

        return new ValidatedRoute(stops);
    }

    private void validateExistingStops(List<TrainStop> stops) {
        List<AdminTrainDto.StopRequest> asReq = stops.stream()
                .map(s -> AdminTrainDto.StopRequest.builder()
                        .stationId(s.getStation().getId())
                        .stopNumber(s.getStopNumber())
                        .arrivalTime(s.getArrivalTime())
                        .departureTime(s.getDepartureTime())
                        .distanceFromSourceKm(s.getDistanceFromSourceKm())
                        .dayNumber(s.getDayNumber())
                        .haltMinutes(s.getHaltMinutes())
                        .platform(s.getPlatform())
                        .build())
                .toList();
        validateAndResolveRoute(asReq);
    }

    private LocalTime parseTime(String raw, String field, int stopNumber) {
        if (!StringUtils.hasText(raw)) {
            throw new BadRequestException("Stop #" + stopNumber + " " + field + " is required");
        }
        try {
            return LocalTime.parse(raw.trim(), HH_MM);
        } catch (DateTimeParseException ex) {
            throw new BadRequestException("Stop #" + stopNumber + " " + field + " must use 24-hour HH:mm format");
        }
    }

    private List<ValidatedCoach> validateCoaches(List<AdminTrainDto.CoachRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            throw new BadRequestException("Train must have at least 1 coach");
        }

        Set<String> seenCoachNumbers = new HashSet<>();
        List<ValidatedCoach> validated = new ArrayList<>();

        for (AdminTrainDto.CoachRequest cr : requests) {
            String coachNumber = cr.getCoachNumber().trim().toUpperCase();
            if (!seenCoachNumbers.add(coachNumber)) {
                throw new BadRequestException("Duplicate coach number '" + coachNumber + "' in train configuration");
            }
            int seats = cr.getTotalSeats() != null ? cr.getTotalSeats() : cr.getCoachType().getDefaultSeats();
            if (seats < 1 || seats > 120) {
                throw new BadRequestException("Coach " + coachNumber + " seat capacity must be between 1 and 120");
            }
            validated.add(new ValidatedCoach(coachNumber, cr.getCoachType(), seats));
        }
        return validated;
    }

    private void saveStops(Train train, List<TrainStop> stops) {
        for (TrainStop s : stops) {
            s.setTrain(train);
        }
        trainStopRepository.saveAll(stops);
    }

    private void saveCoachesAndSeats(Train train, List<ValidatedCoach> coaches) {
        for (ValidatedCoach vc : coaches) {
            Coach coach = coachRepository.save(Coach.builder()
                    .train(train)
                    .coachNumber(vc.coachNumber())
                    .coachType(vc.coachType())
                    .totalSeats(vc.totalSeats())
                    .build());
            seatRepository.saveAll(SeatLayoutHelper.buildSeatsForCoach(coach));
        }
    }

    private AdminTrainDto.TrainSummary toTrainSummary(Train t) {
        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(t);
        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(t);
        List<TrainSchedule> schedules = trainScheduleRepository.findByTrain(t);
        long activeSchedules = schedules.stream().filter(s -> s.getStatus() == TrainStatus.ACTIVE).count();
        int totalSeats = coaches.stream().mapToInt(Coach::getTotalSeats).sum();

        return AdminTrainDto.TrainSummary.builder()
                .id(t.getId())
                .trainNumber(t.getTrainNumber())
                .trainName(t.getTrainName())
                .trainType(t.getTrainType())
                .status(t.getStatus())
                .sourceStation(toStationDto(t.getSourceStation()))
                .destinationStation(toStationDto(t.getDestinationStation()))
                .departureTime(t.getDepartureTime())
                .arrivalTime(t.getArrivalTime())
                .totalDistanceKm(t.getTotalDistanceKm())
                .runsOnDays(t.getRunsOnDays())
                .routeVersion(t.getRouteVersion())
                .coachVersion(t.getCoachVersion())
                .stopCount(stops.size())
                .coachCount(coaches.size())
                .totalSeats(totalSeats)
                .activeScheduleCount(activeSchedules)
                .hasBookings(bookingRepository.existsByTrainScheduleTrainId(t.getId()))
                .build();
    }

    private AdminTrainDto.TrainDetailResponse toTrainDetail(Train t) {
        List<TrainStop> stops = trainStopRepository.findByTrainOrderByStopNumberAsc(t);
        List<Coach> coaches = coachRepository.findByTrainOrderByCoachNumberAsc(t);
        List<TrainSchedule> schedules = trainScheduleRepository.findByTrain(t).stream()
                .sorted(Comparator.comparing(TrainSchedule::getJourneyDate))
                .toList();

        List<TrainDto.TrainStopDto> stopDtos = stops.stream().map(stop -> TrainDto.TrainStopDto.builder()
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
                .build()).toList();

        List<TrainDto.CoachSummary> coachDtos = coaches.stream().map(c -> TrainDto.CoachSummary.builder()
                .id(c.getId())
                .coachNumber(c.getCoachNumber())
                .coachType(c.getCoachType())
                .totalSeats(c.getTotalSeats())
                .build()).toList();

        List<AdminTrainDto.ScheduleSummary> scheduleDtos = schedules.stream()
                .map(this::toScheduleSummary)
                .toList();

        return AdminTrainDto.TrainDetailResponse.builder()
                .id(t.getId())
                .trainNumber(t.getTrainNumber())
                .trainName(t.getTrainName())
                .trainType(t.getTrainType())
                .status(t.getStatus())
                .sourceStation(toStationDto(t.getSourceStation()))
                .destinationStation(toStationDto(t.getDestinationStation()))
                .departureTime(t.getDepartureTime())
                .arrivalTime(t.getArrivalTime())
                .totalDistanceKm(t.getTotalDistanceKm())
                .runsOnDays(t.getRunsOnDays())
                .routeVersion(t.getRouteVersion())
                .coachVersion(t.getCoachVersion())
                .hasBookings(bookingRepository.existsByTrainScheduleTrainId(t.getId()))
                .stops(stopDtos)
                .coaches(coachDtos)
                .schedules(scheduleDtos)
                .build();
    }

    private AdminTrainDto.ScheduleSummary toScheduleSummary(TrainSchedule s) {
        long available = seatInventoryRepository.countByTrainScheduleAndStatus(s, SeatInventoryStatus.AVAILABLE);
        long booked = seatInventoryRepository.countByTrainScheduleAndStatus(s, SeatInventoryStatus.BOOKED);
        long locked = seatInventoryRepository.countByTrainScheduleAndStatus(s, SeatInventoryStatus.LOCKED);
        return AdminTrainDto.ScheduleSummary.builder()
                .id(s.getId())
                .trainId(s.getTrain().getId())
                .journeyDate(s.getJourneyDate())
                .status(s.getStatus())
                .totalSeats(available + booked + locked)
                .availableSeats(available)
                .bookedSeats(booked)
                .hasBookings(bookingRepository.existsByTrainScheduleId(s.getId()))
                .build();
    }

    private StationDto toStationDto(Station station) {
        return StationDto.builder()
                .id(station.getId())
                .code(station.getCode())
                .name(station.getName())
                .city(station.getCity())
                .state(station.getState())
                .active(Boolean.TRUE.equals(station.getActive()))
                .build();
    }

    private void recordAudit(Long actorUserId, String action, Long entityId, String summary) {
        if (actorUserId == null) {
            return;
        }
        adminAuditLogRepository.save(AdminAuditLog.builder()
                .actorUserId(actorUserId)
                .action(action)
                .entityType("TRAIN")
                .entityId(entityId)
                .summary(summary)
                .build());
    }
}
