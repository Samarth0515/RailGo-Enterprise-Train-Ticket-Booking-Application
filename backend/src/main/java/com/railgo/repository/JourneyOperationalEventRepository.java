package com.railgo.repository;

import com.railgo.entity.JourneyOperationalEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface JourneyOperationalEventRepository extends JpaRepository<JourneyOperationalEvent, Long> {
    List<JourneyOperationalEvent> findByTrainScheduleIdOrderByCreatedAtDesc(Long trainScheduleId);
}
