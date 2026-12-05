-- V4__phase3_segment_inventory.sql
-- Phase 3: Canonical per-leg seat occupancy, date-aware booking snapshots,
-- legacy seat_inventories backup & migration, conflict quarantine, and retirement of legacy source of truth.

-- 1. Track route and coach versions on dated schedules
ALTER TABLE train_schedules
    ADD COLUMN route_version INT NOT NULL DEFAULT 1,
    ADD COLUMN coach_version INT NOT NULL DEFAULT 1;

UPDATE train_schedules ts
JOIN trains t ON ts.train_id = t.id
SET ts.route_version = t.route_version,
    ts.coach_version = t.coach_version;

-- 2. Add unambiguous boarding/arrival dates & instants + stop sequence bounds to bookings
ALTER TABLE bookings
    ADD COLUMN from_stop_number INT DEFAULT NULL,
    ADD COLUMN to_stop_number INT DEFAULT NULL,
    ADD COLUMN boarding_date DATE DEFAULT NULL,
    ADD COLUMN arrival_date DATE DEFAULT NULL,
    ADD COLUMN departure_instant DATETIME(6) DEFAULT NULL,
    ADD COLUMN arrival_instant DATETIME(6) DEFAULT NULL;

UPDATE bookings b
JOIN train_schedules ts ON b.train_schedule_id = ts.id
LEFT JOIN train_stops fstop ON fstop.train_id = ts.train_id AND fstop.station_id = b.from_station_id
LEFT JOIN train_stops tstop ON tstop.train_id = ts.train_id AND tstop.station_id = b.to_station_id
SET
    b.from_stop_number = COALESCE(b.from_stop_number, fstop.stop_number),
    b.to_stop_number = COALESCE(b.to_stop_number, tstop.stop_number),
    b.boarding_date = COALESCE(
        b.boarding_date,
        CASE WHEN fstop.id IS NOT NULL THEN DATE_ADD(ts.journey_date, INTERVAL (fstop.day_number - 1) DAY) ELSE b.journey_date END
    ),
    b.arrival_date = COALESCE(
        b.arrival_date,
        CASE WHEN tstop.id IS NOT NULL THEN DATE_ADD(ts.journey_date, INTERVAL (tstop.day_number - 1) DAY) ELSE b.journey_date END
    ),
    b.departure_instant = COALESCE(
        b.departure_instant,
        CASE WHEN fstop.id IS NOT NULL AND fstop.departure_time REGEXP '^[0-9]{2}:[0-9]{2}$'
             THEN CONVERT_TZ(
                 TIMESTAMP(DATE_ADD(ts.journey_date, INTERVAL (fstop.day_number - 1) DAY), STR_TO_DATE(fstop.departure_time, '%H:%i')),
                 '+05:30', '+00:00'
             )
             ELSE NULL END
    ),
    b.arrival_instant = COALESCE(
        b.arrival_instant,
        CASE WHEN tstop.id IS NOT NULL AND tstop.arrival_time REGEXP '^[0-9]{2}:[0-9]{2}$'
             THEN CONVERT_TZ(
                 TIMESTAMP(DATE_ADD(ts.journey_date, INTERVAL (tstop.day_number - 1) DAY), STR_TO_DATE(tstop.arrival_time, '%H:%i')),
                 '+05:30', '+00:00'
             )
             ELSE NULL END
    );

-- 3. Canonical per-leg occupancy table
CREATE TABLE IF NOT EXISTS seat_leg_inventories (
    id BIGINT NOT NULL AUTO_INCREMENT,
    train_schedule_id BIGINT NOT NULL,
    seat_id BIGINT NOT NULL,
    leg_index INT NOT NULL,
    from_stop_number INT NOT NULL,
    to_stop_number INT NOT NULL,
    status ENUM('AVAILABLE', 'HELD', 'BOOKED') NOT NULL DEFAULT 'AVAILABLE',
    locked_until DATETIME(6) DEFAULT NULL,
    locked_by_user_id BIGINT DEFAULT NULL,
    booking_id BIGINT DEFAULT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_schedule_seat_leg (train_schedule_id, seat_id, leg_index),
    KEY idx_sli_sched_leg_status (train_schedule_id, leg_index, status),
    KEY idx_sli_sched_seat_status (train_schedule_id, seat_id, status),
    KEY idx_sli_booking (booking_id),
    KEY idx_sli_status_locked_until (status, locked_until),
    CONSTRAINT fk_sli_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id),
    CONSTRAINT fk_sli_seat FOREIGN KEY (seat_id) REFERENCES seats (id),
    CONSTRAINT fk_sli_booking FOREIGN KEY (booking_id) REFERENCES bookings (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 4. Quarantine audit log for any ambiguous or conflicting legacy booking migration records (PNRs preserved)
CREATE TABLE IF NOT EXISTS booking_migration_quarantine (
    id BIGINT NOT NULL AUTO_INCREMENT,
    booking_id BIGINT NOT NULL,
    pnr VARCHAR(12) NOT NULL,
    train_schedule_id BIGINT NOT NULL,
    passenger_id BIGINT DEFAULT NULL,
    allocated_coach VARCHAR(255) DEFAULT NULL,
    allocated_seat_number INT DEFAULT NULL,
    reason VARCHAR(500) NOT NULL,
    quarantined_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_bmq_pnr (pnr),
    KEY idx_bmq_booking (booking_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 5. Back up legacy seat_inventories prior to canonical switch-over (GTID-safe two-step copy)
CREATE TABLE IF NOT EXISTS legacy_seat_inventory_backup LIKE seat_inventories;
INSERT INTO legacy_seat_inventory_backup SELECT * FROM seat_inventories;

-- 6. Populate complete leg rows (stop k -> stop k+1) for every existing schedule and train seat
INSERT IGNORE INTO seat_leg_inventories (
    train_schedule_id,
    seat_id,
    leg_index,
    from_stop_number,
    to_stop_number,
    status,
    locked_until,
    locked_by_user_id,
    booking_id,
    version
)
SELECT
    ts.id,
    st.id,
    stop_from.stop_number,
    stop_from.stop_number,
    stop_to.stop_number,
    'AVAILABLE',
    NULL,
    NULL,
    NULL,
    0
FROM train_schedules ts
JOIN coaches c ON c.train_id = ts.train_id
JOIN seats st ON st.coach_id = c.id
JOIN train_stops stop_from ON stop_from.train_id = ts.train_id
JOIN train_stops stop_to ON stop_to.train_id = ts.train_id AND stop_to.stop_number = stop_from.stop_number + 1;

-- 7. Quarantine any active legacy booking/passenger rows whose stops or allocated seat cannot be resolved cleanly
INSERT INTO booking_migration_quarantine (
    booking_id,
    pnr,
    train_schedule_id,
    passenger_id,
    allocated_coach,
    allocated_seat_number,
    reason,
    quarantined_at
)
SELECT
    b.id,
    b.pnr,
    b.train_schedule_id,
    p.id,
    p.allocated_coach,
    p.allocated_seat_number,
    CASE
        WHEN b.from_stop_number IS NULL OR b.to_stop_number IS NULL OR b.from_stop_number >= b.to_stop_number
            THEN 'UNRESOLVABLE_STOP_SEQUENCE'
        ELSE 'UNRESOLVABLE_ALLOCATED_SEAT'
    END,
    UTC_TIMESTAMP(6)
FROM bookings b
JOIN train_schedules ts ON b.train_schedule_id = ts.id
JOIN passengers p ON p.booking_id = b.id
LEFT JOIN coaches c ON c.train_id = ts.train_id AND c.coach_number = p.allocated_coach
LEFT JOIN seats st ON st.coach_id = c.id AND st.seat_number = p.allocated_seat_number
WHERE b.status IN ('CONFIRMED', 'PENDING')
  AND (
      b.from_stop_number IS NULL
      OR b.to_stop_number IS NULL
      OR b.from_stop_number >= b.to_stop_number
      OR st.id IS NULL
  );

-- 8. Quarantine duplicate / overlapping legacy seat claims while assigning the earliest booking deterministically
INSERT INTO booking_migration_quarantine (
    booking_id,
    pnr,
    train_schedule_id,
    passenger_id,
    allocated_coach,
    allocated_seat_number,
    reason,
    quarantined_at
)
SELECT DISTINCT
    ranked.booking_id,
    ranked.pnr,
    ranked.train_schedule_id,
    ranked.passenger_id,
    ranked.allocated_coach,
    ranked.allocated_seat_number,
    CONCAT('OVERLAPPING_LEGACY_SEAT_CLAIM_LEG_', ranked.leg_index),
    UTC_TIMESTAMP(6)
FROM (
    SELECT
        b.id AS booking_id,
        b.pnr,
        b.train_schedule_id,
        p.id AS passenger_id,
        p.allocated_coach,
        p.allocated_seat_number,
        sli.leg_index,
        ROW_NUMBER() OVER (
            PARTITION BY b.train_schedule_id, st.id, sli.leg_index
            ORDER BY b.id ASC, p.id ASC
        ) AS rn
    FROM bookings b
    JOIN train_schedules ts ON b.train_schedule_id = ts.id
    JOIN passengers p ON p.booking_id = b.id
    JOIN coaches c ON c.train_id = ts.train_id AND c.coach_number = p.allocated_coach
    JOIN seats st ON st.coach_id = c.id AND st.seat_number = p.allocated_seat_number
    JOIN seat_leg_inventories sli
      ON sli.train_schedule_id = b.train_schedule_id
     AND sli.seat_id = st.id
     AND sli.leg_index >= b.from_stop_number
     AND sli.leg_index < b.to_stop_number
    WHERE b.status IN ('CONFIRMED', 'PENDING')
      AND b.from_stop_number IS NOT NULL
      AND b.to_stop_number IS NOT NULL
      AND b.from_stop_number < b.to_stop_number
) ranked
WHERE ranked.rn > 1;

-- 9. Materialize deterministic winning legacy CONFIRMED / PENDING bookings into canonical leg occupancy
UPDATE seat_leg_inventories sli
JOIN (
    SELECT
        b.id AS booking_id,
        b.train_schedule_id,
        st.id AS seat_id,
        sli_inner.leg_index,
        ROW_NUMBER() OVER (
            PARTITION BY b.train_schedule_id, st.id, sli_inner.leg_index
            ORDER BY b.id ASC, p.id ASC
        ) AS rn
    FROM bookings b
    JOIN train_schedules ts ON b.train_schedule_id = ts.id
    JOIN passengers p ON p.booking_id = b.id
    JOIN coaches c ON c.train_id = ts.train_id AND c.coach_number = p.allocated_coach
    JOIN seats st ON st.coach_id = c.id AND st.seat_number = p.allocated_seat_number
    JOIN seat_leg_inventories sli_inner
      ON sli_inner.train_schedule_id = b.train_schedule_id
     AND sli_inner.seat_id = st.id
     AND sli_inner.leg_index >= b.from_stop_number
     AND sli_inner.leg_index < b.to_stop_number
    WHERE b.status IN ('CONFIRMED', 'PENDING')
      AND b.from_stop_number IS NOT NULL
      AND b.to_stop_number IS NOT NULL
      AND b.from_stop_number < b.to_stop_number
) winner
  ON sli.train_schedule_id = winner.train_schedule_id
 AND sli.seat_id = winner.seat_id
 AND sli.leg_index = winner.leg_index
SET
    sli.status = 'BOOKED',
    sli.booking_id = winner.booking_id,
    sli.locked_until = NULL,
    sli.locked_by_user_id = NULL
WHERE winner.rn = 1;

-- 10. Expire old live locks cleanly and retire legacy seat_inventories so no split-brain source remains
UPDATE legacy_seat_inventory_backup
SET status = 'AVAILABLE', locked_until = NULL, locked_by_user_id = NULL
WHERE status = 'LOCKED';

DROP TABLE IF EXISTS seat_inventories;
