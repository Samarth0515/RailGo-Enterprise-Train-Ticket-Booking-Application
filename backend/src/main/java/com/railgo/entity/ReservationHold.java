package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "reservation_holds", uniqueConstraints = {
        @UniqueConstraint(name = "uk_reservation_holds_hold_id", columnNames = {"hold_id"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReservationHold {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "hold_id", nullable = false, length = 64)
    private String holdId;

    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "train_schedule_id", nullable = false)
    private TrainSchedule trainSchedule;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "from_station_id", nullable = false)
    private Station fromStation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "to_station_id", nullable = false)
    private Station toStation;

    @Column(name = "from_stop_number", nullable = false)
    private Integer fromStopNumber;

    @Column(name = "to_stop_number", nullable = false)
    private Integer toStopNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "coach_type", nullable = false)
    private CoachType coachType;

    @Enumerated(EnumType.STRING)
    @Column(name = "quota_code", nullable = false)
    @Builder.Default
    private QuotaCode quotaCode = QuotaCode.GENERAL;

    @Column(name = "route_version", nullable = false)
    private Integer routeVersion;

    @Column(name = "seat_count", nullable = false)
    private Integer seatCount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private HoldStatus status = HoldStatus.ACTIVE;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "policy_version", nullable = false, length = 32)
    private String policyVersion;

    @Column(name = "base_fare_minor", nullable = false)
    private Long baseFareMinor;

    @Column(name = "reservation_fee_minor", nullable = false)
    private Long reservationFeeMinor;

    @Column(name = "gst_minor", nullable = false)
    private Long gstMinor;

    @Column(name = "total_amount_minor", nullable = false)
    private Long totalAmountMinor;

    @Column(name = "confirmed_booking_id")
    private Long confirmedBookingId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Builder.Default
    private Long version = 0L;

    @OneToMany(mappedBy = "reservationHold", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<ReservationHoldItem> items = new ArrayList<>();
}
