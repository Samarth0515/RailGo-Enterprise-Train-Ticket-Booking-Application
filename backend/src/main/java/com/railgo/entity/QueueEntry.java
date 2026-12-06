package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "queue_entries", uniqueConstraints = {
        @UniqueConstraint(name = "uk_qe_queue_ref", columnNames = {"queue_ref"}),
        @UniqueConstraint(name = "uk_qe_passenger", columnNames = {"passenger_id"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueueEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "queue_ref", nullable = false, length = 64)
    private String queueRef;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "passenger_id", nullable = false)
    private Passenger passenger;

    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "train_schedule_id", nullable = false)
    private TrainSchedule trainSchedule;

    @Enumerated(EnumType.STRING)
    @Column(name = "coach_type", nullable = false)
    private CoachType coachType;

    @Enumerated(EnumType.STRING)
    @Column(name = "quota_code", nullable = false)
    private QuotaCode quotaCode;

    @Column(name = "from_stop_number", nullable = false)
    private Integer fromStopNumber;

    @Column(name = "to_stop_number", nullable = false)
    private Integer toStopNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "queue_type", nullable = false)
    private QueueEntryType queueType;

    /**
     * Immutable booking-time sequence number assigned strictly at payment capture.
     */
    @Column(name = "original_queue_number", nullable = false)
    private Integer originalQueueNumber;

    @Column(name = "current_position", nullable = false)
    private Integer currentPosition;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private QueueEntryStatus status = QueueEntryStatus.PENDING_PAYMENT;

    @Column(name = "allocated_seat_id")
    private Long allocatedSeatId;

    @Column(name = "promoted_at")
    private Instant promotedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Builder.Default
    private Long version = 0L;
}
