package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.dto.FCMNotificationRequestDTO;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.Member;
import com.silverithm.vehicleplacementsystem.repository.MemberRepository;
import com.silverithm.vehicleplacementsystem.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ApprovalFlowNotifierTest {

    FCMNotificationRequestDTO 보낸다(String notiType) {
        NotificationService ns = mock(NotificationService.class);
        MemberRepository mr = mock(MemberRepository.class);
        Member m = mock(Member.class);
        when(m.getId()).thenReturn(5L);
        when(m.getFcmToken()).thenReturn("tok");
        when(mr.findById(5L)).thenReturn(Optional.of(m));
        new ApprovalFlowNotifier(ns, mr, mock(UserRepository.class)).send(ApprovalStep.ApproverType.MEMBER, 5L, "수나",
                "제목", "내용", notiType, 7L, "approval_request", Map.of("type", notiType, "requestId", "7"));
        ArgumentCaptor<FCMNotificationRequestDTO> c = ArgumentCaptor.forClass(FCMNotificationRequestDTO.class);
        verify(ns).sendAndSaveNotification(c.capture());
        return c.getValue();
    }

    @Test
    @DisplayName("미결재·공람 알림은 옛 앱이 열 수 있게 type 을 approval 로 보내고 새 종류는 subType 에 담는다")
    void 옛_앱_호환() {
        for (String t : new String[]{"approval_reminder", "approval_circulation"}) {
            FCMNotificationRequestDTO r = 보낸다(t);
            assertThat(r.getType()).isEqualTo("approval");
            assertThat(r.getSubType()).isEqualTo(t);
            assertThat(r.getData()).containsEntry("type", "approval").containsEntry("subType", t)
                    .containsEntry("requestId", "7");
        }
        FCMNotificationRequestDTO d = 보낸다("approval_delegation");
        assertThat(d.getType()).isEqualTo("approval_delegation");
        assertThat(d.getData()).containsEntry("subType", "approval_delegation");
    }
}
