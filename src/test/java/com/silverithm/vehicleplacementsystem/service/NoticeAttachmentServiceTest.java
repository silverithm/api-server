package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.PiiEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.dto.NoticeAttachmentDTO;
import com.silverithm.vehicleplacementsystem.dto.NoticeDTO;
import com.silverithm.vehicleplacementsystem.entity.Notice;
import java.util.List;
import java.util.Set;
import org.springframework.mock.web.MockMultipartFile;
import com.silverithm.vehicleplacementsystem.dto.Location;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.entity.EncryptedPiiConverter;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.*;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

@DataJpaTest
@Import({QuerydslConfiguration.class, BillingKeyEncryptionConfig.class, PiiEncryptionConfig.class,
        EncryptedPiiConverter.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.ANY)
@TestPropertySource(properties = {
        "spring.profiles.active=test",
        "billing.encryption.key=dGVzdC1vbmx5LWtleS1mb3ItamVwYS1zbGljZS10ZXN0cw==",
        "pii.encryption.key=dGVzdC1vbmx5LXBpaS1rZXktZm9yLWpwYS1zbGljZS10ZXN0",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:noticeatt;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.properties.hibernate.show_sql=false",
        "logging.level.org.hibernate.SQL=WARN"
})
class NoticeAttachmentServiceTest {

    @Autowired NoticeAttachmentRepository repository;
    @Autowired NoticeRepository noticeRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;
    @Autowired EntityManager em;

    WorkTaskAccess access = mock(WorkTaskAccess.class);
    FileStorageService storage = mock(FileStorageService.class);
    FileAccessGuard guard = mock(FileAccessGuard.class);
    NoticeAttachmentService service;
    Company company;
    Notice notice;

    @BeforeEach
    void setUp() {
        service = new NoticeAttachmentService(repository, storage, guard, access, memberRepository);
        company = companyRepository.save(Company.of("숲속", "진주", new Location(35.1, 128.0)));
        notice = noticeRepository.save(Notice.builder().title("t").content("c").authorId("a").authorName("원장")
                .company(company).build());
    }

    private NoticeAttachmentDTO img(String name) {
        return new NoticeAttachmentDTO(null, "https://s3/notices/" + name + ".png", name + ".png", 10L, "image/png", "IMAGE");
    }

    private NoticeAttachmentDTO file(String name) {
        return new NoticeAttachmentDTO(null, "https://s3/notices/" + name + ".pdf", name + ".pdf", 20L, "application/pdf", "FILE");
    }

    @Test
    @DisplayName("attachments가 있으면 통째로 바꾸고 순서를 지킨다")
    void replaceAll() {
        service.replaceIfPresent(notice.getId(), List.of(img("a"), file("b")));
        assertThat(service.of(notice.getId())).extracting("fileName").containsExactly("a.png", "b.pdf");
        service.replaceIfPresent(notice.getId(), List.of(file("c"), img("a")));
        List<NoticeAttachmentDTO> now = service.of(notice.getId());
        assertThat(now).extracting("fileName").containsExactly("c.pdf", "a.png");
        assertThat(now.get(0).getKind()).isEqualTo("FILE");
        assertThat(now.get(0).getId()).isNotNull();
    }

    @Test
    @DisplayName("attachments가 없으면(null) 그대로 두고, 빈 목록이면 모두 지운다")
    void keepOrClear() {
        service.replaceIfPresent(notice.getId(), List.of(img("a")));
        service.replaceIfPresent(notice.getId(), null);
        assertThat(service.of(notice.getId())).hasSize(1);
        service.replaceIfPresent(notice.getId(), List.of());
        assertThat(service.of(notice.getId())).isEmpty();
    }

    @Test
    @DisplayName("열한 개째는 거절하고 기존 첨부는 그대로")
    void limitTen() {
        service.replaceIfPresent(notice.getId(), List.of(img("keep")));
        List<NoticeAttachmentDTO> eleven = new java.util.ArrayList<>();
        for (int i = 0; i < 11; i++) eleven.add(img("n" + i));
        assertThatThrownBy(() -> service.replaceIfPresent(notice.getId(), eleven)).isInstanceOf(CustomException.class);
        assertThat(service.of(notice.getId())).extracting("fileName").containsExactly("keep.png");
        service.replaceIfPresent(notice.getId(), eleven.subList(0, 10));
        assertThat(service.of(notice.getId())).hasSize(10);
    }

    @Test
    @DisplayName("목록은 공지별로 한 번에 모아 온다")
    void ofAllGroups() {
        Notice second = noticeRepository.save(Notice.builder().title("t2").content("c").authorId("a")
                .authorName("원장").company(company).build());
        service.replaceIfPresent(notice.getId(), List.of(img("a")));
        service.replaceIfPresent(second.getId(), List.of(file("b"), file("c")));
        var grouped = service.ofAll(List.of(notice.getId(), second.getId()));
        assertThat(grouped.get(notice.getId())).hasSize(1);
        assertThat(grouped.get(second.getId())).hasSize(2);
    }

    @Test
    @DisplayName("올리기 권한 — 관리자는 되고, NOTICE_MANAGE 없는 직원은 403")
    void uploadPermission() {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_1", "원장", company, true));
        service.requireCanManage();

        Member plain = memberRepository.save(member("평직원", Set.of()));
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller(String.valueOf(plain.getId()), "평직원", company, false));
        assertThatThrownBy(() -> service.requireCanManage()).isInstanceOf(CustomException.class);

        Member manager = memberRepository.save(member("공지담당", Set.of("NOTICE_MANAGE")));
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller(String.valueOf(manager.getId()), "공지담당", company, false));
        service.requireCanManage();
    }

    @Test
    @DisplayName("업로드 응답 모양과 20MB·형식 제한")
    void uploadShapeAndLimits() throws Exception {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller("admin_1", "원장", company, true));
        when(storage.probeContentType(org.mockito.ArgumentMatchers.any())).thenReturn("image/png");
        when(storage.storeUpload(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq("notices")))
                .thenReturn(new FileStorageService.StoredUpload("notices/x.png", "사진.png", "image/png", 5,
                        "notices/x.png", "image/png", null));
        when(storage.getFileUrl("notices/x.png")).thenReturn("https://s3/notices/x.png");

        NoticeAttachmentDTO out = service.upload(null, new MockMultipartFile("file", "사진.png", "image/png", new byte[5]));
        assertThat(out.getKind()).isEqualTo("IMAGE");
        assertThat(out.getFileUrl()).isEqualTo("https://s3/notices/x.png");
        assertThat(out.getFileName()).isEqualTo("사진.png");

        assertThatThrownBy(() -> service.upload(null, new MockMultipartFile("file", "a.pdf", "application/pdf",
                new byte[(int) NoticeAttachmentService.MAX_FILE_BYTES + 1]))).isInstanceOf(CustomException.class);
        when(storage.probeContentType(org.mockito.ArgumentMatchers.any())).thenReturn("application/octet-stream");
        assertThatThrownBy(() -> service.upload(null, new MockMultipartFile("file", "a.exe", "application/octet-stream",
                new byte[5]))).isInstanceOf(CustomException.class);
    }

    @Test
    @DisplayName("JSON 필드 이름 — 공지 목록과 상세가 attachments를 싣는다")
    void jsonFieldNames() throws Exception {
        service.replaceIfPresent(notice.getId(), List.of(img("a")));
        NoticeDTO dto = NoticeDTO.fromEntity(notice).withAttachments(service.of(notice.getId()));
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var json = mapper.readTree(mapper.writeValueAsString(dto));
        assertThat(json.has("attachments")).isTrue();
        assertThat(json.get("attachments").get(0).fieldNames()).toIterable()
                .containsExactlyInAnyOrder("id", "fileUrl", "fileName", "fileSize", "mimeType", "kind");
        assertThat(mapper.readTree(mapper.writeValueAsString(NoticeDTO.fromEntity(notice))).get("attachments")).isEmpty();
    }

    private Member member(String name, Set<String> perms) {
        Member m = Member.builder().name(name).username(name).password("pw").email(name + "@t.test")
                .role(Member.Role.CAREGIVER).status(Member.MemberStatus.ACTIVE).company(company)
                .permissions(new java.util.HashSet<>(perms)).build();
        ReflectionTestUtils.setField(m, "createdAt", LocalDateTime.now());
        return m;
    }
}
