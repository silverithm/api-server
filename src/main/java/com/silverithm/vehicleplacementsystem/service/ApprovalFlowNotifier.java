package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.FCMNotificationRequestDTO;
import com.silverithm.vehicleplacementsystem.entity.AppUser;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 결재 흐름 알림 보내기 — 사람(관리자/직원)을 찾아 알림함에 남기고 기기가 있으면 푸시한다.
 * 실패해도 본 트랜잭션에는 영향이 없다(호출한 쪽으로 예외를 올리지 않는다).
 * 알림 종류(type)는 서버·웹·앱이 같이 안다: approval_reminder | approval_delegation | approval_circulation.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ApprovalFlowNotifier {

    private final NotificationService notificationService;
    private final MemberRepository memberRepository;
    private final UserRepository userRepository;

    public void send(ApprovalStep.ApproverType type, Long refId, String name, String title, String message,
                     String notiType, Long relatedId, String relatedType, Map<String, String> data) {
        try {
            String token = null;
            String recipientUserId = null;
            if (type == ApprovalStep.ApproverType.ADMIN) {
                AppUser u = userRepository.findById(refId).orElse(null);
                if (u != null) {
                    token = u.getFcmToken();
                    recipientUserId = ChatService.toAdminChatUserId(u.getId());
                }
            } else {
                Member m = memberRepository.findById(refId).orElse(null);
                if (m != null) {
                    token = m.getFcmToken();
                    recipientUserId = String.valueOf(m.getId());
                }
            }
            if (recipientUserId == null) {
                return;
            }
            notificationService.sendAndSaveNotification(FCMNotificationRequestDTO.builder()
                    .recipientToken(token == null ? "" : token)
                    .title(title)
                    .message(message)
                    .recipientUserId(recipientUserId)
                    .recipientUserName(name)
                    .type(notiType)
                    .relatedEntityId(relatedId)
                    .relatedEntityType(relatedType)
                    .data(data)
                    .build());
        } catch (Exception e) {
            log.error("[ApprovalFlow] 알림 전송 실패: type={}, ref={}, {}", notiType, refId, e.getMessage());
        }
    }
}
