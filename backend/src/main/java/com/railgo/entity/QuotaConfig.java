package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "quota_configs", uniqueConstraints = {
        @UniqueConstraint(name = "uk_qc_schedule_class_quota", columnNames = {"train_schedule_id", "coach_type", "quota_code"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QuotaConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "train_schedule_id", nullable = false)
    private TrainSchedule trainSchedule;

    @Enumerated(EnumType.STRING)
    @Column(name = "coach_type", nullable = false)
    private CoachType coachType;

    @Enumerated(EnumType.STRING)
    @Column(name = "quota_code", nullable = false)
    private QuotaCode quotaCode;

    /**
     * Reserved seat count for dedicated quotas (e.g. TATKAL / LADIES).
     * For GENERAL, 0 means full remaining unreserved coach pool is available.
     */
    @Column(name = "allocated_seats", nullable = false)
    @Builder.Default
    private Integer allocatedSeats = 0;

    /**
     * Explicit RAC berth-sharing slots. Must remain 0 when RAC is disabled.
     */
    @Column(name = "rac_capacity", nullable = false)
    @Builder.Default
    private Integer racCapacity = 0;

    @Column(name = "waitlist_capacity", nullable = false)
    @Builder.Default
    private Integer waitlistCapacity = 0;

    @Column(name = "sales_window_start")
    private Instant salesWindowStart;

    @Column(name = "sales_window_end")
    private Instant salesWindowEnd;

    @Column(name = "max_passengers_per_booking")
    private Integer maxPassengersPerBooking;

    @Column(name = "tatkal_fee_rate", precision = 5, scale = 4)
    private BigDecimal tatkalFeeRate;

    @Column(nullable = false)
    @Builder.Default
    private Boolean enabled = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Builder.Default
    private Long version = 0L;
}
