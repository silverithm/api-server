package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 시행문 — 승인이 끝난 결재선 문서를 관리자가 수신처를 적어 시행 문서로 만든다. 해제도 관리자만.
 * 시행문 출력(결재칸 대신 수신처·발신부·직인)은 화면 몫이고, 서버는 시행 상태와 수신처를 보관한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalEnforcementService {

    static final int MAX_RECIPIENT_LENGTH = 500;

    private final ApprovalRequestRepository requestRepository;
    private final ApprovalAccessService accessService;

    public Map<String, Object> enforce(UserDetails userDetails, Long requestId, String recipientText) {
        ApprovalRequest request = requireManaged(userDetails, requestId);
        if (request.getStatus() != ApprovalRequest.ApprovalStatus.APPROVED || !request.hasSteps()) {
            throw new IllegalArgumentException("승인이 끝난 결재선 문서만 시행할 수 있어요");
        }
        String recipient = recipientText == null ? "" : recipientText.trim();
        if (recipient.isEmpty()) {
            throw new IllegalArgumentException("수신처를 적어 주세요");
        }
        if (recipient.length() > MAX_RECIPIENT_LENGTH) {
            throw new IllegalArgumentException("수신처는 " + MAX_RECIPIENT_LENGTH + "자까지 쓸 수 있어요");
        }
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        request.setRecipientText(recipient);
        request.setEnforcedAt(LocalDateTime.now());
        request.setEnforcedByName(caller.name());
        requestRepository.save(request);
        log.info("[ApprovalEnforce] 시행: requestId={}, by={}", requestId, caller.name());
        return result(request);
    }

    public Map<String, Object> cancel(UserDetails userDetails, Long requestId) {
        ApprovalRequest request = requireManaged(userDetails, requestId);
        request.setRecipientText(null);
        request.setEnforcedAt(null);
        request.setEnforcedByName(null);
        requestRepository.save(request);
        log.info("[ApprovalEnforce] 시행 해제: requestId={}", requestId);
        return result(request);
    }

    private ApprovalRequest requireManaged(UserDetails userDetails, Long requestId) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        ApprovalRequest request = requestRepository.findById(requestId)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId));
        Long companyId = request.getCompany().getId();
        if (caller == null || !companyId.equals(caller.companyId())) {
            throw new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId);
        }
        if (!accessService.isCompanyAdmin(caller, companyId)) {
            throw new SecurityException("시행문은 기관 관리자만 만들거나 해제할 수 있어요");
        }
        return request;
    }

    private static Map<String, Object> result(ApprovalRequest r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("enforced", r.getEnforcedAt() != null);
        out.put("recipientText", r.getRecipientText());
        out.put("enforcedAt", r.getEnforcedAt());
        out.put("enforcedByName", r.getEnforcedByName());
        return out;
    }
}
