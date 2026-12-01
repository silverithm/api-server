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

/** 차에 붙인 QR의 토큰 — 차량마다 1개. 다시 만들면 옛 토큰은 무효가 된다. */
@Entity
@Table(name = "lab_transport_vehicle_qr")
@Getter
@NoArgsConstructor
public class LabTransportVehicleQr {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "vehicle_id", nullable = false, unique = true)
    private Long vehicleId;

    @Column(name = "token", nullable = false, length = 32, unique = true)
    private String token;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public LabTransportVehicleQr(Long companyId, Long vehicleId, String token, LocalDateTime now) {
        this.companyId = companyId;
        this.vehicleId = vehicleId;
        this.token = token;
        this.updatedAt = now;
    }

    public void reissue(String token, LocalDateTime now) {
        this.token = token;
        this.updatedAt = now;
    }
}
