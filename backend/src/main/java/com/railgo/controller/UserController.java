package com.railgo.controller;

import com.railgo.dto.NotificationDto;
import com.railgo.dto.UserDto;
import com.railgo.security.CustomUserDetails;
import com.railgo.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
@Tag(name = "Users", description = "User profile management and notification center")
public class UserController {

    private final UserService userService;

    @GetMapping("/profile")
    @Operation(summary = "Get user profile details")
    public ResponseEntity<UserDto.ProfileResponse> getProfile(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(userService.getProfile(userDetails.getId()));
    }

    @PutMapping("/profile")
    @Operation(summary = "Update profile information")
    public ResponseEntity<UserDto.ProfileResponse> updateProfile(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @Valid @RequestBody UserDto.UpdateProfileRequest request) {
        return ResponseEntity.ok(userService.updateProfile(userDetails.getId(), request));
    }

    @PostMapping("/change-password")
    @Operation(summary = "Change password")
    public ResponseEntity<Map<String, String>> changePassword(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @Valid @RequestBody UserDto.ChangePasswordRequest request) {
        userService.changePassword(userDetails.getId(), request);
        return ResponseEntity.ok(Map.of("message", "Password changed successfully"));
    }

    @GetMapping("/notifications")
    @Operation(summary = "Get user notification alerts")
    public ResponseEntity<List<NotificationDto>> getNotifications(
            @RequestParam(value = "unreadOnly", defaultValue = "false") boolean unreadOnly,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(userService.getUserNotifications(userDetails.getId(), unreadOnly));
    }

    @PutMapping("/notifications/{id}/read")
    @Operation(summary = "Mark a notification as read")
    public ResponseEntity<Void> markNotificationRead(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        userService.markNotificationRead(id, userDetails.getId());
        return ResponseEntity.ok().build();
    }

    @PutMapping("/notifications/read-all")
    @Operation(summary = "Mark all unread notifications as read")
    public ResponseEntity<Map<String, Integer>> markAllNotificationsRead(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        int updated = userService.markAllNotificationsRead(userDetails.getId());
        return ResponseEntity.ok(Map.of("markedRead", updated));
    }

    @GetMapping("/notifications/unread-count")
    @Operation(summary = "Get unread notification count")
    public ResponseEntity<Map<String, Long>> getUnreadCount(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        long count = userService.getUnreadNotificationCount(userDetails.getId());
        return ResponseEntity.ok(Map.of("unreadCount", count));
    }

    @GetMapping("/travelers")
    @Operation(summary = "List saved minimal traveler profiles owned by authenticated user")
    public ResponseEntity<List<UserDto.SavedTravelerResponse>> getSavedTravelers(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(userService.getSavedTravelers(userDetails.getId()));
    }

    @PostMapping("/travelers")
    @Operation(summary = "Create a consented saved traveler profile")
    public ResponseEntity<UserDto.SavedTravelerResponse> createSavedTraveler(
            @Valid @RequestBody UserDto.SavedTravelerRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(userService.createSavedTraveler(userDetails.getId(), request));
    }

    @PutMapping("/travelers/{id}")
    @Operation(summary = "Update an owned saved traveler profile")
    public ResponseEntity<UserDto.SavedTravelerResponse> updateSavedTraveler(
            @PathVariable Long id,
            @Valid @RequestBody UserDto.SavedTravelerRequest request,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(userService.updateSavedTraveler(id, userDetails.getId(), request));
    }

    @DeleteMapping("/travelers/{id}")
    @Operation(summary = "Delete an owned saved traveler profile")
    public ResponseEntity<Void> deleteSavedTraveler(
            @PathVariable Long id,
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        userService.deleteSavedTraveler(id, userDetails.getId());
        return ResponseEntity.noContent().build();
    }
}
