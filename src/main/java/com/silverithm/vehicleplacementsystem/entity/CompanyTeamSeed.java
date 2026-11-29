package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 기본 팀을 이미 한 번 채운 기관의 표시 — 관리자가 팀을 전부 지워도 다시 채우지 않는다 */
@Entity
@Table(name = "company_team_seed")
@Getter
@NoArgsConstructor
public class CompanyTeamSeed {

    @Id
    @Column(name = "company_id")
    private Long companyId;

    @Column(name = "seeded_at", nullable = false)
    private LocalDateTime seededAt;

    public CompanyTeamSeed(Long companyId) {
        this.companyId = companyId;
        this.seededAt = LocalDateTime.now();
    }
}
