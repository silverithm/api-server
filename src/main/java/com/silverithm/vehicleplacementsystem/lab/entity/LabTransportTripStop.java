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

/** 운행 중 어르신을 태운(BOARD) 또는 내린(ALIGHT) 자리 */
@Entity
@Table(name = "lab_transport_trip_stops")
@Getter
@NoArgsConstructor
public class LabTransportTripStop {

    public static final String BOARD = "BOARD";
    public static final String ALIGHT = "ALIGHT";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trip_id", nullable = false)
    private Long tripId;

    @Column(name = "elderly_id", nullable = false)
    private Long elderlyId;

    @Column(name = "kind", nullable = false, length = 6)
    private String kind;

    @Column(name = "stop_at", nullable = false)
    private LocalDateTime stopAt;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "accuracy_m")
    private Double accuracyM;

    public LabTransportTripStop(Long tripId, Long elderlyId, String kind, LocalDateTime stopAt, Double latitude,
                                Double longitude, Double accuracyM) {
        this.tripId = tripId;
        this.elderlyId = elderlyId;
        this.kind = kind;
        this.stopAt = stopAt;
        this.latitude = latitude;
        this.longitude = longitude;
        this.accuracyM = accuracyM;
    }
}
