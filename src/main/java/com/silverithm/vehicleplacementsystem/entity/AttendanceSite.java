package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 기관의 출퇴근 장소 — QR 토큰과 위치·반경. 기관마다 한 줄. */
@Entity
@Table(name = "attendance_site", uniqueConstraints = {
        @UniqueConstraint(name = "uk_attendance_site_company", columnNames = "company_id"),
        @UniqueConstraint(name = "uk_attendance_site_token", columnNames = "qr_token")})
@Getter
@NoArgsConstructor
public class AttendanceSite {

    public static final int DEFAULT_RADIUS_M = 100;
    public static final int DEFAULT_HOME_RADIUS_M = 150;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "company_id", nullable = false)
    private Company company;

    @Column(name = "qr_token", nullable = false, length = 64)
    private String qrToken;

    private Double latitude;

    private Double longitude;

    @Column(name = "radius_m", nullable = false)
    private int radiusM = DEFAULT_RADIUS_M;

    @Column(name = "address_label", length = 200)
    private String addressLabel;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "updated_by_name", length = 50)
    private String updatedByName;

    /** 어르신 댁 근처 출퇴근 — 켜면 모든 직원·관리자 */
    @Column(name = "home_check_on", nullable = false)
    private boolean homeCheckOn = false;

    @Column(name = "home_radius_m", nullable = false)
    private int homeRadiusM = DEFAULT_HOME_RADIUS_M;

    /** 직원이 위치 없는 어르신 댁을 댁 앞에서 등록할 수 있다 */
    @Column(name = "home_register_on", nullable = false)
    private boolean homeRegisterOn = false;

    public AttendanceSite(Company company, String qrToken, Double latitude, Double longitude, String addressLabel) {
        this.company = company;
        this.qrToken = qrToken;
        this.latitude = latitude;
        this.longitude = longitude;
        this.addressLabel = addressLabel;
        this.updatedAt = LocalDateTime.now();
    }

    public boolean isConfigured() {
        return latitude != null && longitude != null;
    }

    public void relocate(double latitude, double longitude, int radiusM, String addressLabel, String by) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.radiusM = radiusM;
        this.addressLabel = addressLabel;
        touch(by);
    }

    public void reissue(String newToken, String by) {
        this.qrToken = newToken;
        touch(by);
    }

    public void updateHomeCheck(boolean on, int radiusM, boolean registerOn, String by) {
        this.homeCheckOn = on;
        this.homeRadiusM = radiusM;
        this.homeRegisterOn = registerOn;
        touch(by);
    }

    private void touch(String by) {
        this.updatedAt = LocalDateTime.now();
        this.updatedByName = by;
    }
}
