package com.railgo.repository;

import com.railgo.entity.SavedTraveler;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SavedTravelerRepository extends JpaRepository<SavedTraveler, Long> {
    List<SavedTraveler> findByUserIdOrderByCreatedAtDesc(Long userId);
    Optional<SavedTraveler> findByIdAndUserId(Long id, Long userId);
}
