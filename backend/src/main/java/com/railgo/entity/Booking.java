package com.railgo.entity;

import com.fasterxml.jackson.annotation.JsonManagedReference;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "bookings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Booking {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 12)
    private String pnr;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "train_schedule_id", nullable = false)
    private TrainSchedule trainSchedule;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "from_station_id", nullable = false)
    private Station fromStation;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "to_station_id", nullable = false)
    private Station toStation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CoachType coachType;

    @Column(nullable = false)
    private LocalDate journeyDate;

    @Builder.Default
    private LocalDateTime bookingDate = LocalDateTime.now();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private BookingStatus status = BookingStatus.CONFIRMED;

    @Enumerated(EnumType.STRING)
    @Column(name = "quota_code", nullable = false)
    @Builder.Default
    private QuotaCode quotaCode = QuotaCode.GENERAL;

    @Column(nullable = false)
    private Double baseFare;

    @Column(nullable = false)
    private Double reservationFee;

    @Column(nullable = false)
    private Double gst;

    @Column(nullable = false)
    private Double totalAmount;

    private Double cancellationRefund;

    private LocalDateTime cancelledAt;

    @Column(name = "snapshot_train_number", length = 10)
    private String snapshotTrainNumber;

    @Column(name = "snapshot_train_name")
    private String snapshotTrainName;

    @Column(name = "snapshot_from_station_code", length = 10)
    private String snapshotFromStationCode;

    @Column(name = "snapshot_from_station_name")
    private String snapshotFromStationName;

    @Column(name = "snapshot_to_station_code", length = 10)
    private String snapshotToStationCode;

    @Column(name = "snapshot_to_station_name")
    private String snapshotToStationName;

    @Column(name = "snapshot_departure_time", length = 20)
    private String snapshotDepartureTime;

    @Column(name = "snapshot_arrival_time", length = 20)
    private String snapshotArrivalTime;

    @Column(name = "snapshot_route_version")
    private Integer snapshotRouteVersion;

    @Column(name = "from_stop_number")
    private Integer fromStopNumber;

    @Column(name = "to_stop_number")
    private Integer toStopNumber;

    @Column(name = "boarding_date")
    private LocalDate boardingDate;

    @Column(name = "arrival_date")
    private LocalDate arrivalDate;

    @Column(name = "departure_instant")
    private Instant departureInstant;

    @Column(name = "arrival_instant")
    private Instant arrivalInstant;

    @Column(name = "hold_id", length = 64)
    private String holdId;

    @Column(name = "fare_policy_version", length = 32)
    private String farePolicyVersion;

    @Column(name = "base_fare_minor")
    private Long baseFareMinor;

    @Column(name = "reservation_fee_minor")
    private Long reservationFeeMinor;

    @Column(name = "gst_minor")
    private Long gstMinor;

    @Column(name = "total_amount_minor")
    private Long totalAmountMinor;

    @Column(name = "verification_token", unique = true, length = 64)
    private String verificationToken;

    @OneToMany(mappedBy = "booking", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JsonManagedReference("booking-passengers")
    @Builder.Default
    private List<Passenger> passengers = new ArrayList<>();

    @PrePersist
    public void prePersist() {
        if (this.verificationToken == null || this.verificationToken.isBlank()) {
            this.verificationToken = java.util.UUID.randomUUID().toString().replace("-", "");
        }
    }
}
