package com.silverithm.vehicleplacementsystem.controller;

import com.silverithm.vehicleplacementsystem.service.ApprovalLinkService;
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

/** 관련 문서 API (계약서 §6.4) */
@RestController
@RequiredArgsConstructor
@Slf4j
public class ApprovalLinkController {

    private final ApprovalLinkService service;

    public record LinksBody(List<Long> linkedIds) {
    }

    @PutMapping("/api/v1/approvals/{id}/links")
    public ResponseEntity<Map<String, Object>> replace(@AuthenticationPrincipal UserDetails userDetails,
                                                       @PathVariable Long id, @RequestBody LinksBody body) {
        try {
            return ResponseEntity.ok().headers(cors())
                    .body(Map.of("success", true, "links", service.replace(userDetails, id, body.linkedIds())));
        } catch (Exception e) {
            HttpStatus status;
            if (e instanceof SecurityException) {
                status = HttpStatus.FORBIDDEN;
            } else if (e instanceof IllegalArgumentException) {
                status = HttpStatus.BAD_REQUEST;
            } else if (e.getMessage() != null && e.getMessage().contains("찾을 수 없습니다")) {
                status = HttpStatus.NOT_FOUND;
            } else {
                log.error("[ApprovalLink API] 오류:", e);
                status = HttpStatus.INTERNAL_SERVER_ERROR;
            }
            return ResponseEntity.status(status).headers(cors()).body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    private HttpHeaders cors() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Access-Control-Allow-Origin", "*");
        headers.add("Access-Control-Allow-Methods", "PUT, OPTIONS");
        headers.add("Access-Control-Allow-Headers", "Content-Type, Authorization, X-Carev-Doc, X-Carev-Flow");
        headers.add("Cache-Control", "no-cache, no-store, must-revalidate");
        return headers;
    }
}
