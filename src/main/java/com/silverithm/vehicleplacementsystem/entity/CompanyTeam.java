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

/** 기관이 만든 팀. 이름은 기관 안에서 하나뿐이고, 직원은 여러 팀에 들어갈 수 있다. */
@Entity
@Table(name = "company_team", uniqueConstraints = @UniqueConstraint(name = "uk_company_team_name",
        columnNames = {"company_id", "name"}))
@Getter
@NoArgsConstructor
public class CompanyTeam {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(nullable = false, length = 20)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public CompanyTeam(Long companyId, String name, int sortOrder) {
        this.companyId = companyId;
        this.name = name;
        this.sortOrder = sortOrder;
        this.createdAt = LocalDateTime.now();
    }

    public void rename(String name) {
        this.name = name;
    }

    public void moveTo(int sortOrder) {
        this.sortOrder = sortOrder;
    }
}
