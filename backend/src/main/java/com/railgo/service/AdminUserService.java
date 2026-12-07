package com.railgo.service;

import com.railgo.dto.AdminDto;
import com.railgo.entity.Role;
import com.railgo.entity.User;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ConflictException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.BookingRepository;
import com.railgo.repository.RefreshSessionRepository;
import com.railgo.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminUserService {

    private final UserRepository userRepository;
    private final BookingRepository bookingRepository;
    private final RefreshSessionRepository refreshSessionRepository;
    private final AdminAuditService adminAuditService;

    @Transactional(readOnly = true)
    public List<AdminDto.AdminUserSummary> listUsers(String query, Role roleFilter, Boolean enabledFilter) {
        Map<Long, long[]> bookingStats = loadUserBookingStats();
        String normQ = query == null ? "" : query.trim().toLowerCase();

        return userRepository.findAll().stream()
                .filter(u -> roleFilter == null || u.getRole() == roleFilter)
                .filter(u -> enabledFilter == null || Objects.equals(Boolean.TRUE.equals(u.getEnabled()), enabledFilter))
                .filter(u -> normQ.isEmpty()
                        || u.getName().toLowerCase().contains(normQ)
                        || u.getEmail().toLowerCase().contains(normQ)
                        || (u.getMobile() != null && u.getMobile().contains(normQ)))
                .sorted(Comparator.comparing(User::getId))
                .map(u -> toSummary(u, bookingStats.getOrDefault(u.getId(), new long[]{0L, 0L})))
                .toList();
    }

    @Transactional
    public AdminDto.AdminUserActionResponse updateUserStatus(
            Long targetUserId,
            AdminDto.UpdateUserStatusRequest req,
            Long actorUserId) {

        User target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + targetUserId));

        boolean nextEnabled = Boolean.TRUE.equals(req.getEnabled());
        boolean prevEnabled = Boolean.TRUE.equals(target.getEnabled());
        String reason = req.getReason().trim();

        if (!nextEnabled && Objects.equals(target.getId(), actorUserId)) {
            throw new BadRequestException("Self-lockout protection: you cannot disable your own administrator account");
        }
        if (!nextEnabled && target.getRole() == Role.ROLE_ADMIN && prevEnabled) {
            long enabledAdmins = userRepository.countByRoleAndEnabledTrue(Role.ROLE_ADMIN);
            if (enabledAdmins <= 1) {
                throw new ConflictException("Last-admin protection: cannot disable the only active administrator account");
            }
        }

        Map<String, Object> beforeState = Map.of(
                "enabled", prevEnabled,
                "role", target.getRole().name(),
                "email", target.getEmail()
        );

        target.setEnabled(nextEnabled);
        if (!nextEnabled) {
            target.setTokenVersion((target.getTokenVersion() != null ? target.getTokenVersion() : 0L) + 1L);
            refreshSessionRepository.revokeAllForUser(target.getId(), LocalDateTime.now(), "ADMIN_DISABLED");
        }
        User saved = userRepository.save(target);

        Map<String, Object> afterState = Map.of(
                "enabled", nextEnabled,
                "role", saved.getRole().name(),
                "email", saved.getEmail(),
                "sessionsRevoked", !nextEnabled
        );

        String corrId = "CORR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        adminAuditService.recordAudit(
                actorUserId,
                nextEnabled ? "ENABLE_USER" : "DISABLE_USER",
                "USER",
                saved.getId(),
                (nextEnabled ? "Re-enabled" : "Disabled") + " user #" + saved.getId() + " (" + AdminAuditService.maskEmail(saved.getEmail()) + ")",
                reason,
                beforeState,
                afterState,
                corrId
        );

        Map<Long, long[]> stats = loadUserBookingStats();
        long[] counts = stats.getOrDefault(saved.getId(), new long[]{0L, 0L});
        String advisory = null;
        if (!nextEnabled && counts[1] > 0) {
            advisory = "Account disabled and active tokens revoked. " + counts[1]
                    + " existing confirmed booking(s) are preserved in booking records.";
        } else if (!nextEnabled) {
            advisory = "Account disabled and all active sessions revoked.";
        } else {
            advisory = "Account reactivated.";
        }

        return AdminDto.AdminUserActionResponse.builder()
                .user(toSummary(saved, counts))
                .correlationId(corrId)
                .existingBookingsPreserved(counts[1] > 0)
                .advisoryMessage(advisory)
                .build();
    }

    @Transactional
    public AdminDto.AdminUserActionResponse updateUserRole(
            Long targetUserId,
            AdminDto.UpdateUserRoleRequest req,
            Long actorUserId) {

        User target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + targetUserId));

        Role nextRole = req.getRole();
        Role prevRole = target.getRole();
        String reason = req.getReason().trim();

        if (Objects.equals(target.getId(), actorUserId) && nextRole != prevRole) {
            throw new BadRequestException("Self-lockout protection: you cannot change your own role");
        }
        if (prevRole == Role.ROLE_ADMIN && nextRole != Role.ROLE_ADMIN && Boolean.TRUE.equals(target.getEnabled())) {
            long enabledAdmins = userRepository.countByRoleAndEnabledTrue(Role.ROLE_ADMIN);
            if (enabledAdmins <= 1) {
                throw new ConflictException("Last-admin protection: cannot demote the only active administrator account");
            }
        }

        Map<String, Object> beforeState = Map.of("role", prevRole.name(), "email", target.getEmail());
        target.setRole(nextRole);
        target.setTokenVersion((target.getTokenVersion() != null ? target.getTokenVersion() : 0L) + 1L);
        User saved = userRepository.save(target);

        Map<String, Object> afterState = Map.of("role", nextRole.name(), "email", saved.getEmail());
        String corrId = "CORR-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        adminAuditService.recordAudit(
                actorUserId,
                "CHANGE_USER_ROLE",
                "USER",
                saved.getId(),
                "Changed role for user #" + saved.getId() + " (" + AdminAuditService.maskEmail(saved.getEmail())
                        + ") from " + prevRole + " to " + nextRole,
                reason,
                beforeState,
                afterState,
                corrId
        );

        Map<Long, long[]> stats = loadUserBookingStats();
        return AdminDto.AdminUserActionResponse.builder()
                .user(toSummary(saved, stats.getOrDefault(saved.getId(), new long[]{0L, 0L})))
                .correlationId(corrId)
                .existingBookingsPreserved(true)
                .advisoryMessage("User role updated to " + nextRole.name() + ".")
                .build();
    }

    private Map<Long, long[]> loadUserBookingStats() {
        Map<Long, long[]> map = new HashMap<>();
        for (Object[] row : bookingRepository.aggregateUserBookingCounts()) {
            Long userId = ((Number) row[0]).longValue();
            long total = ((Number) row[1]).longValue();
            long active = ((Number) row[2]).longValue();
            map.put(userId, new long[]{total, active});
        }
        return map;
    }

    private AdminDto.AdminUserSummary toSummary(User u, long[] counts) {
        return AdminDto.AdminUserSummary.builder()
                .id(u.getId())
                .name(u.getName())
                .email(u.getEmail())
                .mobile(u.getMobile())
                .role(u.getRole())
                .enabled(Boolean.TRUE.equals(u.getEnabled()))
                .emailVerified(Boolean.TRUE.equals(u.getEmailVerified()))
                .bookingCount(counts[0])
                .activeBookingsCount(counts[1])
                .createdAt(u.getCreatedAt())
                .updatedAt(u.getUpdatedAt())
                .build();
    }
}
