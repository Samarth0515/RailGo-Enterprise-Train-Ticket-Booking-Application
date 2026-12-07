package com.railgo.service;

import com.railgo.entity.DeliveryChannel;
import com.railgo.entity.DeliveryStatus;
import com.railgo.entity.NotificationDeliveryLog;
import com.railgo.entity.User;
import com.railgo.repository.NotificationDeliveryLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Opt-in Email & SMS delivery adapter supporting sandbox logging and local/staging SMTP mail catcher.
 * Never transmits externally unless server configuration enables the channel AND user consent/request exists.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ExternalNotificationService {

    public record SandboxMessage(
            Long userId,
            DeliveryChannel channel,
            String category,
            String recipient,
            String subject,
            String body,
            LocalDateTime createdAt
    ) {}

    private final NotificationDeliveryLogRepository deliveryLogRepository;
    private final CopyOnWriteArrayList<SandboxMessage> sandboxMessages = new CopyOnWriteArrayList<>();

    @Value("${app.notifications.email.enabled:false}")
    private boolean emailEnabled;

    @Value("${app.notifications.email.mode:sandbox}")
    private String emailMode;

    @Value("${app.notifications.email.from:no-reply@railgo.local}")
    private String emailFrom;

    @Value("${app.notifications.email.smtp-host:}")
    private String smtpHost;

    @Value("${app.notifications.email.smtp-port:587}")
    private int smtpPort;

    @Value("${app.notifications.email.smtp-username:}")
    private String smtpUsername;

    @Value("${app.notifications.email.smtp-password:}")
    private String smtpPassword;

    @Value("${app.notifications.sms.enabled:false}")
    private boolean smsEnabled;

    @Value("${app.notifications.sms.mode:sandbox}")
    private String smsMode;

    public boolean isEmailDeliveryAllowed(User user, boolean explicitAccountRequest) {
        if (!emailEnabled) {
            return false;
        }
        return explicitAccountRequest || Boolean.TRUE.equals(user.getNotifyEmailOptIn());
    }

    public boolean isSmsDeliveryAllowed(User user) {
        return smsEnabled && Boolean.TRUE.equals(user.getNotifySmsOptIn());
    }

    public DeliveryStatus dispatchBookingEmail(User user, Long outboxId, String category, String subject, String body) {
        if (!isEmailDeliveryAllowed(user, false)) {
            recordLog(user.getId(), outboxId, DeliveryChannel.EMAIL, category, maskEmail(user.getEmail()),
                    subject, "Opt-in or email channel disabled", resolvedEmailMode(), DeliveryStatus.SKIPPED, 0, null);
            return DeliveryStatus.SKIPPED;
        }
        return sendEmailInternal(user, outboxId, category, subject, body, false);
    }

    public DeliveryStatus dispatchBookingSms(User user, Long outboxId, String category, String body) {
        if (!isSmsDeliveryAllowed(user)) {
            recordLog(user.getId(), outboxId, DeliveryChannel.SMS, category, maskMobile(user.getMobile()),
                    null, "Opt-in or SMS channel disabled", resolvedSmsMode(), DeliveryStatus.SKIPPED, 0, null);
            return DeliveryStatus.SKIPPED;
        }
        return sendSmsInternal(user, outboxId, category, body);
    }

    public DeliveryStatus dispatchSecurityEmail(User user, String category, String subject, String body) {
        if (!isEmailDeliveryAllowed(user, true)) {
            recordLog(user.getId(), null, DeliveryChannel.EMAIL, category, maskEmail(user.getEmail()),
                    subject, "Email channel disabled; token stored safely in database", "DISABLED", DeliveryStatus.SKIPPED, 0, null);
            return DeliveryStatus.SKIPPED;
        }
        return sendEmailInternal(user, null, category, subject, body, true);
    }

    protected DeliveryStatus sendEmailInternal(
            User user,
            Long outboxId,
            String category,
            String subject,
            String body,
            boolean containsSecretActionLink) {
        String mode = resolvedEmailMode();
        String safePreview = containsSecretActionLink
                ? "Account security email dispatched via " + mode + " (action token redacted)"
                : truncate(body, 480);
        try {
            if ("smtp".equalsIgnoreCase(mode) && StringUtils.hasText(smtpHost)) {
                sendViaSmtp(user.getEmail(), subject, body);
            } else {
                sandboxMessages.add(new SandboxMessage(
                        user.getId(),
                        DeliveryChannel.EMAIL,
                        category,
                        user.getEmail(),
                        subject,
                        body,
                        LocalDateTime.now()
                ));
                if (sandboxMessages.size() > 100) {
                    sandboxMessages.remove(0);
                }
            }
            recordLog(user.getId(), outboxId, DeliveryChannel.EMAIL, category, maskEmail(user.getEmail()),
                    subject, safePreview, mode.toUpperCase(), DeliveryStatus.SENT, 1, null);
            return DeliveryStatus.SENT;
        } catch (Exception ex) {
            log.warn("Email delivery failed userId={} category={} err={}", user.getId(), category, ex.getMessage());
            recordLog(user.getId(), outboxId, DeliveryChannel.EMAIL, category, maskEmail(user.getEmail()),
                    subject, safePreview, mode.toUpperCase(), DeliveryStatus.FAILED, 1, truncate(ex.getMessage(), 450));
            return DeliveryStatus.FAILED;
        }
    }

    protected DeliveryStatus sendSmsInternal(User user, Long outboxId, String category, String body) {
        String mode = resolvedSmsMode();
        try {
            if ("sandbox".equalsIgnoreCase(mode)) {
                sandboxMessages.add(new SandboxMessage(
                        user.getId(),
                        DeliveryChannel.SMS,
                        category,
                        user.getMobile(),
                        null,
                        body,
                        LocalDateTime.now()
                ));
                if (sandboxMessages.size() > 100) {
                    sandboxMessages.remove(0);
                }
            }
            recordLog(user.getId(), outboxId, DeliveryChannel.SMS, category, maskMobile(user.getMobile()),
                    null, truncate(body, 480), mode.toUpperCase(), DeliveryStatus.SENT, 1, null);
            return DeliveryStatus.SENT;
        } catch (Exception ex) {
            log.warn("SMS delivery failed userId={} category={} err={}", user.getId(), category, ex.getMessage());
            recordLog(user.getId(), outboxId, DeliveryChannel.SMS, category, maskMobile(user.getMobile()),
                    null, truncate(body, 480), mode.toUpperCase(), DeliveryStatus.FAILED, 1, truncate(ex.getMessage(), 450));
            return DeliveryStatus.FAILED;
        }
    }

    protected void sendViaSmtp(String to, String subject, String body) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(smtpHost);
        sender.setPort(smtpPort);
        if (StringUtils.hasText(smtpUsername)) {
            sender.setUsername(smtpUsername);
            sender.setPassword(smtpPassword);
        }
        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", String.valueOf(StringUtils.hasText(smtpUsername)));
        props.put("mail.smtp.starttls.enable", String.valueOf(smtpPort == 587));
        props.put("mail.smtp.connectiontimeout", "3000");
        props.put("mail.smtp.timeout", "3000");

        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(emailFrom);
        msg.setTo(to);
        msg.setSubject(subject);
        msg.setText(body);
        sender.send(msg);
    }

    public List<SandboxMessage> getSandboxMessagesSnapshot() {
        return List.copyOf(sandboxMessages);
    }

    public void clearSandboxMessages() {
        sandboxMessages.clear();
    }

    private void recordLog(
            Long userId,
            Long outboxId,
            DeliveryChannel channel,
            String category,
            String recipientMasked,
            String subject,
            String bodyPreview,
            String providerMode,
            DeliveryStatus status,
            int attempts,
            String lastError) {
        LocalDateTime now = LocalDateTime.now();
        deliveryLogRepository.save(NotificationDeliveryLog.builder()
                .userId(userId)
                .outboxId(outboxId)
                .channel(channel)
                .category(category)
                .recipientMasked(recipientMasked)
                .subject(truncate(subject, 250))
                .bodyPreview(truncate(bodyPreview, 490))
                .providerMode(providerMode)
                .status(status)
                .attempts(attempts)
                .lastError(lastError)
                .createdAt(now)
                .deliveredAt(status == DeliveryStatus.SENT ? now : null)
                .build());
    }

    private String resolvedEmailMode() {
        if ("smtp".equalsIgnoreCase(emailMode) && StringUtils.hasText(smtpHost)) {
            return "smtp";
        }
        return "sandbox";
    }

    private String resolvedSmsMode() {
        return StringUtils.hasText(smsMode) ? smsMode : "sandbox";
    }

    public static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "***";
        String[] parts = email.split("@", 2);
        String local = parts[0];
        String prefix = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return prefix + "***@" + parts[1];
    }

    public static String maskMobile(String mobile) {
        if (mobile == null || mobile.length() < 4) return "******";
        return "******" + mobile.substring(mobile.length() - 4);
    }

    private String truncate(String val, int max) {
        if (val == null) return null;
        return val.length() <= max ? val : val.substring(0, max);
    }
}
