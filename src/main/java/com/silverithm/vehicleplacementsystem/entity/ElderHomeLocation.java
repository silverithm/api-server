package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 어르신 댁 위치 — 직원이 댁 근처에서 출퇴근할 때 잰다.
 * source: ADDRESS(주소로 찾음) · MAP(관리자가 지도에서) · DRIVER(직원이 댁 앞에서).
 */
@Entity
@Table(name = "elder_home_location")
@Getter
@NoArgsConstructor
public class ElderHomeLocation {

    public static final String ADDRESS = "ADDRESS";
    public static final String MAP = "MAP";
    public static final String DRIVER = "DRIVER";

    @Id
    @Column(name = "elderly_id")
    private Long elderlyId;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    @Column(nullable = false, length = 8)
    private String source;

    @Column(name = "set_by_name", length = 50)
    private String setByName;

    @Column(name = "set_at", nullable = false)
    private LocalDateTime setAt;

    /** 이 자리의 주소(카카오 좌표→주소). null = 아직 안 찾음, "" = 찾아봤지만 없음 */
    @Column(name = "place_address", length = 200)
    private String placeAddress;

    public ElderHomeLocation(Long elderlyId, Long companyId) {
        this.elderlyId = elderlyId;
        this.companyId = companyId;
    }

    public ElderHomeLocation place(double latitude, double longitude, String source, String by, LocalDateTime at) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.source = source;
        this.setByName = by == null ? null : (by.length() > 50 ? by.substring(0, 50) : by);
        this.setAt = at;
        this.placeAddress = null;
        return this;
    }

    /** 자리 주소를 적는다 — 못 찾았으면 ""(다시 찾지 않게) */
    public ElderHomeLocation withPlaceAddress(String address) {
        String a = address == null ? "" : address.trim();
        this.placeAddress = a.length() > 200 ? a.substring(0, 200) : a;
        return this;
    }
}
