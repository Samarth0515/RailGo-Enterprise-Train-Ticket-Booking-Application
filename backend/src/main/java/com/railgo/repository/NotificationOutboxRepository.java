package com.railgo.repository;

import com.railgo.entity.DeliveryStatus;
import com.railgo.entity.NotificationOutbox;
import com.railgo.entity.OutboxStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface NotificationOutboxRepository extends JpaRepository<NotificationOutbox, Long> {
    List<NotificationOutbox> findByStatusOrderByCreatedAtAsc(OutboxStatus status);

    @Query("""
            SELECT n FROM NotificationOutbox n
            WHERE (n.emailStatus = :pending OR n.smsStatus = :pending)
              AND (n.nextRetryAt IS NULL OR n.nextRetryAt <= :now)
            ORDER BY n.createdAt ASC
            """)
    List<NotificationOutbox> findExternalPendingDue(@Param("pending") DeliveryStatus pending,
                                                    @Param("now") Instant now);
}
