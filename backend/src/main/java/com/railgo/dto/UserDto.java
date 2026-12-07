package com.railgo.dto;

import jakarta.validation.constraints.*;
import lombok.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

public class UserDto {

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ProfileResponse {
        private Long id;
        private String name;
        private String email;
        private String mobile;
        private LocalDate dateOfBirth;
        private String gender;
        private String address;
        private String role;
        private Boolean emailVerified;
        private LocalDateTime emailVerifiedAt;
        private Boolean notifyEmailOptIn;
        private Boolean notifySmsOptIn;
        private LocalDateTime createdAt;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class UpdateProfileRequest {
        @Size(min = 2, max = 120, message = "Name must be between 2 and 120 characters")
        private String name;

        @Pattern(regexp = "^$|^[0-9+\\-\\s]{10,15}$", message = "Mobile number must be 10 to 15 digits")
        private String mobile;

        private LocalDate dateOfBirth;

        @Size(max = 24, message = "Gender cannot exceed 24 characters")
        private String gender;

        @Size(max = 255, message = "Address cannot exceed 255 characters")
        private String address;

        private Boolean notifyEmailOptIn;
        private Boolean notifySmsOptIn;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ChangePasswordRequest {
        @NotBlank(message = "Current password is required")
        private String currentPassword;

        @NotBlank(message = "New password is required")
        @Size(min = 6, max = 128, message = "New password must be between 6 and 128 characters")
        private String newPassword;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class SavedTravelerRequest {
        @NotBlank(message = "Traveler name is required")
        @Size(min = 2, max = 120, message = "Traveler name must be between 2 and 120 characters")
        private String fullName;

        @NotNull(message = "Age is required")
        @Min(value = 1, message = "Age must be at least 1")
        @Max(value = 120, message = "Age cannot exceed 120")
        private Integer age;

        @NotBlank(message = "Gender is required")
        private String gender;

        private String seatPreference;

        @NotNull(message = "Consent confirmation is required")
        private Boolean consentGiven;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class SavedTravelerResponse {
        private Long id;
        private String fullName;
        private Integer age;
        private String gender;
        private String seatPreference;
        private Boolean consentGiven;
        private LocalDateTime consentRecordedAt;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
    }
}
