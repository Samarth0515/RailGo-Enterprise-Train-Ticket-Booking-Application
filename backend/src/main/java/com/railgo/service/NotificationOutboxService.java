package com.railgo.service;

import com.railgo.entity.*;
import com.railgo.repository.NotificationOutboxRepository;
import com.railgo.repository.NotificationRepository;
import com.railgo.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Durable transactional notification outbox with post-commit delivery,
 * opt-in email/SMS dispatch, and exponential-backoff retries.
 */
@Service
@Slf4j
public class NotificationOutboxService {

    private static final int MAX_ATTEMPTS = 5;

    private final NotificationOutboxRepository notificationOutboxRepository;
    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final ExternalNotificationService externalNotificationService;
    private final RailwayTimeSupport railwayTimeSupport;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate requiresNewTx;

    public record OutboxCreatedEvent(Long outboxId) {}

    public NotificationOutboxService(
            NotificationOutboxRepository notificationOutboxRepository,
            NotificationRepository notificationRepository,
            UserRepository userRepository,
            ExternalNotificationService externalNotificationService,
            RailwayTimeSupport railwayTimeSupport,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager) {
        this.notificationOutboxRepository = notificationOutboxRepository;
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.externalNotificationService = externalNotificationService;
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
        DeliveryStatus initialEmail = externalNotificationService.isEmailDeliveryAllowed(user, false)
                ? DeliveryStatus.PENDING : DeliveryStatus.SKIPPED;
        DeliveryStatus initialSms = externalNotificationService.isSmsDeliveryAllowed(user)
                ? DeliveryStatus.PENDING : DeliveryStatus.SKIPPED;

        NotificationOutbox outbox = notificationOutboxRepository.save(NotificationOutbox.builder()
                .userId(user.getId())
                .bookingId(booking.getId())
                .notificationType(type)
                .title(title)
                .message(message)
                .status(OutboxStatus.PENDING)
                .attempts(0)
                .emailStatus(initialEmail)
                .smsStatus(initialSms)
                .externalAttempts(0)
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
            if (outbox == null) {
                return;
            }
            User user = userRepository.findById(outbox.getUserId()).orElse(null);
            if (user == null) {
                outbox.setStatus(OutboxStatus.FAILED);
                outbox.setEmailStatus(DeliveryStatus.FAILED);
                outbox.setSmsStatus(DeliveryStatus.FAILED);
                outbox.setAttempts(outbox.getAttempts() + 1);
                notificationOutboxRepository.save(outbox);
                return;
            }

            if (outbox.getStatus() != OutboxStatus.DISPATCHED) {
                try {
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
                } catch (Exception ex) {
                    log.warn("In-app outbox delivery attempt failed for id={}: {}", outboxId, ex.getMessage());
                    outbox.setAttempts(outbox.getAttempts() + 1);
                    if (outbox.getAttempts() >= MAX_ATTEMPTS) {
                        outbox.setStatus(OutboxStatus.FAILED);
                    }
                    notificationOutboxRepository.save(outbox);
                    return;
                }
            }

            dispatchExternalChannels(outbox, user);
            notificationOutboxRepository.save(outbox);
        });
    }

    private void dispatchExternalChannels(NotificationOutbox outbox, User user) {
        boolean anyFailed = false;
        StringBuilder errBuf = new StringBuilder();
        boolean attemptedExternal = false;

        if (outbox.getEmailStatus() == DeliveryStatus.PENDING) {
            if (!externalNotificationService.isEmailDeliveryAllowed(user, false)) {
                outbox.setEmailStatus(DeliveryStatus.SKIPPED);
            } else {
                attemptedExternal = true;
                DeliveryStatus res = externalNotificationService.dispatchBookingEmail(
                        user,
                        outbox.getId(),
                        outbox.getNotificationType().name(),
                        outbox.getTitle(),
                        outbox.getMessage()
                );
                if (res == DeliveryStatus.FAILED) {
                    anyFailed = true;
                    errBuf.append("EMAIL_FAILED ");
                } else {
                    outbox.setEmailStatus(res);
                }
            }
        }

        if (outbox.getSmsStatus() == DeliveryStatus.PENDING) {
            if (!externalNotificationService.isSmsDeliveryAllowed(user)) {
                outbox.setSmsStatus(DeliveryStatus.SKIPPED);
            } else {
                attemptedExternal = true;
                DeliveryStatus res = externalNotificationService.dispatchBookingSms(
                        user,
                        outbox.getId(),
                        outbox.getNotificationType().name(),
                        outbox.getTitle() + " - " + outbox.getMessage()
                );
                if (res == DeliveryStatus.FAILED) {
                    anyFailed = true;
                    errBuf.append("SMS_FAILED");
                } else {
                    outbox.setSmsStatus(res);
                }
            }
        }

        if (attemptedExternal) {
            int nextAttempt = outbox.getExternalAttempts() + 1;
            outbox.setExternalAttempts(nextAttempt);
            if (anyFailed) {
                outbox.setLastError(errBuf.toString().trim());
                if (nextAttempt >= MAX_ATTEMPTS) {
                    if (outbox.getEmailStatus() == DeliveryStatus.PENDING) outbox.setEmailStatus(DeliveryStatus.FAILED);
                    if (outbox.getSmsStatus() == DeliveryStatus.PENDING) outbox.setSmsStatus(DeliveryStatus.FAILED);
                    outbox.setNextRetryAt(null);
                } else {
                    long backoffSeconds = 15L * (1L << Math.min(nextAttempt - 1, 4));
                    outbox.setNextRetryAt(railwayTimeSupport.nowInstant().plusSeconds(backoffSeconds));
                }
            } else {
                outbox.setNextRetryAt(null);
                outbox.setLastError(null);
            }
        }
    }

    @Scheduled(fixedDelay = 60000L, initialDelay = 30000L)
    public int dispatchPendingBatch() {
        List<NotificationOutbox> pendingInApp = notificationOutboxRepository.findByStatusOrderByCreatedAtAsc(OutboxStatus.PENDING);
        int processed = 0;
        for (NotificationOutbox entry : pendingInApp) {
            dispatchById(entry.getId());
            processed++;
        }
        Instant now = railwayTimeSupport.nowInstant();
        List<NotificationOutbox> dueExternal = notificationOutboxRepository.findExternalPendingDue(DeliveryStatus.PENDING, now);
        for (NotificationOutbox entry : dueExternal) {
            dispatchById(entry.getId());
            processed++;
        }
        return processed;
    }
}
