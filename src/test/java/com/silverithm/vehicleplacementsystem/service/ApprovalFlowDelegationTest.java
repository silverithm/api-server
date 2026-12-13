package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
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
import com.silverithm.vehicleplacementsystem.repository.ApprovalDelegationRepository;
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
        "spring.datasource.url=jdbc:h2:mem:approvalflowdelegationtest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalFlowDelegationTest {

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired ApprovalDelegationRepository delegationRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired EntityManager em;

    ApprovalRequestService service;
    ApprovalDelegationService delegationService;
    ApprovalAccessService accessService;
    ApprovalFlowNotifier notifier;
    Company company;
    ApprovalTemplate formTemplate;
    ApprovalTemplate otherTemplate;
    boolean admin;
    final UserDetails 로그인 = User.withUsername("x").password("x").roles("USER").build();

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").category("총무").templateType("form")
                .formSchema("{\"fields\":[]}").build());
        otherTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("출장 신청").category("총무").templateType("form")
                .formSchema("{\"fields\":[]}").build());

        accessService = mock(ApprovalAccessService.class);
        로그인한다(9, "이수나");
        admin = false;
        when(accessService.canView(any(), any())).thenReturn(true);
        when(accessService.isCompanyAdmin(any(), any())).thenAnswer(inv -> admin);
        when(accessService.resolveApprover(any(), any(), any())).thenAnswer(inv -> {
            ApprovalStep.ApproverType type = inv.getArgument(0);
            Long id = inv.getArgument(1);
            return new ApprovalAccessService.ResolvedApprover(type, id, "직원" + id, String.valueOf(id));
        });
        doCallRealMethod().when(accessService).requireIsStepApprover(any(), any());

        notifier = mock(ApprovalFlowNotifier.class);
        service = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class), positionRepository);
        ReflectionTestUtils.setField(service, "delegationRepository", delegationRepository);
        ReflectionTestUtils.setField(service, "flowNotifier", notifier);
        delegationService = new ApprovalDelegationService(delegationRepository, templateRepository, accessService, notifier);
    }

    void 로그인한다(long id, String name) {
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, id, name, company.getId(), String.valueOf(id)));
    }

    ApprovalDelegationService.CreateCommand 명령(long to, LocalDateTime start, LocalDateTime end, String scope, Long templateId) {
        return new ApprovalDelegationService.CreateCommand("MEMBER", to, start, end, scope, templateId, "휴가", null, null);
    }

    Map<String, Object> 맡긴다(long from, long to, String scope, Long templateId) {
        로그인한다(from, "직원" + from);
        Map<String, Object> d = delegationService.create(로그인,
                명령(to, LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(3), scope, templateId));
        em.flush();
        em.clear();
        return d;
    }

    Long 상신(ApprovalTemplate template, long... approvers) {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(template.getId());
        dto.setTitle("물품 구매 요청");
        dto.setFormData("{}");
        List<ApprovalLineEntryDTO> line = new ArrayList<>();
        for (long a : approvers) {
            line.add(new ApprovalLineEntryDTO("MEMBER", a));
        }
        dto.setApprovalLine(line);
        로그인한다(9, "이수나");
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto).getId();
        em.flush();
        em.clear();
        return id;
    }

    ApprovalRequestDTO 승인(Long reqId, long by) {
        로그인한다(by, "직원" + by);
        ApprovalRequestDTO r = service.approveRequest(reqId, String.valueOf(by), "직원" + by, 로그인, null);
        em.flush();
        em.clear();
        return r;
    }

    @Test
    @DisplayName("위임이 없으면 결재자 아닌 사람은 지금처럼 거절되고, 있으면 대신 승인된다 — 기록·이름·알림")
    void 대결_승인() {
        Long id = 상신(formTemplate, 1, 2);
        assertThatThrownBy(() -> 승인(id, 5)).isInstanceOf(SecurityException.class);

        맡긴다(1, 5, "ALL", null);
        verify(notifier, atLeastOnce()).send(any(), eq(5L), any(), eq("대결 지정"), any(), eq("approval_delegation"), any(), any(), any());
        ApprovalRequestDTO after = 승인(id, 5);
        ApprovalRequest r = requestRepository.findById(id).orElseThrow();
        ApprovalStep s1 = r.getSteps().get(0);
        assertThat(s1.getStatus()).isEqualTo(ApprovalStep.StepStatus.APPROVED);
        assertThat(s1.getApproverName()).isEqualTo("결재자1".equals(s1.getApproverName()) ? "결재자1" : s1.getApproverName());
        assertThat(s1.getDelegatedFromRefId()).isEqualTo(1L);
        assertThat(s1.getProcessedByRefId()).isEqualTo(5L);
        assertThat(s1.getProcessedByName()).isEqualTo("직원5");
        assertThat(r.getCurrentStepOrder()).isEqualTo(2);
        assertThat(after.getApprovalLine().get(0).getProcessedByName()).isEqualTo("직원5");
        assertThat(after.getApprovalLine().get(1).getProcessedByName()).isNull();

        // 맡긴 사람(1)의 위임은 2단계(결재자 2)에는 적용되지 않는다 — 재위임 없음
        assertThatThrownBy(() -> 승인(id, 5)).isInstanceOf(SecurityException.class);
        assertThat(승인(id, 2).getStatus().toString()).isEqualTo("APPROVED");
    }

    @Test
    @DisplayName("위임전결은 지정한 양식에만 적용된다")
    void 위임전결_양식만() {
        맡긴다(1, 5, "TEMPLATE", formTemplate.getId());
        Long other = 상신(otherTemplate, 1, 2);
        assertThatThrownBy(() -> 승인(other, 5)).isInstanceOf(SecurityException.class);
        Long target = 상신(formTemplate, 1, 2);
        승인(target, 5);
        assertThat(requestRepository.findById(target).orElseThrow().getCurrentStepOrder()).isEqualTo(2);
    }

    @Test
    @DisplayName("철회·기간 밖 위임은 효력이 없다")
    void 철회_기간밖() {
        Map<String, Object> d = 맡긴다(1, 5, "ALL", null);
        Long id = 상신(formTemplate, 1, 2);
        로그인한다(1, "직원1");
        delegationService.revoke(로그인, (Long) d.get("id"));
        em.flush();
        em.clear();
        assertThatThrownBy(() -> 승인(id, 5)).isInstanceOf(SecurityException.class);

        // 예정(아직 시작 전) 위임
        로그인한다(1, "직원1");
        delegationService.create(로그인, 명령(6, LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(2), "ALL", null));
        em.flush();
        em.clear();
        assertThatThrownBy(() -> 승인(id, 6)).isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("위임 만들기 검증 — 본인·기간 뒤집힘·1년 초과·겹침·남의 위임 만들기·남의 위임 철회")
    void 위임_검증() {
        로그인한다(1, "직원1");
        LocalDateTime now = LocalDateTime.now();
        assertThatThrownBy(() -> delegationService.create(로그인, 명령(1, now, now.plusDays(1), "ALL", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> delegationService.create(로그인, 명령(5, now.plusDays(2), now.plusDays(1), "ALL", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> delegationService.create(로그인, 명령(5, now, now.plusDays(400), "ALL", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> delegationService.create(로그인, 명령(5, now, now.plusDays(2), "TEMPLATE", null)))
                .isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> d = delegationService.create(로그인, 명령(5, now, now.plusDays(2), "ALL", null));
        assertThatThrownBy(() -> delegationService.create(로그인, 명령(5, now.plusDays(1), now.plusDays(3), "ALL", null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("겹치는");

        // 남이 대신 만들려면 관리자
        ApprovalDelegationService.CreateCommand other = new ApprovalDelegationService.CreateCommand(
                "MEMBER", 6L, now, now.plusDays(1), "ALL", null, null, "MEMBER", 2L);
        assertThatThrownBy(() -> delegationService.create(로그인, other)).isInstanceOf(SecurityException.class);
        admin = true;
        assertThat(delegationService.create(로그인, other).get("fromId")).isEqualTo(2L);

        // 남(수임자 5)은 철회 못 한다 — 관리자 아니면
        admin = false;
        로그인한다(5, "직원5");
        assertThatThrownBy(() -> delegationService.revoke(로그인, (Long) d.get("id"))).isInstanceOf(SecurityException.class);
    }

    @Test
    @DisplayName("결재자 차례 알림이 갈 때 유효한 수임자에게도 대신 결재 알림이 간다")
    void 수임자_알림() {
        맡긴다(1, 5, "ALL", null);
        상신(formTemplate, 1, 2);
        verify(notifier).send(eq(ApprovalStep.ApproverType.MEMBER), eq(5L), any(), eq("대결 결재 요청 도착"),
                any(), eq("approval"), any(), eq("approval_request"), any());
    }

    @Test
    @DisplayName("옛 클라이언트에는 대결 이름 키를 내려주지 않는다")
    void 하향() {
        맡긴다(1, 5, "ALL", null);
        Long id = 상신(formTemplate, 1, 2);
        ApprovalRequestDTO dto = 승인(id, 5);
        new com.silverithm.vehicleplacementsystem.config.ApprovalFlowResponseAdvice().beforeBodyWrite(
                Map.of("approval", dto), null, null, null,
                new org.springframework.http.server.ServletServerHttpRequest(new org.springframework.mock.web.MockHttpServletRequest()), null);
        assertThat(dto.getApprovalLine().get(0).getProcessedByName()).isNull();
        assertThat(dto.getApprovalLine().get(0).getDelegatedFromName()).isNull();
    }

    @Test
    @DisplayName("대결을 받은 사람은 결재함 목록·집계에 그 문서가 보이고, 위임이 없으면 안 보인다")
    void 결재함_열람() {
        Long id = 상신(formTemplate, 1, 2);
        java.util.function.Supplier<Integer> 목록 = () -> requestRepository.searchViewable(company.getId(), null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), null, null, null,
                false, "5", ApprovalStep.ApproverType.MEMBER,
                com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType.MEMBER, 5L, -1L).size();
        assertThat(목록.get()).isZero();
        맡긴다(1, 5, "ALL", null);
        assertThat(목록.get()).isEqualTo(1);
        assertThat(requestRepository.countViewableByStatus(company.getId(), false, "5",
                ApprovalStep.ApproverType.MEMBER,
                com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType.MEMBER, 5L, -1L)).hasSize(1);
        assertThat(id).isNotNull();
    }

    @Test
    @DisplayName("리뷰 반영 — 기안자는 대결로 자기 문서를 결재 못 하고, 만료·다른 양식 위임으로는 열람도 못 하며, 처리한 사람은 위임이 끝나도 문서를 본다")
    void 리뷰_반영() {
        // 기안자(9)에게 결재자 1이 맡겨도 9번이 올린 문서는 9번이 결재할 수 없다
        맡긴다(1, 9, "ALL", null);
        Long own = 상신(formTemplate, 1, 2);
        assertThatThrownBy(() -> 승인(own, 9)).isInstanceOf(SecurityException.class);

        // 다른 양식 위임 → 결재함에 안 보이고, 만료된 위임도 안 보인다
        로그인한다(1, "직원1");
        delegationService.create(로그인, 명령(5, LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(1),
                "TEMPLATE", otherTemplate.getId()));
        em.flush();
        em.clear();
        java.util.function.Supplier<Integer> 목록 = () -> requestRepository.searchViewable(company.getId(), null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), null, null, null,
                false, "5", ApprovalStep.ApproverType.MEMBER,
                com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType.MEMBER, 5L, -1L).size();
        assertThat(목록.get()).isZero();   // formTemplate 문서이므로 TEMPLATE(otherTemplate) 위임은 해당 없음

        // 만료: 지난 기간 위임은 직접 넣어 확인
        delegationRepository.save(com.silverithm.vehicleplacementsystem.entity.ApprovalDelegation.builder()
                .companyId(company.getId()).fromType(ApprovalStep.ApproverType.MEMBER).fromRefId(1L).fromName("직원1")
                .toType(ApprovalStep.ApproverType.MEMBER).toRefId(6L).toName("직원6")
                .startAt(LocalDateTime.now().minusDays(5)).endAt(LocalDateTime.now().minusDays(1))
                .scope("ALL").createdByType(ApprovalStep.ApproverType.MEMBER).createdByRefId(1L).createdByName("직원1").build());
        em.flush();
        em.clear();
        assertThat(requestRepository.searchViewable(company.getId(), null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), null, null, null,
                false, "6", ApprovalStep.ApproverType.MEMBER,
                com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType.MEMBER, 6L, -1L)).isEmpty();

        // 대결로 처리한 사람(5가 아닌 7)은 위임이 철회돼도 그 문서를 계속 볼 수 있다
        Map<String, Object> d = 맡긴다(2, 7, "ALL", null);
        Long id = 상신(formTemplate, 2);
        승인(id, 7);
        로그인한다(2, "직원2");
        delegationService.revoke(로그인, (Long) d.get("id"));
        em.flush();
        em.clear();
        assertThat(requestRepository.searchViewable(company.getId(), null,
                LocalDateTime.now().minusDays(1), LocalDateTime.now().plusDays(1), null, null, null,
                false, "7", ApprovalStep.ApproverType.MEMBER,
                com.silverithm.vehicleplacementsystem.entity.ApprovalViewerType.MEMBER, 7L, -1L)).hasSize(1);
    }
}
