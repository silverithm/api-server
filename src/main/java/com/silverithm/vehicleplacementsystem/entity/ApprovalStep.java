package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 전자결재 결재선 단계.
 * 결재선이 지정된 요청은 step_order 순서대로 승인이 진행되며,
 * 중간 단계에서 반려되면 요청 전체가 반려된다.
 */
@Entity
@Table(name = "approval_steps",
       // 한 문서에 같은 차례가 둘일 수 없다 (V1.30.0 마이그레이션과 같은 제약 — 테스트 H2 스키마에도 걸리게 적어 둔다)
       uniqueConstraints = @UniqueConstraint(
               name = "uk_approval_steps_request_order",
               columnNames = {"approval_request_id", "step_order"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalStep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approval_request_id", nullable = false)
    private ApprovalRequest approvalRequest;

    @Column(name = "step_order", nullable = false)
    private Integer stepOrder;

    // Hibernate 6는 STRING enum을 MySQL ENUM 타입으로 기대하므로 VARCHAR를 명시 (ddl-auto=validate)
    @Enumerated(EnumType.STRING)
    @Column(name = "approver_type", nullable = false, columnDefinition = "varchar(10)")
    private ApproverType approverType;

    /** 결재자 PK. 이관 문서에서 옛 결재자의 계정을 못 찾으면 null이고, 이름만 남는다 */
    @Column(name = "approver_ref_id")
    private Long approverRefId;

    // 프론트 호환용 문자열 (admin_<id> 또는 memberId) — 표시/응답 전용, 인가 매칭은 (type, refId) 사용
    @Column(name = "approver_id_legacy")
    private String approverIdLegacy;

    @Column(name = "approver_name", nullable = false)
    private String approverName;

    @Enumerated(EnumType.STRING)
    @Column(name = "role_label", nullable = false, columnDefinition = "varchar(20)")
    private StepRole roleLabel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "varchar(20)")
    private StepStatus status;

    @Column(name = "signature_url", length = 1000)
    private String signatureUrl;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    @Column(name = "reject_reason", length = 1000)
    private String rejectReason;

    /** 승인하면서 남긴 의견 (V1.95.0). 비어 있으면 의견 없이 승인 */
    @Column(name = "approver_comment", length = 1000)
    private String comment;

    /** 병렬 결재 묶음 번호 (V1.123.0). 같은 값끼리 동시에 결재한다. null = 순차 */
    @Column(name = "parallel_group")
    private Integer parallelGroup;

    /** 대결로 처리됐을 때의 원래 결재자 (V1.123.2). 대결이 아니면 모두 null */
    @Enumerated(EnumType.STRING)
    @Column(name = "delegated_from_type", columnDefinition = "varchar(10)")
    private ApproverType delegatedFromType;

    @Column(name = "delegated_from_ref_id")
    private Long delegatedFromRefId;

    @Column(name = "delegated_from_name", length = 100)
    private String delegatedFromName;

    /** 대결로 처리했을 때 실제 처리한 사람 */
    @Enumerated(EnumType.STRING)
    @Column(name = "processed_by_type", columnDefinition = "varchar(10)")
    private ApproverType processedByType;

    @Column(name = "processed_by_ref_id")
    private Long processedByRefId;

    @Column(name = "processed_by_name", length = 100)
    private String processedByName;

    /** 미결재 알림을 마지막으로 보낸 때 / 이 단계에서 보낸 횟수 (V1.123.5) */
    @Column(name = "last_reminded_at")
    private LocalDateTime lastRemindedAt;

    @Column(name = "reminder_count", nullable = false)
    @Builder.Default
    private Integer reminderCount = 0;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (status == null) {
            status = StepStatus.PENDING;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public enum ApproverType {
        ADMIN,   // AppUser (기관 관리자 계정)
        MEMBER   // Member (직원)
    }

    public enum StepRole {
        REVIEWER,  // 검토
        AGREE,     // 합의 (V1.123.0) — 반려하면 문서 전체 반려, 최종 결재가 될 수 없다
        FINAL      // 최종 결재
    }

    // ApprovalRequest.ApprovalStatus와 별개의 enum — 요청 상태 enum은 앱 호환을 위해 불변 유지
    public enum StepStatus {
        PENDING,   // 대기 (내 차례이거나 앞 단계 진행중)
        APPROVED,  // 승인
        REJECTED,  // 반려
        SKIPPED    // 건너뜀 (예약)
    }
}
