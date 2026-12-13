package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.service.ApprovalSettingsService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 결재 기관 설정. 읽기는 기관 관리자·직원 모두, 수정은 관리자만이며
 * docEnabled(문서형 켜기)는 이 API로 바꿀 수 없다 — 운영자가 DB에서만 켠다.
 */
@RestController
@RequestMapping("/api/v1/approval-settings")
@RequiredArgsConstructor
@Slf4j
public class ApprovalSettingsController {

    private final ApprovalSettingsService settingsService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> get(@AuthenticationPrincipal UserDetails userDetails) {
        try {
            return ResponseEntity.ok(settingsService.get(userDetails));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[ApprovalSettings API] 조회 오류:", e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "결재 설정 조회 중 오류가 발생했습니다: " + e.getMessage()));
        }
    }

    @PutMapping
    public ResponseEntity<Map<String, Object>> update(@AuthenticationPrincipal UserDetails userDetails,
                                                      @RequestBody Map<String, Object> body) {
        try {
            return ResponseEntity.ok(settingsService.update(userDetails, body));
        } catch (SecurityException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[ApprovalSettings API] 수정 오류:", e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "결재 설정 수정 중 오류가 발생했습니다: " + e.getMessage()));
        }
    }
}
