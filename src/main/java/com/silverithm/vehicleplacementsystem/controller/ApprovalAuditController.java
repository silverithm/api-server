package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.entity.ApprovalAuditLog;
import com.silverithm.vehicleplacementsystem.service.ApprovalAuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 결재 감사 로그 API (계약서 §4) — 조회·CSV는 관리자만, 출력·내려받기 알림은 문서를 볼 수 있는 사람 */
@RestController
@RequiredArgsConstructor
@Slf4j
public class ApprovalAuditController {

    private final ApprovalAuditService service;

    @GetMapping("/api/v1/approval-audit-logs")
    public ResponseEntity<Map<String, Object>> list(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(required = false) Long requestId,
            @RequestParam(required = false) Long actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        try {
            Page<ApprovalAuditLog> result = service.search(userDetails, requestId, actorId, action,
                    from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay(), page, size);
            Map<String, Object> body = new LinkedHashMap<>();
            Map<Long, String> titles = service.titlesOf(userDetails, result.getContent());
            body.put("logs", result.getContent().stream().map(l -> {
                Map<String, Object> m = toMap(l);
                m.put("requestTitle", titles.get(l.getRequestId()));   // 지워진 문서는 null
                return m;
            }).toList());
            body.put("total", result.getTotalElements());
            body.put("page", result.getNumber());
            body.put("size", result.getSize());
            return ResponseEntity.ok().headers(cors()).body(body);
        } catch (Exception e) {
            return error(e);
        }
    }

    @GetMapping("/api/v1/approval-audit-logs/export")
    public ResponseEntity<?> export(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestParam(required = false) Long requestId,
            @RequestParam(required = false) Long actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        try {
            byte[] csv = service.exportCsv(userDetails, requestId, actorId, action,
                    from == null ? null : from.atStartOfDay(), to == null ? null : to.plusDays(1).atStartOfDay());
            HttpHeaders headers = cors();
            headers.add(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"approval-audit-logs.csv\"");
            return ResponseEntity.ok().headers(headers).contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8)).body(csv);
        } catch (Exception e) {
            return error(e);
        }
    }

    @PostMapping("/api/v1/approvals/{id}/audit")
    public ResponseEntity<Map<String, Object>> clientAction(@AuthenticationPrincipal UserDetails userDetails,
                                                            @PathVariable Long id,
                                                            @RequestBody Map<String, Object> body) {
        try {
            Object action = body.get("action");
            Object note = body.get("note");
            service.recordClientAction(userDetails, id, action == null ? null : action.toString(),
                    note == null ? null : note.toString());
            return ResponseEntity.ok().headers(cors()).body(Map.of("success", true));
        } catch (Exception e) {
            return error(e);
        }
    }

    public record BulkDownloadBody(List<Long> ids) {
    }

    /** 일괄 PDF 내려받기 전 열람 권한 확인 (계약서 §6.2) — PDF는 웹이 만든다 */
    @PostMapping("/api/v1/approvals/bulk-download-check")
    public ResponseEntity<Map<String, Object>> bulkDownloadCheck(@AuthenticationPrincipal UserDetails userDetails,
                                                                 @RequestBody BulkDownloadBody body) {
        try {
            return ResponseEntity.ok().headers(cors()).body(service.checkBulkDownload(userDetails, body.ids()));
        } catch (Exception e) {
            return error(e);
        }
    }

    static Map<String, Object> toMap(ApprovalAuditLog l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("requestId", l.getRequestId());
        m.put("actorType", l.getActorType());
        m.put("actorId", l.getActorRefId());
        m.put("actorName", l.getActorName());
        m.put("action", l.getAction());
        m.put("detail", l.getDetail());
        m.put("ip", l.getIp());
        m.put("createdAt", l.getCreatedAt());
        return m;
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
            log.error("[ApprovalAudit API] 오류:", e);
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
