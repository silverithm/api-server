package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 결재 위임 — 맡기는 사람(from)의 결재를 기간 동안 맡는 사람(to)이 대신 처리한다.
 * scope=ALL 이 '대결'(부재 중 전부), scope=TEMPLATE 이 '위임전결'(특정 양식만).
 * 재위임은 없다: 결재선의 결재자 본인이 맡긴 위임만 적용한다.
 */
@Entity
@Table(name = "approval_delegations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalDelegation {

    public static final String SCOPE_ALL = "ALL";
    public static final String SCOPE_TEMPLATE = "TEMPLATE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_type", nullable = false, columnDefinition = "varchar(10)")
    private ApprovalStep.ApproverType fromType;

    @Column(name = "from_ref_id", nullable = false)
    private Long fromRefId;

    @Column(name = "from_name", nullable = false, length = 100)
    private String fromName;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_type", nullable = false, columnDefinition = "varchar(10)")
    private ApprovalStep.ApproverType toType;

    @Column(name = "to_ref_id", nullable = false)
    private Long toRefId;

    @Column(name = "to_name", nullable = false, length = 100)
    private String toName;

    @Column(name = "start_at", nullable = false)
    private LocalDateTime startAt;

    @Column(name = "end_at", nullable = false)
    private LocalDateTime endAt;

    @Column(name = "scope", nullable = false, length = 10)
    private String scope;

    @Column(name = "template_id")
    private Long templateId;

    @Column(name = "reason", length = 200)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(name = "created_by_type", nullable = false, columnDefinition = "varchar(10)")
    private ApprovalStep.ApproverType createdByType;

    @Column(name = "created_by_ref_id", nullable = false)
    private Long createdByRefId;

    @Column(name = "created_by_name", nullable = false, length = 100)
    private String createdByName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    public boolean isActiveAt(LocalDateTime now) {
        return revokedAt == null && !now.isBefore(startAt) && !now.isAfter(endAt);
    }

    /** 예정 | 진행 중 | 끝남 | 철회 */
    public String statusAt(LocalDateTime now) {
        if (revokedAt != null) {
            return "철회";
        }
        if (now.isBefore(startAt)) {
            return "예정";
        }
        return now.isAfter(endAt) ? "끝남" : "진행 중";
    }

    public boolean appliesTo(Long requestTemplateId) {
        return SCOPE_ALL.equals(scope) || (templateId != null && templateId.equals(requestTemplateId));
    }
}
