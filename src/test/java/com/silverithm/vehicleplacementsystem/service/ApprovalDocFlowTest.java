package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.dto.ApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalTemplateDTO;
import com.silverithm.vehicleplacementsystem.dto.CreateApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.CreateApprovalTemplateRequestDTO;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest.ApprovalStatus;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.ApprovalTemplate;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.MeetingMinutes;
import com.silverithm.vehicleplacementsystem.entity.MeetingMinutesAttendee;
import com.silverithm.vehicleplacementsystem.exception.ApprovalDocException;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalTemplateRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalTemplateVersionRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.repository.DocumentNumberCounterRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.PositionRepository;
import com.silverithm.vehicleplacementsystem.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 문서형(doc) 전자결재 서버 시험 — 계약서 §1·§5, 그리고 기존 칸 조립식 회귀.
 * 진짜 DB(H2 MySQL 모드)에 저장해서 본다.
 */
@DataJpaTest
@Import({QuerydslConfiguration.class, BillingKeyEncryptionConfig.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@TestPropertySource(properties = {
        "spring.profiles.active=test",
        "billing.encryption.key=dGVzdC1vbmx5LWtleS1mb3ItamVwYS1zbGljZS10ZXN0cw==",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:approvaldocflowtest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalDocFlowTest {

    static final Long 기안자 = 9L;

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired ApprovalTemplateVersionRepository versionRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired com.silverithm.vehicleplacementsystem.repository.ApprovalRequestDocBodyRepository docBodyRepository;
    @Autowired EntityManager em;

    ApprovalRequestService service;
    ApprovalTemplateService templateService;
    ApprovalAccessService accessService;
    Company company;
    ApprovalTemplate docTemplate;
    ApprovalTemplate formTemplate;
    final UserDetails 로그인 = User.withUsername("drafter").password("x").roles("USER").build();
    final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        ReflectionTestUtils.setField(company, "approvalDocEnabled", true);
        company = companyRepository.save(company);

        docTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("휴가 신청서").category("인사").templateType("doc")
                .formSchema(ApprovalDocSupport.prepareTemplateSchema(
                        "{\"docHtml\":\"<p>x</p>\",\"orientation\":\"portrait\"}"))
                .build());
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").category("총무").templateType("form")
                .formSchema("{\"fields\":[]}").build());

        accessService = mock(ApprovalAccessService.class);
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, 기안자, "이수나", company.getId(), String.valueOf(기안자)));
        when(accessService.canView(any(), any())).thenReturn(true);
        when(accessService.isCompanyAdmin(any(), any())).thenReturn(true);

        service = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class), positionRepository);

        // 운영과 같게 문서형 본문은 따로 저장한다
        ReflectionTestUtils.setField(service, "docBodies", new ApprovalDocBodyStore(docBodyRepository));

        WorkTaskAccess callerAccess = mock(WorkTaskAccess.class);
        when(callerAccess.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_3", "김원장", company, true));
        templateService = new ApprovalTemplateService(templateRepository, requestRepository, companyRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class),
                new ApprovalTemplateVersionService(versionRepository, callerAccess, new ObjectMapper()));
    }

    /** 시험용 H2는 JSON 열을 읽을 때 한 겹 더 감싸 돌려준다 — 운영 MySQL과 같게 벗겨서 본다 */
    String 원문(String stored) {
        try {
            var node = json.readTree(stored);
            return node.isTextual() ? node.asText() : stored;
        } catch (Exception e) {
            return stored;
        }
    }

    /** 문서형 요청의 본문 — 따로 저장된 본문(없으면 form_data) */
    String 본문(ApprovalRequest r) {
        return docBodyRepository.findById(r.getId())
                .map(com.silverithm.vehicleplacementsystem.entity.ApprovalRequestDocBody::getBody)
                .orElse(r.getFormData());
    }

    void flush() {
        em.flush();
        em.clear();
    }

    // ───────────── 도우미 ─────────────

    static String 칸(String type, String key, String label, boolean required, String value) {
        return "<span data-carev-field=\"" + type + "\" data-key=\"" + key + "\" data-label=\"" + label
                + "\" data-required=\"" + required + "\"" + (value == null ? "" : " data-value=\"" + value + "\"")
                + "></span>";
    }

    String 본문(String html) {
        try {
            return json.writeValueAsString(Map.of("__v", 1, "__doc", html));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static final String 표 = "<table><tbody><tr><th>성명</th><td><p>홍길동</p></td></tr>"
            + "<tr><th>사유</th><td><p>병원 방문</p></td></tr></tbody></table>";

    CreateApprovalRequestDTO 기안(ApprovalTemplate template, String formData, boolean draft) {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(template.getId());
        dto.setTitle("테스트 문서");
        dto.setFormData(formData);
        dto.setDraft(draft);
        return dto;
    }

    ApprovalRequestDTO 만든다(ApprovalTemplate template, String formData, boolean draft) {
        ApprovalRequestDTO dto = service.createApprovalRequest(
                company.getId(), String.valueOf(기안자), "이수나", 기안(template, formData, draft));
        flush();
        return dto;
    }

    CreateApprovalTemplateRequestDTO 양식요청(String type, String schema) {
        CreateApprovalTemplateRequestDTO req = new CreateApprovalTemplateRequestDTO();
        req.setName("문서형 양식");
        req.setCategory("인사");
        req.setTemplateType(type);
        req.setFormSchema(schema);
        return req;
    }

    // ───────────── 양식 ─────────────

    @Test
    @DisplayName("회사에서 문서형이 꺼져 있으면 문서형 양식 만들기·고치기는 403 DOC_DISABLED")
    void 꺼져있으면_양식_403() {
        ReflectionTestUtils.setField(company, "approvalDocEnabled", false);
        companyRepository.save(company);
        flush();

        assertThatThrownBy(() -> templateService.createTemplate(company.getId(),
                양식요청("doc", "{\"docHtml\":\"<p>a</p>\"}")))
                .isInstanceOf(ApprovalDocException.class)
                .satisfies(e -> {
                    ApprovalDocException ex = (ApprovalDocException) e;
                    assertThat(ex.getStatus()).isEqualTo(403);
                    assertThat(ex.body()).containsEntry("code", "DOC_DISABLED")
                            .containsEntry("error", "문서형 양식은 아직 켜지지 않았어요");
                });
        assertThatThrownBy(() -> templateService.updateTemplate(docTemplate.getId(),
                양식요청(null, "{\"docHtml\":\"<p>a</p>\"}")))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_DISABLED");
    }

    @Test
    @DisplayName("문서형 양식 만들기 — 본문 소독·기본값 채움·버전 기록, 고칠 때도 소독")
    void 문서형_양식_저장() throws Exception {
        ApprovalTemplateDTO created = templateService.createTemplate(company.getId(), 양식요청("doc",
                "{\"kind\":\"doc\",\"v\":1,\"docHtml\":\"<p onclick=\\\"x()\\\">안녕</p><script>alert(1)</script>\",\"protectHeaders\":false,\"extra\":1}"));
        flush();

        assertThat(created.getTemplateType()).isEqualTo("doc");
        var schema = json.readTree(created.getFormSchema());
        assertThat(schema.get("kind").asText()).isEqualTo("doc");
        assertThat(schema.get("v").asInt()).isEqualTo(1);
        assertThat(schema.get("docHtml").asText()).isEqualTo("<p>안녕</p>");
        assertThat(schema.get("orientation").asText()).isEqualTo("portrait");
        assertThat(schema.get("protectHeaders").asBoolean()).isFalse();
        assertThat(schema.has("extra")).isFalse();
        assertThat(templateService.getVersions(created.getId())).hasSize(1);

        // templateType 없이 고쳐도 지금 양식이 doc이니 소독한다
        ApprovalTemplateDTO updated = templateService.updateTemplate(created.getId(), 양식요청(null,
                "{\"docHtml\":\"<p>둘<iframe src=x></iframe></p>\",\"orientation\":\"landscape\"}"));
        flush();
        assertThat(json.readTree(updated.getFormSchema()).get("docHtml").asText()).isEqualTo("<p>둘</p>");
        assertThat(json.readTree(updated.getFormSchema()).get("orientation").asText()).isEqualTo("landscape");
        assertThat(json.readTree(updated.getFormSchema()).get("protectHeaders").asBoolean()).isTrue();
        assertThat(templateService.getVersions(created.getId())).hasSize(2);
    }

    @Test
    @DisplayName("문서형 양식 형식이 틀리면 400 DOC_BAD_BODY")
    void 양식_형식오류() {
        for (String bad : new String[]{null, "", "[1]", "{\"docHtml\":5}", "{no json", "{\"x\":1}"}) {
            assertThatThrownBy(() -> templateService.createTemplate(company.getId(), 양식요청("doc", bad)))
                    .as(String.valueOf(bad)).isInstanceOf(ApprovalDocException.class)
                    .extracting("code").isEqualTo("DOC_BAD_BODY");
        }
    }

    @Test
    @DisplayName("활성 양식 — 헤더가 없으면 문서형을 빼고, 있으면 모두 준다")
    void 활성양식_헤더() {
        flush();
        List<String> without = templateService.getActiveTemplates(company.getId(), false).stream()
                .map(ApprovalTemplateDTO::getTemplateType).toList();
        List<String> with = templateService.getActiveTemplates(company.getId(), true).stream()
                .map(ApprovalTemplateDTO::getTemplateType).toList();
        assertThat(without).containsExactly("form");
        assertThat(with).containsExactlyInAnyOrder("form", "doc");
        assertThat(templateService.getActiveTemplates(company.getId())).hasSize(2);
    }

    // ───────────── 기안 ─────────────

    @Test
    @DisplayName("기안 저장 — 본문 소독, doc_text는 머리칸(th) 제외, docRev 0, 응답에 docRev")
    void 기안_저장() throws Exception {
        ApprovalRequestDTO dto = 만든다(docTemplate, 본문(표 + "<script>x()</script>"), true);

        ApprovalRequest saved = requestRepository.findById(dto.getId()).orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.DRAFT);
        assertThat(saved.getDocText()).isEqualTo("홍길동 병원 방문");
        assertThat(saved.getDocRev()).isZero();
        assertThat(dto.getDocRev()).isZero();
        var body = json.readTree(원문(본문(saved)));
        assertThat(body.get("__v").asInt()).isEqualTo(1);
        assertThat(body.get("__doc").asText()).isEqualTo(표);
        assertThat(json.convertValue(dto, Map.class)).containsEntry("docRev", 0).doesNotContainKey("docBlockedMessage");
    }

    @Test
    @DisplayName("문서형인데 __v·__doc이 없거나 JSON이 아니면 400")
    void 기안_본문_형식오류() {
        for (String bad : new String[]{null, "", "{\"reason\":\"x\"}", "{\"__v\":1}", "{\"__doc\":\"<p>x</p>\"}",
                "not json", "{\"__v\":1,\"__doc\":3}"}) {
            assertThatThrownBy(() -> service.createApprovalRequest(company.getId(), "9", "이수나",
                    기안(docTemplate, bad, true)))
                    .as(String.valueOf(bad)).isInstanceOf(ApprovalDocException.class)
                    .satisfies(e -> {
                        assertThat(((ApprovalDocException) e).getStatus()).isEqualTo(400);
                        assertThat(((ApprovalDocException) e).getCode()).isEqualTo("DOC_BAD_BODY");
                    });
        }
    }

    @Test
    @DisplayName("상신할 때 필수 칸이 비면 400 DOC_REQUIRED, 임시저장은 통과, 채우면 상신된다")
    void 필수칸_검사() {
        String 빈것 = 본문("<p>" + 칸("text", "name", "성명", true, null) + "</p>");
        String 채운것 = 본문("<p>" + 칸("text", "name", "성명", true, "홍길동") + "</p>");

        assertThatCode(() -> 만든다(docTemplate, 빈것, true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> service.createApprovalRequest(company.getId(), "9", "이수나", 기안(docTemplate, 빈것, false)))
                .isInstanceOf(ApprovalDocException.class)
                .satisfies(e -> {
                    ApprovalDocException ex = (ApprovalDocException) e;
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.body()).containsEntry("code", "DOC_REQUIRED").containsEntry("error", "‘성명’을 입력해 주세요");
                });

        // 임시저장 → submit(본문 없이)도 저장돼 있는 본문으로 필수 칸을 본다
        Long id = 만든다(docTemplate, 빈것, true).getId();
        assertThatThrownBy(() -> service.submitDraft(id, 로그인, null))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_REQUIRED");
        assertThatThrownBy(() -> service.submitDraft(id, 로그인, 기안(docTemplate, 빈것, false)))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_REQUIRED");
        flush();
        assertThat(requestRepository.findById(id).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.DRAFT);

        ApprovalRequestDTO submitted = service.submitDraft(id, 로그인, 기안(docTemplate, 채운것, false));
        flush();
        assertThat(submitted.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(requestRepository.findById(id).orElseThrow().getDocText()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("임시저장 충돌 — 번호가 다르면 409 DOC_CONFLICT(serverRev·updatedAt), 맞으면 +1, 없으면 검사 안 함")
    void 임시저장_충돌() {
        Long id = 만든다(docTemplate, 본문("<p>하나</p>"), true).getId();

        CreateApprovalRequestDTO first = 기안(docTemplate, 본문("<p>둘</p>"), true);
        first.setExpectedDocRev(0);
        ApprovalRequestDTO v1 = service.updateDraft(id, 로그인, first);
        flush();
        assertThat(v1.getDocRev()).isEqualTo(1);
        assertThat(requestRepository.findById(id).orElseThrow().getDocText()).isEqualTo("둘");

        CreateApprovalRequestDTO stale = 기안(docTemplate, 본문("<p>셋</p>"), true);
        stale.setExpectedDocRev(0);
        assertThatThrownBy(() -> service.updateDraft(id, 로그인, stale))
                .isInstanceOf(ApprovalDocException.class)
                .satisfies(e -> {
                    ApprovalDocException ex = (ApprovalDocException) e;
                    assertThat(ex.getStatus()).isEqualTo(409);
                    assertThat(ex.body()).containsEntry("code", "DOC_CONFLICT")
                            .containsEntry("error", "다른 곳에서 먼저 고쳤어요")
                            .containsEntry("serverRev", 1).containsKey("updatedAt");
                });

        // expectedDocRev가 없으면(옛 클라이언트) 검사하지 않고 번호만 올라간다
        ApprovalRequestDTO v2 = service.updateDraft(id, 로그인, 기안(docTemplate, 본문("<p>넷</p>"), true));
        flush();
        assertThat(v2.getDocRev()).isEqualTo(2);
        assertThat(requestRepository.findById(id).orElseThrow().getDocText()).isEqualTo("넷");
    }

    @Test
    @DisplayName("목록(결재함·내 문서)은 문서형 formData가 null, 칸 조립식은 그대로, 상세는 본문 포함")
    void 목록_본문_제외() {
        ApprovalRequestDTO doc = 만든다(docTemplate, 본문(표), false);
        ApprovalRequestDTO form = 만든다(formTemplate, "{\"reason\":\"볼펜 구매\"}", false);

        List<ApprovalRequestDTO> my = service.getMyApprovalRequests(String.valueOf(기안자));
        assertThat(my).hasSize(2);
        assertThat(my.stream().filter(a -> a.getId().equals(doc.getId())).findFirst().orElseThrow().getFormData()).isNull();
        assertThat(원문(my.stream().filter(a -> a.getId().equals(form.getId())).findFirst().orElseThrow().getFormData()))
                .isEqualTo("{\"reason\":\"볼펜 구매\"}");
        // 제목·상태는 그대로
        assertThat(my.stream().filter(a -> a.getId().equals(doc.getId())).findFirst().orElseThrow().getTitle()).isEqualTo("테스트 문서");

        ApprovalRequestDTO detail = service.getApprovalRequest(doc.getId(), 로그인, true);
        assertThat(detail.getFormData()).contains("__doc").contains("홍길동");
        assertThat(detail.getDocBlockedMessage()).isNull();
    }

    @Test
    @DisplayName("검색 — 문서형은 doc_text(머리칸 제외)에만 걸리고 태그 글자엔 안 걸리며, 칸 조립식은 지금처럼 formData에 걸린다")
    void 검색() {
        when(accessService.isCompanyAdmin(any(), any())).thenReturn(true);
        만든다(docTemplate, 본문(표), false);
        만든다(formTemplate, "{\"reason\":\"볼펜 구매\",\"td\":\"table\"}", false);

        java.util.function.Function<String, List<ApprovalRequestDTO>> search = q ->
                service.getApprovalRequests(company.getId(), null, "2000-01-01", "2999-12-31", q, null, null, 로그인);

        assertThat(search.apply("병원")).extracting(ApprovalRequestDTO::getTemplateName).containsExactly("휴가 신청서");
        assertThat(search.apply("홍길동")).hasSize(1);
        assertThat(search.apply("성명")).as("머리칸 글자는 색인에서 뺀다").isEmpty();
        assertThat(search.apply("tbody")).as("태그 글자에는 안 걸린다").isEmpty();
        assertThat(search.apply("__doc")).isEmpty();
        // 칸 조립식은 지금과 같게 formData 원문에 걸린다
        assertThat(search.apply("볼펜")).extracting(ApprovalRequestDTO::getTemplateName).containsExactly("물품 구매");
        assertThat(search.apply("table")).extracting(ApprovalRequestDTO::getTemplateName).containsExactly("물품 구매");
        assertThat(search.apply("테스트")).hasSize(2);
    }

    // ───────────── 옛 클라이언트(X-Carev-Doc 없음) ─────────────

    @Test
    @DisplayName("헤더 없는 상세 — 문서형 본문을 가리고 안내 문구를 주며, 칸 조립식은 그대로")
    void 옛클라이언트_상세() {
        Long doc = 만든다(docTemplate, 본문(표), false).getId();
        Long form = 만든다(formTemplate, "{\"reason\":\"볼펜\"}", false).getId();

        ApprovalRequestDTO blocked = service.getApprovalRequest(doc, 로그인, false);
        assertThat(blocked.getFormData()).isEqualTo("{\"__blocked\":true}");
        assertThat(blocked.getDocBlockedMessage()).isEqualTo("이 문서는 새 버전 앱이나 웹에서 볼 수 있어요");
        assertThat(blocked.getTitle()).isEqualTo("테스트 문서");
        assertThat(blocked.getStatus()).isEqualTo(ApprovalStatus.PENDING);

        ApprovalRequestDTO normal = service.getApprovalRequest(form, 로그인, false);
        assertThat(원문(normal.getFormData())).isEqualTo("{\"reason\":\"볼펜\"}");
        assertThat(normal.getDocBlockedMessage()).isNull();
        // 2인자 호출(내부용)은 막지 않는다
        assertThat(service.getApprovalRequest(doc, 로그인).getFormData()).contains("__doc");
    }

    @Test
    @DisplayName("헤더 없는 승인·반려·일괄 — 대상에 문서형이 있으면 403 DOC_CLIENT_TOO_OLD")
    void 옛클라이언트_승인_막기() {
        Long doc = 만든다(docTemplate, 본문(표), false).getId();
        Long form = 만든다(formTemplate, "{}", false).getId();

        assertThatThrownBy(() -> service.requireDocCapableClient(List.of(doc), false))
                .isInstanceOf(ApprovalDocException.class)
                .satisfies(e -> {
                    ApprovalDocException ex = (ApprovalDocException) e;
                    assertThat(ex.getStatus()).isEqualTo(403);
                    assertThat(ex.body()).containsEntry("code", "DOC_CLIENT_TOO_OLD")
                            .containsEntry("error", "이 문서는 새 버전 앱이나 웹에서 볼 수 있어요");
                });
        assertThatThrownBy(() -> service.requireDocCapableClient(List.of(form, doc), false))
                .isInstanceOf(ApprovalDocException.class);
        assertThatCode(() -> service.requireDocCapableClient(List.of(form), false)).doesNotThrowAnyException();
        assertThatCode(() -> service.requireDocCapableClient(List.of(doc, form), true)).doesNotThrowAnyException();
        assertThatCode(() -> service.requireDocCapableClient(List.of(99999L), false)).doesNotThrowAnyException();
    }

    // ───────────── 재기안 사슬 ─────────────

    @Test
    @DisplayName("재기안 사슬 — 어느 차수에서 불러도 같은 문서의 모든 차수가 차수 오름차순으로 오고 문서형만 본문이 실린다")
    void 재기안_사슬() {
        Long first = 만든다(docTemplate, 본문("<p>1차</p>"), false).getId();
        ApprovalRequest origin = requestRepository.findById(first).orElseThrow();
        origin.setStatus(ApprovalStatus.REJECTED);
        requestRepository.save(origin);
        flush();

        CreateApprovalRequestDTO redo = 기안(docTemplate, 본문("<p>2차</p>"), false);
        redo.setRevisedFromId(first);
        Long second = service.createApprovalRequest(company.getId(), String.valueOf(기안자), "이수나", redo).getId();
        flush();

        for (Long from : List.of(first, second)) {
            List<Map<String, Object>> chain = service.getRevisions(from, 로그인, true);
            assertThat(chain).extracting(m -> m.get("id")).containsExactly(first, second);
            assertThat(chain).extracting(m -> m.get("revision")).containsExactly(1, 2);
            assertThat(chain.get(1).get("status")).isEqualTo(ApprovalStatus.PENDING);
            assertThat((String) chain.get(0).get("formData")).contains("1차");
            assertThat((String) chain.get(1).get("formData")).contains("2차");
        }
        assertThat(service.getRevisions(second, 로그인, false).get(0)).containsEntry("formData", "{\"__blocked\":true}");

        // 칸 조립식 사슬은 formData를 싣지 않는다
        Long f1 = 만든다(formTemplate, "{\"a\":1}", false).getId();
        ApprovalRequest fo = requestRepository.findById(f1).orElseThrow();
        fo.setStatus(ApprovalStatus.REJECTED);
        requestRepository.save(fo);
        flush();
        assertThat(service.getRevisions(f1, 로그인, true)).hasSize(1).allSatisfy(m -> assertThat(m).doesNotContainKey("formData"));
    }

    // ───────────── 보존·삭제 잠금 ─────────────

    private Long 완료문서(ApprovalStatus status, LocalDateTime processedAt) {
        ApprovalRequest r = requestRepository.save(ApprovalRequest.builder()
                .company(company).template(formTemplate).title("완료").requesterId(String.valueOf(기안자))
                .requesterName("이수나").status(status).processedAt(processedAt)
                .createdAt(LocalDateTime.now().minusYears(10)).updatedAt(LocalDateTime.now()).build());
        flush();
        return r.getId();
    }

    private void 보존설정(boolean lock, Integer years) {
        Company c = companyRepository.findById(company.getId()).orElseThrow();
        c.updateApprovalRetention(lock, years);
        companyRepository.save(c);
        flush();
    }

    @Test
    @DisplayName("기본값(잠금 끔·기간 없음)에서는 완료 문서도 지금처럼 삭제된다")
    void 기본값은_삭제_허용() {
        Long id = 완료문서(ApprovalStatus.APPROVED, LocalDateTime.now().minusDays(1));
        service.deleteRequest(id, 로그인);
        flush();
        assertThat(requestRepository.findById(id)).isEmpty();
    }

    @Test
    @DisplayName("삭제 잠금 — 완료(승인·반려)·이관 문서는 403, 임시저장·진행 중 취소는 그대로")
    void 삭제_잠금() {
        보존설정(true, null);
        for (ApprovalStatus s : new ApprovalStatus[]{ApprovalStatus.APPROVED, ApprovalStatus.REJECTED}) {
            Long id = 완료문서(s, LocalDateTime.now());
            assertThatThrownBy(() -> service.deleteRequest(id, 로그인))
                    .isInstanceOf(SecurityException.class).hasMessage("보존 설정 때문에 삭제할 수 없어요");
            assertThat(requestRepository.findById(id)).isPresent();
        }
        ApprovalRequest imported = requestRepository.save(ApprovalRequest.builder()
                .company(company).template(formTemplate).title("이관").requesterId(String.valueOf(기안자)).requesterName("x")
                .status(ApprovalStatus.APPROVED).isImported(true).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build());
        flush();
        assertThatThrownBy(() -> service.deleteRequest(imported.getId(), 로그인)).isInstanceOf(SecurityException.class);

        Long draft = 만든다(formTemplate, "{}", true).getId();
        Long pending = 만든다(formTemplate, "{}", false).getId();
        service.deleteRequest(draft, 로그인);
        service.deleteRequest(pending, 로그인);
        flush();
        assertThat(requestRepository.findById(draft)).isEmpty();
        assertThat(requestRepository.findById(pending)).isEmpty();
    }

    @Test
    @DisplayName("보존기간 N년 — 완료일+N년 전이면 403, 지나면 삭제된다")
    void 보존기간() {
        보존설정(false, 5);
        Long recent = 완료문서(ApprovalStatus.APPROVED, LocalDateTime.now().minusYears(2));
        Long old = 완료문서(ApprovalStatus.REJECTED, LocalDateTime.now().minusYears(5).minusDays(1));
        assertThatThrownBy(() -> service.deleteRequest(recent, 로그인)).isInstanceOf(SecurityException.class)
                .hasMessage("보존 설정 때문에 삭제할 수 없어요");
        service.deleteRequest(old, 로그인);
        flush();
        assertThat(requestRepository.findById(recent)).isPresent();
        assertThat(requestRepository.findById(old)).isEmpty();
    }

    @Test
    @DisplayName("결재 설정 — 읽기는 누구나, 수정은 관리자만, docEnabled는 못 바꾼다, 범위 검사")
    void 결재_설정() {
        ApprovalSettingsService settings = new ApprovalSettingsService(companyRepository, accessService);
        assertThat(settings.get(로그인)).containsEntry("docEnabled", true).containsEntry("deleteLock", false)
                .containsEntry("retentionYears", null);

        Map<String, Object> updated = settings.update(로그인, Map.of("deleteLock", true, "retentionYears", 5, "docEnabled", false));
        assertThat(updated).containsEntry("deleteLock", true).containsEntry("retentionYears", 5).containsEntry("docEnabled", true);
        flush();
        assertThat(companyRepository.findById(company.getId()).orElseThrow().isApprovalDocEnabled()).isTrue();

        // 보내지 않은 키는 그대로, null은 제한 없음
        assertThat(settings.update(로그인, Map.of("deleteLock", false))).containsEntry("retentionYears", 5);
        Map<String, Object> clear = new java.util.HashMap<>();
        clear.put("retentionYears", null);
        assertThat(settings.update(로그인, clear)).containsEntry("retentionYears", null);

        assertThatThrownBy(() -> settings.update(로그인, Map.of("retentionYears", 0))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings.update(로그인, Map.of("retentionYears", 101))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings.update(로그인, Map.of("deleteLock", "yes"))).isInstanceOf(IllegalArgumentException.class);

        when(accessService.isCompanyAdmin(any(), any())).thenReturn(false);
        assertThat(settings.get(로그인)).containsKey("docEnabled");
        assertThatThrownBy(() -> settings.update(로그인, Map.of("deleteLock", true))).isInstanceOf(SecurityException.class);
    }

    // ───────────── 회의록 연동 ─────────────

    private MeetingMinutes 회의록() {
        MeetingMinutes minutes = MeetingMinutes.builder()
                .company(company).title("12월 직원회의").location("2층 회의실")
                .authorType(ApprovalStep.ApproverType.ADMIN).authorRefId(1L).authorName("김원장")
                .meetingStartAt(LocalDateTime.of(2026, 12, 14, 10, 0)).meetingEndAt(LocalDateTime.of(2026, 12, 14, 11, 0))
                .status(MeetingMinutes.Status.COMPLETED)
                .sectionsJson("[{\"key\":\"all\",\"label\":\"전체\",\"content\":\"안건 논의\"}]")
                .attendees(new ArrayList<>())
                .build();
        minutes.getAttendees().add(MeetingMinutesAttendee.builder().meetingMinutes(minutes)
                .attendeeType(MeetingMinutesAttendee.AttendeeType.ADMIN).refId(1L).attendeeName("김원장")
                .signedAt(LocalDateTime.now()).build());
        return minutes;
    }

    @Test
    @DisplayName("회의록 연동 — 문서형이 켜져 있고 연동 키 양식이 있으면 키 칸을 채워 doc 양식으로 등록한다")
    void 회의록_문서형() {
        String html = "<table><tbody><tr><th>회의명</th><td data-field-key=\"meeting_name\"><p></p></td></tr>"
                + "<tr><th>일시</th><td data-field-key=\"meeting_datetime\"><p></p></td></tr>"
                + "<tr><th>참석자</th><td data-field-key=\"meeting_attendees\"><p></p></td></tr>"
                + "<tr><th>내용</th><td data-field-key=\"meeting_content\"><p></p></td></tr></tbody></table>";
        ApprovalTemplate meeting = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("회의록").templateType("doc").isActive(true)
                .formSchema(ApprovalDocSupport.prepareTemplateSchema("{\"docHtml\":" + quote(html) + "}")).build());
        flush();

        var bridge = new MeetingMinutesApprovalBridgeService(requestRepository, templateRepository,
                docNumberCounterRepository, new ObjectMapper());
        ReflectionTestUtils.setField(bridge, "docBodies", new ApprovalDocBodyStore(docBodyRepository));
        MeetingMinutes minutes = 회의록();
        bridge.registerToApprovalBox(minutes);
        flush();

        ApprovalRequest r = minutes.getApprovalRequest();
        ApprovalRequest saved = requestRepository.findById(r.getId()).orElseThrow();
        assertThat(saved.getTemplate().getId()).isEqualTo(meeting.getId());
        String doc = ApprovalDocSupport.readStoredHtml(본문(saved));
        assertThat(doc).contains("12월 직원회의").contains("2026-12-14 10:00 ~ 11:00").contains("김원장").contains("안건 논의");
        assertThat(saved.getDocText()).contains("12월 직원회의").contains("안건 논의").doesNotContain("회의명");
    }

    @Test
    @DisplayName("회의록 연동 — 문서형이 꺼져 있으면 문서형 양식이 있어도 지금처럼 칸 조립식 '회의록'을 쓴다")
    void 회의록_꺼져있으면_기존() {
        ReflectionTestUtils.setField(company, "approvalDocEnabled", false);
        companyRepository.save(company);
        templateRepository.save(ApprovalTemplate.builder().company(company).name("회의록").templateType("doc")
                .formSchema(ApprovalDocSupport.prepareTemplateSchema(
                        "{\"docHtml\":\"<table><tbody><tr><td data-field-key=\\\"meeting_name\\\"><p></p></td></tr></tbody></table>\"}"))
                .build());
        flush();

        var bridge = new MeetingMinutesApprovalBridgeService(requestRepository, templateRepository,
                docNumberCounterRepository, new ObjectMapper());
        MeetingMinutes minutes = 회의록();
        bridge.registerToApprovalBox(minutes);
        flush();

        ApprovalRequest saved = requestRepository.findById(minutes.getApprovalRequest().getId()).orElseThrow();
        assertThat(saved.getTemplate().getTemplateType()).isEqualTo("form");
        assertThat(saved.getDocText()).isNull();
        assertThat(saved.getFormData()).contains("meetingDate");
    }

    private String quote(String s) {
        try {
            return json.writeValueAsString(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ───────────── 기존 칸 조립식 회귀 ─────────────

    private static final Set<String> 예전_응답_키 = new TreeSet<>(Set.of(
            "id", "templateId", "templateName", "title", "requesterId", "requesterName", "status", "formData",
            "attachmentUrl", "attachmentFileName", "attachmentFileSize", "processedBy", "processedByName",
            "processedAt", "rejectReason", "createdAt", "updatedAt", "hasApprovalLine", "approvalLine",
            "docNumber", "docNumberDisplay", "revision", "revisedFromId", "revisedFromRejectReason",
            "companySealUrl", "documentFooter", "viewers", "isImported", "importedSource", "externalDocNumber",
            "extraAttachments"));

    @Test
    @DisplayName("회귀 — 칸 조립식 기안 응답 JSON의 키는 문서형 도입 전과 정확히 같다(새 키 없음)")
    void 회귀_응답_키() {
        ApprovalRequestDTO created = 만든다(formTemplate, "{\"reason\":\"볼펜\"}", false);
        Long id = created.getId();

        for (ApprovalRequestDTO dto : List.of(created,
                service.getApprovalRequest(id, 로그인), service.getApprovalRequest(id, 로그인, false),
                service.getMyApprovalRequests(String.valueOf(기안자)).get(0))) {
            Map<?, ?> map = json.convertValue(dto, Map.class);
            assertThat(new TreeSet<Object>(map.keySet())).isEqualTo(new TreeSet<Object>(예전_응답_키));
            assertThat(map.containsKey("docRev") || map.containsKey("docBlockedMessage")).isFalse();
        }
    }

    @Test
    @DisplayName("회귀 — 칸 조립식 작성→임시저장→상신→승인→검색→삭제가 예전과 같이 동작한다")
    void 회귀_칸조립식_전체흐름() {
        // 임시저장: formData를 그대로 저장, doc_text 없음, docRev 0
        ApprovalRequestDTO draft = 만든다(formTemplate, "{\"reason\":\"볼펜\"}", true);
        ApprovalRequest saved = requestRepository.findById(draft.getId()).orElseThrow();
        assertThat(원문(saved.getFormData())).isEqualTo("{\"reason\":\"볼펜\"}");
        assertThat(saved.getDocText()).isNull();
        assertThat(saved.getDocRev()).isZero();
        assertThat(saved.getStatus()).isEqualTo(ApprovalStatus.DRAFT);

        // formData가 JSON이 아니어도(문서형 검사 대상이 아니라서) 예전처럼 저장된다 — 아래는 JSON 객체
        CreateApprovalRequestDTO again = 기안(formTemplate, "{\"reason\":\"볼펜 두 자루\"}", true);
        again.setExpectedDocRev(7);   // 칸 조립식은 번호 검사를 하지 않는다
        ApprovalRequestDTO updated = service.updateDraft(draft.getId(), 로그인, again);
        flush();
        assertThat(updated.getFormData()).isEqualTo("{\"reason\":\"볼펜 두 자루\"}");
        assertThat(requestRepository.findById(draft.getId()).orElseThrow().getDocRev()).isZero();

        // 상신
        ApprovalRequestDTO submitted = service.submitDraft(draft.getId(), 로그인, 기안(formTemplate, "{\"reason\":\"볼펜 세 자루\"}", false));
        flush();
        assertThat(submitted.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(submitted.getFormData()).isEqualTo("{\"reason\":\"볼펜 세 자루\"}");

        // 목록 — 본문 그대로, 검색은 formData 원문에 걸림
        List<ApprovalRequestDTO> list = service.getApprovalRequests(company.getId(), null, "2000-01-01", "2999-12-31", "세 자루", null, null, 로그인);
        assertThat(list).hasSize(1);
        assertThat(원문(list.get(0).getFormData())).isEqualTo("{\"reason\":\"볼펜 세 자루\"}");

        // 승인 (결재선 없는 단일 승인) — 문서번호가 붙고 승인됨
        ApprovalRequestDTO approved = service.approveRequest(draft.getId(), "1", "김원장", 로그인, null);
        flush();
        assertThat(approved.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approved.getProcessedAt()).isNotNull();

        // 승인된 문서의 삭제는 기본 설정에서 예전처럼 된다
        service.deleteRequest(draft.getId(), 로그인);
        flush();
        assertThat(requestRepository.findById(draft.getId())).isEmpty();

        // 반려
        Long other = 만든다(formTemplate, "{}", false).getId();
        ApprovalRequestDTO rejected = service.rejectRequest(other, "1", "김원장", "사유", 로그인);
        assertThat(rejected.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(rejected.getRejectReason()).isEqualTo("사유");
    }

    @Test
    @DisplayName("회귀 — 칸 조립식 양식 저장은 소독·검증 없이 예전처럼 formSchema를 그대로 저장한다")
    void 회귀_칸조립식_양식() {
        String schema = "{\"version\":1,\"fields\":[{\"id\":\"a\",\"type\":\"text\",\"label\":\"<b>x</b>\"}]}";
        ReflectionTestUtils.setField(company, "approvalDocEnabled", false);
        companyRepository.save(company);

        ApprovalTemplateDTO created = templateService.createTemplate(company.getId(), 양식요청("form", schema));
        assertThat(created.getFormSchema()).isEqualTo(schema);
        assertThat(created.getTemplateType()).isEqualTo("form");
        ApprovalTemplateDTO nulled = templateService.createTemplate(company.getId(), 양식요청(null, null));
        assertThat(nulled.getTemplateType()).isEqualTo("file");
        ApprovalTemplateDTO updated = templateService.updateTemplate(created.getId(), 양식요청(null, schema + " "));
        assertThat(updated.getFormSchema()).isEqualTo(schema + " ");
        assertThat(templateService.getActiveTemplates(company.getId(), false)).extracting(ApprovalTemplateDTO::getName)
                .contains("물품 구매");
    }

    @Test
    @DisplayName("Gemini 리뷰 반영 — 꺼진 기관: 새 문서형 기안·활성 목록 차단, 종류 전환 금지, 동시 저장은 번호 게이트로 막힌다")
    void 리뷰_반영_서비스() {
        // 종류 전환 금지
        assertThatThrownBy(() -> templateService.updateTemplate(docTemplate.getId(), 양식요청("form", "{\"fields\":[]}")))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_TYPE_LOCKED");
        assertThatThrownBy(() -> templateService.updateTemplate(formTemplate.getId(), 양식요청("doc", "{\"docHtml\":\"<p>x</p>\"}")))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_TYPE_LOCKED");

        // 동시 저장: 이미 올라간 번호를 낡은 번호로 올리려 하면 0행
        Long id = 만든다(docTemplate, 본문("<p>1</p>"), true).getId();
        assertThat(requestRepository.bumpDocRev(id, 0)).isEqualTo(1);
        assertThat(requestRepository.bumpDocRev(id, 0)).isZero();

        // 꺼진 기관
        ReflectionTestUtils.setField(company, "approvalDocEnabled", false);
        companyRepository.save(company);
        flush();
        assertThat(templateService.getActiveTemplates(company.getId(), true)).extracting(ApprovalTemplateDTO::getTemplateType)
                .containsExactly("form");
        assertThatThrownBy(() -> service.createApprovalRequest(company.getId(), "9", "이수나", 기안(docTemplate, 본문("<p>x</p>"), true)))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("DOC_DISABLED");
        assertThatCode(() -> service.createApprovalRequest(company.getId(), "9", "이수나", 기안(formTemplate, "{}", true)))
                .doesNotThrowAnyException();

        // 보존기간 32비트 넘침 값은 거절
        ApprovalSettingsService settings = new ApprovalSettingsService(companyRepository, accessService);
        assertThatThrownBy(() -> settings.update(로그인, Map.of("retentionYears", 4294967297L))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("목록은 문서형 본문을 읽지 않는다 — 큰 본문 20건이 있어도 요청 행에는 표식뿐이고 목록 응답 formData는 null, 상세는 그대로")
    void 목록은_본문을_읽지_않는다() {
        String big = "<p>" + "가".repeat(150_000) + "</p>";
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ids.add(만든다(docTemplate, 본문(big), false).getId());
        }
        flush();

        // 요청 행에는 본문이 없다 — 목록 쿼리가 읽는 form_data 는 표식 몇 글자
        for (Long id : ids) {
            assertThat(원문(requestRepository.findById(id).orElseThrow().getFormData())).isEqualTo(ApprovalDocSupport.BODY_MARKER);
        }
        flush();
        long bodyChars = docBodyRepository.findAll().stream().mapToLong(b -> b.getBody().length()).sum();
        assertThat(bodyChars).isGreaterThan(2_500_000L);   // 본문은 따로 잘 저장돼 있다

        // 목록이 읽는 요청 행들의 form_data 총량은 아주 작다
        em.clear();
        long rowChars = requestRepository.findByCompanyIdOrderByCreatedAtDesc(company.getId()).stream()
                .mapToLong(r -> r.getFormData() == null ? 0 : r.getFormData().length()).sum();
        assertThat(rowChars).isLessThan(2_000L);

        // 서비스 목록 응답도 본문 없이, 상세는 본문 포함
        var list = service.getMyApprovalRequests(String.valueOf(기안자));
        assertThat(list).filteredOn(d -> ids.contains(d.getId())).hasSize(20).allMatch(d -> d.getFormData() == null);
        assertThat(service.getApprovalRequest(ids.get(0), 로그인).getFormData()).contains("__doc");
    }

    @Test
    @DisplayName("가로 문서의 방향(__o)은 portrait|landscape만 보관·반환하고 그 외는 버린다. data-calc·콜론 있는 라벨은 통과")
    void 방향_보관() throws Exception {
        String landscape = "{\"__v\":1,\"__o\":\"landscape\",\"__doc\":\"<p>가</p>\"}";
        var created = service.createApprovalRequest(company.getId(), String.valueOf(기안자), "이수나", 기안(docTemplate, landscape, true));
        flush();
        assertThat(json.readTree(원문(service.getApprovalRequest(created.getId(), 로그인).getFormData())).get("__o").asText())
                .isEqualTo("landscape");

        String bad = "{\"__v\":1,\"__o\":\"diagonal\",\"__doc\":\"<p>가</p>\"}";
        var created2 = service.createApprovalRequest(company.getId(), String.valueOf(기안자), "이수나", 기안(docTemplate, bad, true));
        flush();
        assertThat(json.readTree(원문(service.getApprovalRequest(created2.getId(), 로그인).getFormData())).has("__o")).isFalse();

        String calc = "<table><tbody><tr><td><span data-carev-field=\"number\" data-key=\"s\" data-label=\"비고: 합계\" data-required=\"false\" data-calc=\"sum:g_1\"></span></td></tr></tbody></table>";
        String cleaned = ApprovalDocSanitizer.sanitize(calc);
        assertThat(cleaned).contains("data-calc=\"sum:g_1\"").contains("비고: 합계");
        assertThat(ApprovalDocSanitizer.sanitize(calc.replace("sum:g_1", "sum:G 1"))).doesNotContain("data-calc");
    }
}
