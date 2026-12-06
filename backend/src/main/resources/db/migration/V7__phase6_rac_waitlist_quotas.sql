-- V7__phase6_rac_waitlist_quotas.sql
-- Phase 6: Per-schedule/class quota configurations, explicit RAC/WL queue entries,
-- passenger-level reservation statuses, and chart-preparation freeze state.

ALTER TABLE train_schedules
    ADD COLUMN chart_prepared BIT(1) NOT NULL DEFAULT b'0',
    ADD COLUMN chart_prepared_at DATETIME(6) DEFAULT NULL;

ALTER TABLE bookings
    ADD COLUMN quota_code ENUM('GENERAL', 'TATKAL', 'LADIES') NOT NULL DEFAULT 'GENERAL';

ALTER TABLE reservation_holds
    ADD COLUMN quota_code ENUM('GENERAL', 'TATKAL', 'LADIES') NOT NULL DEFAULT 'GENERAL';

ALTER TABLE passengers
    MODIFY COLUMN allocated_coach VARCHAR(255) DEFAULT NULL,
    MODIFY COLUMN allocated_seat_number INT DEFAULT NULL,
    ADD COLUMN reservation_status ENUM('PENDING_PAYMENT', 'CNF', 'RAC', 'WL', 'CANCELLED', 'EXPIRED') NOT NULL DEFAULT 'CNF',
    ADD COLUMN quota_code ENUM('GENERAL', 'TATKAL', 'LADIES') NOT NULL DEFAULT 'GENERAL',
    ADD COLUMN original_queue_position INT DEFAULT NULL,
    ADD COLUMN current_queue_position INT DEFAULT NULL;

ALTER TABLE notifications
    MODIFY COLUMN type ENUM('BOOKING_CONFIRMED', 'TICKET_CANCELLED', 'PAYMENT_SUCCESS', 'REFUND_PROCESSED', 'SCHEDULE_CHANGED', 'QUEUE_PROMOTED', 'CHART_FINALIZED') NOT NULL;

ALTER TABLE notification_outbox
    MODIFY COLUMN notification_type ENUM('BOOKING_CONFIRMED', 'PAYMENT_SUCCESS', 'REFUND_PROCESSED', 'SCHEDULE_CHANGED', 'TICKET_CANCELLED', 'QUEUE_PROMOTED', 'CHART_FINALIZED') NOT NULL;

CREATE TABLE IF NOT EXISTS quota_configs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    train_schedule_id BIGINT NOT NULL,
    coach_type ENUM('CHAIR_CAR', 'FIRST_AC', 'SECOND_SEATING', 'SLEEPER', 'THREE_TIER_AC', 'TWO_TIER_AC') NOT NULL,
    quota_code ENUM('GENERAL', 'TATKAL', 'LADIES') NOT NULL,
    allocated_seats INT NOT NULL DEFAULT 0,
    rac_capacity INT NOT NULL DEFAULT 0,
    waitlist_capacity INT NOT NULL DEFAULT 0,
    sales_window_start DATETIME(6) DEFAULT NULL,
    sales_window_end DATETIME(6) DEFAULT NULL,
    max_passengers_per_booking INT DEFAULT NULL,
    tatkal_fee_rate DECIMAL(5, 4) DEFAULT NULL,
    enabled BIT(1) NOT NULL DEFAULT b'1',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_qc_schedule_class_quota (train_schedule_id, coach_type, quota_code),
    KEY idx_qc_schedule (train_schedule_id),
    CONSTRAINT fk_qc_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS queue_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    queue_ref VARCHAR(64) NOT NULL,
    booking_id BIGINT NOT NULL,
    passenger_id BIGINT NOT NULL,
    owner_user_id BIGINT NOT NULL,
    train_schedule_id BIGINT NOT NULL,
    coach_type ENUM('CHAIR_CAR', 'FIRST_AC', 'SECOND_SEATING', 'SLEEPER', 'THREE_TIER_AC', 'TWO_TIER_AC') NOT NULL,
    quota_code ENUM('GENERAL', 'TATKAL', 'LADIES') NOT NULL,
    from_stop_number INT NOT NULL,
    to_stop_number INT NOT NULL,
    queue_type ENUM('RAC', 'WL') NOT NULL,
    original_queue_number INT NOT NULL,
    current_position INT NOT NULL,
    status ENUM('PENDING_PAYMENT', 'QUEUED', 'PROMOTED_CNF', 'CANCELLED', 'EXPIRED') NOT NULL DEFAULT 'PENDING_PAYMENT',
    allocated_seat_id BIGINT DEFAULT NULL,
    promoted_at DATETIME(6) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_qe_queue_ref (queue_ref),
    UNIQUE KEY uk_qe_passenger (passenger_id),
    KEY idx_qe_schedule_class_quota_status (train_schedule_id, coach_type, quota_code, queue_type, status, original_queue_number),
    KEY idx_qe_booking (booking_id),
    CONSTRAINT fk_qe_booking FOREIGN KEY (booking_id) REFERENCES bookings (id),
    CONSTRAINT fk_qe_passenger FOREIGN KEY (passenger_id) REFERENCES passengers (id),
    CONSTRAINT fk_qe_owner FOREIGN KEY (owner_user_id) REFERENCES users (id),
    CONSTRAINT fk_qe_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
