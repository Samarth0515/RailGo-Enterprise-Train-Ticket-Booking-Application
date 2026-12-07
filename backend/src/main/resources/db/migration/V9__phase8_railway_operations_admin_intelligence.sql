-- V9__phase8_railway_operations_admin_intelligence.sql
-- Phase 8: Dated train-run operational updates (delay/platform/reschedule/cancel),
-- journey operational event history, extended immutable admin audit logs,
-- and performance indexes for reconciled admin reporting & analytics.

ALTER TABLE train_schedules
    ADD COLUMN delay_minutes INT NOT NULL DEFAULT 0,
    ADD COLUMN platform_override VARCHAR(24) DEFAULT NULL,
    ADD COLUMN rescheduled_departure_time VARCHAR(16) DEFAULT NULL,
    ADD COLUMN operational_reason VARCHAR(500) DEFAULT NULL,
    ADD COLUMN operational_effective_at DATETIME(6) DEFAULT NULL,
    ADD COLUMN operational_updated_at DATETIME(6) DEFAULT NULL,
    ADD COLUMN operational_updated_by BIGINT DEFAULT NULL;

ALTER TABLE admin_audit_logs
    ADD COLUMN actor_email VARCHAR(255) DEFAULT NULL,
    ADD COLUMN reason VARCHAR(500) DEFAULT NULL,
    ADD COLUMN redacted_diff VARCHAR(4000) DEFAULT NULL,
    ADD COLUMN correlation_id VARCHAR(64) DEFAULT NULL,
    ADD KEY idx_audit_created_at (created_at),
    ADD KEY idx_audit_action (action);

CREATE TABLE IF NOT EXISTS journey_operational_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    train_schedule_id BIGINT NOT NULL,
    event_type ENUM('DELAY_UPDATED', 'PLATFORM_CHANGED', 'RESCHEDULED', 'RUN_CANCELLED', 'RUN_RESTORED', 'BULK_REFUND_EXECUTED') NOT NULL,
    delay_minutes INT DEFAULT NULL,
    platform_override VARCHAR(24) DEFAULT NULL,
    rescheduled_departure_time VARCHAR(16) DEFAULT NULL,
    reason VARCHAR(500) NOT NULL,
    effective_at DATETIME(6) DEFAULT NULL,
    affected_bookings_count INT NOT NULL DEFAULT 0,
    refunded_bookings_count INT NOT NULL DEFAULT 0,
    failed_refund_bookings_count INT NOT NULL DEFAULT 0,
    actor_user_id BIGINT NOT NULL,
    correlation_id VARCHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_joe_schedule_created (train_schedule_id, created_at),
    CONSTRAINT fk_joe_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id) ON DELETE CASCADE,
    CONSTRAINT fk_joe_actor FOREIGN KEY (actor_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE INDEX idx_bookings_date_status ON bookings (booking_date, status);
CREATE INDEX idx_refunds_status_created ON refunds (status, created_at);
CREATE INDEX idx_payment_orders_status_created ON payment_orders (status, created_at);
