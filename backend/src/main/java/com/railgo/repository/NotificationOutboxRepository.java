package com.railgo.repository;

import com.railgo.entity.NotificationOutbox;
import com.railgo.entity.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, Long> {
    List<NotificationOutbox> findByStatusOrderByCreatedAtAsc(OutboxStatus status);
}
