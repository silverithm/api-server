package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequestLink;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestLinkRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 관련 문서 연결 — 기안자·관리자가 임시저장·진행 중 문서에 참고할 다른 결재 문서를 최대 10건 잇는다.
 * 내가 열람할 수 있는 문서만 고를 수 있고, 상세에서는 보는 사람이 열람 권한이 없으면 제목을 가리고 id만 준다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalLinkService {

    public static final int MAX_LINKS = 10;

    private final ApprovalRequestRepository requestRepository;
    private final ApprovalRequestLinkRepository linkRepository;
    private final ApprovalAccessService accessService;

    /** 연결 목록을 통째로 바꾼다 (보낸 목록이 새 목록) */
    public List<Map<String, Object>> replace(UserDetails userDetails, Long requestId, List<Long> linkedIds) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        ApprovalRequest request = requestRepository.findById(requestId)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId));
        Long companyId = request.getCompany().getId();
        if (caller == null || !companyId.equals(caller.companyId())) {
            throw new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId);
        }
        boolean isRequester = caller.legacyId().equals(request.getRequesterId());
        if (!isRequester && !accessService.isCompanyAdmin(caller, companyId)) {
            throw new SecurityException("관련 문서는 기안자나 관리자만 바꿀 수 있어요");
        }
        if (request.getStatus() != ApprovalRequest.ApprovalStatus.DRAFT
                && request.getStatus() != ApprovalRequest.ApprovalStatus.PENDING) {
            throw new IllegalArgumentException("임시저장이나 진행 중인 문서만 관련 문서를 바꿀 수 있어요");
        }
        Set<Long> wanted = new LinkedHashSet<>(linkedIds == null ? List.of() : linkedIds);
        if (wanted.size() > MAX_LINKS) {
            throw new IllegalArgumentException("관련 문서는 " + MAX_LINKS + "건까지 연결할 수 있어요");
        }
        if (wanted.contains(requestId)) {
            throw new IllegalArgumentException("자기 자신은 연결할 수 없어요");
        }
        Set<Long> existing = new LinkedHashSet<>();
        linkRepository.findByRequestIdOrderByCreatedAtAsc(requestId).forEach(l -> existing.add(l.getLinkedRequestId()));
        for (Long id : wanted) {
            if (existing.contains(id)) {
                continue;   // 이미 걸려 있는 건 지금 열람 권한이 없어도 그대로 둔다
            }
            ApprovalRequest target = requestRepository.findById(id)
                    .orElseThrow(() -> new IllegalArgumentException("연결할 문서를 찾을 수 없어요: " + id));
            if (!companyId.equals(target.getCompany().getId()) || !accessService.canView(caller, target)
                    || target.getStatus() == ApprovalRequest.ApprovalStatus.DRAFT) {
                throw new IllegalArgumentException("열람할 수 없는 문서는 연결할 수 없어요: " + id);
            }
        }
        for (Long id : existing) {
            if (!wanted.contains(id)) {
                linkRepository.deleteById(new ApprovalRequestLink.Key(requestId, id));
            }
        }
        for (Long id : wanted) {
            if (!existing.contains(id)) {
                linkRepository.save(ApprovalRequestLink.builder()
                        .requestId(requestId).linkedRequestId(id).createdByName(caller.name()).build());
            }
        }
        linkRepository.flush();
        return linksFor(caller, requestId);
    }

    /** 상세 응답용 — 연결이 없으면 빈 목록 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> linksFor(ApprovalAccessService.CallerIdentity caller, Long requestId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ApprovalRequestLink l : linkRepository.findByRequestIdOrderByCreatedAtAsc(requestId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", l.getLinkedRequestId());
            ApprovalRequest target = requestRepository.findById(l.getLinkedRequestId()).orElse(null);
            boolean accessible = target != null && caller != null && accessService.canView(caller, target);
            if (accessible) {
                m.put("title", target.getTitle());
                m.put("status", target.getStatus().name());
                m.put("docNumberDisplay", target.getDocNumberDisplay());
            }
            m.put("accessible", accessible);
            out.add(m);
        }
        return out;
    }
}
