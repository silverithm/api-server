package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** QR을 찍어 본 모든 시도 — 실패한 것도 남긴다(관리자가 '오늘 거절된 시도'로 본다). */
@Entity
@Table(name = "attendance_scan_log")
@Getter
@NoArgsConstructor
public class AttendanceScanLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "member_id")
    private Long memberId;

    @Column(name = "scanned_at", nullable = false)
    private LocalDateTime scannedAt;

    private Double latitude;

    private Double longitude;

    @Column(name = "accuracy_m")
    private Double accuracyM;

    @Column(name = "distance_m")
    private Integer distanceM;

    @Column(nullable = false, length = 30)
    private String result;

    public AttendanceScanLog(Long companyId, Long memberId, LocalDateTime scannedAt, Double latitude,
                             Double longitude, Double accuracyM, Integer distanceM, String result) {
        this.companyId = companyId;
        this.memberId = memberId;
        this.scannedAt = scannedAt;
        this.latitude = latitude;
        this.longitude = longitude;
        this.accuracyM = accuracyM;
        this.distanceM = distanceM;
        this.result = result;
    }
}
