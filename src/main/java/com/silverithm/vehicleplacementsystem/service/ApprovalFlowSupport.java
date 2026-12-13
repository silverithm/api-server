package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.ApprovalLineEntryDTO;
import com.silverithm.vehicleplacementsystem.dto.CreateApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.exception.ApprovalDocException;

/**
 * 결재 흐름 묶음(합의·병렬·위임 등) 클라이언트 게이팅.
 * 새 헤더 {@code X-Carev-Flow: 1} 이 없으면 옛 앱/웹이므로 새 개념을 옛 모양으로 내린다.
 */
public final class ApprovalFlowSupport {

    public static final String FLOW_HEADER = "X-Carev-Flow";

    private ApprovalFlowSupport() {
    }

    public static boolean isFlowClient(String header) {
        return header != null && header.trim().equals("1");
    }

    /** 합의·병렬 필드를 쓰는 결재선은 새 클라이언트만 보낼 수 있다 */
    public static void requireFlowClientIfUsed(CreateApprovalRequestDTO dto, String header) {
        if (dto == null || dto.getApprovalLine() == null || isFlowClient(header)) {
            return;
        }
        for (ApprovalLineEntryDTO e : dto.getApprovalLine()) {
            if ((e.getRole() != null && !e.getRole().isBlank()) || e.getParallelGroup() != null) {
                throw new ApprovalDocException(400, "FLOW_CLIENT_TOO_OLD", "합의·함께 결재는 새 버전에서 설정할 수 있어요");
            }
        }
    }
}
