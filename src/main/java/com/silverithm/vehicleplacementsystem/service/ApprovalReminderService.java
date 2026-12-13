package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequest;
import com.silverithm.vehicleplacementsystem.entity.ApprovalStep;
import com.silverithm.vehicleplacementsystem.entity.Company;
import com.silverithm.vehicleplacementsystem.repository.ApprovalDelegationRepository;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestRepository;
import com.silverithm.vehicleplacementsystem.repository.CompanyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 미결재 알림 — 켠 기관(approval_remind_hours)에서, 지금 열려 있는 결재 단계가 N시간 넘게 처리되지 않으면
 * 그 단계 결재자(와 유효한 수임자)에게 알린다. 한 단계에 최대 3회, 마지막 알림 뒤 N시간이 지나야 다음 알림.
 * 임시저장·완료·이관(결재선 없는) 문서는 대상이 아니다. 알림 자리는 조건부 UPDATE로 잡아 두 서버가 함께 돌아도 한 번만 나간다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ApprovalReminderService {

    public static final int MAX_REMINDERS = 3;

    private final CompanyRepository companyRepository;
    private final ApprovalRequestRepository requestRepository;
    private final ApprovalDelegationRepository delegationRepository;
    private final ApprovalFlowNotifier notifier;

    /** 기관마다 짧은 트랜잭션으로 나눈다(전체를 한 트랜잭션에 묶지 않는다). 시험에서는 없을 수 있다 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.transaction.support.TransactionTemplate tx;

    /** @return 보낸 알림 수 */
    public int remindAll(LocalDateTime now) {
        int sent = 0;
        for (Company company : companyRepository.findByApprovalRemindHoursIsNotNull()) {
            try {
                Integer n = tx != null ? tx.execute(s -> remindCompany(company, now)) : remindCompany(company, now);
                sent += n == null ? 0 : n;
            } catch (Exception e) {
                log.error("[ApprovalReminder] 기관 처리 실패: companyId={}, {}", company.getId(), e.getMessage());
            }
        }
        return sent;
    }

    private int remindCompany(Company company, LocalDateTime now) {
        int hours = company.getApprovalRemindHours() == null ? 0 : company.getApprovalRemindHours();
        if (hours < 1) {
            return 0;
        }
        int sent = 0;
        for (ApprovalRequest request : requestRepository.findByCompanyIdAndStatusOrderByCreatedAtDesc(
                company.getId(), ApprovalRequest.ApprovalStatus.PENDING)) {
            if (!request.hasSteps()) {
                continue;
            }
            List<ApprovalStep> open = request.openSteps();
            if (open.isEmpty()) {
                continue;
            }
            LocalDateTime waitingSince = waitingSince(request, open.get(0));
            long waitedHours = Duration.between(waitingSince, now).toHours();
            if (waitedHours < hours) {
                continue;
            }
            for (ApprovalStep step : open) {
                int count = step.getReminderCount() == null ? 0 : step.getReminderCount();
                if (count >= MAX_REMINDERS) {
                    continue;
                }
                LocalDateTime last = step.getLastRemindedAt();
                if (last != null && last.plusHours(hours).isAfter(now)) {
                    continue;
                }
                if (requestRepository.claimReminder(step.getId(), count, now) != 1) {
                    continue;   // 다른 서버가 먼저 보냈다
                }
                sent += send(request, step, waitedHours);
            }
        }
        return sent;
    }

    /** 이 단계가 기다리기 시작한 때 — 앞 단계가 처리된 시각, 첫 단계면 상신(문서 갱신) 시각 */
    static LocalDateTime waitingSince(ApprovalRequest request, ApprovalStep step) {
        LocalDateTime since = null;
        for (ApprovalStep s : request.getSteps()) {
            if (s.getStepOrder() < step.getStepOrder() && s.getProcessedAt() != null
                    && (since == null || s.getProcessedAt().isAfter(since))) {
                since = s.getProcessedAt();
            }
        }
        return since != null ? since : request.getUpdatedAt() != null ? request.getUpdatedAt() : request.getCreatedAt();
    }

    private int send(ApprovalRequest request, ApprovalStep step, long waitedHours) {
        String message = "'" + request.getTitle() + "' 결재가 " + waitedHours + "시간째 기다리고 있어요";
        Map<String, String> data = Map.of("type", "approval_reminder", "requestId", String.valueOf(request.getId()));
        int sent = 0;
        if (step.getApproverRefId() != null) {
            notifier.send(step.getApproverType(), step.getApproverRefId(), step.getApproverName(),
                    "결재가 기다리고 있어요", message, "approval_reminder", request.getId(), "approval_request", data);
            sent++;
            Long templateId = request.getTemplate() == null ? null : request.getTemplate().getId();
            for (var d : delegationRepository.findActiveFrom(request.getCompany().getId(),
                    step.getApproverType(), step.getApproverRefId(), LocalDateTime.now())) {
                if (d.appliesTo(templateId)) {
                    notifier.send(d.getToType(), d.getToRefId(), d.getToName(), "대결 결재가 기다리고 있어요",
                            d.getFromName() + "님 대신 결재할 " + message, "approval_reminder", request.getId(),
                            "approval_request", data);
                    sent++;
                }
            }
        }
        return sent;
    }
}
