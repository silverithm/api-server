package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "approval_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "company_id", nullable = false)
    private Company company;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_id", nullable = false)
    private ApprovalTemplate template;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false)
    private String requesterId;

    @Column(nullable = false)
    private String requesterName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ApprovalStatus status;

    // 폼 데이터 (form 타입 양식)
    @Column(name = "form_data", columnDefinition = "JSON")
    private String formData;

    // 첨부파일 정보
    @Column(length = 1000)
    private String attachmentUrl;

    @Column(length = 500)
    private String attachmentFileName;

    @Column
    private Long attachmentFileSize;

    // 처리 정보
    @Column
    private String processedBy;

    @Column
    private String processedByName;

    @Column
    private LocalDateTime processedAt;

    @Column(length = 1000)
    private String rejectReason;

    // 결재선 (없으면 legacy 단일 승인 방식)
    @OneToMany(mappedBy = "approvalRequest", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("stepOrder ASC")
    @Builder.Default
    private List<ApprovalStep> steps = new ArrayList<>();

    // 열람 대상 (관리자·기안자·결재선 참여자는 여기에 없어도 볼 수 있다)
    @OneToMany(mappedBy = "approvalRequest", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<ApprovalRequestViewer> viewers = new ArrayList<>();

    // 첨부가 여럿인 문서(주로 이관 문서)의 나머지 파일 — 대표 파일은 attachmentUrl에 그대로 둔다
    @OneToMany(mappedBy = "approvalRequest", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    @Builder.Default
    private List<ApprovalRequestAttachment> extraAttachments = new ArrayList<>();

    /** 다른 시스템에서 옮겨온 완료 문서인지 — 참이면 결재를 다시 진행할 수 없다 */
    @Column(name = "is_imported", nullable = false)
    @Builder.Default
    private Boolean isImported = false;

    @Column(name = "imported_source", length = 50)
    private String importedSource;

    /** 원본 시스템의 문서번호. 우리 채번(docNumber)과 충돌하지 않게 따로 둔다 */
    @Column(name = "external_doc_number", length = 100)
    private String externalDocNumber;

    @Column(name = "imported_at")
    private LocalDateTime importedAt;

    /**
     * 이 기안이 고쳐 올린 원본(반려 건). 없으면 처음 올린 기안이다.
     *
     * 반려된 문서를 되살려 다시 상신하지 않는 이유: 반려 사유와 결재자 서명이
     * approval_step에 붙어 있어, 재상신하며 스텝을 다시 쓰면 그 기록이 지워진다.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "revised_from_id")
    private ApprovalRequest revisedFrom;

    /** 차수. 처음 올린 기안이 1, 고쳐 올릴 때마다 +1 */
    @Builder.Default
    @Column(name = "revision", nullable = false)
    private Integer revision = 1;

    @Column(name = "doc_number", length = 50)
    private String docNumber;

    @Column(name = "doc_number_display", length = 50)
    private String docNumberDisplay;

    @Column(name = "current_step_order")
    private Integer currentStepOrder;

    /** 시행문 수신처·시행한 때·시행한 사람 (V1.123.7). 시행하지 않았으면 모두 null */
    @Column(name = "recipient_text", length = 500)
    private String recipientText;

    @Column(name = "enforced_at")
    private LocalDateTime enforcedAt;

    @Column(name = "enforced_by_name", length = 100)
    private String enforcedByName;

    /** 문서형 임시저장 충돌 감지 번호 — 저장할 때마다 +1. 칸 조립식은 0 그대로 */
    @Column(name = "doc_rev", nullable = false)
    @Builder.Default
    private Integer docRev = 0;

    /** 폼·혼합 양식을 '문서로 쓰기'(진짜 문서 편집)로 기안했는지 — 본문은 문서형과 같은 방식으로 저장한다 */
    @Column(name = "doc_mode", nullable = false)
    @Builder.Default
    private boolean docMode = false;

    /** 문서형 검색용 글자(머리칸 th 제외). 칸 조립식은 null */
    @Column(name = "doc_text", columnDefinition = "MEDIUMTEXT")
    private String docText;

    @Column(name = "has_approval_line", nullable = false)
    @Builder.Default
    private Boolean hasApprovalLine = false;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        // 이관 문서는 원본 기안일을 그대로 써야 결재함 기간 필터에 제자리로 잡힌다.
        // 새 문서는 언제나 null로 들어오므로 기존 동작은 그대로다.
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        updatedAt = LocalDateTime.now();
        if (status == null) {
            status = ApprovalStatus.PENDING;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public boolean hasSteps() {
        return Boolean.TRUE.equals(hasApprovalLine) && steps != null && !steps.isEmpty();
    }

    public ApprovalStep currentStep() {
        if (!hasSteps() || currentStepOrder == null) {
            return null;
        }

        return steps.stream()
                .filter(step -> currentStepOrder.equals(step.getStepOrder()))
                .findFirst()
                .orElse(null);
    }

    /**
     * 지금 열려 있는 결재 단계들. 순차 결재선이면 currentStep() 하나뿐이고,
     * 병렬 묶음이면 같은 묶음의 아직 대기 중인 단계가 모두 들어 있다.
     */
    public List<ApprovalStep> openSteps() {
        ApprovalStep current = currentStep();
        if (current == null) {
            return List.of();
        }
        Integer group = current.getParallelGroup();
        if (group == null) {
            return List.of(current);
        }
        return steps.stream()
                .filter(s -> group.equals(s.getParallelGroup()) && s.getStatus() == ApprovalStep.StepStatus.PENDING)
                .sorted(java.util.Comparator.comparing(ApprovalStep::getStepOrder))
                .toList();
    }

    /** 열린 단계 중 이 사람의 단계. 없으면 null */
    public ApprovalStep openStepOf(ApprovalStep.ApproverType type, Long refId) {
        for (ApprovalStep s : openSteps()) {
            if (s.getApproverType() == type && refId != null && refId.equals(s.getApproverRefId())) {
                return s;
            }
        }
        return null;
    }

    public boolean isFinalStep(ApprovalStep step) {
        return step != null && step.getRoleLabel() == ApprovalStep.StepRole.FINAL;
    }

    public enum ApprovalStatus {
        /**
         * 임시저장. 아직 상신하지 않은 문서로 기안자 본인에게만 보이고 결재함에는 뜨지 않는다.
         * 공문은 한 번에 다 쓰기 어려워, 중간까지 적어두었다가 나중에 마저 쓰는 경우가 많다.
         */
        DRAFT,
        PENDING,    // 대기중
        APPROVED,   // 승인됨
        REJECTED    // 반려됨
    }
}
