package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "seat_leg_inventories", uniqueConstraints = {
        @UniqueConstraint(name = "uk_schedule_seat_leg", columnNames = {"train_schedule_id", "seat_id", "leg_index"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SeatLegInventory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "train_schedule_id", nullable = false)
    private TrainSchedule trainSchedule;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seat_id", nullable = false)
    private Seat seat;

    /**
     * 1-based adjacent leg index representing travel from stopNumber = legIndex
     * to stopNumber = legIndex + 1.
     */
    @Column(name = "leg_index", nullable = false)
    private Integer legIndex;

    @Column(name = "from_stop_number", nullable = false)
    private Integer fromStopNumber;

    @Column(name = "to_stop_number", nullable = false)
    private Integer toStopNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private SeatLegStatus status = SeatLegStatus.AVAILABLE;

    @Column(name = "locked_until")
    private LocalDateTime lockedUntil;

    @Column(name = "locked_by_user_id")
    private Long lockedByUserId;

    @Column(name = "hold_id", length = 64)
    private String holdId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id")
    private Booking booking;

    @Version
    @Builder.Default
    private Long version = 0L;
}
