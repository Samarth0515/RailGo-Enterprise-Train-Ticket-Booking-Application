package com.railgo.service;

import com.railgo.entity.*;
import com.railgo.repository.NotificationOutboxRepository;
import com.railgo.repository.NotificationRepository;
import com.railgo.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

/**
 * Durable transactional notification outbox with post-commit delivery and retry sweep.
 */
@Service
@Slf4j
public class NotificationOutboxService {

    private final NotificationOutboxRepository notificationOutboxRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final RailwayTimeSupport railwayTimeSupport;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate requiresNewTx;

    public record OutboxCreatedEvent(Long outboxId) {}

    public NotificationOutboxService(
            NotificationOutboxRepository notificationOutboxRepository,
            NotificationRepository notificationRepository,
            UserRepository userRepository,
            RailwayTimeSupport railwayTimeSupport,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager) {
        this.notificationOutboxRepository = notificationOutboxRepository;
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.railwayTimeSupport = railwayTimeSupport;
        this.eventPublisher = eventPublisher;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public NotificationOutbox enqueue(
            User user,
            Booking booking,
            NotificationType type,
            String title,
            String message) {
        NotificationOutbox outbox = notificationOutboxRepository.save(NotificationOutbox.builder()
                .userId(user.getId())
                .bookingId(booking.getId())
                .notificationType(type)
                .title(title)
                .message(message)
                .status(OutboxStatus.PENDING)
                .attempts(0)
                .createdAt(railwayTimeSupport.nowInstant())
                .build());
        eventPublisher.publishEvent(new OutboxCreatedEvent(outbox.getId()));
        return outbox;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOutboxCommitted(OutboxCreatedEvent event) {
        dispatchById(event.outboxId());
    }

    public void dispatchById(Long outboxId) {
        requiresNewTx.executeWithoutResult(status -> {
            NotificationOutbox outbox = notificationOutboxRepository.findById(outboxId).orElse(null);
            if (outbox == null || outbox.getStatus() == OutboxStatus.DISPATCHED) {
                return;
            }
            try {
                User user = userRepository.findById(outbox.getUserId()).orElse(null);
                if (user == null) {
                    outbox.setStatus(OutboxStatus.FAILED);
                    outbox.setAttempts(outbox.getAttempts() + 1);
                    notificationOutboxRepository.save(outbox);
                    return;
                }
                notificationRepository.save(Notification.builder()
                        .user(user)
                        .title(outbox.getTitle())
                        .message(outbox.getMessage())
                        .type(outbox.getNotificationType())
                        .isRead(false)
                        .build());
                outbox.setStatus(OutboxStatus.DISPATCHED);
                outbox.setAttempts(outbox.getAttempts() + 1);
                outbox.setDispatchedAt(railwayTimeSupport.nowInstant());
                notificationOutboxRepository.save(outbox);
            } catch (Exception ex) {
                log.warn("Outbox delivery attempt failed for id={}: {}", outboxId, ex.getMessage());
                outbox.setAttempts(outbox.getAttempts() + 1);
                if (outbox.getAttempts() >= 5) {
                    outbox.setStatus(OutboxStatus.FAILED);
                }
                notificationOutboxRepository.save(outbox);
            }
        });
    }

    public int dispatchPendingBatch() {
        List<NotificationOutbox> pending = notificationOutboxRepository.findByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);
        int dispatched = 0;
        for (NotificationOutbox entry : pending) {
            dispatchById(entry.getId());
            dispatched++;
        }
        return dispatched;
    }
}
