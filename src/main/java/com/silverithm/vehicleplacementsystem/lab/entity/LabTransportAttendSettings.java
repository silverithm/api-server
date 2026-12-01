package com.silverithm.vehicleplacementsystem.lab.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 송영 출퇴근 설정 — 기관마다 1줄. 다섯 방식을 하나씩 켜고 끄며 비교하려고 방식별 스위치를 둔다. */
@Entity
@Table(name = "lab_transport_attend_settings", uniqueConstraints = @UniqueConstraint(
        name = "uk_lab_transport_attend_settings_company", columnNames = "company_id"))
@Getter
@NoArgsConstructor
public class LabTransportAttendSettings {

    public static final int DEFAULT_HOME_RADIUS_M = 150;
    public static final int DEFAULT_AREA_KM = 10;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "home_on", nullable = false)
    private boolean homeOn = true;

    @Column(name = "photo_on", nullable = false)
    private boolean photoOn = true;

    @Column(name = "free_on", nullable = false)
    private boolean freeOn = true;

    @Column(name = "vehicle_qr_on", nullable = false)
    private boolean vehicleQrOn = true;

    @Column(name = "trip_on", nullable = false)
    private boolean tripOn = true;

    @Column(name = "home_radius_m", nullable = false)
    private int homeRadiusM = DEFAULT_HOME_RADIUS_M;

    @Column(name = "area_km", nullable = false)
    private int areaKm = DEFAULT_AREA_KM;

    @Column(name = "trip_attendance", nullable = false)
    private boolean tripAttendance = true;

    /** 쉼표로 이은 직원 id */
    @Column(name = "free_member_ids", length = 1000)
    private String freeMemberIds;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "updated_by_name", length = 50)
    private String updatedByName;

    public LabTransportAttendSettings(Long companyId) {
        this.companyId = companyId;
    }

    public void apply(boolean homeOn, boolean photoOn, boolean freeOn, boolean vehicleQrOn, boolean tripOn,
                      int homeRadiusM, int areaKm, boolean tripAttendance, List<Long> freeIds, String by,
                      LocalDateTime now) {
        this.homeOn = homeOn;
        this.photoOn = photoOn;
        this.freeOn = freeOn;
        this.vehicleQrOn = vehicleQrOn;
        this.tripOn = tripOn;
        this.homeRadiusM = homeRadiusM;
        this.areaKm = areaKm;
        this.tripAttendance = tripAttendance;
        this.freeMemberIds = freeIds.isEmpty() ? null
                : String.join(",", freeIds.stream().map(String::valueOf).toList());
        this.updatedAt = now;
        this.updatedByName = by;
    }

    /** 송영 담당으로 지정된 직원 id들 — 깨진 조각은 건너뛴다 */
    public Set<Long> freeIds() {
        Set<Long> ids = new LinkedHashSet<>();
        if (freeMemberIds == null) {
            return ids;
        }
        for (String part : freeMemberIds.split(",")) {
            try {
                ids.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // 건너뛴다
            }
        }
        return ids;
    }
}
