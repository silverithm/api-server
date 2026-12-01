package com.silverithm.vehicleplacementsystem.lab.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 운행 중 위치 점 — 지도에 선으로 그린다. */
@Entity
@Table(name = "lab_transport_trip_points")
@Getter
@NoArgsConstructor
public class LabTransportTripPoint {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false)
    private Long tripId;

    @Column(name = "recorded_at", nullable = false)
    private LocalDateTime recordedAt;

    @Column(name = "latitude", nullable = false)
    private double latitude;

    @Column(name = "longitude", nullable = false)
    private double longitude;

    @Column(name = "accuracy_m")
    private Double accuracyM;

    public LabTransportTripPoint(Long tripId, LocalDateTime recordedAt, double latitude, double longitude,
                                 Double accuracyM) {
        this.tripId = tripId;
        this.recordedAt = recordedAt;
        this.latitude = latitude;
        this.longitude = longitude;
        this.accuracyM = accuracyM;
    }
}
