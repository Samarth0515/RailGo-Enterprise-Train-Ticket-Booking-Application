package com.railgo.repository;

import com.railgo.entity.CoachType;
import com.railgo.entity.QuotaCode;
import com.railgo.entity.QuotaConfig;
import com.railgo.entity.TrainSchedule;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface QuotaConfigRepository extends JpaRepository<QuotaConfig, Long> {

    List<QuotaConfig> findByTrainSchedule(TrainSchedule trainSchedule);

    List<QuotaConfig> findByTrainScheduleAndCoachType(TrainSchedule trainSchedule, CoachType coachType);

    Optional<QuotaConfig> findByTrainScheduleAndCoachTypeAndQuotaCode(
            TrainSchedule trainSchedule, CoachType coachType, QuotaCode quotaCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT qc FROM QuotaConfig qc WHERE qc.trainSchedule = :schedule AND qc.coachType = :coachType AND qc.quotaCode = :quotaCode")
    Optional<QuotaConfig> findWithLockByScheduleAndClassAndQuota(
            @Param("schedule") TrainSchedule schedule,
            @Param("coachType") CoachType coachType,
            @Param("quotaCode") QuotaCode quotaCode);
}
