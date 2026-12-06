-- V5__phase4_holds_idempotency.sql
-- Phase 4: Server-owned reservation holds with quotes, idempotency records,
-- booking audit events, notification outbox, hold-leg binding, and minor-unit fare precision.

ALTER TABLE seat_leg_inventories
    ADD COLUMN hold_id VARCHAR(64) DEFAULT NULL,
    ADD KEY idx_sli_hold_id (hold_id);

ALTER TABLE passengers
    ADD COLUMN seat_id BIGINT DEFAULT NULL,
    ADD KEY idx_passengers_seat (seat_id);

ALTER TABLE bookings
    ADD COLUMN hold_id VARCHAR(64) DEFAULT NULL,
    ADD COLUMN fare_policy_version VARCHAR(32) DEFAULT NULL,
    ADD COLUMN base_fare_minor BIGINT DEFAULT NULL,
    ADD COLUMN reservation_fee_minor BIGINT DEFAULT NULL,
    ADD COLUMN gst_minor BIGINT DEFAULT NULL,
    ADD COLUMN total_amount_minor BIGINT DEFAULT NULL,
    ADD KEY idx_bookings_hold_id (hold_id);

-- Backfill minor-unit paise fields for pre-existing Phase 1-3 bookings
UPDATE bookings
SET base_fare_minor = ROUND(base_fare * 100),
    reservation_fee_minor = ROUND(reservation_fee * 100),
    gst_minor = ROUND(gst * 100),
    total_amount_minor = ROUND(total_amount * 100),
    fare_policy_version = COALESCE(fare_policy_version, '2026.1')
WHERE total_amount_minor IS NULL;

CREATE TABLE IF NOT EXISTS reservation_holds (
    id BIGINT NOT NULL AUTO_INCREMENT,
    hold_id VARCHAR(64) NOT NULL,
    owner_user_id BIGINT NOT NULL,
    train_schedule_id BIGINT NOT NULL,
    from_station_id BIGINT NOT NULL,
    to_station_id BIGINT NOT NULL,
    from_stop_number INT NOT NULL,
    to_stop_number INT NOT NULL,
    coach_type ENUM('CHAIR_CAR', 'FIRST_AC', 'SECOND_SEATING', 'SLEEPER', 'THREE_TIER_AC', 'TWO_TIER_AC') NOT NULL,
    route_version INT NOT NULL,
    seat_count INT NOT NULL,
    status ENUM('ACTIVE', 'EXPIRED', 'RELEASED', 'CONFIRMED') NOT NULL DEFAULT 'ACTIVE',
    expires_at DATETIME(6) NOT NULL,
    policy_version VARCHAR(32) NOT NULL,
    base_fare_minor BIGINT NOT NULL,
    reservation_fee_minor BIGINT NOT NULL,
    gst_minor BIGINT NOT NULL,
    total_amount_minor BIGINT NOT NULL,
    confirmed_booking_id BIGINT DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_reservation_holds_hold_id (hold_id),
    KEY idx_rh_owner_status (owner_user_id, status),
    KEY idx_rh_status_expires (status, expires_at),
    KEY idx_rh_schedule_status (train_schedule_id, status),
    CONSTRAINT fk_rh_owner FOREIGN KEY (owner_user_id) REFERENCES users (id),
    CONSTRAINT fk_rh_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id),
    CONSTRAINT fk_rh_from_station FOREIGN KEY (from_station_id) REFERENCES stations (id),
    CONSTRAINT fk_rh_to_station FOREIGN KEY (to_station_id) REFERENCES stations (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS reservation_hold_items (
    id BIGINT NOT NULL AUTO_INCREMENT,
    reservation_hold_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    coach_number VARCHAR(255) NOT NULL,
    seat_number INT NOT NULL,
    seat_type ENUM('AISLE', 'LOWER', 'MIDDLE', 'MIDDLE_CHAIR', 'SIDE_LOWER', 'SIDE_UPPER', 'UPPER', 'WINDOW') DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_hold_seat (reservation_hold_id, seat_id),
    KEY idx_rhi_seat (seat_id),
    CONSTRAINT fk_rhi_hold FOREIGN KEY (reservation_hold_id) REFERENCES reservation_holds (id),
    CONSTRAINT fk_rhi_seat FOREIGN KEY (seat_id) REFERENCES seats (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS booking_idempotency_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    actor_user_id BIGINT NOT NULL,
    operation VARCHAR(40) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    response_status INT NOT NULL,
    response_body LONGTEXT NOT NULL,
    resource_id VARCHAR(64) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_idem_actor_op_key (actor_user_id, operation, idempotency_key),
    KEY idx_idem_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS booking_audit_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    actor_user_id BIGINT NOT NULL,
    entity_type VARCHAR(40) NOT NULL,
    entity_ref VARCHAR(64) NOT NULL,
    from_state VARCHAR(32) DEFAULT NULL,
    to_state VARCHAR(32) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_bae_entity_ref (entity_ref),
    KEY idx_bae_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS notification_outbox (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    booking_id BIGINT NOT NULL,
    notification_type ENUM('BOOKING_CONFIRMED', 'PAYMENT_SUCCESS', 'REFUND_PROCESSED', 'SCHEDULE_CHANGED', 'TICKET_CANCELLED') NOT NULL,
    title VARCHAR(255) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    status ENUM('PENDING', 'DISPATCHED', 'FAILED') NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    dispatched_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_no_status_created (status, created_at),
    CONSTRAINT fk_no_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_no_booking FOREIGN KEY (booking_id) REFERENCES bookings (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
