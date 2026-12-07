package com.railgo.service;

import com.railgo.dto.NotificationDto;
import com.railgo.dto.UserDto;
import com.railgo.entity.Notification;
import com.railgo.entity.SavedTraveler;
import com.railgo.entity.SeatType;
import com.railgo.entity.User;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.ResourceNotFoundException;
import com.railgo.repository.NotificationRepository;
import com.railgo.repository.RefreshSessionRepository;
import com.railgo.repository.SavedTravelerRepository;
import com.railgo.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserService {

    private static final Set<String> VALID_GENDERS = Set.of("MALE", "FEMALE", "OTHER");

    private final UserRepository userRepository;
    private final NotificationRepository notificationRepository;
    private final SavedTravelerRepository savedTravelerRepository;
    private final RefreshSessionRepository refreshSessionRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public UserDto.ProfileResponse getProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));
        return toProfileResponse(user);
    }

    @Transactional
    public UserDto.ProfileResponse updateProfile(Long userId, UserDto.UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        if (request.getName() != null && !request.getName().trim().isEmpty()) {
            user.setName(request.getName().trim());
        }
        if (request.getMobile() != null && !request.getMobile().trim().isEmpty()) {
            String normalizedMobile = request.getMobile().trim();
            if (userRepository.existsByMobileAndIdNot(normalizedMobile, userId)) {
                throw new BadRequestException("Mobile number is already registered");
            }
            user.setMobile(normalizedMobile);
        }
        if (request.getDateOfBirth() != null) {
            if (request.getDateOfBirth().isAfter(LocalDate.now())) {
                throw new BadRequestException("Date of birth cannot be in the future");
            }
            user.setDateOfBirth(request.getDateOfBirth());
        }
        if (request.getGender() != null && !request.getGender().trim().isEmpty()) {
            user.setGender(normalizeGenderTitleCase(request.getGender()));
        }
        if (request.getAddress() != null) {
            user.setAddress(request.getAddress().trim());
        }
        if (request.getNotifyEmailOptIn() != null) {
            user.setNotifyEmailOptIn(request.getNotifyEmailOptIn());
        }
        if (request.getNotifySmsOptIn() != null) {
            user.setNotifySmsOptIn(request.getNotifySmsOptIn());
        }

        User updated = userRepository.save(user);
        return toProfileResponse(updated);
    }

    private UserDto.ProfileResponse toProfileResponse(User user) {
        return UserDto.ProfileResponse.builder()
                .id(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .mobile(user.getMobile())
                .dateOfBirth(user.getDateOfBirth())
                .gender(user.getGender())
                .address(user.getAddress())
                .role(user.getRole().name())
                .emailVerified(Boolean.TRUE.equals(user.getEmailVerified()))
                .emailVerifiedAt(user.getEmailVerifiedAt())
                .notifyEmailOptIn(Boolean.TRUE.equals(user.getNotifyEmailOptIn()))
                .notifySmsOptIn(Boolean.TRUE.equals(user.getNotifySmsOptIn()))
                .createdAt(user.getCreatedAt())
                .build();
    }

    @Transactional
    public void changePassword(Long userId, UserDto.ChangePasswordRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
            throw new BadRequestException("Current password does not match");
        }

        if (request.getNewPassword() == null || request.getNewPassword().length() < 6) {
            throw new BadRequestException("New password must be at least 6 characters");
        }

        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        long nextVersion = (user.getTokenVersion() != null ? user.getTokenVersion() : 0L) + 1L;
        user.setTokenVersion(nextVersion);
        userRepository.save(user);
        refreshSessionRepository.revokeAllForUser(userId, LocalDateTime.now(), "PASSWORD_CHANGED");
    }

    @Transactional(readOnly = true)
    public List<UserDto.SavedTravelerResponse> getSavedTravelers(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new ResourceNotFoundException("User not found with id: " + userId);
        }
        return savedTravelerRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(this::toSavedTravelerResponse)
                .collect(Collectors.toList());
    }

    @Transactional
    public UserDto.SavedTravelerResponse createSavedTraveler(Long userId, UserDto.SavedTravelerRequest request) {
        if (!Boolean.TRUE.equals(request.getConsentGiven())) {
            throw new BadRequestException("Explicit consent is required to store saved traveler profiles");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        String normalizedGender = normalizeGenderUpper(request.getGender());
        String normalizedPref = normalizeSeatPreference(request.getSeatPreference());
        LocalDateTime now = LocalDateTime.now();

        SavedTraveler traveler = savedTravelerRepository.save(SavedTraveler.builder()
                .user(user)
                .fullName(request.getFullName().trim())
                .age(request.getAge())
                .gender(normalizedGender)
                .seatPreference(normalizedPref)
                .consentGiven(true)
                .consentRecordedAt(now)
                .createdAt(now)
                .build());
        return toSavedTravelerResponse(traveler);
    }

    @Transactional
    public UserDto.SavedTravelerResponse updateSavedTraveler(Long travelerId, Long userId, UserDto.SavedTravelerRequest request) {
        if (!Boolean.TRUE.equals(request.getConsentGiven())) {
            throw new BadRequestException("Explicit consent is required to retain a saved traveler profile");
        }
        SavedTraveler traveler = savedTravelerRepository.findByIdAndUserId(travelerId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Saved traveler not found"));

        traveler.setFullName(request.getFullName().trim());
        traveler.setAge(request.getAge());
        traveler.setGender(normalizeGenderUpper(request.getGender()));
        traveler.setSeatPreference(normalizeSeatPreference(request.getSeatPreference()));
        traveler.setConsentGiven(true);
        SavedTraveler saved = savedTravelerRepository.save(traveler);
        return toSavedTravelerResponse(saved);
    }

    @Transactional
    public void deleteSavedTraveler(Long travelerId, Long userId) {
        SavedTraveler traveler = savedTravelerRepository.findByIdAndUserId(travelerId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Saved traveler not found"));
        savedTravelerRepository.delete(traveler);
    }

    private UserDto.SavedTravelerResponse toSavedTravelerResponse(SavedTraveler t) {
        return UserDto.SavedTravelerResponse.builder()
                .id(t.getId())
                .fullName(t.getFullName())
                .age(t.getAge())
                .gender(t.getGender())
                .seatPreference(t.getSeatPreference())
                .consentGiven(t.getConsentGiven())
                .consentRecordedAt(t.getConsentRecordedAt())
                .createdAt(t.getCreatedAt())
                .updatedAt(t.getUpdatedAt())
                .build();
    }

    @Transactional(readOnly = true)
    public List<NotificationDto> getUserNotifications(Long userId) {
        return getUserNotifications(userId, false);
    }

    @Transactional(readOnly = true)
    public List<NotificationDto> getUserNotifications(Long userId, boolean unreadOnly) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));

        return notificationRepository.findByUserOrderByCreatedAtDesc(user).stream()
                .filter(n -> !unreadOnly || !Boolean.TRUE.equals(n.getIsRead()))
                .map(n -> NotificationDto.builder()
                        .id(n.getId())
                        .title(n.getTitle())
                        .message(n.getMessage())
                        .type(n.getType())
                        .isRead(n.getIsRead())
                        .createdAt(n.getCreatedAt())
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional
    public void markNotificationRead(Long notificationId, Long userId) {
        Notification notification = notificationRepository.findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found with id: " + notificationId));

        notification.setIsRead(true);
        notificationRepository.save(notification);
    }

    @Transactional
    public int markAllNotificationsRead(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));
        List<Notification> unread = notificationRepository.findByUserOrderByCreatedAtDesc(user).stream()
                .filter(n -> !Boolean.TRUE.equals(n.getIsRead()))
                .toList();
        unread.forEach(n -> n.setIsRead(true));
        if (!unread.isEmpty()) {
            notificationRepository.saveAll(unread);
        }
        return unread.size();
    }

    @Transactional(readOnly = true)
    public long getUnreadNotificationCount(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with id: " + userId));
        return notificationRepository.countByUserAndIsReadFalse(user);
    }

    private String normalizeGenderUpper(String gender) {
        if (gender == null) throw new BadRequestException("Gender is required");
        String norm = gender.trim().toUpperCase();
        if (!VALID_GENDERS.contains(norm)) {
            throw new BadRequestException("Gender must be MALE, FEMALE, or OTHER");
        }
        return norm;
    }

    private String normalizeGenderTitleCase(String gender) {
        String upper = normalizeGenderUpper(gender);
        return upper.charAt(0) + upper.substring(1).toLowerCase();
    }

    private String normalizeSeatPreference(String pref) {
        if (pref == null || pref.trim().isEmpty() || "NONE".equalsIgnoreCase(pref.trim()) || "NO_PREFERENCE".equalsIgnoreCase(pref.trim())) {
            return null;
        }
        String norm = pref.trim().toUpperCase();
        try {
            return SeatType.valueOf(norm).name();
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Invalid seatPreference: " + pref);
        }
    }
}
