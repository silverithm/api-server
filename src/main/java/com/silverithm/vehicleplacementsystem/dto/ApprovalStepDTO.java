package com.silverithm.vehicleplacementsystem.dto;

import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalStepDTO {

    private Long id;
    private Integer stepOrder;
    private String approverType;   // ADMIN | MEMBER
    private String approverId;     // 프론트 호환 문자열 (admin_<id> 또는 memberId)
    private String approverName;
    private String roleLabel;      // REVIEWER | FINAL
    private String status;         // PENDING | APPROVED | REJECTED | SKIPPED
    private String signatureUrl;   // 전체 S3 URL (미서명 시 null)
    private LocalDateTime processedAt;
    private String rejectReason;
    private String comment;        // 승인하면서 남긴 의견 (없으면 null)

    /** 병렬 결재 묶음 번호 — 병렬이 아니면 키 자체가 없다 (옛 JSON 모양 그대로) */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private Integer parallelGroup;

    /** 대결로 처리된 단계의 원래 결재자·실제 처리자 이름 — 대결이 아니면 키 자체가 없다 */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String delegatedFromName;
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String processedByName;

    public static ApprovalStepDTO from(ApprovalStep step) {
        return ApprovalStepDTO.builder()
                .id(step.getId())
                .stepOrder(step.getStepOrder())
                .approverType(step.getApproverType().name())
                .approverId(step.getApproverIdLegacy())
                .approverName(step.getApproverName())
                .roleLabel(step.getRoleLabel().name())
                .status(step.getStatus().name())
                .signatureUrl(step.getSignatureUrl())
                .processedAt(step.getProcessedAt())
                .rejectReason(step.getRejectReason())
                .comment(step.getComment())
                .parallelGroup(step.getParallelGroup())
                .delegatedFromName(step.getDelegatedFromName())
                .processedByName(step.getProcessedByName())
                .build();
    }
}
