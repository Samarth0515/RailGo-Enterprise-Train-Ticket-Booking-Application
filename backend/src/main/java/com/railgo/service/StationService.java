package com.railgo.service;

import com.railgo.dto.AdminTrainDto;
import com.railgo.dto.StationDto;
import com.railgo.entity.AdminAuditLog;
import com.railgo.entity.Station;
import com.railgo.entity.TrainStatus;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StationService {

    private final StationRepository stationRepository;
    private final TrainRepository trainRepository;
    private final TrainStopRepository trainStopRepository;
    private final BookingRepository bookingRepository;
    private final AdminAuditLogRepository adminAuditLogRepository;

    @Transactional(readOnly = true)
    public List<StationDto> getAllStations() {
        return stationRepository.findByActiveTrueOrderByCodeAsc().stream()
                .map(s -> mapToDto(s, false))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<StationDto> getAllStationsForAdmin() {
        return stationRepository.findAllByOrderByCodeAsc().stream()
                .map(s -> mapToDto(s, true))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public StationDto getStationById(Long id) {
        Station station = stationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Station not found with id: " + id));
        return mapToDto(station, false);
    }

    @Transactional(readOnly = true)
    public List<StationDto> searchStations(String query) {
        if (query == null || query.trim().isEmpty()) {
            return getAllStations();
        }
        return stationRepository.searchStations(query.trim()).stream()
                .map(s -> mapToDto(s, false))
                .collect(Collectors.toList());
    }

    @Transactional
    public StationDto createStation(StationDto dto) {
        return createStation(dto, null);
    }

    @Transactional
    public StationDto createStation(StationDto dto, Long actorUserId) {
        String normalizedCode = dto.getCode().toUpperCase().trim();
        if (stationRepository.existsByCodeIgnoreCase(normalizedCode)) {
            throw new BadRequestException("Station with code " + normalizedCode + " already exists");
        }

        Station station = Station.builder()
                .code(normalizedCode)
                .name(dto.getName().trim())
                .city(dto.getCity().trim())
                .state(dto.getState().trim())
                .active(dto.getActive() != null ? dto.getActive() : true)
                .build();

        Station saved = stationRepository.save(station);
        recordAudit(actorUserId, "CREATE_STATION", saved.getId(), "Created station " + saved.getCode() + " (" + saved.getName() + ")");
        return mapToDto(saved, true);
    }

    @Transactional
    public StationDto updateStation(Long id, StationDto dto) {
        AdminTrainDto.PatchStationRequest patch = AdminTrainDto.PatchStationRequest.builder()
                .code(dto.getCode())
                .name(dto.getName())
                .city(dto.getCity())
                .state(dto.getState())
                .active(dto.getActive())
                .build();
        return patchStation(id, patch, null);
    }

    @Transactional
    public StationDto patchStation(Long id, AdminTrainDto.PatchStationRequest req, Long actorUserId) {
        Station station = stationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Station not found with id: " + id));

        if (StringUtils.hasText(req.getCode())) {
            String normalizedCode = req.getCode().toUpperCase().trim();
            if (stationRepository.existsByCodeIgnoreCaseAndIdNot(normalizedCode, id)) {
                throw new BadRequestException("Station code " + normalizedCode + " is already taken");
            }
            station.setCode(normalizedCode);
        }
        if (StringUtils.hasText(req.getName())) {
            station.setName(req.getName().trim());
        }
        if (StringUtils.hasText(req.getCity())) {
            station.setCity(req.getCity().trim());
        }
        if (StringUtils.hasText(req.getState())) {
            station.setState(req.getState().trim());
        }
        if (req.getActive() != null && !req.getActive().equals(station.getActive())) {
            if (!req.getActive()) {
                long activeOrDraftRefs = trainStopRepository.countTrainsByStationAndStatusIn(
                        id, List.of(TrainStatus.ACTIVE, TrainStatus.DRAFT));
                if (activeOrDraftRefs > 0) {
                    throw new BadRequestException("Cannot deactivate station " + station.getCode()
                            + " while referenced by " + activeOrDraftRefs + " active or draft train(s)");
                }
            }
            station.setActive(req.getActive());
        }

        Station saved = stationRepository.save(station);
        recordAudit(actorUserId, "UPDATE_STATION", saved.getId(),
                "Updated station " + saved.getCode() + " (active=" + saved.getActive() + ")");
        return mapToDto(saved, true);
    }

    @Transactional
    public void deleteStation(Long id) {
        Station station = stationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Station not found with id: " + id));

        long stopRefs = trainStopRepository.countDistinctTrainsByStationId(id);
        long trainEndpointRefs = trainRepository.countReferencingStation(id);
        long bookingRefs = bookingRepository.countByStationId(id);

        if (stopRefs > 0 || trainEndpointRefs > 0 || bookingRefs > 0) {
            throw new BadRequestException("Station " + station.getCode()
                    + " is referenced by existing trains or bookings and cannot be hard-deleted. Deactivate it instead.");
        }

        stationRepository.delete(station);
    }

    private void recordAudit(Long actorUserId, String action, Long entityId, String summary) {
        if (actorUserId == null) {
            return;
        }
        adminAuditLogRepository.save(AdminAuditLog.builder()
                .actorUserId(actorUserId)
                .action(action)
                .entityType("STATION")
                .entityId(entityId)
                .summary(summary)
                .build());
    }

    private StationDto mapToDto(Station station, boolean includeRefCount) {
        Long refCount = includeRefCount ? trainStopRepository.countDistinctTrainsByStationId(station.getId()) : null;
        return StationDto.builder()
                .id(station.getId())
                .code(station.getCode())
                .name(station.getName())
                .city(station.getCity())
                .state(station.getState())
                .active(Boolean.TRUE.equals(station.getActive()))
                .referencedTrainCount(refCount)
                .build();
    }
}
