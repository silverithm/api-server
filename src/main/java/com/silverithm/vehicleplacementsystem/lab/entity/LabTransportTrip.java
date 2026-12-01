package com.silverithm.vehicleplacementsystem.lab.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 송영 운행 — 기사 한 명의 등원/하원 한 번. 시작과 끝 사이의 위치 점은 lab_transport_trip_points에 쌓인다. */
@Entity
@Table(name = "lab_transport_trips")
@Getter
@NoArgsConstructor
public class LabTransportTrip {

    public static final String ACTIVE = "ACTIVE";
    public static final String ENDED = "ENDED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "vehicle_id")
    private Long vehicleId;

    @Column(name = "direction", nullable = false, length = 8)
    private String direction;

    @Column(name = "run_date", nullable = false)
    private LocalDate runDate;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "start_lat")
    private Double startLat;

    @Column(name = "start_lng")
    private Double startLng;

    @Column(name = "end_lat")
    private Double endLat;

    @Column(name = "end_lng")
    private Double endLng;

    @Column(name = "status", nullable = false, length = 8)
    private String status = ACTIVE;

    public LabTransportTrip(Long companyId, Long memberId, Long vehicleId, String direction, LocalDateTime now,
                            Double startLat, Double startLng) {
        this.companyId = companyId;
        this.memberId = memberId;
        this.vehicleId = vehicleId;
        this.direction = direction;
        this.runDate = now.toLocalDate();
        this.startedAt = now;
        this.startLat = startLat;
        this.startLng = startLng;
    }

    public boolean isActive() {
        return ACTIVE.equals(status);
    }

    public void end(LocalDateTime at, Double lat, Double lng) {
        this.endedAt = at;
        this.endLat = lat;
        this.endLng = lng;
        this.status = ENDED;
    }
}
