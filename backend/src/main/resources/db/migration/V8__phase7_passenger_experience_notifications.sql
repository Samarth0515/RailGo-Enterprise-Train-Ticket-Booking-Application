-- V8__phase7_passenger_experience_notifications.sql
-- Phase 7: Passenger saved traveler profiles, account action tokens (reset/verify),
-- email verification & notification opt-in preferences, booking verification tokens,
-- and opt-in email/SMS delivery retry tracking.

ALTER TABLE users
    ADD COLUMN email_verified BIT(1) NOT NULL DEFAULT b'0',
    ADD COLUMN email_verified_at DATETIME(6) DEFAULT NULL,
    ADD COLUMN notify_email_opt_in BIT(1) NOT NULL DEFAULT b'0',
    ADD COLUMN notify_sms_opt_in BIT(1) NOT NULL DEFAULT b'0';

ALTER TABLE bookings
    ADD COLUMN verification_token VARCHAR(64) DEFAULT NULL,
    ADD UNIQUE KEY uk_bookings_verification_token (verification_token);

UPDATE bookings
SET verification_token = LOWER(REPLACE(UUID(), '-', ''))
WHERE verification_token IS NULL;

ALTER TABLE notification_outbox
    ADD COLUMN email_status ENUM('SKIPPED', 'PENDING', 'SENT', 'FAILED') NOT NULL DEFAULT 'SKIPPED',
    ADD COLUMN sms_status ENUM('SKIPPED', 'PENDING', 'SENT', 'FAILED') NOT NULL DEFAULT 'SKIPPED',
    ADD COLUMN external_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN next_retry_at DATETIME(6) DEFAULT NULL,
    ADD COLUMN last_error VARCHAR(500) DEFAULT NULL;

CREATE TABLE IF NOT EXISTS saved_travelers (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    age INT NOT NULL,
    gender VARCHAR(16) NOT NULL,
    seat_preference VARCHAR(24) DEFAULT NULL,
    consent_given BIT(1) NOT NULL DEFAULT b'1',
    consent_recorded_at DATETIME(6) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_saved_travelers_user (user_id),
    CONSTRAINT fk_saved_travelers_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS account_action_tokens (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    purpose ENUM('PASSWORD_RESET', 'EMAIL_VERIFICATION') NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_aat_token_hash (token_hash),
    KEY idx_aat_user_purpose (user_id, purpose),
    CONSTRAINT fk_aat_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS notification_delivery_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    outbox_id BIGINT DEFAULT NULL,
    channel ENUM('EMAIL', 'SMS') NOT NULL,
    category VARCHAR(48) NOT NULL,
    recipient_masked VARCHAR(160) NOT NULL,
    subject VARCHAR(255) DEFAULT NULL,
    body_preview VARCHAR(500) DEFAULT NULL,
    provider_mode VARCHAR(32) NOT NULL,
    status ENUM('PENDING', 'SENT', 'FAILED', 'SKIPPED') NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(500) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    delivered_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_ndl_user (user_id),
    KEY idx_ndl_outbox (outbox_id),
    CONSTRAINT fk_ndl_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
