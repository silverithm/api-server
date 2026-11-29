package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 팀에 들어 있는 직원 (members 행만 — 관리자 계정은 팀에 들어가지 않는다) */
@Entity
@Table(name = "company_team_member", uniqueConstraints = @UniqueConstraint(name = "uk_company_team_member",
        columnNames = {"team_id", "member_id"}))
@Getter
@NoArgsConstructor
public class CompanyTeamMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "team_id", nullable = false)
    private Long teamId;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    public CompanyTeamMember(Long teamId, Long memberId) {
        this.teamId = teamId;
        this.memberId = memberId;
    }
}
