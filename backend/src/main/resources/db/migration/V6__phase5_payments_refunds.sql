-- V6__phase5_payments_refunds.sql
-- Phase 5: Server-side payment orders/attempts, verified webhook event deduplication,
-- passenger-level cancellation status, separated provider refund records, and reconciliation queue.

ALTER TABLE bookings
    MODIFY COLUMN status ENUM('PENDING', 'CONFIRMED', 'EXPIRED', 'CANCELLED') NOT NULL DEFAULT 'PENDING';

ALTER TABLE passengers
    ADD COLUMN status ENUM('PENDING', 'CONFIRMED', 'EXPIRED', 'CANCELLED') NOT NULL DEFAULT 'CONFIRMED',
    ADD COLUMN cancelled_at DATETIME(6) DEFAULT NULL,
    ADD COLUMN refund_id VARCHAR(64) DEFAULT NULL;

CREATE TABLE IF NOT EXISTS payment_orders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    order_id VARCHAR(64) NOT NULL,
    booking_id BIGINT NOT NULL,
    hold_id VARCHAR(64) DEFAULT NULL,
    owner_user_id BIGINT NOT NULL,
    provider VARCHAR(32) NOT NULL,
    provider_order_id VARCHAR(128) NOT NULL,
    provider_payment_id VARCHAR(128) DEFAULT NULL,
    amount_minor BIGINT NOT NULL,
    currency VARCHAR(8) NOT NULL DEFAULT 'INR',
    payment_method ENUM('CARD', 'NET_BANKING', 'UPI', 'WALLET') NOT NULL,
    status ENUM('INITIATED', 'PENDING', 'CAPTURED', 'FAILED', 'EXPIRED') NOT NULL DEFAULT 'INITIATED',
    failure_reason VARCHAR(500) DEFAULT NULL,
    idempotency_key VARCHAR(128) DEFAULT NULL,
    expires_at DATETIME(6) NOT NULL,
    captured_at DATETIME(6) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_po_order_id (order_id),
    UNIQUE KEY uk_po_provider_order_id (provider_order_id),
    KEY idx_po_booking (booking_id),
    KEY idx_po_owner_status (owner_user_id, status),
    CONSTRAINT fk_po_booking FOREIGN KEY (booking_id) REFERENCES bookings (id),
    CONSTRAINT fk_po_owner FOREIGN KEY (owner_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS payment_provider_events (
    id BIGINT NOT NULL AUTO_INCREMENT,
    provider VARCHAR(32) NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    provider_order_id VARCHAR(128) DEFAULT NULL,
    provider_payment_id VARCHAR(128) DEFAULT NULL,
    amount_minor BIGINT DEFAULT NULL,
    currency VARCHAR(8) DEFAULT NULL,
    signature_verified BIT(1) NOT NULL,
    processing_outcome VARCHAR(64) NOT NULL,
    payload_sha256 VARCHAR(64) NOT NULL,
    received_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ppe_provider_event (provider, event_id),
    KEY idx_ppe_provider_order (provider_order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS refunds (
    id BIGINT NOT NULL AUTO_INCREMENT,
    refund_id VARCHAR(64) NOT NULL,
    booking_id BIGINT NOT NULL,
    payment_order_id BIGINT DEFAULT NULL,
    owner_user_id BIGINT NOT NULL,
    amount_minor BIGINT NOT NULL,
    fee_minor BIGINT NOT NULL,
    currency VARCHAR(8) NOT NULL DEFAULT 'INR',
    payment_method ENUM('CARD', 'NET_BANKING', 'UPI', 'WALLET') NOT NULL,
    provider VARCHAR(32) NOT NULL,
    provider_refund_id VARCHAR(128) DEFAULT NULL,
    status ENUM('REQUESTED', 'PENDING', 'SUCCEEDED', 'FAILED') NOT NULL DEFAULT 'REQUESTED',
    policy_version VARCHAR(32) DEFAULT NULL,
    reason VARCHAR(500) DEFAULT NULL,
    failure_reason VARCHAR(500) DEFAULT NULL,
    idempotency_key VARCHAR(128) DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) DEFAULT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_refunds_refund_id (refund_id),
    UNIQUE KEY uk_refunds_idem (idempotency_key),
    KEY idx_refunds_booking (booking_id),
    KEY idx_refunds_po (payment_order_id),
    KEY idx_refunds_status (status),
    CONSTRAINT fk_refunds_booking FOREIGN KEY (booking_id) REFERENCES bookings (id),
    CONSTRAINT fk_refunds_owner FOREIGN KEY (owner_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS admin_reconciliation_exceptions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    exception_type VARCHAR(64) NOT NULL,
    booking_id BIGINT DEFAULT NULL,
    pnr VARCHAR(12) DEFAULT NULL,
    payment_order_id VARCHAR(64) DEFAULT NULL,
    refund_id VARCHAR(64) DEFAULT NULL,
    amount_minor BIGINT NOT NULL,
    details VARCHAR(500) NOT NULL,
    status ENUM('OPEN', 'RESOLVED', 'RETRIED') NOT NULL DEFAULT 'OPEN',
    resolved_by_user_id BIGINT DEFAULT NULL,
    created_at DATETIME(6) NOT NULL,
    resolved_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_are_status_created (status, created_at),
    KEY idx_are_pnr (pnr)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
