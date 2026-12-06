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

/** QR·어르신 댁으로 찍어 본 모든 시도 — 실패한 것도 남긴다(관리자가 '오늘 거절된 시도'로 본다). */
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

    /** 관리자 계정이 찍었으면 app_user id (member_id는 null) */
    @Column(name = "admin_user_id")
    private Long adminUserId;

    /** QR | HOME — 옛 기록은 null(=QR) */
    @Column(length = 10)
    private String method;

    /** HOME이면 가장 가까운 어르신 */
    @Column(name = "elderly_id")
    private Long elderlyId;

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

    /** 누가(직원/관리자) 어떤 방식으로 찍었는지 덧붙인다 */
    public AttendanceScanLog by(Long adminUserId, String method, Long elderlyId) {
        this.adminUserId = adminUserId;
        this.method = method;
        this.elderlyId = elderlyId;
        return this;
    }
}
