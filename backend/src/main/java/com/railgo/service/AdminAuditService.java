package com.railgo.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.railgo.dto.AdminDto;
import com.railgo.entity.AdminAuditLog;
import com.railgo.entity.User;
import com.railgo.repository.AdminAuditLogRepository;
import com.railgo.repository.UserRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminAuditService {

    private static final Set<String> SENSITIVE_KEYS = Set.of(
            "password", "passwordhash", "token", "secret", "refresh",
            "authorization", "signature", "webhook", "providerpaymentid"
    );

    private final AdminAuditLogRepository adminAuditLogRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public AdminAuditLog recordAudit(
            Long actorUserId,
            String action,
            String entityType,
            Long entityId,
            String summary) {
        return recordAudit(actorUserId, action, entityType, entityId, summary, null, null, null, null);
    }

    @Transactional
    public AdminAuditLog recordAudit(
            Long actorUserId,
            String action,
            String entityType,
            Long entityId,
            String summary,
            String reason,
            Map<String, Object> beforeState,
            Map<String, Object> afterState,
            String correlationId) {

        long safeActorId = actorUserId != null ? actorUserId : 1L;
        String actorEmail = userRepository.findById(safeActorId)
                .map(User::getEmail)
                .orElse("system#" + safeActorId);

        String effectiveCorrelation = StringUtils.hasText(correlationId)
                ? correlationId.trim()
                : "CORR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();

        String redactedDiff = buildRedactedDiff(beforeState, afterState);

        AdminAuditLog entry = AdminAuditLog.builder()
                .actorUserId(safeActorId)
                .actorEmail(truncate(actorEmail, 255))
                .action(truncate(action, 80))
                .entityType(truncate(entityType, 40))
                .entityId(entityId != null ? entityId : 0L)
                .summary(truncate(summary, 500))
                .reason(StringUtils.hasText(reason) ? truncate(reason.trim(), 500) : null)
                .redactedDiff(redactedDiff)
                .correlationId(truncate(effectiveCorrelation, 64))
                .createdAt(LocalDateTime.now())
                .build();

        return adminAuditLogRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public AdminDto.AuditLogPageResponse queryAuditLogs(
            String action,
            String entityType,
            Long actorUserId,
            String query,
            LocalDate from,
            LocalDate to,
            int page,
            int size) {

        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);

        Specification<AdminAuditLog> spec = (root, cq, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(action)) {
                predicates.add(cb.equal(cb.upper(root.get("action")), action.trim().toUpperCase()));
            }
            if (StringUtils.hasText(entityType)) {
                predicates.add(cb.equal(cb.upper(root.get("entityType")), entityType.trim().toUpperCase()));
            }
            if (actorUserId != null) {
                predicates.add(cb.equal(root.get("actorUserId"), actorUserId));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from.atStartOfDay()));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to.atTime(LocalTime.MAX)));
            }
            if (StringUtils.hasText(query)) {
                String pattern = "%" + query.trim().toLowerCase() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("summary")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("reason"), "")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("actorEmail"), "")), pattern),
                        cb.like(cb.lower(cb.coalesce(root.get("correlationId"), "")), pattern),
                        cb.like(cb.lower(root.get("action")), pattern)
                ));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<AdminAuditLog> result = adminAuditLogRepository.findAll(
                spec,
                PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt", "id"))
        );

        List<AdminDto.AuditLogEntry> items = result.getContent().stream()
                .map(a -> AdminDto.AuditLogEntry.builder()
                        .id(a.getId())
                        .actorUserId(a.getActorUserId())
                        .actorEmail(a.getActorEmail())
                        .action(a.getAction())
                        .entityType(a.getEntityType())
                        .entityId(a.getEntityId())
                        .summary(a.getSummary())
                        .reason(a.getReason())
                        .redactedDiff(a.getRedactedDiff())
                        .correlationId(a.getCorrelationId())
                        .createdAt(a.getCreatedAt())
                        .build())
                .toList();

        return AdminDto.AuditLogPageResponse.builder()
                .logs(items)
                .page(result.getNumber())
                .size(result.getSize())
                .totalElements(result.getTotalElements())
                .totalPages(Math.max(1, result.getTotalPages()))
                .build();
    }

    private String buildRedactedDiff(Map<String, Object> beforeState, Map<String, Object> afterState) {
        if ((beforeState == null || beforeState.isEmpty()) && (afterState == null || afterState.isEmpty())) {
            return null;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        if (beforeState != null && !beforeState.isEmpty()) {
            payload.put("before", redactMap(beforeState));
        }
        if (afterState != null && !afterState.isEmpty()) {
            payload.put("after", redactMap(afterState));
        }
        try {
            return truncate(objectMapper.writeValueAsString(payload), 4000);
        } catch (Exception ex) {
            return truncate(payload.toString(), 4000);
        }
    }

    private Map<String, Object> redactMap(Map<String, Object> input) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : input.entrySet()) {
            String key = e.getKey();
            String lower = key == null ? "" : key.toLowerCase();
            boolean isSensitive = SENSITIVE_KEYS.stream().anyMatch(lower::contains);
            if (isSensitive) {
                out.put(key, "[REDACTED]");
            } else if ("email".equals(lower) && e.getValue() instanceof String email) {
                out.put(key, maskEmail(email));
            } else if ("mobile".equals(lower) && e.getValue() instanceof String mobile) {
                out.put(key, maskMobile(mobile));
            } else {
                out.put(key, e.getValue());
            }
        }
        return out;
    }

    public static String maskEmail(String email) {
        if (!StringUtils.hasText(email) || !email.contains("@")) return "***";
        String[] parts = email.split("@", 2);
        String local = parts[0];
        String maskedLocal = local.length() <= 2 ? local.charAt(0) + "***" : local.substring(0, 2) + "***";
        return maskedLocal + "@" + parts[1];
    }

    public static String maskMobile(String mobile) {
        if (!StringUtils.hasText(mobile) || mobile.length() < 4) return "******";
        return "******" + mobile.substring(mobile.length() - 4);
    }

    public static String maskName(String fullName) {
        if (!StringUtils.hasText(fullName)) return "***";
        String[] tokens = fullName.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            String t = tokens[i];
            if (i > 0) sb.append(' ');
            if (t.length() <= 1) {
                sb.append(t).append('*');
            } else {
                sb.append(t.charAt(0)).append("***");
            }
        }
        return sb.toString();
    }

    private String truncate(String val, int maxLen) {
        if (val == null) return null;
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }
}
