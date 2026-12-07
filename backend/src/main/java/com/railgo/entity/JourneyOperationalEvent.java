package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "journey_operational_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JourneyOperationalEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "train_schedule_id", nullable = false)
    private TrainSchedule trainSchedule;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 48)
    private JourneyOperationalEventType eventType;

    @Column(name = "delay_minutes")
    private Integer delayMinutes;

    @Column(name = "platform_override", length = 24)
    private String platformOverride;

    @Column(name = "rescheduled_departure_time", length = 16)
    private String rescheduledDepartureTime;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(name = "effective_at")
    private Instant effectiveAt;

    @Column(name = "affected_bookings_count", nullable = false)
    @Builder.Default
    private Integer affectedBookingsCount = 0;

    @Column(name = "refunded_bookings_count", nullable = false)
    @Builder.Default
    private Integer refundedBookingsCount = 0;

    @Column(name = "failed_refund_bookings_count", nullable = false)
    @Builder.Default
    private Integer failedRefundBookingsCount = 0;

    @Column(name = "actor_user_id", nullable = false)
    private Long actorUserId;

    @Column(name = "correlation_id", nullable = false, length = 64)
    private String correlationId;

    @Column(name = "created_at", nullable = false)
    @Builder.Default
    private Instant createdAt = Instant.now();
}
