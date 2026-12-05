-- V1__baseline_schema.sql
-- Baseline schema matching the existing RailGo JPA entities (MySQL 8.0 / InnoDB).
-- Existing pre-Flyway databases must be backed up and explicitly baselined at version 1
-- rather than using automatic baseline-on-migrate in production.

CREATE TABLE IF NOT EXISTS users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    address VARCHAR(255) DEFAULT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    date_of_birth DATE DEFAULT NULL,
    email VARCHAR(255) NOT NULL,
    gender VARCHAR(255) DEFAULT NULL,
    mobile VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    password VARCHAR(255) NOT NULL,
    role ENUM('ROLE_ADMIN', 'ROLE_USER') NOT NULL,
    updated_at DATETIME(6) DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS stations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    city VARCHAR(255) NOT NULL,
    code VARCHAR(10) NOT NULL,
    name VARCHAR(255) NOT NULL,
    state VARCHAR(255) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_stations_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS trains (
    id BIGINT NOT NULL AUTO_INCREMENT,
    arrival_time VARCHAR(255) NOT NULL,
    departure_time VARCHAR(255) NOT NULL,
    runs_on_days VARCHAR(255) NOT NULL,
    status ENUM('ACTIVE', 'CANCELLED', 'INACTIVE') NOT NULL,
    total_distance_km DOUBLE NOT NULL,
    train_name VARCHAR(255) NOT NULL,
    train_number VARCHAR(10) NOT NULL,
    train_type ENUM('EXPRESS', 'INTERCITY', 'PASSENGER', 'RAJDHANI', 'SUPERFAST', 'VANDE_BHARAT') NOT NULL,
    destination_station_id BIGINT NOT NULL,
    source_station_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_trains_number (train_number),
    KEY idx_trains_source_station (source_station_id),
    KEY idx_trains_destination_station (destination_station_id),
    CONSTRAINT fk_trains_source_station FOREIGN KEY (source_station_id) REFERENCES stations (id),
    CONSTRAINT fk_trains_destination_station FOREIGN KEY (destination_station_id) REFERENCES stations (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS train_stops (
    id BIGINT NOT NULL AUTO_INCREMENT,
    arrival_time VARCHAR(255) NOT NULL,
    day_number INT NOT NULL,
    departure_time VARCHAR(255) NOT NULL,
    distance_from_source_km DOUBLE NOT NULL,
    halt_minutes INT DEFAULT NULL,
    platform VARCHAR(255) DEFAULT NULL,
    stop_number INT NOT NULL,
    station_id BIGINT NOT NULL,
    train_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_train_stops_train (train_id),
    KEY idx_train_stops_station (station_id),
    CONSTRAINT fk_train_stops_train FOREIGN KEY (train_id) REFERENCES trains (id),
    CONSTRAINT fk_train_stops_station FOREIGN KEY (station_id) REFERENCES stations (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS coaches (
    id BIGINT NOT NULL AUTO_INCREMENT,
    coach_number VARCHAR(10) NOT NULL,
    coach_type ENUM('CHAIR_CAR', 'FIRST_AC', 'SECOND_SEATING', 'SLEEPER', 'THREE_TIER_AC', 'TWO_TIER_AC') NOT NULL,
    total_seats INT NOT NULL,
    train_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_coaches_train (train_id),
    CONSTRAINT fk_coaches_train FOREIGN KEY (train_id) REFERENCES trains (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS seats (
    id BIGINT NOT NULL AUTO_INCREMENT,
    seat_number INT NOT NULL,
    seat_type ENUM('AISLE', 'LOWER', 'MIDDLE', 'MIDDLE_CHAIR', 'SIDE_LOWER', 'SIDE_UPPER', 'UPPER', 'WINDOW') NOT NULL,
    coach_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_seats_coach (coach_id),
    CONSTRAINT fk_seats_coach FOREIGN KEY (coach_id) REFERENCES coaches (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS train_schedules (
    id BIGINT NOT NULL AUTO_INCREMENT,
    journey_date DATE NOT NULL,
    status ENUM('ACTIVE', 'CANCELLED', 'INACTIVE') NOT NULL,
    train_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_train_journey_date (train_id, journey_date),
    CONSTRAINT fk_train_schedules_train FOREIGN KEY (train_id) REFERENCES trains (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS seat_inventories (
    id BIGINT NOT NULL AUTO_INCREMENT,
    locked_by_user_id BIGINT DEFAULT NULL,
    locked_until DATETIME(6) DEFAULT NULL,
    status ENUM('AVAILABLE', 'BOOKED', 'LOCKED') NOT NULL,
    version BIGINT DEFAULT NULL,
    seat_id BIGINT NOT NULL,
    train_schedule_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_schedule_seat (train_schedule_id, seat_id),
    KEY idx_seat_inventories_seat (seat_id),
    CONSTRAINT fk_seat_inventories_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id),
    CONSTRAINT fk_seat_inventories_seat FOREIGN KEY (seat_id) REFERENCES seats (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS bookings (
    id BIGINT NOT NULL AUTO_INCREMENT,
    base_fare DOUBLE NOT NULL,
    booking_date DATETIME(6) DEFAULT NULL,
    cancellation_refund DOUBLE DEFAULT NULL,
    cancelled_at DATETIME(6) DEFAULT NULL,
    coach_type ENUM('CHAIR_CAR', 'FIRST_AC', 'SECOND_SEATING', 'SLEEPER', 'THREE_TIER_AC', 'TWO_TIER_AC') NOT NULL,
    gst DOUBLE NOT NULL,
    journey_date DATE NOT NULL,
    pnr VARCHAR(12) NOT NULL,
    reservation_fee DOUBLE NOT NULL,
    status ENUM('CANCELLED', 'CONFIRMED', 'PENDING') NOT NULL,
    total_amount DOUBLE NOT NULL,
    from_station_id BIGINT NOT NULL,
    to_station_id BIGINT NOT NULL,
    train_schedule_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_bookings_pnr (pnr),
    KEY idx_bookings_user (user_id),
    KEY idx_bookings_schedule (train_schedule_id),
    KEY idx_bookings_from_station (from_station_id),
    KEY idx_bookings_to_station (to_station_id),
    CONSTRAINT fk_bookings_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_bookings_schedule FOREIGN KEY (train_schedule_id) REFERENCES train_schedules (id),
    CONSTRAINT fk_bookings_from_station FOREIGN KEY (from_station_id) REFERENCES stations (id),
    CONSTRAINT fk_bookings_to_station FOREIGN KEY (to_station_id) REFERENCES stations (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS passengers (
    id BIGINT NOT NULL AUTO_INCREMENT,
    age INT NOT NULL,
    allocated_coach VARCHAR(255) NOT NULL,
    allocated_seat_number INT NOT NULL,
    allocated_seat_type ENUM('AISLE', 'LOWER', 'MIDDLE', 'MIDDLE_CHAIR', 'SIDE_LOWER', 'SIDE_UPPER', 'UPPER', 'WINDOW') DEFAULT NULL,
    gender VARCHAR(10) NOT NULL,
    name VARCHAR(255) NOT NULL,
    seat_preference VARCHAR(255) DEFAULT NULL,
    booking_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_passengers_booking (booking_id),
    CONSTRAINT fk_passengers_booking FOREIGN KEY (booking_id) REFERENCES bookings (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS payments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    amount DOUBLE NOT NULL,
    created_at DATETIME(6) DEFAULT NULL,
    payment_method ENUM('CARD', 'NET_BANKING', 'UPI', 'WALLET') NOT NULL,
    payment_reference VARCHAR(255) DEFAULT NULL,
    status ENUM('FAILED', 'PENDING', 'REFUNDED', 'SUCCESS') NOT NULL,
    transaction_id VARCHAR(255) NOT NULL,
    booking_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_payments_transaction_id (transaction_id),
    KEY idx_payments_booking (booking_id),
    CONSTRAINT fk_payments_booking FOREIGN KEY (booking_id) REFERENCES bookings (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6) DEFAULT NULL,
    is_read BIT(1) DEFAULT NULL,
    message VARCHAR(1000) NOT NULL,
    title VARCHAR(255) NOT NULL,
    type ENUM('BOOKING_CONFIRMED', 'PAYMENT_SUCCESS', 'REFUND_PROCESSED', 'SCHEDULE_CHANGED', 'TICKET_CANCELLED') NOT NULL,
    user_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_notifications_user (user_id),
    CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
