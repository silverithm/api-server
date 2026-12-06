package com.silverithm.vehicleplacementsystem.entity;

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

/** 송영 담당 — 어르신 댁 근처에서 출퇴근할 수 있는 사람. person_key는 직원 "12" / 관리자 "admin_3". */
@Entity
@Table(name = "attendance_transport_staff", uniqueConstraints =
        @UniqueConstraint(name = "uk_attendance_transport_staff", columnNames = {"company_id", "person_key"}))
@Getter
@NoArgsConstructor
public class AttendanceTransportStaff {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "person_key", nullable = false, length = 20)
    private String personKey;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public AttendanceTransportStaff(Long companyId, String personKey, LocalDateTime createdAt) {
        this.companyId = companyId;
        this.personKey = personKey;
        this.createdAt = createdAt;
    }
}
