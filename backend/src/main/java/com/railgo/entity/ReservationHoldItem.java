package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "reservation_hold_items", uniqueConstraints = {
        @UniqueConstraint(name = "uk_hold_seat", columnNames = {"reservation_hold_id", "seat_id"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReservationHoldItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reservation_hold_id", nullable = false)
    private ReservationHold reservationHold;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seat_id", nullable = false)
    private Seat seat;

    @Column(name = "coach_number", nullable = false)
    private String coachNumber;

    @Column(name = "seat_number", nullable = false)
    private Integer seatNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "seat_type")
    private SeatType seatType;
}
