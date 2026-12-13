package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.service.ApprovalEnforcementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 시행문 API (계약서 §6.3) — 시행하기·해제 (관리자) */
@RestController
@RequiredArgsConstructor
@Slf4j
public class ApprovalEnforcementController {

    private final ApprovalEnforcementService service;

    public record EnforceBody(String recipientText) {
    }

    @PostMapping("/api/v1/approvals/{id}/enforce")
    public ResponseEntity<Map<String, Object>> enforce(@AuthenticationPrincipal UserDetails userDetails,
                                                       @PathVariable Long id, @RequestBody EnforceBody body) {
        try {
            return ok(service.enforce(userDetails, id, body == null ? null : body.recipientText()));
        } catch (Exception e) {
            return error(e);
        }
    }

    @DeleteMapping("/api/v1/approvals/{id}/enforce")
    public ResponseEntity<Map<String, Object>> cancel(@AuthenticationPrincipal UserDetails userDetails,
                                                      @PathVariable Long id) {
        try {
            return ok(service.cancel(userDetails, id));
        } catch (Exception e) {
            return error(e);
        }
    }

    private ResponseEntity<Map<String, Object>> ok(Map<String, Object> body) {
        return ResponseEntity.ok().headers(cors()).body(body);
    }

    private ResponseEntity<Map<String, Object>> error(Exception e) {
        HttpStatus status;
        if (e instanceof SecurityException) {
            status = HttpStatus.FORBIDDEN;
        } else if (e instanceof IllegalArgumentException) {
            status = HttpStatus.BAD_REQUEST;
        } else if (e.getMessage() != null && e.getMessage().contains("찾을 수 없습니다")) {
            status = HttpStatus.NOT_FOUND;
        } else {
            log.error("[ApprovalEnforce API] 오류:", e);
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return ResponseEntity.status(status).headers(cors()).body(Map.of("error", String.valueOf(e.getMessage())));
    }

    private HttpHeaders cors() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Access-Control-Allow-Origin", "*");
        headers.add("Access-Control-Allow-Methods", "POST, DELETE, OPTIONS");
        headers.add("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Carev-Doc, X-Carev-Flow");
        headers.add("Cache-Control", "no-cache, no-store, must-revalidate");
        return headers;
    }
}
