package com.silverithm.vehicleplacementsystem.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.silverithm.vehicleplacementsystem.entity.Notification;
import com.silverithm.vehicleplacementsystem.entity.Notification.NotificationType;
import com.silverithm.vehicleplacementsystem.exception.CustomException;
import com.silverithm.vehicleplacementsystem.repository.NotificationRepository;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 알림함 — 웹이 "확인할 때까지 떠 있는 알림"을 띄우는 데 쓴다(2026-10-22 원장 요청).
 *
 * <p>받는 사람은 토큰으로 정한다(채팅 식별자 — 직원 "12", 관리자 "admin_3"). 경로에 사람 id를 받는
 * 옛 알림 API와 달리 남의 알림을 읽거나 확인할 수 없다.
 * 채팅도 함께 내려준다 — 원장 요청(2026-10-22)대로 채팅·근무조정·일정·결재·업무진행도를 모두 같은 카드로 띄운다.
 * 웹이 방마다 하나로 묶고, 방을 읽으면 채팅 쪽이 그 방 알림을 읽음으로 바꾼다.
 */
@Service
@RequiredArgsConstructor
public class MyNotificationService {

    static final int DEFAULT_DAYS = 3;
    static final int MAX_DAYS = 14;
    /** 채팅이 섞이면 한 방에서 수십 건이 올 수 있다 — 웹이 방마다 묶으므로 넉넉히 */
    static final int LIMIT = 100;

    /** 앱 알림함 한 쪽 크기 — 기본 30, 많아야 50 */
    static final int INBOX_DEFAULT_SIZE = 30;
    static final int INBOX_MAX_SIZE = 50;

    /**
     * 앱 알림함 종류 칩 → 알림 종류. 없는 칩 이름이나 'all'은 전부.
     * 일정 알림은 type이 GENERAL이라 업무와 한 칩(업무·일정)으로 묶는다.
     */
    static final Map<String, Set<NotificationType>> INBOX_KINDS = Map.of(
            "approval", EnumSet.of(NotificationType.APPROVAL),
            "vacation", EnumSet.of(NotificationType.VACATION_APPROVED, NotificationType.VACATION_REJECTED,
                    NotificationType.VACATION_SUBMITTED, NotificationType.VACATION_REMINDER),
            "chat", EnumSet.of(NotificationType.CHAT),
            "notice", EnumSet.of(NotificationType.NOTICE, NotificationType.MEETING_MINUTES),
            "work", EnumSet.of(NotificationType.WORK_TASK, NotificationType.GENERAL));

    private final NotificationRepository notifications;
    private final ChatCallerResolver chatCallerResolver;

    /** actorId — 알림을 일으킨 사람(채팅 식별자 "12" / "admin_3"). 웹 카드가 그 사람 사진을 붙인다. 없으면 null */
    public record View(Long id, String title, String message, String type, Long relatedEntityId,
                       String relatedEntityType, LocalDateTime createdAt, String actorId) {
    }

    /** 확인 안 한 알림(최근 [days]일, 새것부터, 최대 100건) */
    @Transactional(readOnly = true)
    public List<View> unread(Integer days) {
        String me = requireMe();
        int window = days == null ? DEFAULT_DAYS : Math.max(1, Math.min(MAX_DAYS, days));
        LocalDateTime since = LocalDateTime.now().minusDays(window);
        return notifications.findByRecipientUserIdAndIsReadFalseOrderByCreatedAtDesc(me).stream()
                .filter(n -> n.getCreatedAt() != null && !n.getCreatedAt().isBefore(since))
                .limit(LIMIT)
                .map(MyNotificationService::toView)
                .toList();
    }

    /**
     * 앱 알림함 한 줄 — 옛 /user/{id} 응답(NotificationDTO)과 같은 이름·같은 소문자 type이라 앱이 그대로 읽는다.
     * actorId가 더 붙는다(알림을 일으킨 사람 얼굴).
     */
    public record InboxItem(Long id, String title, String message, String type, Long relatedEntityId,
                            String relatedEntityType, LocalDateTime createdAt,
                            @JsonProperty("isRead") boolean isRead, String actorId) {
    }

    /** hasMore — 더 앞 알림이 있다(마지막 id를 beforeId로 다시 부른다). unreadCount — 종류와 상관없이 안 읽은 전체(종 배지) */
    public record InboxPage(List<InboxItem> notifications, boolean hasMore, long unreadCount) {
    }

    /**
     * 앱 알림함 — 새것부터 한 쪽씩, 종류 칩으로 거른다(2026-11-28).
     *
     * <p>예전 앱은 /user/{id}로 그 사람 알림을 통째로 받았다. 관리자는 1만 건 가까이(9할이 채팅)를
     * 앱을 켤 때·돌아올 때·앱을 보는 중 푸시가 올 때마다 다시 받았다. 받는 사람은 토큰으로 정하고,
     * 관리자는 앱이 예전부터 함께 보던 원시 id(공지·회의록·결재 결과 등이 그쪽으로 저장된다)도 함께 본다.
     */
    @Transactional(readOnly = true)
    public InboxPage inbox(String kind, Long beforeId, Integer size) {
        List<String> recipients = recipientsOf(requireMe());
        int limit = size == null ? INBOX_DEFAULT_SIZE : Math.max(1, Math.min(INBOX_MAX_SIZE, size));
        Set<NotificationType> types = kind == null ? null : INBOX_KINDS.get(kind.trim().toLowerCase());
        PageRequest page = PageRequest.of(0, limit + 1);
        List<Notification> rows = types == null
                ? notifications.findInboxPage(recipients, beforeId, page)
                : notifications.findInboxPageOfTypes(recipients, types, beforeId, page);
        boolean hasMore = rows.size() > limit;
        List<InboxItem> items = rows.stream().limit(limit).map(MyNotificationService::toInboxItem).toList();
        return new InboxPage(items, hasMore, notifications.countUnreadIn(recipients));
    }

    /** 관리자(admin_3)는 원시 id(3)로 저장된 알림도 그 사람 것이다 — 앱이 예전부터 둘 다 조회했다 */
    static List<String> recipientsOf(String chatUserId) {
        if (ChatService.isAdminChatUserId(chatUserId)) {
            return List.of(chatUserId, chatUserId.substring(ChatService.ADMIN_ID_PREFIX.length()));
        }
        return List.of(chatUserId);
    }

    /** 확인 — 내 알림만 읽음으로 한다. 남의 것이나 없는 id는 조용히 건너뛴다. @return 읽음으로 바꾼 건수 */
    @Transactional
    public int markRead(Collection<Long> ids) {
        String me = requireMe();
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        int changed = 0;
        for (Notification n : notifications.findAllById(ids.stream().limit(LIMIT * 2).toList())) {
            if (me.equals(n.getRecipientUserId()) && !Boolean.TRUE.equals(n.getIsRead())) {
                n.setIsRead(true);
                n.setReadAt(now);
                changed++;
            }
        }
        return changed;
    }

    private String requireMe() {
        String me = chatCallerResolver.currentChatUserId();
        if (me == null) {
            throw new CustomException("로그인이 필요합니다", HttpStatus.UNAUTHORIZED);
        }
        return me;
    }

    private static InboxItem toInboxItem(Notification n) {
        return new InboxItem(n.getId(), n.getTitle(), n.getMessage(),
                n.getType() == null ? "general" : n.getType().name().toLowerCase(),
                n.getRelatedEntityId(), n.getRelatedEntityType(), n.getCreatedAt(),
                Boolean.TRUE.equals(n.getIsRead()), n.getActorId());
    }

    private static View toView(Notification n) {
        return new View(n.getId(), n.getTitle(), n.getMessage(), n.getType() == null ? null : n.getType().name(),
                n.getRelatedEntityId(), n.getRelatedEntityType(), n.getCreatedAt(), n.getActorId());
    }
}
