package com.railgo.repository;

import com.railgo.entity.Train;
import com.railgo.entity.TrainStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface TrainRepository extends JpaRepository<Train, Long> {
    Optional<Train> findByTrainNumber(String trainNumber);
    boolean existsByTrainNumber(String trainNumber);
    boolean existsByTrainNumberIgnoreCase(String trainNumber);
    boolean existsByTrainNumberIgnoreCaseAndIdNot(String trainNumber, Long id);
    List<Train> findByStatus(TrainStatus status);
    long countByStatus(TrainStatus status);

    @Query("SELECT COUNT(t) FROM Train t WHERE t.sourceStation.id = :stationId OR t.destinationStation.id = :stationId")
    long countReferencingStation(@Param("stationId") Long stationId);
}
