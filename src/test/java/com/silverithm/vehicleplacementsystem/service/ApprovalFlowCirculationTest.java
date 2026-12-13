package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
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
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.entity.Position;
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
        "spring.datasource.url=jdbc:h2:mem:approvalflowcirculationtest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalFlowCirculationTest {

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired EntityManager em;

    ApprovalRequestService service;
    ApprovalCirculationService circulation;
    ApprovalAccessService accessService;
    ApprovalFlowNotifier notifier;
    ApprovalViewerResolver viewerResolver;
    Company company;
    ApprovalTemplate formTemplate;
    boolean admin;
    final UserDetails 로그인 = User.withUsername("x").password("x").roles("USER").build();

    Member 직원(String name, Position position, Member.MemberStatus status) {
        return memberRepository.save(Member.builder().name(name).username(name + "@t.local").email(name + "@t.local")
                .password("x").role(Member.Role.CAREGIVER).status(status).company(company).positionEntity(position).build());
    }

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").category("총무").templateType("form")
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
        viewerResolver = mock(ApprovalViewerResolver.class);
        when(viewerResolver.resolveName(any(), any(), any())).thenReturn("이름");
        notifier = mock(ApprovalFlowNotifier.class);
        service = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), viewerResolver, positionRepository);
        circulation = new ApprovalCirculationService(requestRepository, accessService, viewerResolver,
                positionRepository, memberRepository, notifier);
        ReflectionTestUtils.setField(service, "circulationService", circulation);
    }

    void 로그인한다(long id, String name) {
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, id, name, company.getId(), String.valueOf(id)));
    }

    Long 완료문서() {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
        dto.setTitle("물품 구매 요청");
        dto.setFormData("{}");
        dto.setApprovalLine(List.of(new ApprovalLineEntryDTO("MEMBER", 1L)));
        로그인한다(9, "이수나");
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto).getId();
        로그인한다(1, "직원1");
        service.approveRequest(id, "1", "직원1", 로그인, null);
        em.flush();
        em.clear();
        로그인한다(9, "이수나");
        return id;
    }

    @Test
    @DisplayName("진행 중 문서는 공람할 수 없고, 기안자·관리자 아닌 사람도 못 보낸다")
    void 조건() {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
        dto.setTitle("진행 중");
        dto.setFormData("{}");
        dto.setApprovalLine(List.of(new ApprovalLineEntryDTO("MEMBER", 1L)));
        Long pending = service.createApprovalRequest(company.getId(), "9", "이수나", dto).getId();
        em.flush();
        em.clear();
        assertThatThrownBy(() -> circulation.circulate(로그인, pending, List.of(new ApprovalCirculationService.Target("MEMBER", 5L))))
                .isInstanceOf(IllegalArgumentException.class);

        Long done = 완료문서();
        로그인한다(7, "남");
        assertThatThrownBy(() -> circulation.circulate(로그인, done, List.of(new ApprovalCirculationService.Target("MEMBER", 5L))))
                .isInstanceOf(SecurityException.class);
        로그인한다(9, "이수나");
        assertThatThrownBy(() -> circulation.circulate(로그인, done, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("직책은 재직 직원 사람별 행으로 풀리고, 읽음이 사람별로 세어진다. 같은 사람 두 번째 공람은 새로 세지 않는다")
    void 공람과_읽음() {
        Position pos = positionRepository.save(Position.builder().company(company).name("요양보호사").build());
        Member a = 직원("가", pos, Member.MemberStatus.ACTIVE);
        Member b = 직원("나", pos, Member.MemberStatus.ACTIVE);
        직원("다", pos, Member.MemberStatus.DELETED);   // 탈퇴자는 제외
        Long id = 완료문서();

        Map<String, Object> r = circulation.circulate(로그인, id, List.of(
                new ApprovalCirculationService.Target("POSITION", pos.getId()),
                new ApprovalCirculationService.Target("MEMBER", a.getId())));
        em.flush();
        em.clear();
        assertThat(r.get("total")).isEqualTo(2);
        assertThat(r.get("newlySent")).isEqualTo(2);
        verify(notifier, times(2)).send(any(), any(), any(), eq("공람 문서 도착"), any(),
                eq("approval_circulation"), any(), any(), any());

        assertThat(circulation.circulate(로그인, id, List.of(new ApprovalCirculationService.Target("MEMBER", a.getId())))
                .get("newlySent")).isEqualTo(0);

        // 받은 사람이 열면 보낸 사람 이름이 실리고 읽음이 한 번 기록된다
        로그인한다(a.getId(), "가");
        ApprovalRequestDTO detail = service.getApprovalRequest(id, 로그인);
        assertThat(detail.getCirculatedFromName()).isEqualTo("이수나");
        em.flush();
        em.clear();
        로그인한다(9, "이수나");
        Map<String, Object> status = circulation.status(로그인, id);
        assertThat(status.get("total")).isEqualTo(2);
        assertThat(status.get("read")).isEqualTo(1);

        // 공람이 아닌 사람이 열면 키가 없다
        로그인한다(77, "직원77");
        assertThat(service.getApprovalRequest(id, 로그인).getCirculatedFromName()).isNull();
        // 공람 현황은 기안자·관리자만
        assertThatThrownBy(() -> circulation.status(로그인, id)).isInstanceOf(SecurityException.class);
        assertThat(b.getId()).isNotNull();
    }
}
