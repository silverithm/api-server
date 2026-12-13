package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.controller.ApprovalRequestController;
import com.silverithm.vehicleplacementsystem.controller.ApprovalSettingsController;
import com.silverithm.vehicleplacementsystem.controller.ApprovalTemplateController;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest.ApprovalStatus;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.ApprovalTemplate;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalTemplateRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalTemplateVersionRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.repository.DocumentNumberCounterRepository;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.PositionRepository;
import com.silverithm.vehicleplacementsystem.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 문서형 결재 컨트롤러 시험 — 헤더 게이팅(X-Carev-Doc), 오류 본문 모양, CORS, 큰 본문(약 5MB),
 * 그리고 기존 칸 조립식 엔드포인트의 응답 모양 회귀.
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
        "spring.datasource.url=jdbc:h2:mem:approvaldoccontrollertest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalDocControllerTest {

    static final String HEADER = "X-Carev-Doc";
    static final Long 기안자 = 9L;

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired ApprovalTemplateVersionRepository versionRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired EntityManager em;

    MockMvc mvc;
    Company company;
    ApprovalTemplate docTemplate;
    ApprovalTemplate formTemplate;
    ApprovalAccessService accessService;
    final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        ReflectionTestUtils.setField(company, "approvalDocEnabled", true);
        company = companyRepository.save(company);
        docTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("휴가 신청서").templateType("doc")
                .formSchema(ApprovalDocSupport.prepareTemplateSchema("{\"docHtml\":\"<p>x</p>\"}")).build());
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").templateType("form").formSchema("{\"fields\":[]}").build());

        accessService = mock(ApprovalAccessService.class);
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, 기안자, "이수나", company.getId(), String.valueOf(기안자)));
        when(accessService.canView(any(), any())).thenReturn(true);
        when(accessService.isCompanyAdmin(any(), any())).thenReturn(true);

        ApprovalRequestService requestService = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class), positionRepository);

        WorkTaskAccess callerAccess = mock(WorkTaskAccess.class);
        when(callerAccess.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_3", "김원장", company, true));
        ApprovalTemplateService templateService = new ApprovalTemplateService(templateRepository, requestRepository,
                companyRepository, mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class),
                new ApprovalTemplateVersionService(versionRepository, callerAccess, new ObjectMapper()));

        mvc = MockMvcBuilders.standaloneSetup(
                        new ApprovalRequestController(requestService, mock(FileStorageService.class),
                                mock(FileAccessGuard.class), mock(ApprovalImportService.class),
                                mock(ApprovalImportTemplateWriter.class), accessService),
                        new ApprovalTemplateController(templateService),
                        new ApprovalSettingsController(new ApprovalSettingsService(companyRepository, accessService)))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    void flush() {
        em.flush();
        em.clear();
    }

    // ───────────── 도우미 ─────────────

    String 본문(String html) throws Exception {
        return json.writeValueAsString(Map.of("__v", 1, "__doc", html));
    }

    String 요청본문(ApprovalTemplate t, String formData, boolean draft, Integer expectedRev) throws Exception {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("templateId", t.getId());
        m.put("title", "테스트");
        m.put("formData", formData);
        m.put("draft", draft);
        if (expectedRev != null) {
            m.put("expectedDocRev", expectedRev);
        }
        return json.writeValueAsString(m);
    }

    MvcResult 보낸다(MockHttpServletRequestBuilder b, String body, boolean docClient) throws Exception {
        if (docClient) {
            b.header(HEADER, "1");
        }
        if (body != null) {
            b.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(b).andReturn();
    }

    JsonNode 본다(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    Long 문서만들기(ApprovalTemplate t, String formData, boolean draft) throws Exception {
        MvcResult r = 보낸다(post("/api/v1/approvals").param("companyId", String.valueOf(company.getId()))
                .param("requesterId", "9").param("requesterName", "이수나"), 요청본문(t, formData, draft, null), true);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(200);
        Long id = 본다(r).get("approval").get("id").asLong();
        flush();
        return id;
    }

    static final String 표 = "<table><tbody><tr><th>성명</th><td><p>홍길동</p></td></tr></tbody></table>";

    // ───────────── 큰 본문 ─────────────

    private String 큰문서(int images, int bytesEach) {
        StringBuilder html = new StringBuilder("<p>큰 문서</p>");
        for (int i = 0; i < images; i++) {
            byte[] b = new byte[bytesEach];
            new Random(i).nextBytes(b);
            byte[] magic = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 'I', 'H', 'D', 'R',
                    0, 0, 0, 10, 0, 0, 0, 10};
            System.arraycopy(magic, 0, b, 0, magic.length);
            html.append("<p><img src=\"data:image/png;base64,").append(Base64.getEncoder().encodeToString(b)).append("\"></p>");
        }
        return html.toString();
    }

    @Test
    @DisplayName("약 5MB 본문(그림 포함)이 Jackson(StreamReadConstraints)·Spring·DB를 지나 저장되고 그대로 읽힌다")
    void 큰본문_통과() throws Exception {
        String html = 큰문서(5, 780_000);   // 그림 합 3.9MB → base64 5.2MB
        String formData = 본문(html);
        assertThat(formData.length()).isGreaterThan(5_000_000);

        MvcResult created = 보낸다(post("/api/v1/approvals").param("companyId", String.valueOf(company.getId()))
                .param("requesterId", "9").param("requesterName", "이수나"), 요청본문(docTemplate, formData, true, null), true);
        assertThat(created.getResponse().getStatus()).isEqualTo(200);
        Long id = 본다(created).get("approval").get("id").asLong();
        flush();

        MvcResult detail = 보낸다(get("/api/v1/approvals/" + id), null, true);
        assertThat(detail.getResponse().getStatus()).isEqualTo(200);
        String stored = 본다(detail).get("approval").get("formData").asText();
        assertThat(stored.length()).isGreaterThan(5_000_000);
        assertThat(json.readTree(원문(stored)).get("__doc").asText()).isEqualTo(html);   // 소독을 거쳐도 그림·글이 그대로

        // 같은 크기로 임시저장 갱신도 통과
        MvcResult updated = 보낸다(put("/api/v1/approvals/" + id + "/draft"), 요청본문(docTemplate, formData, true, 0), true);
        assertThat(updated.getResponse().getStatus()).isEqualTo(200);
        assertThat(본다(updated).get("approval").get("docRev").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("본문이 6MB를 넘으면 400 DOC_TOO_LARGE")
    void 너무_큰_본문() throws Exception {
        String formData = 본문("<p>" + "a".repeat(6 * 1024 * 1024 + 10) + "</p>");
        MvcResult r = 보낸다(post("/api/v1/approvals").param("companyId", String.valueOf(company.getId()))
                .param("requesterId", "9").param("requesterName", "이수나"), 요청본문(docTemplate, formData, true, null), true);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(본다(r).get("code").asText()).isEqualTo("DOC_TOO_LARGE");
    }

    // ───────────── 헤더 게이팅 ─────────────

    @Test
    @DisplayName("상세 — 헤더 없으면 문서형은 {__blocked:true}+안내, 헤더 있으면 본문, 칸 조립식은 어느 쪽이든 같다")
    void 상세_헤더() throws Exception {
        Long doc = 문서만들기(docTemplate, 본문(표), false);
        Long form = 문서만들기(formTemplate, "{\"reason\":\"볼펜\"}", false);

        JsonNode old = 본다(보낸다(get("/api/v1/approvals/" + doc), null, false)).get("approval");
        assertThat(old.get("formData").asText()).isEqualTo("{\"__blocked\":true}");
        assertThat(old.get("docBlockedMessage").asText()).isEqualTo("이 문서는 새 버전 앱이나 웹에서 볼 수 있어요");
        assertThat(old.get("title").asText()).isEqualTo("테스트");

        JsonNode fresh = 본다(보낸다(get("/api/v1/approvals/" + doc), null, true)).get("approval");
        assertThat(fresh.get("formData").asText()).contains("홍길동");
        assertThat(fresh.has("docBlockedMessage")).isFalse();
        assertThat(fresh.get("docRev").asInt()).isZero();

        for (boolean header : new boolean[]{false, true}) {
            JsonNode f = 본다(보낸다(get("/api/v1/approvals/" + form), null, header)).get("approval");
            assertThat(원문(f.get("formData").asText())).isEqualTo("{\"reason\":\"볼펜\"}");
            assertThat(f.has("docRev") || f.has("docBlockedMessage")).isFalse();
        }
    }

    String 원문(String stored) throws Exception {
        String cur = stored;
        for (int i = 0; i < 3; i++) {
            JsonNode n = json.readTree(cur);
            if (!n.isTextual()) {
                break;
            }
            cur = n.asText();
        }
        return cur;
    }

    @Test
    @DisplayName("승인·반려·일괄 승인·일괄 반려 — 헤더 없이 문서형이면 403 DOC_CLIENT_TOO_OLD, 헤더 있으면 처리된다")
    void 승인_헤더() throws Exception {
        Long doc1 = 문서만들기(docTemplate, 본문(표), false);
        Long doc2 = 문서만들기(docTemplate, 본문(표), false);
        Long doc3 = 문서만들기(docTemplate, 본문(표), false);
        Long form = 문서만들기(formTemplate, "{}", false);
        String p = "?processedBy=1&processedByName=김원장";

        MvcResult approve = 보낸다(put("/api/v1/approvals/" + doc1 + "/approve" + p), null, false);
        assertThat(approve.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(approve).get("code").asText()).isEqualTo("DOC_CLIENT_TOO_OLD");
        assertThat(본다(approve).get("error").asText()).isEqualTo("이 문서는 새 버전 앱이나 웹에서 볼 수 있어요");

        MvcResult reject = 보낸다(put("/api/v1/approvals/" + doc1 + "/reject" + p), "{\"reason\":\"x\"}", false);
        assertThat(reject.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(reject).get("code").asText()).isEqualTo("DOC_CLIENT_TOO_OLD");

        MvcResult bulkA = 보낸다(put("/api/v1/approvals/bulk-approve" + p), "{\"ids\":[" + form + "," + doc2 + "]}", false);
        assertThat(bulkA.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(bulkA).get("code").asText()).isEqualTo("DOC_CLIENT_TOO_OLD");
        MvcResult bulkR = 보낸다(put("/api/v1/approvals/bulk-reject" + p), "{\"ids\":[" + doc2 + "],\"reason\":\"x\"}", false);
        assertThat(bulkR.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(bulkR).get("code").asText()).isEqualTo("DOC_CLIENT_TOO_OLD");
        flush();
        assertThat(requestRepository.findById(doc1).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(requestRepository.findById(doc2).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.PENDING);

        // 칸 조립식은 헤더가 없어도(옛 앱) 예전처럼 승인된다
        MvcResult formApprove = 보낸다(put("/api/v1/approvals/" + form + "/approve" + p), null, false);
        assertThat(formApprove.getResponse().getStatus()).isEqualTo(200);
        assertThat(본다(formApprove).get("message").asText()).isEqualTo("결재가 승인되었습니다.");

        // 새 클라이언트는 문서형도 처리한다
        assertThat(보낸다(put("/api/v1/approvals/" + doc1 + "/approve" + p), null, true).getResponse().getStatus()).isEqualTo(200);
        assertThat(보낸다(put("/api/v1/approvals/" + doc2 + "/reject" + p), "{\"reason\":\"x\"}", true).getResponse().getStatus()).isEqualTo(200);
        assertThat(보낸다(put("/api/v1/approvals/bulk-approve" + p), "{\"ids\":[" + doc3 + "]}", true).getResponse().getStatus()).isEqualTo(200);
        flush();
        assertThat(requestRepository.findById(doc1).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(requestRepository.findById(doc2).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(requestRepository.findById(doc3).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.APPROVED);
    }

    @Test
    @DisplayName("일괄 반려 — JSON 숫자(Integer) id로도 500 없이 처리된다(기존 캐스팅 버그 수정)")
    void 일괄반려_정수id() throws Exception {
        Long a = 문서만들기(formTemplate, "{}", false);
        Long b = 문서만들기(formTemplate, "{}", false);
        MvcResult r = 보낸다(put("/api/v1/approvals/bulk-reject?processedBy=1&processedByName=김원장"),
                "{\"ids\":[" + a + "," + b + "],\"reason\":\"사유\"}", false);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(본다(r).get("approvals")).hasSize(2);
        flush();
        assertThat(requestRepository.findById(a).orElseThrow().getStatus()).isEqualTo(ApprovalStatus.REJECTED);
    }

    @Test
    @DisplayName("활성 양식 목록 — 헤더 없으면 문서형 제외, 있으면 포함")
    void 활성양식_헤더() throws Exception {
        flush();
        String c = String.valueOf(company.getId());
        JsonNode old = 본다(보낸다(get("/api/v1/approval-templates/active").param("companyId", c), null, false)).get("templates");
        JsonNode fresh = 본다(보낸다(get("/api/v1/approval-templates/active").param("companyId", c), null, true)).get("templates");
        assertThat(old).hasSize(1);
        assertThat(old.get(0).get("templateType").asText()).isEqualTo("form");
        assertThat(fresh).hasSize(2);
        // 관리자 전체 목록은 그대로
        assertThat(본다(보낸다(get("/api/v1/approval-templates").param("companyId", c), null, false)).get("templates")).hasSize(2);
    }

    @Test
    @DisplayName("CORS — 두 컨트롤러가 직접 만드는 허용 헤더에 X-Carev-Doc 이 있다")
    void cors_허용헤더() throws Exception {
        for (String path : new String[]{"/api/v1/approvals", "/api/v1/approval-templates"}) {
            var res = mvc.perform(options(path)).andReturn().getResponse();
            assertThat(res.getHeader("Access-Control-Allow-Headers")).contains("X-Carev-Doc").contains("Authorization");
        }
        var any = mvc.perform(get("/api/v1/approvals/" + 문서만들기(formTemplate, "{}", false))).andReturn().getResponse();
        assertThat(any.getHeader("Access-Control-Allow-Headers")).contains("X-Carev-Doc");
    }

    // ───────────── 오류 본문 모양 ─────────────

    @Test
    @DisplayName("임시저장 충돌 409 — {error, code:DOC_CONFLICT, serverRev, updatedAt}")
    void 충돌_응답() throws Exception {
        Long id = 문서만들기(docTemplate, 본문("<p>1</p>"), true);
        assertThat(보낸다(put("/api/v1/approvals/" + id + "/draft"), 요청본문(docTemplate, 본문("<p>2</p>"), true, 0), true)
                .getResponse().getStatus()).isEqualTo(200);
        flush();

        MvcResult stale = 보낸다(put("/api/v1/approvals/" + id + "/draft"), 요청본문(docTemplate, 본문("<p>3</p>"), true, 0), true);
        assertThat(stale.getResponse().getStatus()).isEqualTo(409);
        JsonNode body = 본다(stale);
        assertThat(body.get("code").asText()).isEqualTo("DOC_CONFLICT");
        assertThat(body.get("error").asText()).isEqualTo("다른 곳에서 먼저 고쳤어요");
        assertThat(body.get("serverRev").asInt()).isEqualTo(1);
        assertThat(body.get("updatedAt").asText()).isNotBlank();
    }

    @Test
    @DisplayName("필수 칸 400 — {error:'‘성명’을 입력해 주세요', code:DOC_REQUIRED}, 본문 형식 오류는 400 DOC_BAD_BODY")
    void 필수칸_응답() throws Exception {
        String html = "<p><span data-carev-field=\"text\" data-key=\"n\" data-label=\"성명\" data-required=\"true\"></span></p>";
        MvcResult r = 보낸다(post("/api/v1/approvals").param("companyId", String.valueOf(company.getId()))
                .param("requesterId", "9").param("requesterName", "이수나"), 요청본문(docTemplate, 본문(html), false, null), true);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(본다(r).get("code").asText()).isEqualTo("DOC_REQUIRED");
        assertThat(본다(r).get("error").asText()).isEqualTo("‘성명’을 입력해 주세요");

        MvcResult bad = 보낸다(post("/api/v1/approvals").param("companyId", String.valueOf(company.getId()))
                .param("requesterId", "9").param("requesterName", "이수나"), 요청본문(docTemplate, "{\"reason\":1}", true, null), true);
        assertThat(bad.getResponse().getStatus()).isEqualTo(400);
        assertThat(본다(bad).get("code").asText()).isEqualTo("DOC_BAD_BODY");
    }

    @Test
    @DisplayName("문서형이 꺼진 기관에서 문서형 양식 만들기·고치기 — 403 {error, code:DOC_DISABLED}")
    void 꺼짐_응답() throws Exception {
        ReflectionTestUtils.setField(company, "approvalDocEnabled", false);
        companyRepository.save(company);
        flush();
        String body = "{\"name\":\"문서\",\"templateType\":\"doc\",\"formSchema\":\"{\\\"docHtml\\\":\\\"<p>a</p>\\\"}\"}";

        MvcResult create = 보낸다(post("/api/v1/approval-templates").param("companyId", String.valueOf(company.getId())), body, true);
        assertThat(create.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(create).get("code").asText()).isEqualTo("DOC_DISABLED");
        assertThat(본다(create).get("error").asText()).isEqualTo("문서형 양식은 아직 켜지지 않았어요");

        MvcResult update = 보낸다(put("/api/v1/approval-templates/" + docTemplate.getId()), body, true);
        assertThat(update.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(update).get("code").asText()).isEqualTo("DOC_DISABLED");
    }

    @Test
    @DisplayName("재기안 사슬 API — GET /{id}/revisions")
    void 재기안_사슬_API() throws Exception {
        Long first = 문서만들기(docTemplate, 본문("<p>1차</p>"), false);
        ApprovalRequest o = requestRepository.findById(first).orElseThrow();
        o.setStatus(ApprovalStatus.REJECTED);
        requestRepository.save(o);
        flush();
        String redo = json.writeValueAsString(Map.of("templateId", docTemplate.getId(), "title", "2차",
                "formData", 본문("<p>2차</p>"), "revisedFromId", first));
        MvcResult second = 보낸다(post("/api/v1/approvals").param("companyId", String.valueOf(company.getId()))
                .param("requesterId", "9").param("requesterName", "이수나"), redo, true);
        Long secondId = 본다(second).get("approval").get("id").asLong();
        flush();

        JsonNode revisions = 본다(보낸다(get("/api/v1/approvals/" + secondId + "/revisions"), null, true)).get("revisions");
        assertThat(revisions).hasSize(2);
        assertThat(revisions.get(0).get("id").asLong()).isEqualTo(first);
        assertThat(revisions.get(0).get("revision").asInt()).isEqualTo(1);
        assertThat(revisions.get(0).get("status").asText()).isEqualTo("REJECTED");
        assertThat(revisions.get(1).get("formData").asText()).contains("2차");
        assertThat(revisions.get(1).has("requesterName") && revisions.get(1).has("createdAt") && revisions.get(1).has("title")).isTrue();
    }

    @Test
    @DisplayName("삭제 잠금 — DELETE가 403 '보존 설정 때문에 삭제할 수 없어요', 기본값에선 예전처럼 삭제")
    void 삭제_잠금_API() throws Exception {
        Long id = 문서만들기(formTemplate, "{}", false);
        ApprovalRequest r = requestRepository.findById(id).orElseThrow();
        r.setStatus(ApprovalStatus.APPROVED);
        r.setProcessedAt(LocalDateTime.now());
        requestRepository.save(r);
        flush();

        Company c = companyRepository.findById(company.getId()).orElseThrow();
        c.updateApprovalRetention(true, null);
        companyRepository.save(c);
        flush();
        MvcResult locked = 보낸다(delete("/api/v1/approvals/" + id), null, false);
        assertThat(locked.getResponse().getStatus()).isEqualTo(403);
        assertThat(본다(locked).get("error").asText()).isEqualTo("보존 설정 때문에 삭제할 수 없어요");

        c = companyRepository.findById(company.getId()).orElseThrow();
        c.updateApprovalRetention(false, null);
        companyRepository.save(c);
        flush();
        MvcResult ok = 보낸다(delete("/api/v1/approvals/" + id), null, false);
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        assertThat(본다(ok).get("message").asText()).isEqualTo("결재 요청이 취소되었습니다.");
    }

    @Test
    @DisplayName("결재 설정 API — GET은 {docEnabled,deleteLock,retentionYears}, PUT은 보존 두 값만")
    void 설정_API() throws Exception {
        JsonNode get = 본다(보낸다(get("/api/v1/approval-settings"), null, false));
        assertThat(get.get("docEnabled").asBoolean()).isTrue();
        assertThat(get.get("deleteLock").asBoolean()).isFalse();
        assertThat(get.get("retentionYears").isNull()).isTrue();

        JsonNode put = 본다(보낸다(put("/api/v1/approval-settings"),
                "{\"deleteLock\":true,\"retentionYears\":10,\"docEnabled\":false}", false));
        assertThat(put.get("deleteLock").asBoolean()).isTrue();
        assertThat(put.get("retentionYears").asInt()).isEqualTo(10);
        assertThat(put.get("docEnabled").asBoolean()).isTrue();

        assertThat(보낸다(put("/api/v1/approval-settings"), "{\"retentionYears\":0}", false).getResponse().getStatus()).isEqualTo(400);
        when(accessService.isCompanyAdmin(any(), any())).thenReturn(false);
        assertThat(보낸다(put("/api/v1/approval-settings"), "{\"deleteLock\":false}", false).getResponse().getStatus()).isEqualTo(403);
        assertThat(보낸다(get("/api/v1/approval-settings"), null, false).getResponse().getStatus()).isEqualTo(200);
    }

    // ───────────── 기존 칸 조립식 회귀 (컨트롤러 응답 스냅샷) ─────────────

    private static final Set<String> 예전_응답_키 = new TreeSet<>(Set.of(
            "id", "templateId", "templateName", "title", "requesterId", "requesterName", "status", "formData",
            "attachmentUrl", "attachmentFileName", "attachmentFileSize", "processedBy", "processedByName",
            "processedAt", "rejectReason", "createdAt", "updatedAt", "hasApprovalLine", "approvalLine",
            "docNumber", "docNumberDisplay", "revision", "revisedFromId", "revisedFromRejectReason",
            "companySealUrl", "documentFooter", "viewers", "isImported", "importedSource", "externalDocNumber",
            "extraAttachments"));

    private Set<String> 키(JsonNode n) {
        Set<String> keys = new TreeSet<>();
        n.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    @Test
    @DisplayName("회귀 — 칸 조립식: 작성·임시저장·상신·목록·상세·승인·삭제 응답 모양과 메시지가 도입 전과 같다")
    void 회귀_칸조립식_컨트롤러() throws Exception {
        String c = String.valueOf(company.getId());

        MvcResult draft = 보낸다(post("/api/v1/approvals").param("companyId", c).param("requesterId", "9").param("requesterName", "이수나"),
                요청본문(formTemplate, "{\"reason\":\"볼펜\"}", true, null), false);   // 옛 앱처럼 헤더 없이
        JsonNode created = 본다(draft);
        assertThat(키(created)).containsExactlyInAnyOrder("success", "approval", "message");
        assertThat(created.get("message").asText()).isEqualTo("임시저장했습니다.");
        assertThat(키(created.get("approval"))).isEqualTo(예전_응답_키);
        Long id = created.get("approval").get("id").asLong();
        flush();

        MvcResult upd = 보낸다(put("/api/v1/approvals/" + id + "/draft"), 요청본문(formTemplate, "{\"reason\":\"볼펜 둘\"}", true, 5), false);
        assertThat(upd.getResponse().getStatus()).isEqualTo(200);   // 칸 조립식은 expectedDocRev를 안 본다
        assertThat(키(본다(upd))).containsExactlyInAnyOrder("success", "approval", "message");
        assertThat(키(본다(upd).get("approval"))).isEqualTo(예전_응답_키);
        flush();

        MvcResult sub = 보낸다(post("/api/v1/approvals/" + id + "/submit"), null, false);
        assertThat(sub.getResponse().getStatus()).isEqualTo(200);
        assertThat(본다(sub).get("message").asText()).isEqualTo("결재 요청이 제출되었습니다.");
        assertThat(키(본다(sub).get("approval"))).isEqualTo(예전_응답_키);
        flush();

        JsonNode list = 본다(보낸다(get("/api/v1/approvals").param("companyId", c).param("startDate", "2000-01-01").param("endDate", "2999-12-31"), null, false));
        assertThat(키(list)).containsExactlyInAnyOrder("approvals", "stats");
        assertThat(list.get("approvals")).hasSize(1);
        assertThat(키(list.get("approvals").get(0))).isEqualTo(예전_응답_키);
        assertThat(원문(list.get("approvals").get(0).get("formData").asText())).isEqualTo("{\"reason\":\"볼펜 둘\"}");
        JsonNode my = 본다(보낸다(get("/api/v1/approvals/my").param("requesterId", "9"), null, false));
        assertThat(키(my)).containsExactlyInAnyOrder("approvals");
        assertThat(원문(my.get("approvals").get(0).get("formData").asText())).isEqualTo("{\"reason\":\"볼펜 둘\"}");

        JsonNode detail = 본다(보낸다(get("/api/v1/approvals/" + id), null, false));
        assertThat(키(detail)).containsExactlyInAnyOrder("approval");
        assertThat(키(detail.get("approval"))).isEqualTo(예전_응답_키);

        MvcResult approve = 보낸다(put("/api/v1/approvals/" + id + "/approve?processedBy=1&processedByName=김원장"), null, false);
        assertThat(키(본다(approve))).containsExactlyInAnyOrder("success", "approval", "message");
        assertThat(본다(approve).get("approval").get("status").asText()).isEqualTo("APPROVED");

        MvcResult del = 보낸다(delete("/api/v1/approvals/" + id), null, false);
        assertThat(키(본다(del))).containsExactlyInAnyOrder("success", "message");
        assertThat(del.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("회귀 — 칸 조립식 양식 등록·수정 응답과 저장 내용은 그대로(소독 없음)")
    void 회귀_칸조립식_양식_컨트롤러() throws Exception {
        String schema = "{\"version\":1,\"fields\":[{\"id\":\"a\",\"type\":\"text\",\"label\":\"성명\"}]}";
        String body = json.writeValueAsString(Map.of("name", "일반 양식", "templateType", "form", "formSchema", schema));
        MvcResult create = 보낸다(post("/api/v1/approval-templates").param("companyId", String.valueOf(company.getId())), body, false);
        JsonNode created = 본다(create);
        assertThat(키(created)).containsExactlyInAnyOrder("success", "template", "message");
        assertThat(created.get("message").asText()).isEqualTo("양식이 등록되었습니다.");
        assertThat(created.get("template").get("formSchema").asText()).isEqualTo(schema);
        Long id = created.get("template").get("id").asLong();

        MvcResult update = 보낸다(put("/api/v1/approval-templates/" + id), body, false);
        assertThat(본다(update).get("message").asText()).isEqualTo("양식이 수정되었습니다.");
        assertThat(본다(update).get("template").get("formSchema").asText()).isEqualTo(schema);
    }
}
