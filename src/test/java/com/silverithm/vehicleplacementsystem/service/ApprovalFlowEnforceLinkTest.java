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
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestLinkRepository;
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
        "spring.datasource.url=jdbc:h2:mem:approvalflowenforcelinktest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalFlowEnforceLinkTest {

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired ApprovalRequestLinkRepository linkRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired EntityManager em;

    ApprovalRequestService service;
    ApprovalEnforcementService enforcement;
    ApprovalLinkService links;
    ApprovalAccessService accessService;
    Company company;
    ApprovalTemplate formTemplate;
    boolean admin;
    final java.util.Set<Long> 못보는문서 = new java.util.HashSet<>();
    final UserDetails 로그인 = User.withUsername("x").password("x").roles("USER").build();

    @BeforeEach
    void setUp() {
        company = companyRepository.save(new Company("숲속재활어르신재가복지센터", null, null));
        formTemplate = templateRepository.save(ApprovalTemplate.builder()
                .company(company).name("물품 구매").category("총무").templateType("form")
                .formSchema("{\"fields\":[]}").build());
        accessService = mock(ApprovalAccessService.class);
        로그인한다(9, "이수나");
        admin = false;
        when(accessService.canView(any(), any())).thenAnswer(inv ->
                !못보는문서.contains(((ApprovalRequest) inv.getArgument(1)).getId()));
        when(accessService.isCompanyAdmin(any(), any())).thenAnswer(inv -> admin);
        when(accessService.resolveApprover(any(), any(), any())).thenAnswer(inv -> {
            ApprovalStep.ApproverType type = inv.getArgument(0);
            Long id = inv.getArgument(1);
            return new ApprovalAccessService.ResolvedApprover(type, id, "직원" + id, String.valueOf(id));
        });
        doCallRealMethod().when(accessService).requireIsStepApprover(any(), any());
        service = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class), positionRepository);
        enforcement = new ApprovalEnforcementService(requestRepository, accessService);
        links = new ApprovalLinkService(requestRepository, linkRepository, accessService);
        ReflectionTestUtils.setField(service, "linkService", links);
    }

    void 로그인한다(long id, String name) {
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, id, name, company.getId(), String.valueOf(id)));
    }

    Long 문서(boolean approve) {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
        dto.setTitle("문서");
        dto.setFormData("{}");
        dto.setApprovalLine(List.of(new ApprovalLineEntryDTO("MEMBER", 1L)));
        로그인한다(9, "이수나");
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto).getId();
        if (approve) {
            로그인한다(1, "직원1");
            service.approveRequest(id, "1", "직원1", 로그인, null);
        }
        em.flush();
        em.clear();
        로그인한다(9, "이수나");
        return id;
    }

    @Test
    @DisplayName("시행문 — 승인 완료 결재선 문서만, 관리자만, 수신처 필수. 해제하면 키가 사라진다")
    void 시행문() {
        Long done = 문서(true);
        Long pending = 문서(false);
        assertThat(service.getApprovalRequest(done, 로그인).getEnforcement()).isNull();

        assertThatThrownBy(() -> enforcement.enforce(로그인, done, "서울시청")).isInstanceOf(SecurityException.class);
        admin = true;
        로그인한다(3, "원장");
        assertThatThrownBy(() -> enforcement.enforce(로그인, pending, "서울시청")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enforcement.enforce(로그인, done, "  ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enforcement.enforce(로그인, done, "가".repeat(501))).isInstanceOf(IllegalArgumentException.class);

        enforcement.enforce(로그인, done, " 서울시청 복지과 ");
        em.flush();
        em.clear();
        var e = service.getApprovalRequest(done, 로그인).getEnforcement();
        assertThat(e).containsEntry("recipientText", "서울시청 복지과").containsEntry("enforcedByName", "원장");
        assertThat(e).containsKeys("enforcedAt", "sealUrl");

        enforcement.cancel(로그인, done);
        em.flush();
        em.clear();
        assertThat(service.getApprovalRequest(done, 로그인).getEnforcement()).isNull();
    }

    @Test
    @DisplayName("관련 문서 — 열람 가능한 문서만, 자기 자신·10건 초과·남의 문서 불가, 접근 불가가 되면 제목을 가린다")
    void 관련_문서() {
        Long main = 문서(false);
        Long a = 문서(true);
        Long b = 문서(true);
        assertThat(service.getApprovalRequest(main, 로그인).getLinks()).isNull();   // 없으면 키 자체가 없다

        links.replace(로그인, main, List.of(a, b));
        em.flush();
        em.clear();
        var detail = service.getApprovalRequest(main, 로그인).getLinks();
        assertThat(detail).hasSize(2);
        assertThat(detail.get(0)).containsEntry("accessible", true).containsEntry("title", "문서");

        assertThatThrownBy(() -> links.replace(로그인, main, List.of(main))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> links.replace(로그인, main, List.of(9999L))).isInstanceOf(IllegalArgumentException.class);
        List<Long> many = new ArrayList<>();
        for (long i = 1; i <= 11; i++) {
            many.add(1000 + i);
        }
        assertThatThrownBy(() -> links.replace(로그인, main, many)).isInstanceOf(IllegalArgumentException.class);

        // 다른 사람(기안자도 관리자도 아님)은 못 바꾼다
        로그인한다(7, "남");
        assertThatThrownBy(() -> links.replace(로그인, main, List.of(a))).isInstanceOf(SecurityException.class);
        로그인한다(9, "이수나");

        // 이미 연결된 문서가 나중에 안 보이게 되면 id만 남는다 / 새로 연결도 못 한다
        못보는문서.add(b);
        var masked = service.getApprovalRequest(main, 로그인).getLinks();
        assertThat(masked.get(1)).containsEntry("accessible", false).doesNotContainKey("title");
        Long c = 문서(true);
        못보는문서.add(c);
        assertThatThrownBy(() -> links.replace(로그인, main, List.of(a, b, c))).isInstanceOf(IllegalArgumentException.class);
        assertThat(links.replace(로그인, main, List.of(a))).hasSize(1);   // b 제거는 가능
    }
}
