package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalDelegation;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.ApprovalTemplate;
import com.silverithm.vehicleplacementsystem.repository.ApprovalDelegationRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalTemplateRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 위임전결·대결 관리 — 만들기·보기·철회. 위임 효과(대신 승인)는 ApprovalRequestService 가 처리한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalDelegationService {

    static final int MAX_DAYS = 366;

    private final ApprovalDelegationRepository repository;
    private final ApprovalTemplateRepository templateRepository;
    private final ApprovalAccessService accessService;
    private final ApprovalFlowNotifier notifier;

    public record CreateCommand(String toType, Long toId, LocalDateTime startAt, LocalDateTime endAt,
                                String scope, Long templateId, String reason, String fromType, Long fromId) {
    }

    public Map<String, Object> create(UserDetails userDetails, CreateCommand cmd) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        Long companyId = caller.companyId();

        ApprovalStep.ApproverType toType = parseType(cmd.toType(), "맡는 사람");
        if (cmd.toId() == null || cmd.startAt() == null || cmd.endAt() == null) {
            throw new IllegalArgumentException("맡는 사람과 기간을 모두 정해 주세요");
        }
        // DATETIME 은 초 단위 — 밀리초가 반올림돼 경계가 하루 밀리지 않게 초로 자른다
        cmd = new CreateCommand(cmd.toType(), cmd.toId(),
                cmd.startAt().truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                cmd.endAt().truncatedTo(java.time.temporal.ChronoUnit.SECONDS),
                cmd.scope(), cmd.templateId(), cmd.reason(), cmd.fromType(), cmd.fromId());
        ApprovalAccessService.ResolvedApprover to = accessService.resolveApprover(toType, cmd.toId(), companyId);

        ApprovalAccessService.ResolvedApprover from;
        if (cmd.fromId() != null || (cmd.fromType() != null && !cmd.fromType().isBlank())) {
            // 남을 대신해 위임을 만드는 건 기관 관리자만
            ApprovalStep.ApproverType fromType = parseType(cmd.fromType(), "맡기는 사람");
            if (!(fromType == caller.type() && caller.refId().equals(cmd.fromId()))
                    && !accessService.isCompanyAdmin(caller, companyId)) {
                throw new SecurityException("다른 사람의 대결은 관리자만 지정할 수 있어요");
            }
            from = accessService.resolveApprover(fromType, cmd.fromId(), companyId);
        } else {
            from = new ApprovalAccessService.ResolvedApprover(caller.type(), caller.refId(), caller.name(), caller.legacyId());
        }

        if (from.type() == to.type() && from.refId().equals(to.refId())) {
            throw new IllegalArgumentException("본인에게는 맡길 수 없어요");
        }
        if (cmd.endAt().isBefore(cmd.startAt())) {
            throw new IllegalArgumentException("끝나는 때가 시작보다 빠를 수 없어요");
        }
        if (Duration.between(cmd.startAt(), cmd.endAt()).toDays() > MAX_DAYS) {
            throw new IllegalArgumentException("한 번에 최대 1년까지 맡길 수 있어요");
        }
        if (cmd.endAt().isBefore(LocalDateTime.now())) {
            throw new IllegalArgumentException("이미 지난 기간에는 맡길 수 없어요");
        }

        String scope = cmd.scope() == null || cmd.scope().isBlank() ? ApprovalDelegation.SCOPE_ALL
                : cmd.scope().trim().toUpperCase();
        Long templateId = null;
        if (ApprovalDelegation.SCOPE_TEMPLATE.equals(scope)) {
            if (cmd.templateId() == null) {
                throw new IllegalArgumentException("위임전결은 양식을 골라 주세요");
            }
            ApprovalTemplate template = templateRepository.findById(cmd.templateId())
                    .orElseThrow(() -> new IllegalArgumentException("양식을 찾을 수 없어요"));
            if (template.getCompany() == null || !companyId.equals(template.getCompany().getId())) {
                throw new IllegalArgumentException("다른 기관의 양식은 고를 수 없어요");
            }
            templateId = template.getId();
        } else if (!ApprovalDelegation.SCOPE_ALL.equals(scope)) {
            throw new IllegalArgumentException("맡길 범위가 올바르지 않아요");
        }
        String reason = cmd.reason() == null ? null : cmd.reason().trim();
        if (reason != null && reason.length() > 200) {
            throw new IllegalArgumentException("사유는 200자까지 쓸 수 있어요");
        }

        List<ApprovalDelegation> overlapping = repository.findOverlapping(companyId, from.type(), from.refId(),
                to.type(), to.refId(), scope, cmd.startAt(), cmd.endAt());
        for (ApprovalDelegation o : overlapping) {
            if (java.util.Objects.equals(o.getTemplateId(), templateId)) {
                throw new IllegalArgumentException("같은 사람에게 같은 범위로 겹치는 기간이 이미 있어요");
            }
        }

        ApprovalDelegation saved = repository.save(ApprovalDelegation.builder()
                .companyId(companyId)
                .fromType(from.type()).fromRefId(from.refId()).fromName(from.name())
                .toType(to.type()).toRefId(to.refId()).toName(to.name())
                .startAt(cmd.startAt()).endAt(cmd.endAt())
                .scope(scope).templateId(templateId).reason(reason == null || reason.isEmpty() ? null : reason)
                .createdByType(caller.type()).createdByRefId(caller.refId()).createdByName(caller.name())
                .build());
        log.info("[ApprovalDelegation] 위임 생성: id={}, {}→{}, scope={}", saved.getId(), from.name(), to.name(), scope);

        notifier.send(to.type(), to.refId(), to.name(), "대결 지정",
                from.name() + "님이 " + saved.getStartAt().toLocalDate() + "부터 " + saved.getEndAt().toLocalDate()
                        + "까지 결재를 맡겼어요.",
                "approval_delegation", saved.getId(), "approval_delegation",
                Map.of("type", "approval_delegation", "delegationId", String.valueOf(saved.getId())));
        return view(saved, LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(UserDetails userDetails, boolean mine) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        LocalDateTime now = LocalDateTime.now();
        List<ApprovalDelegation> rows;
        if (mine) {
            rows = repository.findMine(caller.companyId(), caller.type(), caller.refId());
        } else {
            if (!accessService.isCompanyAdmin(caller, caller.companyId())) {
                throw new SecurityException("기관 전체 대결은 관리자만 볼 수 있어요");
            }
            rows = repository.findByCompanyIdOrderByCreatedAtDesc(caller.companyId());
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (ApprovalDelegation d : rows) {
            out.add(view(d, now));
        }
        return out;
    }

    public Map<String, Object> revoke(UserDetails userDetails, Long id) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        ApprovalDelegation d = repository.findById(id)
                .orElseThrow(() -> new RuntimeException("위임을 찾을 수 없습니다: " + id));
        if (!caller.companyId().equals(d.getCompanyId())) {
            throw new RuntimeException("위임을 찾을 수 없습니다: " + id);
        }
        boolean isFrom = d.getFromType() == caller.type() && d.getFromRefId().equals(caller.refId());
        if (!isFrom && !accessService.isCompanyAdmin(caller, d.getCompanyId())) {
            throw new SecurityException("맡긴 사람이나 관리자만 철회할 수 있어요");
        }
        if (d.getRevokedAt() == null) {
            d.setRevokedAt(LocalDateTime.now());
            notifier.send(d.getToType(), d.getToRefId(), d.getToName(), "대결 철회",
                    d.getFromName() + "님이 맡긴 결재를 거두었어요.",
                    "approval_delegation", d.getId(), "approval_delegation",
                    Map.of("type", "approval_delegation", "delegationId", String.valueOf(d.getId())));
        }
        return view(d, LocalDateTime.now());
    }

    private static ApprovalStep.ApproverType parseType(String v, String who) {
        try {
            return ApprovalStep.ApproverType.valueOf(v.trim().toUpperCase());
        } catch (Exception e) {
            throw new IllegalArgumentException(who + " 유형이 올바르지 않아요");
        }
    }

    /** 응답 한 건 — 양식 지정 위임이면 양식 이름도 같이 준다 */
    private Map<String, Object> view(ApprovalDelegation d, LocalDateTime now) {
        Map<String, Object> m = toMap(d, now);
        m.put("fromRefId", d.getFromRefId());
        m.put("toRefId", d.getToRefId());
        if (d.getTemplateId() != null) {
            m.put("templateName", templateRepository.findById(d.getTemplateId())
                    .map(t -> t.getName()).orElse(null));
        }
        return m;
    }

    static Map<String, Object> toMap(ApprovalDelegation d, LocalDateTime now) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.getId());
        m.put("fromType", d.getFromType().name());
        m.put("fromId", d.getFromRefId());
        m.put("fromName", d.getFromName());
        m.put("toType", d.getToType().name());
        m.put("toId", d.getToRefId());
        m.put("toName", d.getToName());
        m.put("startAt", d.getStartAt());
        m.put("endAt", d.getEndAt());
        m.put("scope", d.getScope());
        m.put("templateId", d.getTemplateId());
        m.put("reason", d.getReason());
        m.put("createdByName", d.getCreatedByName());
        m.put("createdAt", d.getCreatedAt());
        m.put("revokedAt", d.getRevokedAt());
        m.put("status", d.statusAt(now));
        return m;
    }
}
