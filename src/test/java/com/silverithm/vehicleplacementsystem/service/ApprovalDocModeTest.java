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
        "spring.datasource.url=jdbc:h2:mem:approvaldocmodetest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalDocModeTest {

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

    String 본문(ApprovalRequest r) {
        return docBodyRepository.findById(r.getId())
                .map(com.silverithm.vehicleplacementsystem.entity.ApprovalRequestDocBody::getBody)
                .orElse(r.getFormData());
    }

    void flush() {
        em.flush();
        em.clear();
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

    static final String 표 = "<table><tbody><tr><th>성명</th><td><p>홍길동</p></td></tr></tbody></table>";

    @Test
    @DisplayName("docMode 없이 폼으로 올리면 지금과 같다 — doc_mode 0, 응답에 docMode 키 없음, 본문은 form_data")
    void 폼_그대로() {
        ApprovalRequestDTO r = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, "{\"a\":1}", null, false));
        flush();
        ApprovalRequest saved = requestRepository.findById(r.getId()).orElseThrow();
        assertThat(saved.isDocMode()).isFalse();
        assertThat(원문(saved.getFormData())).isEqualTo("{\"a\":1}");
        assertThat(docBodyRepository.findById(r.getId())).isEmpty();
        assertThat(r.getDocMode()).isNull();
    }

    @Test
    @DisplayName("폼 양식을 docMode:true 로 올리면 문서 본문으로 저장 — 본문은 따로, form_data 는 표식, 검색 글자·docMode·docRev")
    void 문서로_쓰기_생성() {
        ApprovalRequestDTO r = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, 문서본문(표), true, false));
        flush();
        ApprovalRequest saved = requestRepository.findById(r.getId()).orElseThrow();
        assertThat(saved.isDocMode()).isTrue();
        assertThat(saved.getFormData()).contains("__body");
        assertThat(본문(saved)).contains("홍길동");
        assertThat(saved.getDocText()).contains("홍길동");
        ApprovalRequestDTO detail = service.getApprovalRequest(r.getId(), 로그인, true);
        assertThat(detail.getDocMode()).isTrue();
        assertThat(detail.getFormData()).contains("__doc");
        // 옛 클라이언트에는 문서형과 같이 가린다
        assertThat(service.getApprovalRequest(r.getId(), 로그인, false).getFormData()).contains("__blocked");
        // 목록에는 본문을 싣지 않는다
        assertThat(service.getMyApprovalRequests("9").stream()
                .filter(x -> x.getId().equals(r.getId())).findFirst().orElseThrow().getFormData()).isNull();
    }

    @Test
    @DisplayName("문서형을 끈 기관은 docMode:true 를 받지 않는다")
    void 끈_기관() {
        ReflectionTestUtils.setField(company, "approvalDocEnabled", false);
        companyRepository.save(company);
        assertThatThrownBy(() -> service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, 문서본문(표), true, false)))
                .isInstanceOf(ApprovalDocException.class);
        // docMode 없이 폼은 문제없이 올라간다
        assertThatCode(() -> service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, "{}", null, false)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("doc_mode 임시저장을 docMode 없이(앱 폼 화면) 고치거나 상신하면 409 DOC_MODE_DRAFT 이고 본문은 그대로")
    void 앱_폼_화면_덮어쓰기_막기() {
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, 문서본문(표), true, true)).getId();
        flush();
        assertThatThrownBy(() -> service.updateDraft(id, 로그인, dto(formTemplate, "{\"a\":1}", null, true)))
                .isInstanceOfSatisfying(ApprovalDocException.class, e -> assertThat(e.getCode()).isEqualTo("DOC_MODE_DRAFT"));
        assertThatThrownBy(() -> service.submitDraft(id, 로그인, dto(formTemplate, "{\"a\":1}", null, false)))
                .isInstanceOfSatisfying(ApprovalDocException.class, e -> assertThat(e.getCode()).isEqualTo("DOC_MODE_DRAFT"));
        flush();
        ApprovalRequest saved = requestRepository.findById(id).orElseThrow();
        assertThat(saved.isDocMode()).isTrue();
        assertThat(본문(saved)).contains("홍길동");
    }

    @Test
    @DisplayName("doc_mode 임시저장을 docMode:true 로 고치고, docMode:false 로 폼에 되돌리면 doc_mode 0·문서 본문 정리")
    void 되돌리기() {
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, 문서본문(표), true, true)).getId();
        flush();
        service.updateDraft(id, 로그인, dto(formTemplate, 문서본문(표.replace("홍길동", "김철수")), true, true));
        flush();
        assertThat(본문(requestRepository.findById(id).orElseThrow())).contains("김철수");

        service.updateDraft(id, 로그인, dto(formTemplate, "{\"a\":2}", false, true));
        flush();
        ApprovalRequest back = requestRepository.findById(id).orElseThrow();
        assertThat(back.isDocMode()).isFalse();
        assertThat(원문(back.getFormData())).isEqualTo("{\"a\":2}");
        assertThat(back.getDocText()).isNull();
        assertThat(docBodyRepository.findById(id)).isEmpty();
        assertThat(원문(service.getApprovalRequest(id, 로그인, false).getFormData())).isEqualTo("{\"a\":2}");   // 다시 폼 — 가리지 않는다
    }

    @Test
    @DisplayName("폼 임시저장을 docMode:true 로 상신하면 문서로 전환되고, 본문 없는 상신(dto 없음)은 doc_mode 를 그대로 따른다")
    void 전환_상신() {
        Long form = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, "{\"a\":1}", null, true)).getId();
        flush();
        ApprovalRequestDTO sent = service.submitDraft(form, 로그인, dto(formTemplate, 문서본문(표), true, false));
        assertThat(sent.getDocMode()).isTrue();
        assertThat(sent.getStatus()).isEqualTo(ApprovalStatus.PENDING);

        Long draft = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, 문서본문(표), true, true)).getId();
        flush();
        assertThat(service.submitDraft(draft, 로그인, null).getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    @DisplayName("문서형 양식은 지금까지와 같다 — docMode 를 보내도 상관없이 문서, 응답 docMode 키 없음")
    void 문서형_양식_불변() {
        ApprovalRequestDTO r = service.createApprovalRequest(company.getId(), "9", "이수나", dto(docTemplate, 문서본문(표), null, false));
        flush();
        assertThat(requestRepository.findById(r.getId()).orElseThrow().isDocMode()).isFalse();
        assertThat(r.getDocMode()).isNull();
        assertThat(service.getApprovalRequest(r.getId(), 로그인, true).getFormData()).contains("__doc");
    }

    @Test
    @DisplayName("되돌리기도 번호를 확인하고 올린다 — 옛 번호로 되돌리면 409, 되돌린 뒤 옛 번호로 문서 저장해도 409")
    void 되돌리기_번호() {
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto(formTemplate, 문서본문(표), true, true)).getId();
        flush();
        CreateApprovalRequestDTO stale = dto(formTemplate, "{\"a\":2}", false, true);
        stale.setExpectedDocRev(5);   // 서버 번호는 0
        assertThatThrownBy(() -> service.updateDraft(id, 로그인, stale))
                .isInstanceOfSatisfying(ApprovalDocException.class, e -> assertThat(e.getCode()).isEqualTo("DOC_CONFLICT"));
        flush();
        assertThat(requestRepository.findById(id).orElseThrow().isDocMode()).isTrue();

        CreateApprovalRequestDTO back = dto(formTemplate, "{\"a\":2}", false, true);
        back.setExpectedDocRev(0);
        service.updateDraft(id, 로그인, back);
        flush();
        CreateApprovalRequestDTO zombie = dto(formTemplate, 문서본문(표), true, true);
        zombie.setExpectedDocRev(0);   // 되돌리기 전에 열어 둔 화면
        assertThatThrownBy(() -> service.updateDraft(id, 로그인, zombie))
                .isInstanceOfSatisfying(ApprovalDocException.class, e -> assertThat(e.getCode()).isEqualTo("DOC_CONFLICT"));
    }
}
