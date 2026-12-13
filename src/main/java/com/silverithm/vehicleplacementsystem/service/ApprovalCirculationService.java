package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequestViewer;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.Position;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.PositionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 공람 — 완료(승인)된 문서를 기안자·관리자가 직원들에게 "읽어 보세요"로 보내고, 누가 읽었는지 센다.
 * 직책(POSITION)은 보낼 때 소속 재직 직원으로 풀어 사람별 행으로 만든다(읽음을 사람별로 세려고).
 * 이미 열람 대상인 사람은 그 행에 공람 표시만 채우고(제약 유지), 새 행은 그 사람만 더한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalCirculationService {

    static final int MAX_TARGETS = 300;

    private final ApprovalRequestRepository requestRepository;
    private final ApprovalAccessService accessService;
    private final ApprovalViewerResolver viewerResolver;
    private final PositionRepository positionRepository;
    private final MemberRepository memberRepository;
    private final ApprovalFlowNotifier notifier;

    public record Target(String viewerType, Long refId) {
    }

    private record Person(ApprovalViewerType type, Long refId, String name) {
    }

    public Map<String, Object> circulate(UserDetails userDetails, Long requestId, List<Target> targets) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        ApprovalRequest request = requestRepository.findById(requestId)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId));
        Long companyId = request.getCompany().getId();
        if (caller == null || !companyId.equals(caller.companyId())) {
            throw new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId);
        }
        boolean isRequester = caller.legacyId().equals(request.getRequesterId());
        if (!isRequester && !accessService.isCompanyAdmin(caller, companyId)) {
            throw new SecurityException("공람은 기안자나 관리자만 보낼 수 있어요");
        }
        if (request.getStatus() != ApprovalRequest.ApprovalStatus.APPROVED) {
            throw new IllegalArgumentException("승인이 끝난 문서만 공람으로 보낼 수 있어요");
        }
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("공람 받을 사람을 골라 주세요");
        }

        Map<String, Person> people = new LinkedHashMap<>();
        for (Target t : targets) {
            for (Person p : expand(t, companyId)) {
                people.putIfAbsent(p.type() + ":" + p.refId(), p);
            }
        }
        if (people.size() > MAX_TARGETS) {
            throw new IllegalArgumentException("한 번에 " + MAX_TARGETS + "명까지 보낼 수 있어요");
        }

        LocalDateTime now = LocalDateTime.now();
        int newlySent = 0;
        for (Person p : people.values()) {
            ApprovalRequestViewer row = request.getViewers().stream()
                    .filter(v -> v.getViewerType() == p.type() && p.refId().equals(v.getRefId()))
                    .findFirst().orElse(null);
            if (row == null) {
                row = ApprovalRequestViewer.builder().approvalRequest(request)
                        .viewerType(p.type()).refId(p.refId()).viewerName(p.name()).build();
                request.getViewers().add(row);
            }
            if (row.getCirculatedAt() == null) {
                row.setCirculatedAt(now);
                row.setCirculatedByName(caller.name());
                newlySent++;
                notifier.send(p.type() == ApprovalViewerType.ADMIN ? ApprovalStep.ApproverType.ADMIN
                                : ApprovalStep.ApproverType.MEMBER, p.refId(), p.name(), "공람 문서 도착",
                        caller.name() + "님이 '" + request.getTitle() + "'을 공람으로 보냈어요.",
                        "approval_circulation", request.getId(), "approval_request",
                        Map.of("type", "approval_circulation", "requestId", String.valueOf(request.getId())));
            }
        }
        requestRepository.save(request);
        log.info("[ApprovalCirculation] 공람: requestId={}, 대상 {}명, 새로 {}명", requestId, people.size(), newlySent);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("total", people.size());
        out.put("newlySent", newlySent);
        return out;
    }

    private List<Person> expand(Target t, Long companyId) {
        ApprovalViewerType type;
        try {
            type = ApprovalViewerType.valueOf(String.valueOf(t.viewerType()).trim().toUpperCase());
        } catch (Exception e) {
            throw new IllegalArgumentException("공람 대상 유형이 올바르지 않아요");
        }
        if (t.refId() == null) {
            throw new IllegalArgumentException("공람 대상을 골라 주세요");
        }
        List<Person> out = new ArrayList<>();
        if (type == ApprovalViewerType.POSITION) {
            viewerResolver.resolveName(type, t.refId(), companyId);   // 같은 기관 직책인지 확인
            Position position = positionRepository.findById(t.refId()).orElseThrow();
            for (Member m : memberRepository.findByPositionEntity(position)) {
                if (m.getCompany() != null && companyId.equals(m.getCompany().getId())
                        && m.getStatus() == Member.MemberStatus.ACTIVE) {
                    out.add(new Person(ApprovalViewerType.MEMBER, m.getId(), m.getName()));
                }
            }
        } else {
            out.add(new Person(type, t.refId(), viewerResolver.resolveName(type, t.refId(), companyId)));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> status(UserDetails userDetails, Long requestId) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        ApprovalRequest request = requestRepository.findById(requestId)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId));
        Long companyId = request.getCompany().getId();
        if (caller == null || !companyId.equals(caller.companyId())) {
            throw new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId);
        }
        if (!caller.legacyId().equals(request.getRequesterId()) && !accessService.isCompanyAdmin(caller, companyId)) {
            throw new SecurityException("공람 현황은 기안자나 관리자만 볼 수 있어요");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        int read = 0;
        for (ApprovalRequestViewer v : request.getViewers()) {
            if (v.getCirculatedAt() == null) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", v.getViewerName());
            m.put("circulatedAt", v.getCirculatedAt());
            m.put("readAt", v.getReadAt());
            items.add(m);
            if (v.getReadAt() != null) {
                read++;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        out.put("read", read);
        return out;
    }

    /** 공람 받은 사람이 문서를 열면 처음 한 번 읽음 표시. 상세 조회(읽기 전용 트랜잭션)와 따로 커밋한다 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRead(Long requestId, ApprovalStep.ApproverType type, Long refId) {
        try {
            requestRepository.markCirculationRead(requestId,
                    type == ApprovalStep.ApproverType.ADMIN ? ApprovalViewerType.ADMIN : ApprovalViewerType.MEMBER,
                    refId, LocalDateTime.now());
        } catch (Exception e) {
            log.error("[ApprovalCirculation] 읽음 표시 실패: requestId={}, {}", requestId, e.getMessage());
        }
    }
}
