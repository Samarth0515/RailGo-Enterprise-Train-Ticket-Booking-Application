-- V2__phase1_auth_isolation.sql
-- Phase 1: Passenger isolation, user status/token versioning, and refresh session tracking.

ALTER TABLE users
    ADD COLUMN enabled BIT(1) NOT NULL DEFAULT b'1',
    ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0,
    ADD UNIQUE KEY uk_users_mobile (mobile);

CREATE TABLE IF NOT EXISTS refresh_sessions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    session_id VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    family_id VARCHAR(64) NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked BIT(1) NOT NULL DEFAULT b'0',
    revoked_at DATETIME(6) DEFAULT NULL,
    revoked_reason VARCHAR(100) DEFAULT NULL,
    replaced_by_hash VARCHAR(64) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    last_used_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_refresh_sessions_session_id (session_id),
    UNIQUE KEY uk_refresh_sessions_token_hash (token_hash),
    KEY idx_refresh_sessions_user (user_id),
    KEY idx_refresh_sessions_family (family_id),
    CONSTRAINT fk_refresh_sessions_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE INDEX idx_bookings_pnr_user ON bookings (pnr, user_id);
CREATE INDEX idx_bookings_user_date ON bookings (user_id, booking_date);
