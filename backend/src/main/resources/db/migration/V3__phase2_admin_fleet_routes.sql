-- V3__phase2_admin_fleet_routes.sql
-- Phase 2: Admin train lifecycle, station active status, route/coach uniqueness,
-- immutable booking journey snapshots, and admin audit logs.

ALTER TABLE stations
    ADD COLUMN active BIT(1) NOT NULL DEFAULT b'1';

ALTER TABLE trains
    MODIFY COLUMN status ENUM('DRAFT', 'ACTIVE', 'INACTIVE', 'RETIRED', 'CANCELLED') NOT NULL DEFAULT 'DRAFT',
    ADD COLUMN route_version INT NOT NULL DEFAULT 1,
    ADD COLUMN coach_version INT NOT NULL DEFAULT 1,
    ADD COLUMN updated_at DATETIME(6) DEFAULT NULL;

ALTER TABLE train_schedules
    MODIFY COLUMN status ENUM('DRAFT', 'ACTIVE', 'INACTIVE', 'RETIRED', 'CANCELLED') NOT NULL DEFAULT 'ACTIVE';

ALTER TABLE train_stops
    ADD UNIQUE KEY uk_train_stop_number (train_id, stop_number),
    ADD UNIQUE KEY uk_train_station (train_id, station_id);

ALTER TABLE coaches
    ADD UNIQUE KEY uk_train_coach_number (train_id, coach_number);

ALTER TABLE seats
    ADD UNIQUE KEY uk_coach_seat_number (coach_id, seat_number);

ALTER TABLE bookings
    ADD COLUMN snapshot_train_number VARCHAR(10) DEFAULT NULL,
    ADD COLUMN snapshot_train_name VARCHAR(255) DEFAULT NULL,
    ADD COLUMN snapshot_from_station_code VARCHAR(10) DEFAULT NULL,
    ADD COLUMN snapshot_from_station_name VARCHAR(255) DEFAULT NULL,
    ADD COLUMN snapshot_to_station_code VARCHAR(10) DEFAULT NULL,
    ADD COLUMN snapshot_to_station_name VARCHAR(255) DEFAULT NULL,
    ADD COLUMN snapshot_departure_time VARCHAR(20) DEFAULT NULL,
    ADD COLUMN snapshot_arrival_time VARCHAR(20) DEFAULT NULL,
    ADD COLUMN snapshot_route_version INT DEFAULT NULL;

-- Backfill immutable snapshot fields for any pre-existing bookings
UPDATE bookings b
JOIN train_schedules ts ON b.train_schedule_id = ts.id
JOIN trains t ON ts.train_id = t.id
JOIN stations fs ON b.from_station_id = fs.id
JOIN stations tos ON b.to_station_id = tos.id
LEFT JOIN train_stops fstop ON fstop.train_id = t.id AND fstop.station_id = fs.id
LEFT JOIN train_stops tstop ON tstop.train_id = t.id AND tstop.station_id = tos.id
SET
    b.snapshot_train_number = COALESCE(b.snapshot_train_number, t.train_number),
    b.snapshot_train_name = COALESCE(b.snapshot_train_name, t.train_name),
    b.snapshot_from_station_code = COALESCE(b.snapshot_from_station_code, fs.code),
    b.snapshot_from_station_name = COALESCE(b.snapshot_from_station_name, fs.name),
    b.snapshot_to_station_code = COALESCE(b.snapshot_to_station_code, tos.code),
    b.snapshot_to_station_name = COALESCE(b.snapshot_to_station_name, tos.name),
    b.snapshot_departure_time = COALESCE(b.snapshot_departure_time, fstop.departure_time, t.departure_time),
    b.snapshot_arrival_time = COALESCE(b.snapshot_arrival_time, tstop.arrival_time, t.arrival_time),
    b.snapshot_route_version = COALESCE(b.snapshot_route_version, t.route_version)
WHERE b.snapshot_train_number IS NULL;

CREATE TABLE IF NOT EXISTS admin_audit_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    actor_user_id BIGINT NOT NULL,
    action VARCHAR(80) NOT NULL,
    entity_type VARCHAR(40) NOT NULL,
    entity_id BIGINT NOT NULL,
    summary VARCHAR(500) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_audit_entity (entity_type, entity_id),
    KEY idx_audit_actor (actor_user_id),
    CONSTRAINT fk_audit_actor FOREIGN KEY (actor_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
