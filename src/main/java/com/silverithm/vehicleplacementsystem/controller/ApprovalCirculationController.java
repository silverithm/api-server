package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.service.ApprovalCirculationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 공람 API (계약서 §6.1) — 보내기·현황 */
@RestController
@RequiredArgsConstructor
@Slf4j
public class ApprovalCirculationController {

    private final ApprovalCirculationService service;

    public record CirculateBody(List<ApprovalCirculationService.Target> viewers) {
    }

    @PostMapping("/api/v1/approvals/{id}/circulate")
    public ResponseEntity<Map<String, Object>> circulate(@AuthenticationPrincipal UserDetails userDetails,
                                                         @PathVariable Long id, @RequestBody CirculateBody body) {
        try {
            return ok(service.circulate(userDetails, id, body.viewers()));
        } catch (Exception e) {
            return error(e);
        }
    }

    @GetMapping("/api/v1/approvals/{id}/circulation")
    public ResponseEntity<Map<String, Object>> status(@AuthenticationPrincipal UserDetails userDetails,
                                                      @PathVariable Long id) {
        try {
            return ok(service.status(userDetails, id));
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
            log.error("[ApprovalCirculation API] 오류:", e);
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return ResponseEntity.status(status).headers(cors()).body(Map.of("error", String.valueOf(e.getMessage())));
    }

    private HttpHeaders cors() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Access-Control-Allow-Origin", "*");
        headers.add("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        headers.add("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Carev-Doc, X-Carev-Flow");
        headers.add("Cache-Control", "no-cache, no-store, must-revalidate");
        return headers;
    }
}
