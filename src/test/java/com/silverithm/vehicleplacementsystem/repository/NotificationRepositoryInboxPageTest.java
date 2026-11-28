package com.silverithm.vehicleplacementsystem.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.silverithm.vehicleplacementsystem.config.BillingKeyEncryptionConfig;
import com.silverithm.vehicleplacementsystem.config.querydsl.QuerydslConfiguration;
import com.silverithm.vehicleplacementsystem.entity.Notification;
import com.silverithm.vehicleplacementsystem.entity.Notification.NotificationType;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.TestPropertySource;

/**
 * 앱 알림함 한 쪽 — 받는 사람 여럿(관리자 원시 id + admin_ id) 중 내 것만, 새것부터, beforeId 앞만, 종류로 거르기.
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
        "spring.datasource.url=jdbc:h2:mem:notifinbox;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "logging.level.org.hibernate.SQL=WARN"
})
class NotificationRepositoryInboxPageTest {

    @Autowired
    private NotificationRepository repository;

    private Notification save(String recipient, NotificationType type, boolean isRead) {
        return repository.save(Notification.builder()
                .title("제목")
                .message("내용")
                .recipientToken("")
                .recipientUserId(recipient)
                .recipientUserName("이름")
                .type(type)
                .sent(false)
                .isRead(isRead)
                .build());
    }

    @Test
    @DisplayName("내 두 식별자 알림만 새것부터 한 쪽 — 남의 알림은 섞이지 않고 beforeId 앞부터 이어진다")
    void 한쪽씩새것부터() {
        Notification a1 = save("admin_3", NotificationType.CHAT, true);
        Notification raw = save("3", NotificationType.APPROVAL, false);
        save("12", NotificationType.CHAT, false); // 남의 것
        Notification a2 = save("admin_3", NotificationType.VACATION_SUBMITTED, false);
        Notification a3 = save("admin_3", NotificationType.CHAT, false);
        repository.flush();

        List<String> me = List.of("admin_3", "3");
        List<Notification> first = repository.findInboxPage(me, null, PageRequest.of(0, 2));
        assertThat(first).extracting(Notification::getId).containsExactly(a3.getId(), a2.getId());

        List<Notification> next = repository.findInboxPage(me, a2.getId(), PageRequest.of(0, 2));
        assertThat(next).extracting(Notification::getId).containsExactly(raw.getId(), a1.getId());

        assertThat(repository.countUnreadIn(me)).isEqualTo(3); // raw·a2·a3 (남의 것·읽은 것 빼고)
    }

    @Test
    @DisplayName("종류로 거르면 그 종류만 — 채팅 사이에 묻힌 결재·휴무도 한 쪽 안에 모인다")
    void 종류로거르기() {
        Notification approval = save("12", NotificationType.APPROVAL, false);
        for (int i = 0; i < 5; i++) {
            save("12", NotificationType.CHAT, false);
        }
        Notification vacation = save("12", NotificationType.VACATION_APPROVED, true);
        repository.flush();

        List<Notification> rows = repository.findInboxPageOfTypes(List.of("12"),
                EnumSet.of(NotificationType.APPROVAL, NotificationType.VACATION_APPROVED), null, PageRequest.of(0, 3));
        assertThat(rows).extracting(Notification::getId).containsExactly(vacation.getId(), approval.getId());
    }
}
