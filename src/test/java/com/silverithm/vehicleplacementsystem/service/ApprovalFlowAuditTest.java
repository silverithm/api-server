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
import com.silverithm.vehicleplacementsystem.repository.ApprovalAuditLogRepository;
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
        "spring.datasource.url=jdbc:h2:mem:approvalflowaudittest;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class ApprovalFlowAuditTest {

    @Autowired ApprovalRequestRepository requestRepository;
    @Autowired ApprovalTemplateRepository templateRepository;
    @Autowired ApprovalAuditLogRepository auditRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired UserRepository userRepository;
    @Autowired DocumentNumberCounterRepository docNumberCounterRepository;
    @Autowired PositionRepository positionRepository;
    @Autowired EntityManager em;

    ApprovalRequestService service;
    ApprovalAuditService auditService;
    ApprovalAccessService accessService;
    Company company;
    ApprovalTemplate formTemplate;
    boolean admin;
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
        when(accessService.canView(any(), any())).thenReturn(true);
        when(accessService.isCompanyAdmin(any(), any())).thenAnswer(inv -> admin);
        when(accessService.resolveApprover(any(), any(), any())).thenAnswer(inv -> {
            ApprovalStep.ApproverType type = inv.getArgument(0);
            Long id = inv.getArgument(1);
            return new ApprovalAccessService.ResolvedApprover(type, id, "직원" + id, String.valueOf(id));
        });
        doCallRealMethod().when(accessService).requireIsStepApprover(any(), any());
        doCallRealMethod().when(accessService).requireCanView(any(), any());

        service = new ApprovalRequestService(
                requestRepository, templateRepository, companyRepository,
                mock(FileStorageService.class), mock(NotificationService.class), mock(AdminNotificationTargets.class),
                memberRepository, userRepository, accessService, docNumberCounterRepository,
                mock(ResourceScopeGuard.class), mock(ApprovalViewerResolver.class), positionRepository);
        auditService = new ApprovalAuditService(auditRepository, companyRepository, requestRepository, accessService);
        ReflectionTestUtils.setField(service, "auditService", auditService);
    }

    void 켠다() {
        ReflectionTestUtils.setField(company, "approvalAuditEnabled", true);
        companyRepository.save(company);
        em.flush();
        em.clear();
    }

    void 로그인한다(long id, String name) {
        when(accessService.resolveCaller(any())).thenReturn(new ApprovalAccessService.CallerIdentity(
                ApprovalStep.ApproverType.MEMBER, id, name, company.getId(), String.valueOf(id)));
    }

    Long 상신(long... approvers) {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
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

    List<String> 동작들() {
        em.flush();
        return auditRepository.findAll().stream().map(l -> l.getAction() + ":" + l.getActorName()).toList();
    }

    @Test
    @DisplayName("감사 로그가 꺼진 기관은 기안·열람·승인·삭제를 해도 기록이 0건이다 (지금과 같음)")
    void 꺼짐_0건() {
        Long id = 상신(1, 2);
        service.getApprovalRequest(id, 로그인);
        로그인한다(1, "직원1");
        service.approveRequest(id, "1", "직원1", 로그인, null);
        로그인한다(9, "이수나");
        service.deleteRequest(id, 로그인);
        assertThat(auditRepository.count()).isZero();
    }

    @Test
    @DisplayName("켠 기관은 상신·열람(5분 중복 제외)·승인·반려·직권·수정·삭제를 사람 이름과 함께 남긴다")
    void 켜짐_기록() {
        켠다();
        Long id = 상신(1, 2);
        service.getApprovalRequest(id, 로그인);
        service.getApprovalRequest(id, 로그인);   // 5분 안 같은 사람의 두 번째 열람은 남기지 않는다
        로그인한다(1, "직원1");
        service.getApprovalRequest(id, 로그인);
        service.approveRequest(id, "1", "직원1", 로그인, null);
        assertThat(동작들()).containsExactly("SUBMIT:이수나", "VIEW:이수나", "VIEW:직원1", "APPROVE:직원1");

        admin = true;
        로그인한다(3, "원장");
        service.rejectRequest(id, "3", "원장", "보완 필요", 로그인, true);
        로그인한다(9, "이수나");
        Long second = 상신(1, 2);
        admin = true;
        로그인한다(3, "원장");
        service.approveRequest(second, "3", "원장", 로그인, null, true);
        service.deleteRequest(second, 로그인);
        assertThat(동작들()).contains("FORCE:원장").hasSize(8);
        assertThat(auditRepository.findAll()).extracting("action").filteredOn("DELETE"::equals).hasSize(1);
        assertThat(auditRepository.findAll()).filteredOn(l -> "DELETE".equals(l.getAction()))
                .allMatch(l -> l.getRequestId().equals(second));   // 문서가 지워져도 기록은 남는다
    }

    @Test
    @DisplayName("조회·CSV는 관리자만, 필터가 먹고, CSV는 BOM·수식 방지·따옴표 처리가 된다")
    void 조회_CSV() {
        켠다();
        Long id = 상신(1, 2);
        로그인한다(9, "=SUM(A1),이수나\"");
        service.getApprovalRequest(id, 로그인);
        assertThatThrownBy(() -> auditService.search(로그인, null, null, null, null, null, 0, 50))
                .isInstanceOf(SecurityException.class);

        admin = true;
        assertThat(auditService.search(로그인, id, null, null, null, null, 0, 50).getTotalElements()).isEqualTo(2);
        assertThat(auditService.search(로그인, id, null, "view", null, null, 0, 50).getTotalElements()).isEqualTo(1);
        assertThat(auditService.search(로그인, 9999L, null, null, null, null, 0, 50).getTotalElements()).isZero();

        String csv = new String(auditService.exportCsv(로그인, id, null, "VIEW", null, null), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF시각,동작,사람,문서번호,문서 제목,상세,IP");
        assertThat(csv).contains("\"'=SUM(A1),이수나\"\"\"");
        var logs = auditService.search(로그인, id, null, "VIEW", null, null, 0, 50).getContent();
        assertThat(auditService.titlesOf(로그인, logs)).containsEntry(id, "물품 구매 요청");
        assertThat(csv).contains(",물품 구매 요청,");
        assertThat(ApprovalAuditService.csv("  =HYPERLINK(1)")).startsWith("'");
        assertThat(ApprovalAuditService.csv("\n=1")).contains("'");
    }

    @Test
    @DisplayName("출력·내려받기는 상세를 볼 수 있는 사람이 알리면 남고, 모르는 동작은 거절")
    void 출력_내려받기() {
        켠다();
        Long id = 상신(1, 2);
        로그인한다(9, "이수나");
        auditService.recordClientAction(로그인, id, "print", null);
        auditService.recordClientAction(로그인, id, "DOWNLOAD", "일괄 PDF");
        assertThat(동작들()).contains("PRINT:이수나", "DOWNLOAD:이수나");
        assertThatThrownBy(() -> auditService.recordClientAction(로그인, id, "DELETE", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("일괄 PDF 확인 — 열람 가능한 것만 allowed, 임시저장·권한 없음·없는 문서는 denied, 최대 50건, 감사는 allowed만 DOWNLOAD")
    void 일괄_PDF_확인() {
        켠다();
        Long ok = 상신(1, 2);
        Long draft = 임시저장();
        로그인한다(9, "이수나");
        var r = auditService.checkBulkDownload(로그인, List.of(ok, draft, 9999L));
        assertThat(r.get("allowed")).isEqualTo(List.of(ok));
        assertThat((List<?>) r.get("denied")).hasSize(2);
        assertThat(동작들()).contains("DOWNLOAD:이수나");

        when(accessService.canView(any(), any())).thenReturn(false);
        assertThat(auditService.checkBulkDownload(로그인, List.of(ok)).get("allowed")).isEqualTo(List.of());

        List<Long> many = new ArrayList<>();
        for (long i = 1; i <= 51; i++) {
            many.add(i);
        }
        assertThatThrownBy(() -> auditService.checkBulkDownload(로그인, many)).isInstanceOf(IllegalArgumentException.class);
    }

    Long 임시저장() {
        CreateApprovalRequestDTO dto = new CreateApprovalRequestDTO();
        dto.setTemplateId(formTemplate.getId());
        dto.setTitle("임시");
        dto.setFormData("{}");
        dto.setDraft(true);
        로그인한다(9, "이수나");
        Long id = service.createApprovalRequest(company.getId(), "9", "이수나", dto).getId();
        em.flush();
        em.clear();
        return id;
    }
}
