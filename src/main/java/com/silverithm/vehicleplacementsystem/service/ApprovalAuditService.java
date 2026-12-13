package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalAuditLog;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.repository.ApprovalAuditLogRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 결재 감사 로그. 켠 회사(company.approval_audit_enabled)만 기록하고, 꺼져 있으면 쓰기 0건이다.
 * 기록은 본 작업과 별도 트랜잭션이라 실패해도 본 작업을 깨지 않는다(실패는 log.error).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApprovalAuditService {

    public static final Set<String> ACTIONS = Set.of(
            "VIEW", "CREATE", "EDIT", "SUBMIT", "APPROVE", "REJECT", "FORCE", "PRINT", "DOWNLOAD", "DELETE");
    private static final Set<String> CLIENT_ACTIONS = Set.of("PRINT", "DOWNLOAD");
    static final Duration VIEW_DEDUPE = Duration.ofMinutes(5);
    static final int MAX_EXPORT_ROWS = 50_000;

    private final ApprovalAuditLogRepository repository;
    private final CompanyRepository companyRepository;
    private final ApprovalRequestRepository requestRepository;
    private final ApprovalAccessService accessService;

    /**
     * 본 작업이 끝난 뒤 부르면 된다. 꺼진 기관은 새 트랜잭션·커넥션을 열지 않고 바로 돌아온다
     * (호출한 쪽 트랜잭션에서 이미 읽은 기관 정보를 쓴다). 기록 실패는 조용히 넘어간다.
     */
    public void record(Long companyId, Long requestId, ApprovalStep.ApproverType actorType, Long actorRefId,
                       String actorName, String action, String detail) {
        try {
            Company company = companyId == null ? null : companyRepository.findById(companyId).orElse(null);
            if (company == null || !company.isApprovalAuditEnabled()) {
                return;
            }
            recordSelf().write(companyId, requestId, actorType, actorRefId, actorName, action, detail);
        } catch (Exception e) {
            log.error("[ApprovalAudit] 기록 실패: action={}, requestId={}, {}", action, requestId, e.getMessage());
        }
    }

    /** 켠 기관만 오는 실제 기록 — 본 작업과 따로 커밋한다 */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(Long companyId, Long requestId, ApprovalStep.ApproverType actorType, Long actorRefId,
                      String actorName, String action, String detail) {
        try {
            if ("VIEW".equals(action) && actorRefId != null && repository
                    .existsByCompanyIdAndRequestIdAndActorTypeAndActorRefIdAndActionAndCreatedAtAfter(
                            companyId, requestId, actorType.name(), actorRefId, action,
                            LocalDateTime.now().minus(VIEW_DEDUPE))) {
                return;
            }
            repository.save(ApprovalAuditLog.builder()
                    .companyId(companyId).requestId(requestId)
                    .actorType(actorType.name()).actorRefId(actorRefId)
                    .actorName(actorName == null || actorName.isBlank() ? "(알 수 없음)" : truncate(actorName, 100))
                    .action(action).detail(detail == null ? null : truncate(detail, 2000))
                    .ip(currentIp())
                    .build());
        } catch (Exception e) {
            log.error("[ApprovalAudit] 기록 실패: action={}, requestId={}, {}", action, requestId, e.getMessage());
        }
    }

    /** "admin_3" 이면 관리자 3, 아니면 직원 id (기안자 식별자 형식) */
    public void recordByLegacyId(Long companyId, Long requestId, String legacyId, String name, String action) {
        ApprovalStep.ApproverType type = ApprovalStep.ApproverType.MEMBER;
        Long ref = null;
        try {
            if (legacyId != null && legacyId.startsWith("admin_")) {
                type = ApprovalStep.ApproverType.ADMIN;
                ref = Long.valueOf(legacyId.substring("admin_".length()));
            } else if (legacyId != null) {
                ref = Long.valueOf(legacyId.trim());
            }
        } catch (NumberFormatException ignored) {
            // 식별자를 못 읽어도 이름은 남긴다
        }
        try {
            recordSelf().record(companyId, requestId, type, ref, name, action, null);
        } catch (Exception e) {
            log.error("[ApprovalAudit] 기록 실패: action={}, requestId={}, {}", action, requestId, e.getMessage());
        }
    }

    /** 클라이언트가 알리는 출력·내려받기 — 상세를 볼 수 있는 사람만 */
    @Transactional(readOnly = true)
    public void recordClientAction(UserDetails userDetails, Long requestId, String action, String note) {
        String act = action == null ? "" : action.trim().toUpperCase();
        if (!CLIENT_ACTIONS.contains(act)) {
            throw new IllegalArgumentException("기록할 수 없는 동작이에요: " + action);
        }
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        ApprovalRequest request = requestRepository.findById(requestId)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId));
        if (caller == null || !request.getCompany().getId().equals(caller.companyId())) {
            throw new RuntimeException("결재 요청을 찾을 수 없습니다: " + requestId);   // 다른 기관 문서의 존재를 알리지 않는다
        }
        accessService.requireCanView(caller, request);
        recordSelf().record(caller.companyId(), requestId, caller.type(), caller.refId(), caller.name(), act,
                note == null || note.isBlank() ? null : note);
    }

    public static final int MAX_BULK_DOWNLOAD = 50;

    /**
     * 일괄 PDF 내려받기 전 권한 확인 — PDF는 웹이 만들고 서버는 문서마다 열람 권한만 본다.
     * 열람할 수 있는 문서는 allowed 에, 아니면(임시저장 포함) denied 에 사유와 함께 담고,
     * allowed 문서마다 DOWNLOAD 를 감사 기록한다(감사를 켠 기관만).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> checkBulkDownload(UserDetails userDetails, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new IllegalArgumentException("내려받을 문서를 골라 주세요");
        }
        if (ids.size() > MAX_BULK_DOWNLOAD) {
            throw new IllegalArgumentException("한 번에 " + MAX_BULK_DOWNLOAD + "건까지 내려받을 수 있어요");
        }
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        if (caller == null) {
            throw new SecurityException("인증 정보가 없습니다");
        }
        // 감사를 안 켠 기관이면 문서마다 새 트랜잭션을 열 필요가 없다
        boolean auditOn = companyRepository.findById(caller.companyId())
                .map(Company::isApprovalAuditEnabled).orElse(false);
        List<Long> allowed = new java.util.ArrayList<>();
        List<Map<String, Object>> denied = new java.util.ArrayList<>();
        for (Long id : new java.util.LinkedHashSet<>(ids)) {
            if (id == null) {
                continue;
            }
            ApprovalRequest r = id == null ? null : requestRepository.findById(id).orElse(null);
            String reason = null;
            if (r == null || caller == null || !caller.companyId().equals(r.getCompany().getId())) {
                reason = "문서를 찾을 수 없어요";
            } else if (!accessService.canView(caller, r)) {
                reason = "열람 권한이 없어요";
            } else if (r.getStatus() == ApprovalRequest.ApprovalStatus.DRAFT) {
                reason = "임시저장 문서는 내려받을 수 없어요";
            }
            if (reason == null) {
                allowed.add(id);
            } else {
                Map<String, Object> d = new java.util.LinkedHashMap<>();
                d.put("id", id);
                d.put("reason", reason);
                denied.add(d);
            }
        }
        // 판정이 모두 끝난 뒤에 기록 — 중간에 실패한 요청에 DOWNLOAD 가 남지 않게
        if (auditOn) {
            for (Long id : allowed) {
                try {
                    recordSelf().record(caller.companyId(), id, caller.type(), caller.refId(), caller.name(),
                            "DOWNLOAD", "일괄 PDF");
                } catch (Exception e) {
                    log.error("[ApprovalAudit] 일괄 다운로드 기록 실패: requestId={}, {}", id, e.getMessage());
                }
            }
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("allowed", allowed);
        out.put("denied", denied);
        return out;
    }

    // 같은 빈 안에서 REQUIRES_NEW 가 먹도록 자기 자신을 거쳐 부른다
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private ApprovalAuditService self;

    private ApprovalAuditService recordSelf() {
        return self != null ? self : this;
    }

    @Transactional(readOnly = true)
    public Page<ApprovalAuditLog> search(UserDetails userDetails, Long requestId, Long actorId, String action,
                                         LocalDateTime from, LocalDateTime to, int page, int size) {
        Long companyId = requireAdmin(userDetails);
        return repository.search(companyId, requestId, actorId, blankToNull(action),
                from == null ? LocalDateTime.of(2000, 1, 1, 0, 0) : from,
                to == null ? LocalDateTime.now().plusDays(1) : to,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)));
    }

    /** 로그 행들의 문서 제목(requestId → 제목). 지워진 문서는 빠진다. IN 쿼리를 500개씩 묶어 날린다 */
    @Transactional(readOnly = true)
    public Map<Long, String> titlesOf(UserDetails userDetails, List<ApprovalAuditLog> rows) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        List<Long> ids = rows.stream().map(ApprovalAuditLog::getRequestId).filter(java.util.Objects::nonNull)
                .distinct().toList();
        Map<Long, String> out = new java.util.HashMap<>();
        if (caller == null) {
            return out;
        }
        for (int i = 0; i < ids.size(); i += 500) {
            for (Object[] r : requestRepository.findTitlesByIds(caller.companyId(),
                    ids.subList(i, Math.min(i + 500, ids.size())))) {
                out.put((Long) r[0], (String) r[1]);
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public byte[] exportCsv(UserDetails userDetails, Long requestId, Long actorId, String action,
                            LocalDateTime from, LocalDateTime to) {
        Long companyId = requireAdmin(userDetails);
        List<ApprovalAuditLog> rows = repository.search(companyId, requestId, actorId, blankToNull(action),
                from == null ? LocalDateTime.of(2000, 1, 1, 0, 0) : from,
                to == null ? LocalDateTime.now().plusDays(1) : to,
                PageRequest.of(0, MAX_EXPORT_ROWS)).getContent();
        Map<Long, String> titles = titlesOf(userDetails, rows);
        StringBuilder sb = new StringBuilder("\uFEFF시각,동작,사람,문서번호,문서 제목,상세,IP\r\n");
        for (ApprovalAuditLog l : rows) {
            sb.append(csv(String.valueOf(l.getCreatedAt()))).append(',')
                    .append(csv(l.getAction())).append(',')
                    .append(csv(l.getActorName())).append(',')
                    .append(l.getRequestId() == null ? "" : l.getRequestId()).append(',')
                    .append(csv(titles.get(l.getRequestId()))).append(',')
                    .append(csv(l.getDetail())).append(',')
                    .append(csv(l.getIp())).append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private Long requireAdmin(UserDetails userDetails) {
        ApprovalAccessService.CallerIdentity caller = accessService.resolveCaller(userDetails);
        if (caller == null || !accessService.isCompanyAdmin(caller, caller.companyId())) {
            throw new SecurityException("열람·처리 기록은 기관 관리자만 볼 수 있어요");
        }
        return caller.companyId();
    }

    /** 엑셀이 수식으로 읽지 않게 = + - @ 로 시작하면 앞에 작은따옴표를 붙이고, 쉼표·따옴표·줄바꿈은 감싼다 */
    static String csv(String v) {
        if (v == null) {
            return "";
        }
        String s = v;
        String lead = s.stripLeading();
        if (!lead.isEmpty() && "=+-@\t\r\n".indexOf(lead.charAt(0)) >= 0
                || !s.isEmpty() && "=+-@\t\r\n".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static String currentIp() {
        try {
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
                String xff = attrs.getRequest().getHeader("X-Forwarded-For");
                String ip = xff != null && !xff.isBlank() ? xff.split(",")[0].trim() : attrs.getRequest().getRemoteAddr();
                return ip == null ? null : truncate(ip, 45);
            }
        } catch (Exception ignored) {
            // 요청 밖(스케줄러 등)이면 IP 없음
        }
        return null;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase();
    }
}
