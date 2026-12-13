package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** 결재 열람·처리 감사 기록 — 켠 회사만 쓰고 수정·삭제하지 않는다 */
@Entity
@Table(name = "approval_audit_logs")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    /** 문서가 지워져도 기록은 남도록 FK 없이 번호만 둔다 */
    @Column(name = "request_id")
    private Long requestId;

    @Column(name = "actor_type", nullable = false, length = 10)
    private String actorType;

    @Column(name = "actor_ref_id")
    private Long actorRefId;

    @Column(name = "actor_name", nullable = false, length = 100)
    private String actorName;

    @Column(name = "action", nullable = false, length = 20)
    private String action;

    @Column(name = "detail", length = 2000)
    private String detail;

    @Column(name = "ip", length = 45)
    private String ip;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
