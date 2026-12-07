package com.railgo.repository;

import com.railgo.entity.NotificationDeliveryLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NotificationDeliveryLogRepository extends JpaRepository<NotificationDeliveryLog, Long> {
    List<NotificationDeliveryLog> findTop20ByUserIdOrderByCreatedAtDesc(Long userId);
    List<NotificationDeliveryLog> findByOutboxId(Long outboxId);
}
