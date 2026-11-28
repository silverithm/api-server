package com.silverithm.vehicleplacementsystem.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.silverithm.vehicleplacementsystem.entity.Notification;
import com.silverithm.vehicleplacementsystem.entity.Notification.NotificationType;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.NotificationRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/**
 * 앱 알림함 한 쪽 받기 — 2026-11-28. 예전 앱은 알림을 통째로(관리자는 1만 건 가까이) 받았다.
 */
class MyNotificationServiceInboxTest {

    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final ChatCallerResolver callers = mock(ChatCallerResolver.class);
    private final MyNotificationService service = new MyNotificationService(repository, callers);

    private static Notification row(long id, NotificationType type) {
        Notification n = Notification.builder()
                .title("제목" + id).message("내용").recipientToken("").recipientUserId("admin_3")
                .recipientUserName("김도형").type(type).sent(true).isRead(false).actorId("12").build();
        n.setId(id);
        n.setCreatedAt(LocalDateTime.of(2026, 11, 28, 9, 0));
        return n;
    }

    private static List<Notification> rows(int count) {
        List<Notification> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(row(100 - i, NotificationType.CHAT));
        }
        return list;
    }

    @Test
    @DisplayName("관리자는 admin_ id와 원시 id 둘 다 본다 — 직원은 자기 id 하나")
    void 받는사람() {
        assertThat(MyNotificationService.recipientsOf("admin_3")).containsExactly("admin_3", "3");
        assertThat(MyNotificationService.recipientsOf("12")).containsExactly("12");
    }

    @Test
    @DisplayName("한 개 더 받아 보고 넘치면 hasMore — 응답은 요청한 크기만큼, 안 읽은 수는 서버가 센다")
    void 더있음() {
        when(callers.currentChatUserId()).thenReturn("admin_3");
        when(repository.findInboxPage(eq(List.of("admin_3", "3")), isNull(), eq(PageRequest.of(0, 31))))
                .thenReturn(rows(31));
        when(repository.countUnreadIn(List.of("admin_3", "3"))).thenReturn(7L);

        MyNotificationService.InboxPage page = service.inbox(null, null, null);

        assertThat(page.notifications()).hasSize(30);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.unreadCount()).isEqualTo(7L);
        assertThat(page.notifications().get(0).type()).isEqualTo("chat"); // 옛 응답과 같은 소문자
    }

    @Test
    @DisplayName("마지막 쪽이면 hasMore=false, 크기는 1~50으로 자른다")
    void 마지막쪽과크기() {
        when(callers.currentChatUserId()).thenReturn("12");
        when(repository.findInboxPage(any(), eq(55L), any(Pageable.class))).thenReturn(rows(3));

        MyNotificationService.InboxPage page = service.inbox("all", 55L, 500);

        assertThat(page.hasMore()).isFalse();
        assertThat(page.notifications()).hasSize(3);
        verify(repository).findInboxPage(List.of("12"), 55L, PageRequest.of(0, 51));
    }

    @Test
    @DisplayName("종류 칩 — 휴무는 네 종류, 공지는 회의록까지, 업무는 일정(GENERAL)까지")
    void 종류칩() {
        when(callers.currentChatUserId()).thenReturn("12");
        when(repository.findInboxPageOfTypes(any(), anyCollection(), any(), any(Pageable.class))).thenReturn(List.of());

        service.inbox("vacation", null, 10);
        verify(repository).findInboxPageOfTypes(List.of("12"), EnumSet.of(NotificationType.VACATION_APPROVED,
                NotificationType.VACATION_REJECTED, NotificationType.VACATION_SUBMITTED,
                NotificationType.VACATION_REMINDER), null, PageRequest.of(0, 11));

        service.inbox(" Notice ", null, 10);
        verify(repository).findInboxPageOfTypes(List.of("12"),
                EnumSet.of(NotificationType.NOTICE, NotificationType.MEETING_MINUTES), null, PageRequest.of(0, 11));

        service.inbox("work", null, 10);
        verify(repository).findInboxPageOfTypes(List.of("12"),
                EnumSet.of(NotificationType.WORK_TASK, NotificationType.GENERAL), null, PageRequest.of(0, 11));
    }

    @Test
    @DisplayName("로그인 없이 부르면 거절 — 남의 알림을 id로 읽는 길이 없다")
    void 로그인필요() {
        when(callers.currentChatUserId()).thenReturn(null);
        assertThatThrownBy(() -> service.inbox(null, null, null)).isInstanceOf(CustomException.class);
        verify(repository, never()).findInboxPage(any(), any(), any());
    }

    @Test
    @DisplayName("JSON 이름은 옛 응답과 같다 — isRead·createdAt·relatedEntityType, 그리고 actorId")
    void JSON이름() throws Exception {
        MyNotificationService.InboxItem item = new MyNotificationService.InboxItem(5L, "t", "m", "chat", 9L,
                "chat_room", LocalDateTime.of(2026, 11, 28, 9, 0), true, "12");
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String json = mapper.writeValueAsString(item);
        assertThat(json).contains("\"isRead\":true").contains("\"actorId\":\"12\"")
                .contains("\"relatedEntityType\":\"chat_room\"").contains("\"createdAt\":\"2026-11-28T09:00:00\"")
                .doesNotContain("\"read\"");
    }
}
