package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.service.ApprovalDelegationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Map;

/** 위임전결·대결 API (계약서 §2.3) — 만들기·보기·철회 */
@RestController
@RequestMapping("/api/v1/approval-delegations")
@RequiredArgsConstructor
@Slf4j
public class ApprovalDelegationController {

    private final ApprovalDelegationService service;

    public record CreateBody(String toType, Long toId,
                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime startAt,
                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime endAt,
                             String scope, Long templateId, String reason, String fromType, Long fromId) {
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@AuthenticationPrincipal UserDetails userDetails,
                                                      @RequestBody CreateBody body) {
        try {
            Map<String, Object> d = service.create(userDetails, new ApprovalDelegationService.CreateCommand(
                    body.toType(), body.toId(), body.startAt(), body.endAt(), body.scope(), body.templateId(),
                    body.reason(), body.fromType(), body.fromId()));
            return ok(Map.of("success", true, "delegation", d));
        } catch (Exception e) {
            return error(e);
        }
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list(@AuthenticationPrincipal UserDetails userDetails,
                                                    @RequestParam(defaultValue = "true") boolean mine) {
        try {
            return ok(Map.of("delegations", service.list(userDetails, mine)));
        } catch (Exception e) {
            return error(e);
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, Object>> revoke(@AuthenticationPrincipal UserDetails userDetails,
                                                      @PathVariable Long id) {
        try {
            return ok(Map.of("success", true, "delegation", service.revoke(userDetails, id)));
        } catch (Exception e) {
            return error(e);
        }
    }

    @RequestMapping(method = RequestMethod.OPTIONS)
    public ResponseEntity<Void> handleOptions() {
        return ResponseEntity.ok().headers(cors()).build();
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
            log.error("[ApprovalDelegation API] 오류:", e);
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        return ResponseEntity.status(status).headers(cors()).body(Map.of("error", String.valueOf(e.getMessage())));
    }

    private HttpHeaders cors() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Access-Control-Allow-Origin", "*");
        headers.add("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        headers.add("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Carev-Doc, X-Carev-Flow");
        headers.add("Cache-Control", "no-cache, no-store, must-revalidate");
        return headers;
    }
}
