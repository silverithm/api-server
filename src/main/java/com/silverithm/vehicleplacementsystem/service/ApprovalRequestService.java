package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.ApprovalLineEntryDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalStepDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalViewerEntryDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalViewerCandidatesDTO;
import com.silverithm.vehicleplacementsystem.dto.ApproverCandidateDTO;
import com.silverithm.vehicleplacementsystem.dto.CreateApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.DocumentFooterDTO;
import com.silverithm.vehicleplacementsystem.dto.FCMNotificationRequestDTO;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest.ApprovalStatus;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequestViewer;
import com.silverithm.vehicleplacementsystem.entity.ApprovalTemplate;
import com.silverithm.vehicleplacementsystem.entity.ApprovalTemplateViewer;
import com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType;
import com.silverithm.vehicleplacementsystem.entity.AppUser;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.DocumentNumberCounter;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.ApprovalDocException;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalTemplateRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.repository.DocumentNumberCounterRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.PositionRepository;
import com.silverithm.vehicleplacementsystem.repository.UserRepository;
import com.silverithm.vehicleplacementsystem.service.ApprovalAccessService.CallerIdentity;
import com.silverithm.vehicleplacementsystem.util.AdminDisplay;
import com.silverithm.vehicleplacementsystem.util.PersonDisplay;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalRequestService {

    private static final int MAX_APPROVAL_STEPS = 5;

    private final ApprovalRequestRepository requestRepository;
    private final ApprovalTemplateRepository templateRepository;
    private final CompanyRepository companyRepository;
    private final FileStorageService fileStorageService;
    private final NotificationService notificationService;
    private final AdminNotificationTargets adminNotificationTargets;
    private final MemberRepository memberRepository;
    private final UserRepository userRepository;
    private final ApprovalAccessService accessService;
    private final DocumentNumberCounterRepository docNumberCounterRepository;
    private final ResourceScopeGuard resourceScopeGuard;
    private final ApprovalViewerResolver viewerResolver;
    private final PositionRepository positionRepository;

    /**
     * 문서형 본문 저장소 — 있으면 본문을 요청 행과 따로 두어 목록 조회가 큰 본문을 읽지 않는다.
     * 없으면(수동 생성하는 시험) 예전처럼 form_data 에 그대로 둔다.
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalDocBodyStore docBodies;

    /** 문서형 요청의 본문 JSON. 따로 저장된 게 없으면 form_data(옛 방식) */
    private String docBodyOf(ApprovalRequest request) {
        if (docBodies != null) {
            String body = docBodies.load(request.getId());
            if (body != null) {
                return body;
            }
        }
        return request.getFormData();
    }

    /** 위임(대결)·흐름 알림 — 수동 생성하는 시험에서는 없을 수 있다(그러면 위임 없음으로 동작) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.silverithm.vehicleplacementsystem.repository.ApprovalDelegationRepository delegationRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalFlowNotifier flowNotifier;
    /** 감사 로그 — 켠 회사만 기록(꺼져 있으면 아무것도 쓰지 않는다) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalAuditService auditService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalCirculationService circulationService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApprovalLinkService linkService;

    /** 관련 문서 — 연결이 있을 때만 응답에 싣는다 */
    private void applyLinks(ApprovalRequest request, ApprovalRequestDTO dto, UserDetails userDetails) {
        if (linkService == null) {
            return;
        }
        try {
            var links = linkService.linksFor(accessService.resolveCaller(userDetails), request.getId());
            if (!links.isEmpty()) {
                dto.setLinks(links);
            }
        } catch (Exception e) {
            log.error("[ApprovalRequest] 관련 문서 조회 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    /** 내가 공람으로 받은 문서면 보낸 사람 이름을 싣고, 처음 열었다면 읽음 표시 */
    private void applyCirculation(ApprovalRequest request, ApprovalRequestDTO dto, UserDetails userDetails) {
        if (circulationService == null || request.getViewers() == null || request.getViewers().isEmpty()) {
            return;
        }
        try {
            CallerIdentity c = accessService.resolveCaller(userDetails);
            if (c == null) {
                return;
            }
            var viewerType = c.type() == ApprovalStep.ApproverType.ADMIN
                    ? ApprovalViewerType.ADMIN : ApprovalViewerType.MEMBER;
            for (var v : request.getViewers()) {
                if (v.getCirculatedAt() != null && v.getViewerType() == viewerType && c.refId().equals(v.getRefId())) {
                    dto.setCirculatedFromName(v.getCirculatedByName());
                    if (v.getReadAt() == null) {
                        circulationService.markRead(request.getId(), c.type(), c.refId());
                    }
                    return;
                }
            }
        } catch (Exception e) {
            log.error("[ApprovalRequest] 공람 처리 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    private void auditAction(UserDetails userDetails, Long requestId, String action) {
        if (auditService == null) {
            return;
        }
        try {
            CallerIdentity c = accessService.resolveCaller(userDetails);
            if (c != null) {
                auditService.record(c.companyId(), requestId, c.type(), c.refId(), c.name(), action, null);
            }
        } catch (Exception e) {
            log.error("[ApprovalRequest] 감사 기록 실패: action={}, requestId={}, {}", action, requestId, e.getMessage());
        }
    }

    /** 대분류가 비어 있는(미분류) 문서만 보고 싶을 때 쓰는 값 */
    public static final String UNCATEGORIZED_FILTER = "__NONE__";

    /**
     * 결재함 목록.
     *
     * 관리자는 기관 전체를, 그 밖의 사람은 열람 권한이 있는 문서만 본다
     * (기안자 본인 / 결재선 참여자 / 열람 대상으로 지정된 개인·직책).
     * 임시저장은 결재함에 뜨지 않는다 — 기안자 본인 목록(getMyApprovalRequests)에만 보인다.
     */
    @Transactional(readOnly = true)
    public List<ApprovalRequestDTO> getApprovalRequests(
            Long companyId,
            String status,
            String startDate,
            String endDate,
            String searchQuery,
            Long templateId,
            String category,
            UserDetails userDetails
    ) {
        LocalDateTime start = startDate != null ? LocalDate.parse(startDate).atStartOfDay() : LocalDate.now().minusMonths(1).atStartOfDay();
        LocalDateTime end = endDate != null ? LocalDate.parse(endDate).atTime(LocalTime.MAX) : LocalDate.now().atTime(LocalTime.MAX);

        ApprovalStatus statusEnum = null;
        if (status != null && !status.equals("ALL")) {
            try {
                statusEnum = ApprovalStatus.valueOf(status);
            } catch (IllegalArgumentException e) {
                log.warn("Invalid status: {}", status);
            }
        }

        ViewerScope scope = resolveViewerScope(userDetails, companyId);

        return requestRepository.searchViewable(
                        companyId,
                        statusEnum,
                        start,
                        end,
                        templateId,
                        blankToNull(category),
                        blankToNull(searchQuery),
                        scope.isAdmin(),
                        scope.legacyId(),
                        scope.stepType(),
                        scope.viewerType(),
                        scope.refId(),
                        scope.positionId())
                .stream()
                .map(this::toListDTO)
                .collect(Collectors.toList());
    }

    /** 목록 조회에 쓰는 호출자 신원 묶음 — 값이 없는 자리는 어디에도 매칭되지 않는 값으로 채운다 */
    private record ViewerScope(boolean isAdmin, String legacyId, ApprovalStep.ApproverType stepType,
                               ApprovalViewerType viewerType, Long refId, Long positionId) {
    }

    private ViewerScope resolveViewerScope(UserDetails userDetails, Long companyId) {
        CallerIdentity caller = accessService.resolveCaller(userDetails);
        if (caller == null) {
            throw new SecurityException("인증 정보가 없습니다");
        }

        if (caller.companyId() == null || !caller.companyId().equals(companyId)) {
            throw new SecurityException("다른 기관의 결재 문서는 조회할 수 없습니다");
        }

        return new ViewerScope(
                accessService.isCompanyAdmin(caller, companyId),
                caller.legacyId(),
                caller.type(),
                accessService.toViewerType(caller),
                caller.refId(),
                accessService.resolvePositionId(caller));
    }

    private String blankToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    // 내 결재 요청 조회 (직원용 — 내 임시저장도 함께 온다)
    @Transactional(readOnly = true)
    public List<ApprovalRequestDTO> getMyApprovalRequests(String requesterId) {
        return requestRepository.findByRequesterIdOrderByCreatedAtDesc(requesterId)
                .stream()
                .map(this::toListDTO)
                .collect(Collectors.toList());
    }

    // 결재 요청 상세 조회 — 열람 권한이 있는 사람만
    @Transactional(readOnly = true)
    public ApprovalRequestDTO getApprovalRequest(Long id, UserDetails userDetails) {
        return getApprovalRequest(id, userDetails, true);
    }

    /**
     * @param docClient X-Carev-Doc 헤더가 있는 새 클라이언트인지. 아니면 문서형 본문은 가리고 안내 문구만 준다.
     */
    @Transactional(readOnly = true)
    public ApprovalRequestDTO getApprovalRequest(Long id, UserDetails userDetails, boolean docClient) {
        ApprovalRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());
        accessService.requireCanView(accessService.resolveCaller(userDetails), request);
        ApprovalRequestDTO dto = toDTO(request);
        if (!docClient && ApprovalDocSupport.isDocRequest(request)) {
            dto.setFormData("{\"__blocked\":true}");
            dto.setDocBlockedMessage(ApprovalDocException.clientTooOld().getMessage());
        }
        auditAction(userDetails, id, "VIEW");
        applyCirculation(request, dto, userDetails);
        applyLinks(request, dto, userDetails);
        return dto;
    }

    /**
     * 구버전 클라이언트(X-Carev-Doc 없음)가 문서형 문서를 승인·반려하지 못하게 막는다.
     * 대상 중 하나라도 문서형이면 403(DOC_CLIENT_TOO_OLD). 없는 id는 건너뛴다(원래 흐름이 처리).
     */
    @Transactional(readOnly = true)
    public void requireDocCapableClient(java.util.Collection<?> ids, boolean docClient) {
        if (docClient || ids == null) {
            return;
        }
        for (Object raw : ids) {
            // 일괄 반려는 JSON 숫자가 Integer로 올 수 있어 Number로 받는다
            Long id = raw instanceof Number n ? n.longValue() : null;
            ApprovalRequest found = id == null ? null : requestRepository.findById(id).orElse(null);
            if (found != null) {
                resourceScopeGuard.requireSameCompany(found.getCompany());   // 남의 기관 문서 존재 여부를 흘리지 않는다
            }
            if (found != null && ApprovalDocSupport.isDocRequest(found)) {
                throw ApprovalDocException.clientTooOld();
            }
        }
    }

    /**
     * 재기안 사슬(같은 문서의 모든 차수) — 차수 오름차순. 열람 권한은 상세와 같고,
     * 문서형 양식이면 본문(formData)도 싣는다(비교 화면용). 남의 임시저장은 뺀다.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> getRevisions(Long id, UserDetails userDetails, boolean docClient) {
        ApprovalRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());
        CallerIdentity caller = accessService.resolveCaller(userDetails);
        accessService.requireCanView(caller, request);

        ApprovalRequest root = request;
        Set<Long> guard = new HashSet<>();
        while (root.getRevisedFrom() != null && guard.add(root.getId())) {
            root = root.getRevisedFrom();
        }

        List<ApprovalRequest> chain = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        java.util.ArrayDeque<ApprovalRequest> queue = new java.util.ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            ApprovalRequest current = queue.poll();
            if (!visited.add(current.getId())) {
                continue;
            }
            chain.add(current);
            queue.addAll(requestRepository.findByRevisedFromId(current.getId()));
        }
        chain.sort(java.util.Comparator.comparing((ApprovalRequest r) -> r.getRevision() == null ? 1 : r.getRevision())
                .thenComparing(ApprovalRequest::getId));

        List<Map<String, Object>> result = new ArrayList<>();
        for (ApprovalRequest r : chain) {
            boolean own = caller != null && caller.legacyId().equals(r.getRequesterId());
            if (r.getStatus() == ApprovalStatus.DRAFT && !own) {
                continue;
            }
            if (!r.getId().equals(request.getId()) && !accessService.canView(caller, r)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.getId());
            row.put("revision", r.getRevision());
            row.put("status", r.getStatus());
            row.put("title", r.getTitle());
            row.put("requesterName", r.getRequesterName());
            row.put("createdAt", r.getCreatedAt());
            if (ApprovalDocSupport.isDocRequest(r)) {
                row.put("formData", docClient ? docBodyOf(r) : "{\"__blocked\":true}");
            }
            result.add(row);
        }
        return result;
    }

    // 결재 요청 생성 (직원)
    public ApprovalRequestDTO createApprovalRequest(
            Long companyId,
            String requesterId,
            String requesterName,
            CreateApprovalRequestDTO dto
    ) {
        ApprovalRequestDTO created = createApprovalRequestCore(companyId, requesterId, requesterName, dto);
        if (auditService != null) {
            auditService.recordByLegacyId(companyId, created.getId(), requesterId, requesterName,
                    dto.isDraft() ? "CREATE" : "SUBMIT");
        }
        return created;
    }

    private ApprovalRequestDTO createApprovalRequestCore(
            Long companyId,
            String requesterId,
            String requesterName,
            CreateApprovalRequestDTO dto
    ) {
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new RuntimeException("회사를 찾을 수 없습니다: " + companyId));

        ApprovalTemplate template = templateRepository.findById(dto.getTemplateId())
                .orElseThrow(() -> new RuntimeException("양식을 찾을 수 없습니다: " + dto.getTemplateId()));
        resourceScopeGuard.requireSameCompany(template.getCompany());

        boolean asDraft = dto.isDraft();

        // 반려 건을 고쳐 올리는 경우 — 원본에 잇는다. 원본은 그대로 반려로 남는다.
        ApprovalRequest revisedFrom = resolveRevisedFrom(dto.getRevisedFromId(), companyId, requesterId);

        // 문서형(doc) 양식 — 본문을 소독하고 검색용 글자를 뽑는다. 상신이면 필수 칸도 본다.
        String formData = dto.getFormData();
        String docText = null;
        String docBodyJson = null;
        // 폼·혼합 양식을 '문서로 쓰기'로 올리는 요청(웹만 보낸다) — 본문은 문서형과 같게 다룬다
        boolean docModeRequest = !ApprovalDocSupport.isDocTemplate(template) && Boolean.TRUE.equals(dto.getDocMode());
        if (ApprovalDocSupport.isDocTemplate(template) || docModeRequest) {
            if (!company.isApprovalDocEnabled()) {
                throw ApprovalDocException.disabled();   // 운영자가 문서형을 끈 기관은 새 문서형 기안을 시작할 수 없다
            }
            ApprovalDocSupport.PreparedBody body = ApprovalDocSupport.prepareRequestBody(formData, !asDraft);
            docBodyJson = body.formData();
            formData = docBodies != null ? ApprovalDocSupport.BODY_MARKER : body.formData();
            docText = body.docText();
        }

        ApprovalRequest request = ApprovalRequest.builder()
                .company(company)
                .template(template)
                .title(dto.getTitle())
                .requesterId(requesterId)
                .requesterName(requesterName)
                .status(asDraft ? ApprovalStatus.DRAFT : ApprovalStatus.PENDING)
                .formData(formData)
                .docText(docText)
                .docMode(docModeRequest)
                .attachmentUrl(dto.getAttachmentUrl())
                .attachmentFileName(dto.getAttachmentFileName())
                .attachmentFileSize(dto.getAttachmentFileSize())
                .revisedFrom(revisedFrom)
                .revision(revisedFrom != null ? revisedFrom.getRevision() + 1 : 1)
                .build();

        if (dto.getApprovalLine() != null && !dto.getApprovalLine().isEmpty()) {
            buildApprovalLine(request, company, dto.getApprovalLine());
        }
        // 기안자 본인을 뺀 뒤에 남은 단계가 있는지로 정한다 — 전원이 빠지면 결재선 없는 문서가 된다
        boolean hasLine = !request.getSteps().isEmpty();

        applyViewers(request, template, dto.getViewers());

        ApprovalRequest saved = requestRepository.save(request);
        if (docBodyJson != null && docBodies != null) {
            docBodies.save(saved.getId(), docBodyJson);
        }
        log.info("[ApprovalRequest] 결재 요청 {}: id={}, title={}, requester={}, 결재선={}단계",
                asDraft ? "임시저장" : "생성",
                saved.getId(), saved.getTitle(), requesterName, saved.getSteps().size());

        // 임시저장은 아직 상신이 아니다 — 결재자에게 알리면 없는 결재를 보러 가게 된다
        if (!asDraft) {
            if (hasLine) {
                // 결재선이 있으면 1단계 결재자에게만 알림
                saved.openSteps().forEach(s -> notifyStepApprover(saved, s));
            } else {
                notifyAdminsOfSubmission(saved);
            }
        }

        return toDTO(saved);
    }

    /**
     * 임시저장 문서 이어쓰기. 기안자 본인만, 아직 상신 전인 문서만.
     *
     * 결재선까지 통째로 다시 받는다 — 쓰다 보면 결재 경로가 바뀌는 게 보통이라
     * 부분 수정으로 두면 화면과 서버의 결재선이 어긋난다.
     */
    public ApprovalRequestDTO updateDraft(Long id, UserDetails userDetails, CreateApprovalRequestDTO dto) {
        ApprovalRequestDTO result = updateDraftCore(id, userDetails, dto);
        auditAction(userDetails, id, "EDIT");
        return result;
    }

    private ApprovalRequestDTO updateDraftCore(Long id, UserDetails userDetails, CreateApprovalRequestDTO dto) {
        ApprovalRequest request = requireOwnDraft(id, userDetails);

        // 문서형은 어떤 필드도 건드리기 전에 번호 게이트부터 — 먼저 고쳐 두면 JPQL UPDATE 직전 자동 flush가
        // 옛 doc_rev를 DB에 되써서 동시 저장 감지가 무력해진다
        boolean wasDoc = ApprovalDocSupport.isDocRequest(request);
        boolean isDocDraft = decideDocMode(request, dto);
        if (wasDoc || isDocDraft) {
            gateDocRev(request, dto.getExpectedDocRev());   // 문서 → 폼 되돌리기도 번호를 확인하고 올린다
        }
        applyDocModeChange(request, wasDoc, isDocDraft);
        request.setTitle(dto.getTitle());
        if (isDocDraft) {
            applyDocBody(request, dto.getFormData(), false);
        } else {
            request.setFormData(dto.getFormData());
        }
        request.setAttachmentUrl(dto.getAttachmentUrl());
        request.setAttachmentFileName(dto.getAttachmentFileName());
        request.setAttachmentFileSize(dto.getAttachmentFileSize());

        replaceApprovalLine(request, dto.getApprovalLine());
        applyViewers(request, request.getTemplate(), dto.getViewers());

        ApprovalRequest saved = requestRepository.save(request);
        log.info("[ApprovalRequest] 임시저장 갱신: id={}, title={}", saved.getId(), saved.getTitle());
        return toDTO(saved);
    }

    /**
     * 임시저장 문서를 상신한다.
     *
     * 이 시점에야 결재선이 검증되고 알림이 나간다 — 임시저장 때는 결재선이 비어 있어도 됐다.
     */
    public ApprovalRequestDTO submitDraft(Long id, UserDetails userDetails, CreateApprovalRequestDTO dto) {
        ApprovalRequestDTO result = submitDraftCore(id, userDetails, dto);
        auditAction(userDetails, id, "SUBMIT");
        return result;
    }

    private ApprovalRequestDTO submitDraftCore(Long id, UserDetails userDetails, CreateApprovalRequestDTO dto) {
        ApprovalRequest request = requireOwnDraft(id, userDetails);

        boolean wasDoc = ApprovalDocSupport.isDocRequest(request);
        boolean isDoc = dto == null ? wasDoc : decideDocMode(request, dto);
        if (isDoc && dto == null) {
            // 본문을 새로 받지 않아도 저장돼 있는 본문의 필수 칸은 상신 때 다시 본다
            ApprovalDocSanitizer.firstEmptyRequiredLabel(ApprovalDocSupport.readStoredHtml(docBodyOf(request)))
                    .ifPresent(label -> {
                        throw new ApprovalDocException(400, "DOC_REQUIRED", "‘" + label + "’을 입력해 주세요");
                    });
        }
        if (dto != null && (wasDoc || isDoc)) {
            gateDocRev(request, dto.getExpectedDocRev());   // 필드를 건드리기 전에
        }
        if (dto != null) {
            applyDocModeChange(request, wasDoc, isDoc);
            request.setTitle(dto.getTitle());
            if (isDoc) {
                applyDocBody(request, dto.getFormData(), true);
            } else {
                request.setFormData(dto.getFormData());
            }
            request.setAttachmentUrl(dto.getAttachmentUrl());
            request.setAttachmentFileName(dto.getAttachmentFileName());
            request.setAttachmentFileSize(dto.getAttachmentFileSize());
            replaceApprovalLine(request, dto.getApprovalLine());
            applyViewers(request, request.getTemplate(), dto.getViewers());
        }

        request.setStatus(ApprovalStatus.PENDING);
        ApprovalRequest saved = requestRepository.save(request);

        boolean hasLine = !saved.getSteps().isEmpty();
        log.info("[ApprovalRequest] 임시저장 상신: id={}, title={}, 결재선={}단계",
                saved.getId(), saved.getTitle(), saved.getSteps().size());

        if (hasLine) {
            saved.openSteps().forEach(s -> notifyStepApprover(saved, s));
        } else {
            notifyAdminsOfSubmission(saved);
        }

        return toDTO(saved);
    }

    /** 임시저장 문서를 꺼낼 때의 공통 검사 — 남의 임시저장이나 이미 상신된 문서는 손대지 못한다 */
    /**
     * 고쳐 올릴 원본을 확인한다.
     *
     * 반려된 것만, 같은 기관 것만, 그리고 본인이 올렸던 것만 이어 쓸 수 있다.
     * 남의 반려 건을 원본으로 지정할 수 있으면 그 사람의 기안 이력에 남의 문서가 붙는다.
     */
    private ApprovalRequest resolveRevisedFrom(Long revisedFromId, Long companyId, String requesterId) {
        if (revisedFromId == null) {
            return null;
        }

        ApprovalRequest origin = requestRepository.findById(revisedFromId)
                .orElseThrow(() -> new IllegalArgumentException("고쳐 올릴 원본을 찾을 수 없습니다: " + revisedFromId));

        if (origin.getCompany() == null || !origin.getCompany().getId().equals(companyId)) {
            throw new SecurityException("다른 기관의 문서는 이어 쓸 수 없습니다.");
        }
        if (origin.getStatus() != ApprovalStatus.REJECTED) {
            throw new IllegalArgumentException("반려된 기안만 고쳐 올릴 수 있습니다.");
        }
        if (!origin.getRequesterId().equals(requesterId)) {
            throw new SecurityException("본인이 올렸던 기안만 고쳐 올릴 수 있습니다.");
        }

        return origin;
    }

    /**
     * 임시저장을 고치거나 상신할 때 이 요청의 본문을 문서로 다룰지 정한다(필요하면 '문서로 쓰기' 표시를 바꾼다).
     * - 문서형 양식: 항상 문서.
     * - 문서로 쓰던 폼 임시저장(docMode): docMode 없이(=앱 폼 화면) 오면 409 — 폼 본문으로 덮어쓰지 않는다.
     *   docMode:false 로 명시하면 폼으로 되돌린다(문서 본문 정리).
     * - 일반 폼 임시저장: docMode:true 가 오면 문서로 전환한다(문서형을 켠 기관만).
     */
    private boolean decideDocMode(ApprovalRequest request, CreateApprovalRequestDTO dto) {
        if (ApprovalDocSupport.isDocTemplate(request.getTemplate())) {
            return true;
        }
        Boolean want = dto.getDocMode();
        if (request.isDocMode()) {
            if (want == null) {
                throw new ApprovalDocException(409, "DOC_MODE_DRAFT",
                        "웹에서 문서로 쓰던 기안이에요. 웹에서 이어서 써 주세요.");
            }
            return want;
        }
        if (Boolean.TRUE.equals(want)) {
            if (!request.getCompany().isApprovalDocEnabled()) {
                throw ApprovalDocException.disabled();
            }
            return true;
        }
        return false;
    }

    /** 번호 게이트를 통과한 뒤에 '문서로 쓰기' 표시를 바꾼다(게이트 전에 엔티티를 고치면 자동 flush 가 옛 번호를 되쓴다) */
    private void applyDocModeChange(ApprovalRequest request, boolean wasDoc, boolean isDoc) {
        if (ApprovalDocSupport.isDocTemplate(request.getTemplate()) || wasDoc == isDoc) {
            return;
        }
        request.setDocMode(isDoc);
        if (!isDoc) {   // 폼으로 되돌림 — 문서 본문·검색 글자를 정리한다
            request.setDocText(null);
            if (docBodies != null) {
                docBodies.delete(request.getId());
            }
        }
    }

    /** 문서형 임시저장 충돌 감지 — 보낸 번호가 있고 서버 번호와 다르면 409 */
    private void requireDocRevMatches(ApprovalRequest request, Integer expectedDocRev) {
        int serverRev = request.getDocRev() == null ? 0 : request.getDocRev();
        if (expectedDocRev != null && expectedDocRev != serverRev) {
            throw new ApprovalDocException(409, "DOC_CONFLICT", "다른 곳에서 먼저 고쳤어요")
                    .with("serverRev", serverRev)
                    .with("updatedAt", request.getUpdatedAt() == null ? null : request.getUpdatedAt().toString());
        }
    }

    /**
     * 번호 게이트 — 보낸 번호 확인 + DB에서 원자적으로 +1. 둘 중 하나라도 어긋나면 409.
     * (읽은 번호와 DB 번호가 같을 때만 올라가므로 동시에 저장해도 하나만 성공한다)
     */
    private void gateDocRev(ApprovalRequest request, Integer expectedDocRev) {
        requireDocRevMatches(request, expectedDocRev);
        int rev = request.getDocRev() == null ? 0 : request.getDocRev();
        if (requestRepository.bumpDocRev(request.getId(), rev) == 0) {
            throw new ApprovalDocException(409, "DOC_CONFLICT", "다른 곳에서 먼저 고쳤어요")
                    .with("serverRev", rev + 1)   // 동시 저장 경쟁에서만 나오는 경로 — 정확한 값은 클라이언트가 다시 받아 간다
                    .with("updatedAt", request.getUpdatedAt() == null ? null : request.getUpdatedAt().toString());
        }
        request.setDocRev(rev + 1);
    }

    /** 문서형 본문을 소독해 저장하고 doc_text를 갱신한다 (번호는 gateDocRev가 이미 올렸다) */
    private void applyDocBody(ApprovalRequest request, String formData, boolean submit) {
        ApprovalDocSupport.PreparedBody body = ApprovalDocSupport.prepareRequestBody(formData, submit);
        if (docBodies != null) {
            docBodies.save(request.getId(), body.formData());
            request.setFormData(ApprovalDocSupport.BODY_MARKER);
        } else {
            request.setFormData(body.formData());
        }
        request.setDocText(body.docText());
    }

    private ApprovalRequest requireOwnDraft(Long id, UserDetails userDetails) {
        ApprovalRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());

        if (request.getStatus() != ApprovalStatus.DRAFT) {
            throw new IllegalArgumentException("이미 상신된 문서입니다.");
        }

        CallerIdentity caller = accessService.resolveCaller(userDetails);
        boolean isRequester = caller != null && caller.legacyId().equals(request.getRequesterId());
        if (!isRequester) {
            throw new SecurityException("본인이 임시저장한 문서만 수정할 수 있습니다.");
        }

        return request;
    }

    /** 결재선을 통째로 갈아끼운다 (임시저장 수정·상신에서만 쓴다) */
    private void replaceApprovalLine(ApprovalRequest request, List<ApprovalLineEntryDTO> line) {
        request.getSteps().clear();
        request.setHasApprovalLine(false);
        request.setCurrentStepOrder(null);

        // 지우기와 새로 넣기를 한 번에 flush하면 Hibernate가 INSERT를 DELETE보다 먼저 내보내
        // (approval_request_id, step_order) 유니크 제약에 걸린다.
        // 실제로 임시저장을 고쳐 상신할 때 "Duplicate entry '390-1'"로 실패했다.
        // 지우기를 먼저 DB에 반영한 뒤 새 단계를 넣는다.
        requestRepository.flush();

        if (line != null && !line.isEmpty()) {
            buildApprovalLine(request, request.getCompany(), line);
        }
    }

    /**
     * 결재선 검증 및 단계 생성. 리스트 순서=결재 순서, 마지막=최종 결재자.
     *
     * 기안자 본인은 결재선에서 뺀다. 양식의 기본 결재선에 국장이 들어 있는데 그 국장이 직접 기안하면,
     * 자기가 올린 문서를 자기가 다시 결재해야 했다(2026-10-24 현장 제보). 빼고 나면 단계 번호와
     * 최종 결재자를 다시 매기고, 남는 결재자가 없으면 결재선 없는 문서로 둔다(관리자 단일 승인).
     */
    private void buildApprovalLine(ApprovalRequest request, Company company, List<ApprovalLineEntryDTO> entries) {
        if (entries.size() > MAX_APPROVAL_STEPS) {
            throw new IllegalArgumentException("결재선은 최대 " + MAX_APPROVAL_STEPS + "단계까지 설정할 수 있습니다");
        }

        Set<String> seenApprovers = new HashSet<>();
        List<ApprovalAccessService.ResolvedApprover> approvers = new ArrayList<>();
        List<ApprovalLineEntryDTO> kept = new ArrayList<>();
        validateFlowEntries(entries);

        for (ApprovalLineEntryDTO entry : entries) {
            ApprovalStep.ApproverType approverType;
            try {
                approverType = ApprovalStep.ApproverType.valueOf(entry.getApproverType().trim().toUpperCase());
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new IllegalArgumentException("결재자 유형이 올바르지 않습니다: " + entry.getApproverType());
            }

            ApprovalAccessService.ResolvedApprover approver =
                    accessService.resolveApprover(approverType, entry.getApproverId(), company.getId());

            if (!seenApprovers.add(approverType + ":" + approver.refId())) {
                throw new IllegalArgumentException("같은 결재자를 결재선에 중복 지정할 수 없습니다: " + approver.name());
            }

            if (isDrafter(request, approver)) {
                log.info("[ApprovalRequest] 기안자 본인을 결재선에서 제외: requester={}, approver={}",
                        request.getRequesterName(), approver.name());
                continue;
            }
            approvers.add(approver);
            kept.add(entry);
        }

        if (approvers.isEmpty()) {
            return;
        }

        int[] groups = effectiveGroups(kept);
        List<ApprovalStep> steps = new ArrayList<>();
        for (int index = 0; index < approvers.size(); index++) {
            ApprovalAccessService.ResolvedApprover approver = approvers.get(index);
            boolean isLast = index == approvers.size() - 1;
            boolean agree = !isLast && kept.get(index).getRole() != null
                    && "AGREE".equalsIgnoreCase(kept.get(index).getRole().trim());
            steps.add(ApprovalStep.builder()
                    .approvalRequest(request)
                    .stepOrder(index + 1)
                    .approverType(approver.type())
                    .approverRefId(approver.refId())
                    .approverIdLegacy(approver.legacyId())
                    .approverName(approver.name())
                    .roleLabel(isLast ? ApprovalStep.StepRole.FINAL
                            : agree ? ApprovalStep.StepRole.AGREE : ApprovalStep.StepRole.REVIEWER)
                    .parallelGroup(groups[index] == 0 ? null : groups[index])
                    .status(ApprovalStep.StepStatus.PENDING)
                    .build());
        }

        request.getSteps().addAll(steps);
        request.setHasApprovalLine(true);
        request.setCurrentStepOrder(1);
    }

    /**
     * 결재선 항목의 합의·병렬 규칙 검증 (V1.123.0). role·parallelGroup 을 안 쓰면 아무것도 걸리지 않는다.
     * 같은 묶음은 연달아 있어야 하고 2명 이상이어야 하며, 마지막(최종 결재)은 묶음·합의가 될 수 없다.
     */
    private static void validateFlowEntries(List<ApprovalLineEntryDTO> entries) {
        for (int i = 0; i < entries.size(); i++) {
            ApprovalLineEntryDTO e = entries.get(i);
            String role = e.getRole() == null ? null : e.getRole().trim().toUpperCase();
            if (role != null && !role.isEmpty() && !Set.of("REVIEWER", "AGREE", "FINAL").contains(role)) {
                throw flowInvalid("결재 역할이 올바르지 않아요: " + e.getRole());
            }
            if (e.getParallelGroup() != null && e.getParallelGroup() < 1) {
                throw flowInvalid("묶음 번호가 올바르지 않아요");
            }
            boolean last = i == entries.size() - 1;
            if (last && (e.getParallelGroup() != null || "AGREE".equals(role))) {
                throw flowInvalid("마지막 최종 결재는 합의나 함께 결재가 될 수 없어요");
            }
            if (!last && "FINAL".equals(role)) {
                throw flowInvalid("최종 결재는 결재선의 마지막 한 명이어야 해요");
            }
        }
        java.util.Map<Integer, List<Integer>> byGroup = new java.util.LinkedHashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            Integer g = entries.get(i).getParallelGroup();
            if (g != null) {
                byGroup.computeIfAbsent(g, k -> new ArrayList<>()).add(i);
            }
        }
        for (List<Integer> idx : byGroup.values()) {
            if (idx.size() < 2) {
                throw flowInvalid("함께 결재하는 묶음은 2명 이상이어야 해요");
            }
            for (int k = 1; k < idx.size(); k++) {
                if (idx.get(k) != idx.get(k - 1) + 1) {
                    throw flowInvalid("함께 결재하는 사람은 결재선에서 연달아 있어야 해요");
                }
            }
        }
    }

    /**
     * 기안자 본인을 뺀 뒤 남은 항목의 묶음 번호(0 = 순차). 묶음이 1명만 남으면 순차로 돌리고,
     * 마지막 사람은 늘 순차 단독 최종 결재다.
     */
    private static int[] effectiveGroups(List<ApprovalLineEntryDTO> kept) {
        int n = kept.size();
        int[] groups = new int[n];
        java.util.Map<Integer, Integer> sizes = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            Integer g = kept.get(i).getParallelGroup();
            if (g != null && i < n - 1) {
                sizes.merge(g, 1, Integer::sum);
            }
        }
        for (int i = 0; i < n - 1; i++) {
            Integer g = kept.get(i).getParallelGroup();
            if (g != null && sizes.get(g) >= 2) {
                groups[i] = g;
            }
        }
        return groups;
    }

    private static ApprovalDocException flowInvalid(String message) {
        return new ApprovalDocException(400, "FLOW_LINE_INVALID", message);
    }

    /** 결재자의 식별자는 기안자 식별자와 같은 형식이다(관리자 "admin_<id>", 직원 "<id>") */
    static boolean isDrafter(ApprovalRequest request, ApprovalAccessService.ResolvedApprover approver) {
        return request.getRequesterId() != null && request.getRequesterId().equals(approver.legacyId());
    }

    // 진행중 결재의 첨부파일 교체 (기안자 본인만)
    public ApprovalRequestDTO updateAttachment(
            Long id,
            String requesterId,
            String attachmentUrl,
            String attachmentFileName,
            Long attachmentFileSize
    ) {
        ApprovalRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());

        if (requesterId == null || !requesterId.equals(request.getRequesterId())) {
            throw new RuntimeException("본인이 상신한 결재만 수정할 수 있습니다.");
        }

        request.setAttachmentUrl(attachmentUrl);
        request.setAttachmentFileName(attachmentFileName);
        request.setAttachmentFileSize(attachmentFileSize);

        ApprovalRequest saved = requestRepository.save(request);
        log.info("[ApprovalRequest] 첨부파일 수정: id={}, requester={}, file={}", saved.getId(), requesterId, attachmentFileName);

        return toDTO(saved);
    }

    // 결재 승인 — 인가는 JWT 기반, processedBy 파라미터는 호환 저장용
    public ApprovalRequestDTO approveRequest(Long id, String processedBy, String processedByName,
                                             UserDetails userDetails, String signatureBase64) {
        return approveRequest(id, processedBy, processedByName, userDetails, signatureBase64, false);
    }

    // force=true: 관리자 직권 승인(전결) — 남은 검토 단계를 건너뛰고 즉시 최종 승인
    public ApprovalRequestDTO approveRequest(Long id, String processedBy, String processedByName,
                                             UserDetails userDetails, String signatureBase64, boolean force) {
        return approveRequest(id, processedBy, processedByName, userDetails, signatureBase64, force, null);
    }

    /** 승인 의견 최대 길이 — 반려 사유(reject_reason)와 같다 */
    static final int MAX_APPROVER_COMMENT_LENGTH = 1000;

    /**
     * @param comment 승인하면서 남기는 의견(선택, 2026-10-08 버그제보방 요청). 결재선이 있는 문서에서
     *                내가 승인한 단계에 남는다. 앞뒤 공백을 지우고, 비면 남기지 않는다.
     */
    public ApprovalRequestDTO approveRequest(Long id, String processedBy, String processedByName,
                                             UserDetails userDetails, String signatureBase64, boolean force,
                                             String comment) {
        ApprovalRequestDTO result = approveRequestCore(id, processedBy, processedByName, userDetails,
                signatureBase64, force, comment);
        auditAction(userDetails, id, force ? "FORCE" : "APPROVE");
        return result;
    }

    private ApprovalRequestDTO approveRequestCore(Long id, String processedBy, String processedByName,
                                                  UserDetails userDetails, String signatureBase64, boolean force,
                                                  String comment) {
        String approverComment = normalizeApproverComment(comment);
        ApprovalRequest request = requestRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());

        if (request.getStatus() != ApprovalStatus.PENDING) {
            throw new RuntimeException("이미 처리된 결재 요청입니다.");
        }

        CallerIdentity caller = accessService.resolveCaller(userDetails);
        LocalDateTime now = LocalDateTime.now();

        if (!request.hasSteps()) {
            // legacy 단일 승인 — 이제 인가 필요 (기존: 인증만 되면 누구나 가능)
            accessService.requireAdminOrApprovalManage(caller, request.getCompany().getId());

            request.setStatus(ApprovalStatus.APPROVED);
            request.setProcessedBy(processedBy);
            request.setProcessedByName(processedByName);
            request.setProcessedAt(now);
            allocateDocNumber(request);

            ApprovalRequest saved = requestRepository.save(request);
            log.info("[ApprovalRequest] 결재 승인(legacy): id={}, processedBy={}", saved.getId(), processedByName);

            notifyRequesterOfResult(saved, true, null);
            return toDTO(saved);
        }

        if (force) {
            return forceApprove(request, processedBy, processedByName, caller, signatureBase64, now, approverComment);
        }

        ActorStep actor = resolveActorStep(request, caller, now);
        ApprovalStep step = actor.step();
        if (!actor.delegated()) {
            accessService.requireIsStepApprover(caller, step);
        } else {
            markDelegated(step, caller);
        }

        step.setStatus(ApprovalStep.StepStatus.APPROVED);
        step.setSignatureUrl(resolveSignature(caller, signatureBase64));
        step.setProcessedAt(now);
        step.setComment(approverComment);

        if (request.isFinalStep(step)) {
            request.setStatus(ApprovalStatus.APPROVED);
            request.setProcessedBy(processedBy);
            request.setProcessedByName(processedByName);
            request.setProcessedAt(now);
            request.setCurrentStepOrder(null);
            allocateDocNumber(request);

            ApprovalRequest saved = requestRepository.save(request);
            log.info("[ApprovalRequest] 결재 최종 승인: id={}, docNumber={}, approver={}",
                    saved.getId(), saved.getDocNumber(), step.getApproverName());

            notifyRequesterOfResult(saved, true, null);
            return toDTO(saved);
        }

        boolean stayInGroup = false;
        if (step.getParallelGroup() == null) {
            request.setCurrentStepOrder(step.getStepOrder() + 1);
        } else {
            // 병렬 묶음 — 남은 대기 단계가 있으면 그 묶음에 머물고, 다 끝나면 묶음 다음 순서로 넘어간다
            final Integer group = step.getParallelGroup();
            Integer remaining = request.getSteps().stream()
                    .filter(s -> group.equals(s.getParallelGroup()) && s.getStatus() == ApprovalStep.StepStatus.PENDING)
                    .map(ApprovalStep::getStepOrder).min(Integer::compare).orElse(null);
            if (remaining != null) {
                stayInGroup = true;
                request.setCurrentStepOrder(remaining);
            } else {
                int lastInGroup = request.getSteps().stream()
                        .filter(s -> group.equals(s.getParallelGroup()))
                        .map(ApprovalStep::getStepOrder).max(Integer::compare).orElse(step.getStepOrder());
                request.setCurrentStepOrder(lastInGroup + 1);
            }
        }
        ApprovalRequest saved = requestRepository.save(request);
        log.info("[ApprovalRequest] 결재 단계 승인: id={}, step={}/{}, approver={}",
                saved.getId(), step.getStepOrder(), saved.getSteps().size(), step.getApproverName());

        if (!stayInGroup) {
            // 다음 차례(묶음이면 묶음 전원)에게 알린다. 같은 묶음에 남은 사람이 있으면 새로 알리지 않는다.
            saved.openSteps().forEach(s -> notifyStepApprover(saved, s));
        }
        return toDTO(saved);
    }

    /** 처리할 단계와 그것이 대결인지. 내 단계가 없고 유효한 위임도 없으면 현재 단계(→ 지금과 같은 오류) */
    private record ActorStep(ApprovalStep step, boolean delegated) {
    }

    private ActorStep resolveActorStep(ApprovalRequest request, CallerIdentity caller, LocalDateTime now) {
        if (caller == null) {
            throw new SecurityException("인증 정보가 없습니다.");
        }
        ApprovalStep mine = request.openStepOf(caller.type(), caller.refId());
        if (mine != null) {
            return new ActorStep(mine, false);
        }
        // 기안자 본인은 위임을 통해서도 자기 문서를 결재할 수 없다
        boolean isDrafter = caller.legacyId() != null && caller.legacyId().equals(request.getRequesterId());
        if (delegationRepository != null && !isDrafter) {
            Long templateId = request.getTemplate() == null ? null : request.getTemplate().getId();
            for (ApprovalStep open : request.openSteps()) {
                if (open.getApproverRefId() == null) {
                    continue;
                }
                boolean delegated = delegationRepository.findActive(request.getCompany().getId(),
                                open.getApproverType(), open.getApproverRefId(), caller.type(), caller.refId(), now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
                        .stream().anyMatch(d -> d.appliesTo(templateId));
                if (delegated) {
                    return new ActorStep(open, true);
                }
            }
        }
        return new ActorStep(request.currentStep(), false);
    }

    /** 대결로 처리한 단계에 원래 결재자와 실제 처리자를 남긴다. 결재자 이름(approverName)은 원래 그대로 둔다 */
    private static void markDelegated(ApprovalStep step, CallerIdentity caller) {
        step.setDelegatedFromType(step.getApproverType());
        step.setDelegatedFromRefId(step.getApproverRefId());
        step.setDelegatedFromName(step.getApproverName());
        step.setProcessedByType(caller.type());
        step.setProcessedByRefId(caller.refId());
        step.setProcessedByName(caller.name());
    }

    // 관리자 직권 승인(전결): 관리자 본인 단계는 서명 날인으로 승인, 나머지 대기 단계는 SKIPPED 처리
    private ApprovalRequestDTO forceApprove(ApprovalRequest request, String processedBy, String processedByName,
                                            CallerIdentity caller, String signatureBase64, LocalDateTime now,
                                            String approverComment) {
        if (!accessService.isCompanyAdmin(caller, request.getCompany().getId())) {
            throw new SecurityException("직권 승인은 기관 관리자만 할 수 있습니다.");
        }

        for (ApprovalStep step : request.getSteps()) {
            if (step.getStatus() != ApprovalStep.StepStatus.PENDING) {
                continue;
            }
            boolean isCallerStep = caller.type() == step.getApproverType()
                    && caller.refId().equals(step.getApproverRefId());
            if (isCallerStep) {
                step.setStatus(ApprovalStep.StepStatus.APPROVED);
                step.setSignatureUrl(resolveSignature(caller, signatureBase64));
                step.setComment(approverComment);
            } else {
                step.setStatus(ApprovalStep.StepStatus.SKIPPED);
            }
            step.setProcessedAt(now);
        }

        request.setStatus(ApprovalStatus.APPROVED);
        request.setProcessedBy(processedBy);
        request.setProcessedByName(processedByName);
        request.setProcessedAt(now);
        request.setCurrentStepOrder(null);
        allocateDocNumber(request);

        ApprovalRequest saved = requestRepository.save(request);
        log.info("[ApprovalRequest] 결재 직권 승인(전결): id={}, docNumber={}, admin={}",
                saved.getId(), saved.getDocNumber(), caller.name());

        notifyRequesterOfResult(saved, true, null);
        return toDTO(saved);
    }

    // 결재 반려 — 어느 단계에서든 반려되면 요청 전체가 반려된다
    public ApprovalRequestDTO rejectRequest(Long id, String processedBy, String processedByName, String reason,
                                            UserDetails userDetails) {
        return rejectRequest(id, processedBy, processedByName, reason, userDetails, false);
    }

    // force=true: 관리자 직권 반려 — 현재 결재 차례와 무관하게 반려
    public ApprovalRequestDTO rejectRequest(Long id, String processedBy, String processedByName, String reason,
                                            UserDetails userDetails, boolean force) {
        ApprovalRequestDTO result = rejectRequestCore(id, processedBy, processedByName, reason, userDetails, force);
        auditAction(userDetails, id, force ? "FORCE" : "REJECT");
        return result;
    }

    private ApprovalRequestDTO rejectRequestCore(Long id, String processedBy, String processedByName, String reason,
                                                 UserDetails userDetails, boolean force) {
        ApprovalRequest request = requestRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());

        if (request.getStatus() != ApprovalStatus.PENDING) {
            throw new RuntimeException("이미 처리된 결재 요청입니다.");
        }

        CallerIdentity caller = accessService.resolveCaller(userDetails);
        LocalDateTime now = LocalDateTime.now();

        if (request.hasSteps()) {
            ApprovalStep step = request.currentStep();
            if (step == null) {
                throw new IllegalStateException("처리할 결재 단계가 없습니다");
            }
            boolean delegated = false;
            if (!force) {
                ActorStep actor = resolveActorStep(request, caller, now);
                step = actor.step();   // 병렬 묶음·대결에서는 내가 처리할 수 있는 단계를 반려한다
                delegated = actor.delegated();
            }
            if (force) {
                if (!accessService.isCompanyAdmin(caller, request.getCompany().getId())) {
                    throw new SecurityException("직권 반려는 기관 관리자만 할 수 있습니다.");
                }
            } else if (delegated) {
                markDelegated(step, caller);
            } else {
                accessService.requireIsStepApprover(caller, step);
            }
            step.setStatus(ApprovalStep.StepStatus.REJECTED);
            step.setRejectReason(reason);
            step.setProcessedAt(now);
            request.setCurrentStepOrder(null);
        } else {
            accessService.requireAdminOrApprovalManage(caller, request.getCompany().getId());
        }

        request.setStatus(ApprovalStatus.REJECTED);
        request.setProcessedBy(processedBy);
        request.setProcessedByName(processedByName);
        request.setProcessedAt(now);
        request.setRejectReason(reason);

        ApprovalRequest saved = requestRepository.save(request);
        log.info("[ApprovalRequest] 결재 반려: id={}, processedBy={}, reason={}", saved.getId(), processedByName, reason);

        notifyRequesterOfResult(saved, false, reason);

        return toDTO(saved);
    }

    /**
     * 일괄 처리는 한 트랜잭션에서 문서를 차례로 잠근다 — 두 관리자가 겹치는 묶음을 서로 다른 순서로 처리해도
     * 교착이 나지 않도록 id 오름차순으로 미리 잠가 둔다(처리·응답 순서는 요청 순서 그대로).
     */
    private void lockInOrder(List<Long> ids) {
        if (ids == null || ids.size() < 2) {
            return;
        }
        for (Long id : ids.stream().filter(java.util.Objects::nonNull).distinct().sorted().toList()) {
            try {
                requestRepository.findByIdForUpdate(id);
            } catch (Exception e) {
                log.debug("[ApprovalRequest] 일괄 선잠금 건너뜀: id={}, {}", id, e.getMessage());
            }
        }
    }

    // 일괄 승인 — 항목별 인가, 부분 성공 (실패 항목은 건너뛰고 로그)
    public List<ApprovalRequestDTO> bulkApprove(List<Long> ids, String processedBy, String processedByName,
                                                UserDetails userDetails) {
        List<ApprovalRequestDTO> results = new ArrayList<>();
        lockInOrder(ids);
        for (Long id : ids) {
            try {
                results.add(approveRequest(id, processedBy, processedByName, userDetails, null));
            } catch (Exception e) {
                log.warn("[ApprovalRequest] 일괄 승인 항목 실패: id={}, {}", id, e.getMessage());
            }
        }
        if (results.isEmpty() && !ids.isEmpty()) {
            throw new RuntimeException("일괄 승인에 실패했습니다. 처리 권한과 결재 차례를 확인해주세요.");
        }
        return results;
    }

    // 일괄 반려 — 항목별 인가, 부분 성공
    public List<ApprovalRequestDTO> bulkReject(List<Long> ids, String processedBy, String processedByName,
                                               String reason, UserDetails userDetails) {
        List<ApprovalRequestDTO> results = new ArrayList<>();
        lockInOrder(ids);
        for (Long id : ids) {
            try {
                results.add(rejectRequest(id, processedBy, processedByName, reason, userDetails));
            } catch (Exception e) {
                log.warn("[ApprovalRequest] 일괄 반려 항목 실패: id={}, {}", id, e.getMessage());
            }
        }
        if (results.isEmpty() && !ids.isEmpty()) {
            throw new RuntimeException("일괄 반려에 실패했습니다. 처리 권한과 결재 차례를 확인해주세요.");
        }
        return results;
    }

    // 결재 요청 삭제 (취소) — 기안자 본인 또는 회사 관리자만
    public void deleteRequest(Long id, UserDetails userDetails) {
        ApprovalRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("결재 요청을 찾을 수 없습니다: " + id));
        resourceScopeGuard.requireSameCompany(request.getCompany());

        CallerIdentity caller = accessService.resolveCaller(userDetails);
        boolean isRequester = caller != null && caller.legacyId().equals(request.getRequesterId());
        if (!isRequester && !accessService.isCompanyAdmin(caller, request.getCompany().getId())) {
            throw new SecurityException("본인이 상신한 결재만 취소할 수 있습니다.");
        }
        requireDeletableUnderRetention(request);

        if (docBodies != null) {
            docBodies.delete(id);
        }
        requestRepository.deleteById(id);
        log.info("[ApprovalRequest] 결재 요청 삭제: id={}, status={}, by={}",
                id, request.getStatus(), caller != null ? caller.legacyId() : "unknown");
        auditAction(userDetails, id, "DELETE");
    }

    /**
     * 보존 설정 — 기관이 완료(승인·반려)·이관 문서 삭제 잠금을 켰거나 보존기간(N년)을 정했으면 막는다.
     * 임시저장·진행 중 취소는 늘 지금대로. 기본값(끔/NULL)이면 아무 일도 하지 않는다.
     */
    private void requireDeletableUnderRetention(ApprovalRequest request) {
        Company company = request.getCompany();
        if (company == null) {
            return;
        }
        boolean completed = request.getStatus() == ApprovalStatus.APPROVED
                || request.getStatus() == ApprovalStatus.REJECTED
                || Boolean.TRUE.equals(request.getIsImported());
        if (!completed) {
            return;
        }
        if (company.isApprovalDeleteLocked()) {
            throw new SecurityException("보존 설정 때문에 삭제할 수 없어요");
        }
        Integer years = company.getApprovalRetentionYears();
        if (years != null && years > 0) {
            LocalDateTime completedAt = request.getProcessedAt() != null
                    ? request.getProcessedAt() : request.getCreatedAt();
            if (completedAt != null && LocalDateTime.now().isBefore(completedAt.plusYears(years))) {
                throw new SecurityException("보존 설정 때문에 삭제할 수 없어요");
            }
        }
    }

    // ─── 서명/문서번호 헬퍼 ───

    /** 승인 서명 결정: 즉석 서명(base64) 우선, 없으면 등록 서명, 그것도 없으면 null (승인은 진행) */
    private String resolveSignature(CallerIdentity caller, String signatureBase64) {
        if (signatureBase64 != null && !signatureBase64.isBlank()) {
            try {
                return storeSignatureImage(signatureBase64);
            } catch (Exception e) {
                log.error("[ApprovalRequest] 즉석 서명 저장 실패, 등록 서명으로 대체: {}", e.getMessage());
            }
        }

        return accessService.findRegisteredSignature(caller);
    }

    /** base64 PNG 디코드 후 S3 signatures/ 저장. data URL 접두사 허용. */
    private String storeSignatureImage(String base64) throws IOException {
        String payload = base64.trim();
        int commaIndex = payload.indexOf(',');
        if (payload.startsWith("data:") && commaIndex > 0) {
            payload = payload.substring(commaIndex + 1);
        }

        byte[] bytes = Base64.getDecoder().decode(payload);

        // PNG magic bytes 검증
        if (bytes.length < 8 || (bytes[0] & 0xFF) != 0x89 || bytes[1] != 0x50 || bytes[2] != 0x4E || bytes[3] != 0x47) {
            throw new IllegalArgumentException("서명 이미지는 PNG 형식이어야 합니다.");
        }

        return fileStorageService.storeBytes(bytes, ".png", "signatures");
    }

    /** 최종 승인 시 문서번호 발급 (회사·연도별 순번, 멱등) */
    private void allocateDocNumber(ApprovalRequest request) {
        if (request.getDocNumber() != null) {
            return;
        }

        try {
            Long companyId = request.getCompany().getId();
            int year = LocalDate.now().getYear();

            docNumberCounterRepository.ensureCounter(companyId, year);
            DocumentNumberCounter counter = docNumberCounterRepository.findByCompanyIdAndYear(companyId, year)
                    .orElseThrow(() -> new IllegalStateException("문서번호 카운터를 찾을 수 없습니다"));

            int seq = counter.getSeq() + 1;
            counter.setSeq(seq);

            request.setDocNumber(year + "-" + seq);
            request.setDocNumberDisplay("제 " + year + "-" + seq + " 호");
        } catch (Exception e) {
            // 문서번호 발급 실패가 승인 자체를 막지 않도록 한다
            log.error("[ApprovalRequest] 문서번호 발급 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    // ─── 알림 헬퍼 ───

    /**
     * 결재 상신 시 기관 관리자들에게 FCM 알림 전송. 실패해도 본 트랜잭션에 영향 없음.
     * 예전에는 가입 계정(AppUser)만 봐서 직원 계정 관리자는 상신 알림을 받지 못했다.
     */
    private void notifyAdminsOfSubmission(ApprovalRequest request) {
        try {
            Company company = request.getCompany();
            // 받는 사람을 한 사람씩 남긴다 — "admin" 리터럴로 저장하면 앱이 자기 id로
            // 알림함을 조회할 때 아무에게도 보이지 않는다
            for (AdminNotificationTargets.AdminRecipient admin : adminNotificationTargets.recipientsOf(company)) {
                try {
                    notificationService.sendAndSaveNotification(FCMNotificationRequestDTO.builder()
                            .recipientToken(admin.fcmToken())
                            .title("새 전자결재 요청")
                            .message(requesterDisplayName(request) + "님이 '" + request.getTitle() + "' 결재를 상신했습니다.")
                            .recipientUserId(admin.userId())
                            .recipientUserName(admin.userName())
                            .type("approval")
                            .relatedEntityId(request.getId())
                            .relatedEntityType("approval_request")
                            .data(Map.of(
                                    "type", "approval",
                                    "requestId", String.valueOf(request.getId())
                            ))
                            .build());
                } catch (Exception e) {
                    log.error("[ApprovalRequest] 관리자 결재 알림 전송 실패: {}", e.getMessage());
                }
            }
        } catch (Exception e) {
            log.error("[ApprovalRequest] 결재 상신 알림 처리 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    /** 결재 승인/반려 시 기안자(Member)에게 FCM 알림 전송. 실패해도 본 트랜잭션에 영향 없음. */
    private void notifyRequesterOfResult(ApprovalRequest request, boolean approved, String reason) {
        try {
            Member requester = findRequester(request.getRequesterId());
            if (requester == null) {
                log.debug("[ApprovalRequest] 기안자를 찾지 못함: requesterId={}", request.getRequesterId());
                return;
            }
            // 기기가 없어도 알림함에는 남긴다 — 웹에서 확인할 때까지 뜬다(푸시는 토큰이 있을 때만)

            String title = approved ? "전자결재 승인" : "전자결재 반려";
            StringBuilder message = new StringBuilder()
                    .append("'").append(request.getTitle()).append("' 결재가 ")
                    .append(approved ? "승인" : "반려").append("되었습니다.");
            if (!approved && reason != null && !reason.isBlank()) {
                message.append(" 사유: ").append(reason);
            }

            notificationService.sendAndSaveNotification(FCMNotificationRequestDTO.builder()
                    .recipientToken(requester.getFcmToken() == null ? "" : requester.getFcmToken())
                    .title(title)
                    .message(message.toString())
                    .recipientUserId(String.valueOf(requester.getId()))
                    .recipientUserName(requester.getName())
                    .type("approval")
                    .relatedEntityId(request.getId())
                    .relatedEntityType("approval_request")
                    .data(Map.of(
                            "type", "approval",
                            "requestId", String.valueOf(request.getId()),
                            "result", approved ? "approved" : "rejected"
                    ))
                    .build());
        } catch (Exception e) {
            log.error("[ApprovalRequest] 결재 결과 알림 전송 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    /**
     * 알림에 적을 기안자 표기 — "김하늘(요양보호사)".
     *
     * 이름만 적으면 동명이인일 때 누구인지 알 수 없다. 직원이면 직책을,
     * 관리자가 기안했으면 관리자 직책(없으면 '관리자')을 붙인다.
     * 못 찾으면 이름만 쓴다 — 알림 문구 때문에 결재가 막히면 안 된다.
     */
    private String requesterDisplayName(ApprovalRequest request) {
        String name = request.getRequesterName();
        try {
            Member requester = findRequester(request.getRequesterId());
            if (requester != null) {
                return PersonDisplay.withPosition(name, requester.getPosition());
            }

            String requesterId = request.getRequesterId();
            if (requesterId != null && !requesterId.isBlank()) {
                AppUser admin = userRepository.findById(Long.valueOf(requesterId.trim())).orElse(null);
                if (admin != null) {
                    return PersonDisplay.withPosition(name, AdminDisplay.position(admin));
                }
            }
        } catch (Exception e) {
            log.debug("[ApprovalRequest] 기안자 직책 조회 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
        return name;
    }

    /**
     * 기안자의 채팅 식별자("12" / "admin_3") — 알림 카드에 기안자 사진을 붙인다.
     * requesterId는 직원 번호일 수도 시설장 번호일 수도 있어 이름이 같은 쪽만 쓴다. 못 정하면 빈 문자열(사진 없음).
     */
    private String requesterChatUserId(ApprovalRequest request) {
        String name = request.getRequesterName();
        try {
            Member member = findRequester(request.getRequesterId());
            if (member != null && (name == null || name.equals(member.getName()))) {
                return String.valueOf(member.getId());
            }
            String requesterId = request.getRequesterId();
            if (requesterId != null && !requesterId.isBlank()) {
                AppUser admin = userRepository.findById(Long.valueOf(requesterId.trim())).orElse(null);
                if (admin != null && (name == null || name.equals(admin.getUsername()))) {
                    return ChatService.toAdminChatUserId(admin.getId());
                }
            }
        } catch (Exception e) {
            log.debug("[ApprovalRequest] 기안자 식별 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
        return "";
    }

    /** 그 시점에 유효한 수임자에게도 "대신 결재" 알림 — 위임이 없으면 아무 일도 없다 */
    private void notifyDelegatesOfStep(ApprovalRequest request, ApprovalStep step) {
        if (delegationRepository == null || flowNotifier == null || step == null || step.getApproverRefId() == null) {
            return;
        }
        try {
            Long templateId = request.getTemplate() == null ? null : request.getTemplate().getId();
            for (var d : delegationRepository.findActiveFrom(request.getCompany().getId(),
                    step.getApproverType(), step.getApproverRefId(), LocalDateTime.now())) {
                if (!d.appliesTo(templateId)) {
                    continue;
                }
                flowNotifier.send(d.getToType(), d.getToRefId(), d.getToName(), "대결 결재 요청 도착",
                        d.getFromName() + "님 대신 결재할 '" + request.getTitle() + "' 문서가 도착했어요.",
                        "approval", request.getId(), "approval_request",
                        Map.of("type", "approval", "requestId", String.valueOf(request.getId())));
            }
        } catch (Exception e) {
            log.error("[ApprovalRequest] 대결 알림 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    /** 다음 차례 결재 단계의 결재자에게 FCM 알림 전송. 실패해도 본 트랜잭션에 영향 없음. */
    private void notifyStepApprover(ApprovalRequest request, ApprovalStep step) {
        notifyStepApproverOnly(request, step);
        notifyDelegatesOfStep(request, step);
    }

    private void notifyStepApproverOnly(ApprovalRequest request, ApprovalStep step) {
        if (step == null) {
            return;
        }

        try {
            String token = null;
            String recipientUserId = null;
            String recipientUserName = step.getApproverName();

            if (step.getApproverType() == ApprovalStep.ApproverType.ADMIN) {
                AppUser approver = userRepository.findById(step.getApproverRefId()).orElse(null);
                if (approver != null) {
                    token = approver.getFcmToken();
                    // 가입 계정 관리자는 채팅과 같은 admin_<id>로 남긴다 — 원시 id로 남기면 관리자 알림함에 안 보이고,
                    // 같은 번호의 직원 알림함에 잘못 들어갈 수 있다
                    recipientUserId = ChatService.toAdminChatUserId(approver.getId());
                }
            } else {
                Member approver = memberRepository.findById(step.getApproverRefId()).orElse(null);
                if (approver != null) {
                    token = approver.getFcmToken();
                    recipientUserId = String.valueOf(approver.getId());
                }
            }

            if (recipientUserId == null) {
                log.debug("[ApprovalRequest] 결재자를 찾지 못함: step={}, approver={}",
                        step.getStepOrder(), step.getApproverName());
                return;
            }

            // 기기가 없어도 알림함에는 남긴다 — 웹에서 확인할 때까지 뜬다(푸시는 토큰이 있을 때만)
            notificationService.sendAndSaveNotification(FCMNotificationRequestDTO.builder()
                    .recipientToken(token == null ? "" : token)
                    .title("결재 요청 도착")
                    .message(requesterDisplayName(request) + "님의 '" + request.getTitle() + "' 결재가 결재를 기다리고 있습니다.")
                    .recipientUserId(recipientUserId)
                    .recipientUserName(recipientUserName)
                    .type("approval")
                    .relatedEntityId(request.getId())
                    .relatedEntityType("approval_request")
                    // 문구가 기안자를 말한다 — 앞 결재자가 승인해 차례가 넘어온 때도 기안자 사진을 붙인다
                    .actorId(requesterChatUserId(request))
                    .data(Map.of(
                            "type", "approval",
                            "requestId", String.valueOf(request.getId())
                    ))
                    .build());
        } catch (Exception e) {
            log.error("[ApprovalRequest] 결재 차례 알림 전송 실패: requestId={}, {}", request.getId(), e.getMessage());
        }
    }

    /** 결재선에 지정 가능한 결재자 후보: 회사 관리자(AppUser) + ADMIN 역할 또는 APPROVAL_MANAGE 권한 Member */
    @Transactional(readOnly = true)
    public List<ApproverCandidateDTO> getApproverCandidates(Long companyId) {
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new RuntimeException("회사를 찾을 수 없습니다: " + companyId));

        List<ApproverCandidateDTO> candidates = new ArrayList<>();

        if (company.getUsers() != null) {
            for (AppUser appUser : company.getUsers()) {
                if (appUser.getDeletedAt() != null) {
                    continue;
                }
                candidates.add(ApproverCandidateDTO.builder()
                        .approverType(ApprovalStep.ApproverType.ADMIN.name())
                        .approverId(appUser.getId())
                        .name(appUser.getUsername())
                        .position(AdminDisplay.position(appUser))
                        .profileImageUrl(appUser.getProfileImageUrl())
                        .build());
            }
        }

        // 결재선에는 검토자 단계도 있으므로 활성 상태의 전 직원을 후보로 제공한다
        // (기존에는 ADMIN 역할·결재관리 권한 보유자만 노출되어 3명뿐이라는 문의가 있었다)
        for (Member member : memberRepository.findByCompanyOrderByCreatedAtDesc(company)) {
            if (member.getStatus() != Member.MemberStatus.ACTIVE) {
                continue;
            }
            candidates.add(ApproverCandidateDTO.builder()
                    .approverType(ApprovalStep.ApproverType.MEMBER.name())
                    .approverId(member.getId())
                    .name(member.getName())
                    .position(member.getPosition())
                    .profileImageUrl(member.getProfileImageUrl())
                    .build());
        }

        return candidates;
    }

    /**
     * 열람 대상 후보 — 직책 목록(재직 인원수 포함)과 사람 목록.
     * 사람은 결재선 후보와 같은 범위(기관 관리자 + 재직 직원)를 그대로 쓴다.
     */
    @Transactional(readOnly = true)
    public ApprovalViewerCandidatesDTO getViewerCandidates(Long companyId) {
        Company company = companyRepository.findById(companyId)
                .orElseThrow(() -> new RuntimeException("회사를 찾을 수 없습니다: " + companyId));
        resourceScopeGuard.requireSameCompany(company);

        Map<Long, Long> memberCountByPosition = memberRepository.findByCompanyOrderByCreatedAtDesc(company).stream()
                .filter(member -> member.getStatus() == Member.MemberStatus.ACTIVE)
                .filter(member -> member.getPositionEntity() != null)
                .collect(Collectors.groupingBy(member -> member.getPositionEntity().getId(), Collectors.counting()));

        List<ApprovalViewerCandidatesDTO.PositionCandidate> positions =
                positionRepository.findByCompanyIdOrderBySortOrderAscNameAsc(companyId).stream()
                        .map(position -> ApprovalViewerCandidatesDTO.PositionCandidate.builder()
                                .id(position.getId())
                                .name(position.getName())
                                .description(position.getDescription())
                                .memberCount(memberCountByPosition.getOrDefault(position.getId(), 0L))
                                .build())
                        .collect(Collectors.toList());

        return ApprovalViewerCandidatesDTO.builder()
                .positions(positions)
                .people(getApproverCandidates(companyId))
                .build();
    }

    /** requesterId(Member id 또는 username)로 기안자 조회 */
    private Member findRequester(String requesterId) {
        if (requesterId == null || requesterId.isBlank()) {
            return null;
        }
        try {
            return memberRepository.findById(Long.valueOf(requesterId)).orElse(null);
        } catch (NumberFormatException e) {
            return memberRepository.findByUsername(requesterId).orElse(null);
        }
    }

    // 통계 조회
    @Transactional(readOnly = true)
    public Map<String, Long> getStats(Long companyId, UserDetails userDetails) {
        ViewerScope scope = resolveViewerScope(userDetails, companyId);

        Map<String, Long> stats = new HashMap<>();
        stats.put("pending", 0L);
        stats.put("approved", 0L);
        stats.put("rejected", 0L);

        for (Object[] row : requestRepository.countViewableByStatus(companyId, scope.isAdmin(), scope.legacyId(),
                scope.stepType(), scope.viewerType(), scope.refId(), scope.positionId())) {
            ApprovalStatus rowStatus = (ApprovalStatus) row[0];
            Long count = (Long) row[1];
            switch (rowStatus) {
                case PENDING -> stats.put("pending", count);
                case APPROVED -> stats.put("approved", count);
                case REJECTED -> stats.put("rejected", count);
                default -> { /* DRAFT는 결재함 집계에서 제외된다 */ }
            }
        }

        return stats;
    }

    /**
     * 문서의 열람 대상을 정한다.
     *
     * <p>entries가 null이면 양식에 지정된 기본 열람 대상을 그대로 복사한다 —
     * 이 필드를 아직 모르는 클라이언트(앱)가 기안해도 양식 설정이 지켜지게 하기 위해서다.
     * 빈 배열을 보내면 "지정 없음"으로 비운다.
     */
    private void applyViewers(ApprovalRequest request, ApprovalTemplate template,
                              List<ApprovalViewerEntryDTO> entries) {
        Long companyId = request.getCompany() != null ? request.getCompany().getId() : null;

        List<ApprovalRequestViewer> resolved = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        if (entries == null) {
            List<ApprovalTemplateViewer> defaults = template != null && template.getDefaultViewers() != null
                    ? template.getDefaultViewers()
                    : List.of();
            for (ApprovalTemplateViewer preset : defaults) {
                if (seen.add(preset.getViewerType() + ":" + preset.getRefId())) {
                    resolved.add(ApprovalRequestViewer.builder()
                            .approvalRequest(request)
                            .viewerType(preset.getViewerType())
                            .refId(preset.getRefId())
                            // 이름은 지금 다시 읽는다 — 양식에 박아둔 뒤 개명·직책명 변경이 있었을 수 있다
                            .viewerName(viewerResolver.resolveName(preset.getViewerType(), preset.getRefId(), companyId))
                            .build());
                }
            }
        } else {
            for (ApprovalViewerEntryDTO entry : entries) {
                if (entry == null || entry.getViewerType() == null || entry.getRefId() == null) {
                    continue;
                }
                if (seen.add(entry.getViewerType() + ":" + entry.getRefId())) {
                    resolved.add(ApprovalRequestViewer.builder()
                            .approvalRequest(request)
                            .viewerType(entry.getViewerType())
                            .refId(entry.getRefId())
                            .viewerName(viewerResolver.resolveName(entry.getViewerType(), entry.getRefId(), companyId))
                            .build());
                }
            }
        }

        // 통째로 지우고 다시 넣으면 안 된다 — 한 번의 flush 안에서 Hibernate가 INSERT를 DELETE보다 먼저
        // 내보내, 그대로 남는 열람자가 하나라도 있으면 (approval_request_id, viewer_type, ref_id) 유니크 키에 걸린다.
        // 기본 열람자가 있는 양식(수급자 퇴소 체크리스트 등)은 임시저장을 다시 저장하거나 상신하면
        // 내용을 안 바꿔도 무조건 500이 났다(2026-10-09 버그제보방). 양식 쪽은 applyDefaultViewers가 같은 이유로 대조한다.
        Map<String, ApprovalRequestViewer> wanted = new LinkedHashMap<>();
        for (ApprovalRequestViewer viewer : resolved) {
            wanted.put(viewer.getViewerType() + ":" + viewer.getRefId(), viewer);
        }

        Set<String> kept = new HashSet<>();
        request.getViewers().removeIf(viewer -> {
            String key = viewer.getViewerType() + ":" + viewer.getRefId();
            ApprovalRequestViewer next = wanted.get(key);
            if (next == null) {
                return true;   // 이번에 빠진 열람자 — orphanRemoval이 지운다
            }
            kept.add(key);
            viewer.setViewerName(next.getViewerName());
            return false;
        });

        wanted.forEach((key, viewer) -> {
            if (!kept.contains(key)) {
                request.getViewers().add(viewer);
            }
        });
    }

    /** 목록용 — 문서형 본문은 싣지 않는다(상세에서만). 칸 조립식은 toDTO와 같다 */
    private ApprovalRequestDTO toListDTO(ApprovalRequest request) {
        ApprovalRequestDTO dto = toDTO(request, false);   // 목록은 문서형 본문을 읽지 않는다
        if (ApprovalDocSupport.isDocRequest(request)) {
            dto.setFormData(null);
        }
        return dto;
    }

    // DTO 변환 시 S3 URL로 변환
    private ApprovalRequestDTO toDTO(ApprovalRequest request) {
        return toDTO(request, true);
    }

    private ApprovalRequestDTO toDTO(ApprovalRequest request, boolean withDocBody) {
        ApprovalRequestDTO dto = ApprovalRequestDTO.from(request);
        if (request.isDocMode()) {
            dto.setDocMode(true);
        }
        if (ApprovalDocSupport.isDocRequest(request)) {
            dto.setDocRev(request.getDocRev() == null ? 0 : request.getDocRev());
            if (withDocBody && docBodies != null) {
                dto.setFormData(docBodyOf(request));
            }
        }

        // attachmentUrl이 상대경로인 경우 S3 URL로 변환
        String attachmentUrl = dto.getAttachmentUrl();
        if (attachmentUrl != null && !attachmentUrl.isEmpty()
                && !attachmentUrl.startsWith("http://")
                && !attachmentUrl.startsWith("https://")) {
            String s3Url = fileStorageService.getFileUrl(attachmentUrl);
            dto.setAttachmentUrl(s3Url);
            log.debug("[ApprovalRequest] attachmentUrl 변환: {} -> {}", attachmentUrl, s3Url);
        }

        // 결재선 서명 이미지 상대경로 → S3 URL 변환
        if (dto.getApprovalLine() != null) {
            for (ApprovalStepDTO step : dto.getApprovalLine()) {
                step.setSignatureUrl(toAbsoluteFileUrl(step.getSignatureUrl()));
            }
        }

        // 추가 첨부도 상대경로로 저장되므로 같은 규칙으로 변환한다
        if (dto.getExtraAttachments() != null) {
            dto.getExtraAttachments().forEach(attachment ->
                    attachment.setFileUrl(toAbsoluteFileUrl(attachment.getFileUrl())));
        }

        // 최종 승인된 결재선 문서에는 기관 직인 노출 (시행 문서)
        if (request.getStatus() == ApprovalStatus.APPROVED && Boolean.TRUE.equals(dto.getHasApprovalLine())) {
            String sealUrl = request.getCompany() != null ? request.getCompany().getSealUrl() : null;
            dto.setCompanySealUrl(toAbsoluteFileUrl(sealUrl));
        }

        // 시행문 — 시행한 문서에만
        if (request.getEnforcedAt() != null) {
            Map<String, Object> enforcement = new LinkedHashMap<>();
            enforcement.put("recipientText", request.getRecipientText());
            enforcement.put("enforcedAt", request.getEnforcedAt());
            enforcement.put("enforcedByName", request.getEnforcedByName());
            enforcement.put("sealUrl", request.getCompany() == null ? null
                    : toAbsoluteFileUrl(request.getCompany().getSealUrl()));
            dto.setEnforcement(enforcement);
        }

        // 공문 하단 발신부. 결재 전 문서도 주소·연락처는 그대로 찍히므로 상태와 무관하게 담는다.
        dto.setDocumentFooter(DocumentFooterDTO.from(request.getCompany()));

        return dto;
    }

    private String toAbsoluteFileUrl(String path) {
        if (path == null || path.isEmpty() || path.startsWith("http://") || path.startsWith("https://")) {
            return path;
        }
        return fileStorageService.getFileUrl(path);
    }

    /** 승인 의견 정리 — 앞뒤 공백 제거, 비면 null, 너무 길면 거절 */
    static String normalizeApproverComment(String comment) {
        if (comment == null) {
            return null;
        }
        String trimmed = comment.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_APPROVER_COMMENT_LENGTH) {
            throw new IllegalArgumentException("의견은 " + MAX_APPROVER_COMMENT_LENGTH + "자까지 쓸 수 있습니다");
        }
        return trimmed;
    }
}
