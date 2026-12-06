package com.railgo.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "train_schedules", uniqueConstraints = {
    @UniqueConstraint(name = "uk_train_journey_date", columnNames = {"train_id", "journeyDate"})
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TrainSchedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "train_id", nullable = false)
    private Train train;

    @Column(nullable = false)
    private LocalDate journeyDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private TrainStatus status = TrainStatus.ACTIVE;

    @Column(name = "route_version", nullable = false)
    @Builder.Default
    private Integer routeVersion = 1;

    @Column(name = "coach_version", nullable = false)
    @Builder.Default
    private Integer coachVersion = 1;

    @Column(name = "chart_prepared", nullable = false)
    @Builder.Default
    private Boolean chartPrepared = false;

    @Column(name = "chart_prepared_at")
    private Instant chartPreparedAt;
}
