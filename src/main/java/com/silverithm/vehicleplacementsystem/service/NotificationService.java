package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.FCMNotificationRequestDTO;
import com.silverithm.vehicleplacementsystem.dto.NotificationDTO;
import com.silverithm.vehicleplacementsystem.entity.Notification;
import com.silverithm.vehicleplacementsystem.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {
    
    private final NotificationRepository notificationRepository;
    private final FCMService fcmService;
    private final ChatCallerResolver chatCallerResolver;

    /**
     * 알림을 일으킨 사람 — 보내는 쪽이 정했으면 그 값(빈 문자열이면 없음), 안 정했으면 이 요청을 보낸 로그인 사용자.
     * 결재 상신·승인, 휴무 신청·승인, 공지·회의록·일정 등록, 업무 배정은 모두 그 일을 한 사람이 요청을 보낸다.
     * 리마인더(스케줄러)는 로그인 사용자가 없어 비어 있다. 웹 알림 카드는 이 사람의 사진을 붙인다(2026-11-18).
     */
    private String actorOf(String requested) {
        if (requested != null) {
            return requested.isBlank() ? null : requested.trim();
        }
        try {
            return chatCallerResolver.currentChatUserId();
        } catch (Exception e) {
            // 사진을 못 붙일 뿐이다 — 알림은 그대로 남긴다
            log.debug("[Notification Service] 알림 보낸 사람을 정하지 못함: {}", e.getMessage());
            return null;
        }
    }

    /** 푸시 data에도 보낸 사람을 싣는다 — 앱 알림 카드가 사진을 붙일 수 있게. 받은 Map은 고치지 않는다 */
    static Map<String, String> withActor(Map<String, String> data, String actorId) {
        if (actorId == null) {
            return data;
        }
        Map<String, String> copy = data == null ? new HashMap<>() : new HashMap<>(data);
        copy.putIfAbsent("actorId", actorId);
        return copy;
    }
    
    // REQUIRES_NEW: 알림 저장/전송 실패가 호출한 쪽의 본 트랜잭션(결재 생성 등)을
    // rollback-only로 오염시키지 않도록 독립 트랜잭션에서 실행한다
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public NotificationDTO sendAndSaveNotification(FCMNotificationRequestDTO requestDTO) {
        log.info("[Notification Service] 알림 전송 및 저장: {}", requestDTO.getTitle());
        
        // 알림 엔티티 생성
        Notification notification = Notification.builder()
                .title(requestDTO.getTitle())
                .message(requestDTO.getMessage())
                .recipientToken(requestDTO.getRecipientToken() == null ? "" : requestDTO.getRecipientToken())
                .recipientUserId(requestDTO.getRecipientUserId())
                .recipientUserName(requestDTO.getRecipientUserName())
                .type(parseNotificationType(requestDTO.getType()))
                .relatedEntityId(requestDTO.getRelatedEntityId())
                .relatedEntityType(requestDTO.getRelatedEntityType())
                .subType(requestDTO.getSubType())
                .actorId(actorOf(requestDTO.getActorId()))
                .sent(false)
                .build();
        
        // 데이터베이스에 저장
        Notification saved = notificationRepository.save(notification);

        // 기기가 없는 사람(앱을 안 쓰는 관리자·직원)도 웹 알림함에서는 봐야 한다 — 알림함에만 남기고 푸시는 건너뛴다.
        // 예전에는 보내는 쪽마다 토큰이 없으면 이 메서드를 부르지도 않아, 같은 일인데 누구는 웹에 뜨고 누구는 안 떴다
        // (2026-10-22 원장 "알림이 중구난방 — 언제는 뜨고 언제는 안 뜬다").
        if (requestDTO.getRecipientToken() == null || requestDTO.getRecipientToken().isBlank()) {
            log.debug("[Notification Service] 기기 없음 — 알림함에만 남김: ID={}", saved.getId());
            return NotificationDTO.fromEntity(saved);
        }

        // FCM 전송 시도
        try {
            String fcmMessageId = fcmService.sendNotification(
                    requestDTO.getRecipientToken(),
                    requestDTO.getTitle(),
                    requestDTO.getMessage(),
                    withActor(requestDTO.getData(), saved.getActorId())
            );
            
            // 전송 성공 시 업데이트
            saved.setSent(true);
            saved.setSentAt(LocalDateTime.now());
            saved.setFcmMessageId(fcmMessageId);
            saved = notificationRepository.save(saved);
            
            log.info("[Notification Service] 알림 전송 성공: ID={}, FCM ID={}", saved.getId(), fcmMessageId);
            
        } catch (Exception e) {
            log.error("[Notification Service] FCM 전송 실패: ID={}, 오류={}", saved.getId(), e.getMessage());
            
            // 전송 실패 시 오류 메시지 저장
            saved.setSent(false);
            saved.setErrorMessage(e.getMessage());
            saved = notificationRepository.save(saved);
        }
        
        return NotificationDTO.fromEntity(saved);
    }
    
    @Transactional
    public NotificationDTO saveNotification(
            String title, 
            String message, 
            String recipientToken,
            String recipientUserId,
            String recipientUserName,
            Notification.NotificationType type,
            Long relatedEntityId,
            String relatedEntityType) {
        
        Notification notification = Notification.builder()
                .title(title)
                .message(message)
                .recipientToken(recipientToken)
                .recipientUserId(recipientUserId)
                .recipientUserName(recipientUserName)
                .type(type)
                .relatedEntityId(relatedEntityId)
                .relatedEntityType(relatedEntityType)
                .actorId(actorOf(null))
                .sent(false)
                .build();
        
        Notification saved = notificationRepository.save(notification);
        
        log.info("[Notification Service] 알림 저장 완료: ID={}, 제목={}", saved.getId(), title);
        
        return NotificationDTO.fromEntity(saved);
    }
    
    public List<NotificationDTO> getNotificationsByUserId(String userId) {
        log.info("[Notification Service] 사용자 알림 조회: userId={}", userId);
        
        List<Notification> notifications = notificationRepository.findByRecipientUserIdOrderByCreatedAtDesc(userId);
        
        return notifications.stream()
                .map(NotificationDTO::fromEntity)
                .collect(Collectors.toList());
    }
    
    public List<NotificationDTO> getNotificationsByUserName(String userName) {
        log.info("[Notification Service] 사용자 알림 조회: userName={}", userName);
        
        List<Notification> notifications = notificationRepository.findByRecipientUserNameOrderByCreatedAtDesc(userName);
        
        return notifications.stream()
                .map(NotificationDTO::fromEntity)
                .collect(Collectors.toList());
    }
    
    public List<NotificationDTO> getNotificationsByType(Notification.NotificationType type) {
        log.info("[Notification Service] 타입별 알림 조회: type={}", type);
        
        List<Notification> notifications = notificationRepository.findByTypeOrderByCreatedAtDesc(type);
        
        return notifications.stream()
                .map(NotificationDTO::fromEntity)
                .collect(Collectors.toList());
    }
    
    public List<NotificationDTO> getFailedNotifications() {
        log.info("[Notification Service] 전송 실패 알림 조회");
        
        List<Notification> notifications = notificationRepository.findBySentFalse();
        
        return notifications.stream()
                .map(NotificationDTO::fromEntity)
                .collect(Collectors.toList());
    }
    
    @Transactional
    public void retryFailedNotifications() {
        log.info("[Notification Service] 실패한 알림 재전송 시작");
        
        List<Notification> failedNotifications = notificationRepository.findBySentFalse();
        
        for (Notification notification : failedNotifications) {
            // 기기가 없어 알림함에만 남긴 줄은 실패가 아니다 — 다시 보낼 곳이 없다
            if (notification.getRecipientToken() == null || notification.getRecipientToken().isBlank()) {
                continue;
            }
            try {
                String fcmMessageId = fcmService.sendNotification(
                        notification.getRecipientToken(),
                        notification.getTitle(),
                        notification.getMessage()
                );
                
                notification.setSent(true);
                notification.setSentAt(LocalDateTime.now());
                notification.setFcmMessageId(fcmMessageId);
                notification.setErrorMessage(null);
                notificationRepository.save(notification);
                
                log.info("[Notification Service] 재전송 성공: ID={}", notification.getId());
                
            } catch (Exception e) {
                log.error("[Notification Service] 재전송 실패: ID={}, 오류={}", 
                        notification.getId(), e.getMessage());
                
                notification.setErrorMessage(e.getMessage());
                notificationRepository.save(notification);
            }
        }
        
        log.info("[Notification Service] 실패한 알림 재전송 완료");
    }
    
    @Transactional
    public NotificationDTO markAsRead(Long notificationId) {
        log.info("[Notification Service] 알림 읽음 처리: ID={}", notificationId);

        Notification notification = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new IllegalArgumentException("알림을 찾을 수 없습니다: " + notificationId));

        notification.setIsRead(true);
        notification.setReadAt(LocalDateTime.now());
        Notification saved = notificationRepository.save(notification);

        return NotificationDTO.fromEntity(saved);
    }

    /**
     * 채팅방을 읽었을 때 관련 알림(bell)도 같이 읽음 처리한다.
     * recipientUserId는 채팅 사용자 식별자 규약(관리자 admin_<id>, 멤버는 원시 id)을 그대로 따라야
     * 호출자가 넘긴 userId와 매칭된다 — sendMessageNotification이 저장할 때 쓰는 값과 동일해야 한다.
     */
    @Transactional
    public int markReadByRelatedEntity(String recipientUserId, Long relatedEntityId, String relatedEntityType) {
        int updated = notificationRepository.markReadByRelatedEntity(
                recipientUserId, relatedEntityId, relatedEntityType, LocalDateTime.now());

        log.info("[Notification Service] 관련 엔티티 알림 읽음 처리: recipientUserId={}, relatedEntityId={}, relatedEntityType={}, updated={}",
                recipientUserId, relatedEntityId, relatedEntityType, updated);

        return updated;
    }

    @Transactional
    public void markAllAsRead(String userId) {
        log.info("[Notification Service] 전체 알림 읽음 처리: userId={}", userId);

        List<Notification> unreadNotifications = notificationRepository
                .findByRecipientUserIdAndIsReadFalseOrderByCreatedAtDesc(userId);

        LocalDateTime now = LocalDateTime.now();
        for (Notification notification : unreadNotifications) {
            notification.setIsRead(true);
            notification.setReadAt(now);
        }
        notificationRepository.saveAll(unreadNotifications);

        log.info("[Notification Service] {}개 알림 읽음 처리 완료", unreadNotifications.size());
    }

    // 휴가 관련 알림 전송 헬퍼 메서드들
    public NotificationDTO sendVacationApprovedNotification(
            String recipientToken, 
            String recipientUserId, 
            String recipientUserName, 
            String vacationDate,
            Long vacationId) {
        
        FCMNotificationRequestDTO request = FCMNotificationRequestDTO.builder()
                .recipientToken(recipientToken)
                .title("휴가 승인 알림")
                .message(vacationDate + " 휴가 신청이 승인되었습니다.")
                .recipientUserId(recipientUserId)
                .recipientUserName(recipientUserName)
                .type("vacation_approved")
                .relatedEntityId(vacationId)
                .relatedEntityType("vacation_request")
                .data(Map.of(
                        "type", "vacation_approved",
                        "vacationId", String.valueOf(vacationId),
                        "vacationDate", vacationDate
                ))
                .build();
        
        return sendAndSaveNotification(request);
    }
    
    public NotificationDTO sendVacationRejectedNotification(
            String recipientToken, 
            String recipientUserId, 
            String recipientUserName, 
            String vacationDate,
            Long vacationId) {
        
        FCMNotificationRequestDTO request = FCMNotificationRequestDTO.builder()
                .recipientToken(recipientToken)
                .title("휴가 거부 알림")
                .message(vacationDate + " 휴가 신청이 거부되었습니다.")
                .recipientUserId(recipientUserId)
                .recipientUserName(recipientUserName)
                .type("vacation_rejected")
                .relatedEntityId(vacationId)
                .relatedEntityType("vacation_request")
                .data(Map.of(
                        "type", "vacation_rejected",
                        "vacationId", String.valueOf(vacationId),
                        "vacationDate", vacationDate
                ))
                .build();
        
        return sendAndSaveNotification(request);
    }
    
    /**
     * @param applicantChatId 신청한 직원의 채팅 식별자("12"). 시설장이 직원 대신 넣은 신청도 카드에는 신청자 사진이
     *                        붙어야 해서 로그인 사용자를 쓰지 않는다. 직원 번호가 아니면 "" — 남의 얼굴보다 아이콘이 낫다.
     */
    public NotificationDTO sendVacationSubmittedNotification(
            String recipientToken,
            String recipientUserId,
            String recipientUserName,
            String submitterName,
            String vacationDate,
            Long vacationId,
            String applicantChatId) {

        FCMNotificationRequestDTO request = FCMNotificationRequestDTO.builder()
                .recipientToken(recipientToken)
                .title("새 휴가 신청")
                .message(submitterName + "님이 " + vacationDate + " 휴가를 신청했습니다.")
                .recipientUserId(recipientUserId)
                .recipientUserName(recipientUserName)
                .type("vacation_submitted")
                .relatedEntityId(vacationId)
                .relatedEntityType("vacation_request")
                .actorId(applicantChatId == null ? "" : applicantChatId)
                .data(Map.of(
                        "type", "vacation_submitted",
                        "vacationId", String.valueOf(vacationId),
                        "vacationDate", vacationDate,
                        "submitterName", submitterName
                ))
                .build();
        
        return sendAndSaveNotification(request);
    }
    
    /**
     * 매일 도는 리마인더가 오늘 것을 보내기 전에 지난 날 것(같은 종류, [before] 이전에 만든 안읽은 것)을 읽음 처리한다.
     *
     * 리마인더는 그날에만 의미가 있다 — 어제 아침 카드가 안 닫힌 채 오늘 것과 함께 쌓이면 원장이 "어느 게 지금 것이냐"를 가려야 한다.
     * REQUIRES_NEW: 호출하는 스케줄러가 @Transactional(readOnly = true)라서 그 트랜잭션에 합류하면
     * 벌크 UPDATE가 읽기 전용에 막히거나 반영되지 않을 수 있다. 독립 트랜잭션으로 확실히 커밋한다.
     *
     * @return 읽음으로 바꾼 건수
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int retireStaleReminders(String relatedEntityType, LocalDateTime before) {
        int retired = notificationRepository.markReadByRelatedEntityTypeCreatedBefore(
                relatedEntityType, before, LocalDateTime.now());
        log.info("[Notification Service] 지난 리마인더 정리: type={}, {}건", relatedEntityType, retired);
        return retired;
    }

    private Notification.NotificationType parseNotificationType(String type) {
        if (type == null) {
            return Notification.NotificationType.GENERAL;
        }
        
        try {
            return Notification.NotificationType.valueOf(type.toUpperCase());
        } catch (IllegalArgumentException e) {
            log.warn("[Notification Service] 알 수 없는 알림 타입: {}", type);
            return Notification.NotificationType.GENERAL;
        }
    }
} 