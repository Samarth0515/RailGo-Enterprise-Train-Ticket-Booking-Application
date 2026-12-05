package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "booking_migration_quarantine")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BookingMigrationQuarantine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false)
    private Long bookingId;

    @Column(nullable = false, length = 12)
    private String pnr;

    @Column(name = "train_schedule_id", nullable = false)
    private Long trainScheduleId;

    @Column(name = "passenger_id")
    private Long passengerId;

    @Column(name = "allocated_coach")
    private String allocatedCoach;

    @Column(name = "allocated_seat_number")
    private Integer allocatedSeatNumber;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "quarantined_at", nullable = false)
    private LocalDateTime quarantinedAt;
}
