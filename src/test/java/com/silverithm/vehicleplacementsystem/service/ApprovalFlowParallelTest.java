package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.config.ApprovalFlowResponseAdvice;
import com.silverithm.vehicleplacementsystem.dto.ApprovalLineEntryDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.ApprovalStepDTO;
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
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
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
        "spring.datasource.url=jdbc:h2:mem:approvalflowparalleltest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalFlowParallelTest {

    static final Long 기안자 = 9L;

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired EntityManager em;

    ApprovalRequestService service;
    ApprovalAccessService accessService;
    Company company;
    ApprovalTemplate formTemplate;
    final UserDetails 로그인 = User.withUsername("x").password("x").roles("USER").build();
    final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").category("총무").templateType("form")
                .formSchema("{\"fields\":[]}").build());

        accessService = mock(ApprovalAccessService.class);
        로그인한다(기안자, "이수나");
        when(accessService.canView(any(), any())).thenReturn(true);
        when(accessService.isCompanyAdmin(any(), any())).thenReturn(false);
        when(accessService.resolveApprover(any(), any(), any())).thenAnswer(inv -> {
            ApprovalStep.ApproverType type = inv.getArgument(0);
            Long id = inv.getArgument(1);
            return new ApprovalAccessService.ResolvedApprover(type, id, "결재자" + id, String.valueOf(id));
        });
        doCallRealMethod().when(accessService).requireIsStepApprover(any(), any());

        service = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class), positionRepository);
    }

    void 로그인한다(long id, String name) {
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, id, name, company.getId(), String.valueOf(id)));
    }

    static ApprovalLineEntryDTO 줄(long id, String role, Integer group) {
        ApprovalLineEntryDTO e = new ApprovalLineEntryDTO("MEMBER", id);
        e.setRole(role);
        e.setParallelGroup(group);
        return e;
    }

    ApprovalRequestDTO 상신(ApprovalLineEntryDTO... line) {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
        dto.setTitle("물품 구매 요청");
        dto.setFormData("{}");
        dto.setApprovalLine(List.of(line));
        ApprovalRequestDTO created = service.createApprovalRequest(
                company.getId(), String.valueOf(기안자), "이수나", dto);
        em.flush();
        em.clear();
        return created;
    }

    ApprovalRequestDTO 승인(Long reqId, long by) {
        로그인한다(by, "결재자" + by);
        ApprovalRequestDTO r = service.approveRequest(reqId, String.valueOf(by), "결재자" + by, 로그인, null);
        em.flush();
        em.clear();
        return r;
    }

    ApprovalRequest 읽기(Long id) {
        return requestRepository.findById(id).orElseThrow();
    }

    String 상태(ApprovalRequest r, long approver) {
        return r.getSteps().stream().filter(s -> s.getApproverRefId() == approver)
                .findFirst().orElseThrow().getStatus().name();
    }

    // ───────────── 순차(지금과 같음) ─────────────

    @Test
    @DisplayName("묶음·합의를 안 쓴 결재선은 지금과 똑같이 순서대로 진행되고 JSON에 새 키가 없다")
    void 순차_회귀() throws Exception {
        ApprovalRequestDTO created = 상신(줄(1, null, null), 줄(2, null, null), 줄(3, null, null));
        ApprovalRequest r = 읽기(created.getId());
        assertThat(r.getCurrentStepOrder()).isEqualTo(1);
        assertThat(r.getSteps()).extracting(s -> s.getRoleLabel().name()).containsExactly("REVIEWER", "REVIEWER", "FINAL");
        assertThat(r.getSteps()).allMatch(s -> s.getParallelGroup() == null);

        assertThatThrownBy(() -> 승인(created.getId(), 2)).isInstanceOf(SecurityException.class);
        승인(created.getId(), 1);
        assertThat(읽기(created.getId()).getCurrentStepOrder()).isEqualTo(2);
        승인(created.getId(), 2);
        ApprovalRequestDTO done = 승인(created.getId(), 3);
        assertThat(done.getStatus().toString()).isEqualTo("APPROVED");
        assertThat(json.writeValueAsString(done.getApprovalLine())).doesNotContain("parallelGroup");
    }

    // ───────────── 병렬·합의 ─────────────

    @Test
    @DisplayName("병렬 묶음 — 묶음 안 누구든 먼저 처리하고, 전원이 끝나야 다음 차례로 넘어간다")
    void 병렬_진행() {
        ApprovalRequestDTO created = 상신(줄(1, null, 1), 줄(2, "AGREE", 1), 줄(3, null, null));
        ApprovalRequest r = 읽기(created.getId());
        assertThat(r.openSteps()).extracting(ApprovalStep::getApproverRefId).containsExactly(1L, 2L);
        assertThat(r.getSteps().get(1).getRoleLabel()).isEqualTo(ApprovalStep.StepRole.AGREE);

        assertThatThrownBy(() -> 승인(created.getId(), 3)).isInstanceOf(SecurityException.class);   // 아직 최종 차례 아님

        승인(created.getId(), 2);   // 순서와 무관하게 뒤 사람이 먼저
        r = 읽기(created.getId());
        assertThat(r.getCurrentStepOrder()).isEqualTo(1);
        assertThat(r.openSteps()).extracting(ApprovalStep::getApproverRefId).containsExactly(1L);
        assertThat(상태(r, 2)).isEqualTo("APPROVED");

        승인(created.getId(), 1);
        assertThat(읽기(created.getId()).getCurrentStepOrder()).isEqualTo(3);

        assertThat(승인(created.getId(), 3).getStatus().toString()).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("합의자가 반려하면 문서 전체가 반려되고 아직 안 한 병렬 단계는 그대로 둔다")
    void 합의_반려() {
        ApprovalRequestDTO created = 상신(줄(1, null, 1), 줄(2, "AGREE", 1), 줄(3, null, null));
        로그인한다(2, "결재자2");
        service.rejectRequest(created.getId(), "2", "결재자2", "합의 못 해요", 로그인);
        em.flush();
        em.clear();
        ApprovalRequest r = 읽기(created.getId());
        assertThat(r.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(상태(r, 2)).isEqualTo("REJECTED");
        assertThat(상태(r, 1)).isEqualTo("PENDING");
        assertThat(r.getCurrentStepOrder()).isNull();
    }

    @Test
    @DisplayName("결재선 검증 — 묶음 1명·떨어진 묶음·마지막이 묶음/합의·FINAL 중간 지정은 400 FLOW_LINE_INVALID")
    void 결재선_검증() {
        for (ApprovalLineEntryDTO[] bad : new ApprovalLineEntryDTO[][]{
                {줄(1, null, 1), 줄(2, null, null), 줄(3, null, null)},
                {줄(1, null, 1), 줄(2, null, null), 줄(3, null, 1), 줄(4, null, null)},
                {줄(1, null, null), 줄(2, null, 1), 줄(3, null, 1)},
                {줄(1, null, null), 줄(2, "AGREE", null)},
                {줄(1, "FINAL", null), 줄(2, null, null)},
                {줄(1, "이상한", null), 줄(2, null, null)}}) {
            assertThatThrownBy(() -> 상신(bad)).isInstanceOf(ApprovalDocException.class)
                    .extracting("code").isEqualTo("FLOW_LINE_INVALID");
        }
    }

    @Test
    @DisplayName("기안자 본인을 뺀 뒤 묶음이 1명만 남으면 순차로 돌린다")
    void 기안자_제외_후_단독() {
        ApprovalRequestDTO created = 상신(줄(기안자.longValue(), null, 1), 줄(2, null, 1), 줄(3, null, null));
        ApprovalRequest r = 읽기(created.getId());
        assertThat(r.getSteps()).extracting(ApprovalStep::getApproverRefId).containsExactly(2L, 3L);
        assertThat(r.getSteps()).allMatch(s -> s.getParallelGroup() == null);
    }

    // ───────────── 옛 클라이언트 ─────────────

    @Test
    @DisplayName("X-Carev-Flow 헤더가 없으면 합의는 검토로, 묶음 번호는 빼서 내려준다. 헤더가 있으면 그대로")
    void 옛_클라이언트_하향() {
        ApprovalRequestDTO created = 상신(줄(1, null, 1), 줄(2, "AGREE", 1), 줄(3, null, null));
        ApprovalRequestDTO dto = service.getApprovalRequest(created.getId(), 로그인, true);

        ApprovalFlowResponseAdvice advice = new ApprovalFlowResponseAdvice();
        MockHttpServletRequest withHeader = new MockHttpServletRequest();
        withHeader.addHeader("X-Carev-Flow", "1");
        advice.beforeBodyWrite(Map.of("approval", dto), null, null, null, new ServletServerHttpRequest(withHeader), null);
        assertThat(dto.getApprovalLine()).extracting(ApprovalStepDTO::getRoleLabel).containsExactly("REVIEWER", "AGREE", "FINAL");
        assertThat(dto.getApprovalLine().get(0).getParallelGroup()).isEqualTo(1);

        advice.beforeBodyWrite(Map.of("approvals", List.of(dto)), null, null, null,
                new ServletServerHttpRequest(new MockHttpServletRequest()), null);
        assertThat(dto.getApprovalLine()).extracting(ApprovalStepDTO::getRoleLabel).containsExactly("REVIEWER", "REVIEWER", "FINAL");
        assertThat(dto.getApprovalLine()).allMatch(s -> s.getParallelGroup() == null);
    }

    @Test
    @DisplayName("합의·묶음 필드로 결재선을 만드는 요청은 새 헤더가 없으면 400 FLOW_CLIENT_TOO_OLD")
    void 옛_클라이언트_입력_거절() {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setApprovalLine(List.of(줄(1, "AGREE", null), 줄(2, null, null)));
        assertThatThrownBy(() -> ApprovalFlowSupport.requireFlowClientIfUsed(dto, null))
                .isInstanceOf(ApprovalDocException.class).extracting("code").isEqualTo("FLOW_CLIENT_TOO_OLD");
        assertThatCode(() -> ApprovalFlowSupport.requireFlowClientIfUsed(dto, "1")).doesNotThrowAnyException();
        CreateApprovalRequestDTO plain = new CreateApprovalRequestDTO();
        plain.setApprovalLine(List.of(줄(1, null, null), 줄(2, null, null)));
        assertThatCode(() -> ApprovalFlowSupport.requireFlowClientIfUsed(plain, null)).doesNotThrowAnyException();
    }
}
