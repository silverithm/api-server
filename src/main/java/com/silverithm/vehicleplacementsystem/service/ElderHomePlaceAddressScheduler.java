package com.silverithm.vehicleplacementsystem.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 어르신 댁 자리 주소 채우기 — 지도로 정한 옛 자리에 주소가 없어 목록·지도에 주소가 안 보이던 것을 1분마다 조금씩 채운다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ElderHomePlaceAddressScheduler {

    private final AttendanceHomeService homeService;

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    public void fill() {
        try {
            int filled = homeService.backfillPlaceAddresses();
            if (filled > 0) {
                log.info("[어르신 댁] 자리 주소 {}곳 채움", filled);
            }
        } catch (RuntimeException e) {
            log.warn("[어르신 댁] 자리 주소 채우기 실패: {}", e.getClass().getSimpleName());
        }
    }
}
