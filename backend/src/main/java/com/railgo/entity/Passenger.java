package com.railgo.entity;

import com.fasterxml.jackson.annotation.JsonBackReference;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "passengers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Passenger {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    @JsonBackReference("booking-passengers")
    private Booking booking;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private Integer age;

    @Column(nullable = false, length = 10)
    private String gender; // MALE, FEMALE, OTHER

    private String seatPreference; // WINDOW, AISLE, LOWER, MIDDLE, UPPER, SIDE_LOWER, SIDE_UPPER

    @Column(nullable = true)
    private String allocatedCoach; // e.g. "B2", null while WL/RAC unseated

    @Column(nullable = true)
    private Integer allocatedSeatNumber; // e.g. 42, null while WL/RAC unseated

    @Enumerated(EnumType.STRING)
    private SeatType allocatedSeatType; // e.g. LOWER, UPPER

    @Column(name = "seat_id")
    private Long seatId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private BookingStatus status = BookingStatus.CONFIRMED;

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_status", nullable = false)
    @Builder.Default
    private ReservationStatus reservationStatus = ReservationStatus.CNF;

    @Enumerated(EnumType.STRING)
    @Column(name = "quota_code", nullable = false)
    @Builder.Default
    private QuotaCode quotaCode = QuotaCode.GENERAL;

    @Column(name = "original_queue_position")
    private Integer originalQueuePosition;

    @Column(name = "current_queue_position")
    private Integer currentQueuePosition;

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Column(name = "refund_id", length = 64)
    private String refundId;
}
