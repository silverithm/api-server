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

/**
 * 송영 출퇴근을 찍은 기록 — 성공과 실패를 모두 남긴다. 어느 방식이 현장에서 잘 되는지(어디서 막히는지)
 * 비교하려는 실험이라 실패한 시도가 성공만큼 중요하다.
 */
@Entity
@Table(name = "lab_transport_checks")
@Getter
@NoArgsConstructor
public class LabTransportCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "checked_at", nullable = false)
    private LocalDateTime checkedAt;

    @Column(name = "mode", nullable = false, length = 3)
    private String mode;

    @Column(name = "method", nullable = false, length = 12)
    private String method;

    @Column(name = "result", nullable = false, length = 24)
    private String result;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "accuracy_m")
    private Double accuracyM;

    @Column(name = "distance_m")
    private Integer distanceM;

    @Column(name = "home_elderly_id")
    private Long homeElderlyId;

    @Column(name = "vehicle_id")
    private Long vehicleId;

    @Column(name = "trip_id")
    private Long tripId;

    @Column(name = "photo_path", length = 300)
    private String photoPath;

    @Column(name = "photo_latitude")
    private Double photoLatitude;

    @Column(name = "photo_longitude")
    private Double photoLongitude;

    @Column(name = "photo_taken_at")
    private LocalDateTime photoTakenAt;

    @Column(name = "location_source", length = 5)
    private String locationSource;

    @Column(name = "detail", length = 200)
    private String detail;

    public LabTransportCheck(Long companyId, Long memberId, LocalDateTime checkedAt, String mode, String method) {
        this.companyId = companyId;
        this.memberId = memberId;
        this.checkedAt = checkedAt;
        this.mode = mode;
        this.method = method;
    }

    public LabTransportCheck live(Double latitude, Double longitude, Double accuracyM) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.accuracyM = accuracyM;
        return this;
    }

    public LabTransportCheck photo(Double latitude, Double longitude, LocalDateTime takenAt) {
        this.photoLatitude = latitude;
        this.photoLongitude = longitude;
        this.photoTakenAt = takenAt;
        return this;
    }

    public LabTransportCheck links(Long homeElderlyId, Long vehicleId, Long tripId) {
        this.homeElderlyId = homeElderlyId;
        this.vehicleId = vehicleId;
        this.tripId = tripId;
        return this;
    }

    public LabTransportCheck source(String locationSource) {
        this.locationSource = locationSource;
        return this;
    }

    public LabTransportCheck photoPath(String photoPath) {
        this.photoPath = photoPath;
        return this;
    }

    public LabTransportCheck outcome(String result, Integer distanceM, String detail) {
        this.result = result;
        this.distanceM = distanceM;
        this.detail = detail == null || detail.length() <= 200 ? detail : detail.substring(0, 200);
        return this;
    }
}
