package com.silverithm.vehicleplacementsystem.lab.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 어르신 댁 위치 — 기관 x 어르신 1건. 주소→좌표 변환이 없어 사람이 모은다:
 * 기사가 댁 앞에서 누르거나(DRIVER), 송영 중 태움·내림에서 배우거나(TRIP), 관리자가 지도를 눌러 찍는다(ADMIN).
 */
@Entity
@Table(name = "lab_transport_homes", uniqueConstraints = @UniqueConstraint(
        name = "uk_lab_transport_homes_elder", columnNames = {"company_id", "elderly_id"}))
@Getter
@NoArgsConstructor
public class LabTransportHome {

    public static final String DRIVER = "DRIVER";
    public static final String TRIP = "TRIP";
    public static final String ADMIN = "ADMIN";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "elderly_id", nullable = false)
    private Long elderlyId;

    @Column(name = "latitude", nullable = false)
    private double latitude;

    @Column(name = "longitude", nullable = false)
    private double longitude;

    @Column(name = "accuracy_m")
    private Double accuracyM;

    @Column(name = "source", nullable = false, length = 8)
    private String source;

    @Column(name = "set_by_name", length = 50)
    private String setByName;

    @Column(name = "set_at", nullable = false)
    private LocalDateTime setAt;

    public LabTransportHome(Long companyId, Long elderlyId) {
        this.companyId = companyId;
        this.elderlyId = elderlyId;
    }

    public void place(double latitude, double longitude, Double accuracyM, String source, String by,
                      LocalDateTime now) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.accuracyM = accuracyM;
        this.source = source;
        this.setByName = by;
        this.setAt = now;
    }
}
