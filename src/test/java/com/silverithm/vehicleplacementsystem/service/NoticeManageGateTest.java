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
import com.silverithm.vehicleplacementsystem.dto.CreateNoticeRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.UpdateNoticeRequestDTO;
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
        "spring.datasource.url=jdbc:h2:mem:noticegate;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.properties.hibernate.show_sql=false",
        "logging.level.org.hibernate.SQL=WARN"
})
class NoticeManageGateTest {

    @Autowired NoticeAttachmentRepository attachmentRepository;
    @Autowired NoticeRepository noticeRepository;
    @Autowired CompanyRepository companyRepository;
    @Autowired MemberRepository memberRepository;

    WorkTaskAccess access = mock(WorkTaskAccess.class);
    ResourceScopeGuard guard = mock(ResourceScopeGuard.class);
    NoticeService service;
    Company mine;
    Company other;
    Notice notice;

    @BeforeEach
    void setUp() {
        NoticeAttachmentService attachments = new NoticeAttachmentService(attachmentRepository,
                mock(FileStorageService.class), mock(FileAccessGuard.class), access, memberRepository);
        service = new NoticeService(noticeRepository, mock(NoticeCommentRepository.class),
                mock(NoticeReaderRepository.class), companyRepository, memberRepository,
                mock(ProfilePhotoLookup.class), mock(NotificationService.class), guard, attachments);
        mine = companyRepository.save(Company.of("숲속", "진주", new Location(35.1, 128.0)));
        other = companyRepository.save(Company.of("다른곳", "서울", new Location(37.5, 127.0)));
        notice = noticeRepository.save(Notice.builder().title("t").content("c").authorId("a").authorName("원장")
                .company(mine).build());
        // 기관 경계는 가드가 지킨다 — 호출자 기관(mine)과 다르면 403
        org.mockito.Mockito.doAnswer(inv -> {
            Company c = inv.getArgument(0);
            if (c == null || !c.getId().equals(mine.getId())) {
                throw new CustomException("권한 없음", org.springframework.http.HttpStatus.FORBIDDEN);
            }
            return null;
        }).when(guard).requireSameCompany(org.mockito.ArgumentMatchers.any(Company.class));
    }

    private void as(String personId, boolean admin) {
        when(access.requireCaller()).thenReturn(new WorkTaskAccess.Caller(personId, "누군가", mine, admin));
    }

    private Member member(Set<String> perms) {
        Member m = Member.builder().name("직원").username("u" + System.nanoTime()).password("pw").email("a@t.test")
                .role(Member.Role.CAREGIVER).status(Member.MemberStatus.ACTIVE).company(mine)
                .permissions(new java.util.HashSet<>(perms)).build();
        ReflectionTestUtils.setField(m, "createdAt", LocalDateTime.now());
        return memberRepository.save(m);
    }

    private CreateNoticeRequestDTO create() {
        return CreateNoticeRequestDTO.builder().title("새 공지").content("내용").sendPushNotification(false).build();
    }

    private void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(CustomException.class,
                e -> assertThat(e.getHttpStatus().value()).isEqualTo(403));
    }

    @Test
    @DisplayName("관리자는 등록·수정·삭제할 수 있다")
    void adminAllowed() {
        as("admin_1", true);
        assertThat(service.createNotice(mine.getId(), "a", "원장", create()).getTitle()).isEqualTo("새 공지");
        service.updateNotice(notice.getId(), UpdateNoticeRequestDTO.builder().title("고침").build());
        service.deleteNotice(notice.getId());
        assertThat(noticeRepository.findById(notice.getId())).isEmpty();
    }

    @Test
    @DisplayName("NOTICE_MANAGE를 받은 직원은 같은 일을 할 수 있다")
    void delegatedManagerAllowed() {
        Member manager = member(Set.of("NOTICE_MANAGE"));
        as(String.valueOf(manager.getId()), false);
        service.createNotice(mine.getId(), "a", "직원", create());
        service.updateNotice(notice.getId(), UpdateNoticeRequestDTO.builder().isPinned(true).build());
        service.deleteNotice(notice.getId());
    }

    @Test
    @DisplayName("권한 없는 직원은 등록·수정·삭제가 403 — 공지는 그대로")
    void plainMemberForbidden() {
        Member plain = member(Set.of("SCHEDULE_MANAGE"));
        as(String.valueOf(plain.getId()), false);
        assertForbidden(() -> service.createNotice(mine.getId(), "a", "직원", create()));
        assertForbidden(() -> service.updateNotice(notice.getId(), UpdateNoticeRequestDTO.builder().title("x").build()));
        assertForbidden(() -> service.deleteNotice(notice.getId()));
        assertThat(noticeRepository.findById(notice.getId()).orElseThrow().getTitle()).isEqualTo("t");
        assertThat(noticeRepository.count()).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 기관 — 관리자여도 남의 기관에 등록하거나 남의 공지를 고치고 지울 수 없다")
    void otherCompanyForbidden() {
        as("admin_1", true);
        assertForbidden(() -> service.createNotice(other.getId(), "a", "원장", create()));
        Notice foreign = noticeRepository.save(Notice.builder().title("f").content("c").authorId("a")
                .authorName("x").company(other).build());
        assertForbidden(() -> service.updateNotice(foreign.getId(), UpdateNoticeRequestDTO.builder().title("x").build()));
        assertForbidden(() -> service.deleteNotice(foreign.getId()));
        assertThat(noticeRepository.findById(foreign.getId())).isPresent();
    }

    @Test
    @DisplayName("읽기는 권한 없는 직원도 된다 — 목록·상세·게시된 공지·조회수")
    void readsStayOpen() {
        Member plain = member(Set.of());
        as(String.valueOf(plain.getId()), false);
        assertThat(service.getPublishedNotices(mine.getId())).isEmpty(); // 초안만 있다 — 예외 없이 읽힌다
        assertThat(service.getNotices(mine.getId(), null, null, null, null, null)).hasSize(1);
        assertThat(service.getNotice(notice.getId()).getId()).isEqualTo(notice.getId());
        service.incrementViewCount(notice.getId());
    }
}
