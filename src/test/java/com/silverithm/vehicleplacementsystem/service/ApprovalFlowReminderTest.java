package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mockingDetails;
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
        "spring.datasource.url=jdbc:h2:mem:approvalflowremindertest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalFlowReminderTest {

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
    ApprovalReminderService reminder;
    ApprovalAccessService accessService;
    ApprovalFlowNotifier notifier;
    Company company;
    ApprovalTemplate formTemplate;
    final UserDetails 로그인 = User.withUsername("x").password("x").roles("USER").build();

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").category("총무").templateType("form")
                .formSchema("{\"fields\":[]}").build());
        accessService = mock(ApprovalAccessService.class);
        로그인한다(9, "이수나");
        when(accessService.canView(any(), any())).thenReturn(true);
        when(accessService.isCompanyAdmin(any(), any())).thenReturn(false);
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
        delegationService = new ApprovalDelegationService(delegationRepository, templateRepository, accessService, notifier);
        reminder = new ApprovalReminderService(companyRepository, requestRepository, delegationRepository, notifier);
    }

    void 켠다(Integer hours) {
        ReflectionTestUtils.setField(company, "approvalRemindHours", hours);
        companyRepository.save(company);
        em.flush();
        em.clear();
    }

    void 로그인한다(long id, String name) {
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, id, name, company.getId(), String.valueOf(id)));
    }

    Long 상신(ApprovalLineEntryDTO... line) {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
        dto.setTitle("물품 구매 요청");
        dto.setFormData("{}");
        dto.setApprovalLine(List.of(line));
        로그인한다(9, "이수나");
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto).getId();
        em.flush();
        em.clear();
        return id;
    }

    static ApprovalLineEntryDTO 줄(long id, Integer group) {
        ApprovalLineEntryDTO e = new ApprovalLineEntryDTO("MEMBER", id);
        e.setParallelGroup(group);
        return e;
    }

    int 보냄() {
        return mockingDetails(notifier).getInvocations().stream()
                .filter(i -> "approval_reminder".equals(i.getArguments()[5])).mapToInt(i -> 1).sum();
    }

    @Test
    @DisplayName("꺼진 기관(NULL)은 아무리 오래 기다려도 알림이 없다")
    void 꺼짐() {
        상신(줄(1, null), 줄(2, null));
        assertThat(reminder.remindAll(LocalDateTime.now().plusDays(10))).isZero();
        assertThat(보냄()).isZero();
    }

    @Test
    @DisplayName("N시간이 지나야 알리고, 마지막 알림 뒤 N시간 간격, 한 단계에 최대 3회")
    void 간격과_상한() {
        켠다(4);
        상신(줄(1, null), 줄(2, null));
        LocalDateTime t = LocalDateTime.now();
        assertThat(reminder.remindAll(t.plusHours(3))).isZero();
        assertThat(reminder.remindAll(t.plusHours(5))).isEqualTo(1);
        em.clear();
        assertThat(reminder.remindAll(t.plusHours(6))).isZero();      // 아직 4시간 안 지남
        assertThat(reminder.remindAll(t.plusHours(10))).isEqualTo(1);
        em.clear();
        assertThat(reminder.remindAll(t.plusHours(15))).isEqualTo(1);
        em.clear();
        assertThat(reminder.remindAll(t.plusHours(30))).isZero();     // 3회 상한
        assertThat(보냄()).isEqualTo(3);
    }

    @Test
    @DisplayName("병렬 묶음은 열린 단계 전원에게, 다음 단계는 앞 단계가 처리된 때부터 센다")
    void 병렬과_다음단계() {
        켠다(4);
        Long id = 상신(줄(1, 1), 줄(2, 1), 줄(3, null));
        LocalDateTime t = LocalDateTime.now();
        assertThat(reminder.remindAll(t.plusHours(5))).isEqualTo(2);
        em.clear();

        로그인한다(1, "직원1");
        service.approveRequest(id, "1", "직원1", 로그인, null);
        로그인한다(2, "직원2");
        service.approveRequest(id, "2", "직원2", 로그인, null);
        em.flush();
        em.clear();
        // 3번 결재자 차례 — 방금 처리됐으니 4시간 전엔 알림 없음, 지나면 1건
        assertThat(reminder.remindAll(t.plusHours(1))).isZero();
        assertThat(reminder.remindAll(t.plusHours(5))).isEqualTo(1);
    }

    @Test
    @DisplayName("유효한 수임자에게도 알리고, 완료된 문서는 대상이 아니다")
    void 수임자와_완료() {
        켠다(4);
        로그인한다(1, "직원1");
        delegationService.create(로그인, new ApprovalDelegationService.CreateCommand("MEMBER", 5L,
                LocalDateTime.now().minusHours(1), LocalDateTime.now().plusDays(3), "ALL", null, null, null, null));
        em.flush();
        em.clear();
        Long id = 상신(줄(1, null), 줄(2, null));
        assertThat(reminder.remindAll(LocalDateTime.now().plusHours(5))).isEqualTo(2);   // 결재자 1 + 수임자 5

        로그인한다(1, "직원1");
        service.approveRequest(id, "1", "직원1", 로그인, null);
        로그인한다(2, "직원2");
        service.approveRequest(id, "2", "직원2", 로그인, null);
        em.flush();
        em.clear();
        int before = 보냄();
        assertThat(reminder.remindAll(LocalDateTime.now().plusDays(3))).isZero();
        assertThat(보냄()).isEqualTo(before);
    }
}
