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
 * 폼·혼합 양식을 '문서로 쓰기'(doc_mode)로 기안 — 계약서 approval-docmode 서버 절.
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
        "spring.datasource.url=jdbc:h2:mem:approvaldocmodesqldump;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalDocModeSqlDumpTest {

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

    /**
     * 리허설용 — 운영 스키마 복제에서 돌릴 목록(관리자·직원)·상세·생성 SQL 을 Hibernate 로그에서 뽑아 파일로 쓴다.
     * 위치: 시스템 임시 폴더의 docmode-rehearsal-sql.txt (환경변수 DOCMODE_SQL_OUT 으로 바꿀 수 있다)
     */
    @Test
    @DisplayName("리허설용 SQL 뽑기 — 목록(관리자·직원)·상세·생성")
    void SQL_뽑기() throws Exception {
        ch.qos.logback.classic.Logger sql = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("org.hibernate.SQL");
        ch.qos.logback.classic.Level old = sql.getLevel();
        sql.setLevel(ch.qos.logback.classic.Level.DEBUG);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> app = new ch.qos.logback.core.read.ListAppender<>();
        app.start();
        sql.addAppender(app);
        List<String> out = new ArrayList<>();
        try {
            int mark = 0;
            ApprovalRequestDTO created = service.createApprovalRequest(company.getId(), "9", "이수나",
                    dto(formTemplate, 문서본문("<table><tbody><tr><th>성명</th><td><p>홍길동</p></td></tr></tbody></table>"), true, false));
            flush();
            out.add("## 생성 (docMode)"); mark = 덤프(app, out, mark);
            service.getApprovalRequest(created.getId(), 로그인, true);
            out.add("## 상세"); mark = 덤프(app, out, mark);
            service.getApprovalRequests(company.getId(), null, null, null, null, null, null, 로그인);
            out.add("## 목록(관리자) — 시험에서는 관리자로 해석됨"); mark = 덤프(app, out, mark);
            when(accessService.isCompanyAdmin(any(), any())).thenReturn(false);
            service.getApprovalRequests(company.getId(), null, null, null, null, null, null, 로그인);
            out.add("## 목록(직원)"); mark = 덤프(app, out, mark);
            service.getMyApprovalRequests("9");
            out.add("## 내 기안 목록"); mark = 덤프(app, out, mark);
        } finally {
            sql.detachAppender(app);
            sql.setLevel(old);
        }
        String path = System.getenv().getOrDefault("DOCMODE_SQL_OUT",
                System.getProperty("java.io.tmpdir") + "/docmode-rehearsal-sql.txt");
        java.nio.file.Files.writeString(java.nio.file.Path.of(path), String.join("\n", out) + "\n");
        assertThat(out.stream().anyMatch(l -> l.contains("approval_requests"))).isTrue();
    }

    private int 덤프(ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> app, List<String> out, int from) {
        for (int i = from; i < app.list.size(); i++) {
            out.add(app.list.get(i).getFormattedMessage() + ";");
        }
        return app.list.size();
    }

    String 문서본문(String html) {
        try {
            return json.writeValueAsString(Map.of("__v", 1, "__doc", html));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    CreateApprovalRequestDTO dto(ApprovalTemplate t, String formData, Boolean docMode, boolean draft) {
        CreateApprovalRequestDTO d = new CreateApprovalRequestDTO();
        d.setTemplateId(t.getId());
        d.setTitle("물품 구매 요청");
        d.setFormData(formData);
        d.setDocMode(docMode);
        d.setDraft(draft);
        return d;
    }

    void flush() {
        em.flush();
        em.clear();
    }
}
