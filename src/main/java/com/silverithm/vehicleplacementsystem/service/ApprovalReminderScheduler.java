package com.silverithm.vehicleplacementsystem.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 미결재 알림 — 평일 09~18시 매시 10분(서울). 켠 기관이 없으면 DB 조회 한 번으로 끝난다 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ApprovalReminderScheduler {

    private final ApprovalReminderService service;

    @Scheduled(cron = "0 10 9-18 * * MON-FRI", zone = "Asia/Seoul")
    public void run() {
        try {
            int sent = service.remindAll(LocalDateTime.now());
            if (sent > 0) {
                log.info("[ApprovalReminder] 미결재 알림 {}건 전송", sent);
            }
        } catch (Exception e) {
            log.error("[ApprovalReminder] 실행 실패", e);
        }
    }
}
