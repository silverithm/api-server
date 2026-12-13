package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import com.silverithm.vehicleplacementsystem.service.ApprovalAccessService.CallerIdentity;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 결재 기관 설정 — 문서형 켜짐(읽기 전용)과 보존 설정(삭제 잠금·보존기간) */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional
public class ApprovalSettingsService {

    private static final int MAX_RETENTION_YEARS = 100;

    private final CompanyRepository companyRepository;
    private final ApprovalAccessService accessService;

    @Transactional(readOnly = true)
    public Map<String, Object> get(UserDetails userDetails) {
        return toMap(requireCompany(userDetails, false));
    }

    /**
     * docEnabled는 바꿀 수 없다(운영자가 DB에서만). body에 없는 키는 그대로 두고,
     * retentionYears를 명시적으로 null로 보내면 "제한 없음"이 된다.
     */
    public Map<String, Object> update(UserDetails userDetails, Map<String, Object> body) {
        Company company = requireCompany(userDetails, true);

        boolean lock = company.isApprovalDeleteLocked();
        if (body.containsKey("deleteLock")) {
            Object v = body.get("deleteLock");
            if (!(v instanceof Boolean)) {
                throw new IllegalArgumentException("deleteLock은 true 또는 false여야 해요");
            }
            lock = (Boolean) v;
        }

        Integer years = company.getApprovalRetentionYears();
        if (body.containsKey("retentionYears")) {
            Object v = body.get("retentionYears");
            if (v == null) {
                years = null;
            } else if (v instanceof Number n && Double.isFinite(n.doubleValue())
                    && n.doubleValue() == Math.floor(n.doubleValue())
                    && n.doubleValue() >= 1 && n.doubleValue() <= MAX_RETENTION_YEARS) {
                years = (int) n.doubleValue();
            } else {
                throw new IllegalArgumentException("보존기간은 1~" + MAX_RETENTION_YEARS + "년 사이 숫자이거나 비워 두어야 해요");
            }
        }

        company.updateApprovalRetention(lock, years);

        boolean audit = company.isApprovalAuditEnabled();
        if (body.containsKey("auditEnabled")) {
            Object v = body.get("auditEnabled");
            if (!(v instanceof Boolean)) {
                throw new IllegalArgumentException("auditEnabled는 true 또는 false여야 해요");
            }
            audit = (Boolean) v;
        }
        Integer remind = company.getApprovalRemindHours();
        if (body.containsKey("remindHours")) {
            Object v = body.get("remindHours");
            if (v == null) {
                remind = null;
            } else if (v instanceof Number n && Double.isFinite(n.doubleValue())
                    && n.doubleValue() == Math.floor(n.doubleValue()) && n.doubleValue() >= 1 && n.doubleValue() <= 168) {
                remind = (int) n.doubleValue();
            } else {
                throw new IllegalArgumentException("미결재 알림 시간은 1~168시간 사이 숫자이거나 비워 두어야 해요");
            }
        }
        company.updateApprovalFlowSettings(audit, remind);
        companyRepository.save(company);
        log.info("[ApprovalSettings] 보존 설정 변경: companyId={}, deleteLock={}, retentionYears={}",
                company.getId(), lock, years);
        return toMap(company);
    }

    private Company requireCompany(UserDetails userDetails, boolean adminOnly) {
        CallerIdentity caller = accessService.resolveCaller(userDetails);
        if (caller == null || caller.companyId() == null) {
            throw new SecurityException("인증 정보가 없습니다");
        }
        if (adminOnly && !accessService.isCompanyAdmin(caller, caller.companyId())) {
            throw new SecurityException("결재 보존 설정은 기관 관리자만 바꿀 수 있어요");
        }
        return companyRepository.findById(caller.companyId())
                .orElseThrow(() -> new RuntimeException("회사를 찾을 수 없습니다: " + caller.companyId()));
    }

    private Map<String, Object> toMap(Company company) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("docEnabled", company.isApprovalDocEnabled());
        map.put("deleteLock", company.isApprovalDeleteLocked());
        map.put("retentionYears", company.getApprovalRetentionYears());
        map.put("auditEnabled", company.isApprovalAuditEnabled());
        map.put("remindHours", company.getApprovalRemindHours());
        return map;
    }
}
