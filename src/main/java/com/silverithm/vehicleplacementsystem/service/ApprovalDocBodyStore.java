package com.silverithm.vehicleplacementsystem.service;

import com.silverithm.vehicleplacementsystem.entity.ApprovalRequestDocBody;
import com.silverithm.vehicleplacementsystem.repository.ApprovalRequestDocBodyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 문서형 본문 저장소 — 본문은 approval_request_doc_bodies, 요청 행의 form_data 에는 표식만 둔다 */
@Component
@RequiredArgsConstructor
public class ApprovalDocBodyStore {

    private final ApprovalRequestDocBodyRepository repository;

    public void save(Long requestId, String bodyJson) {
        repository.save(new ApprovalRequestDocBody(requestId, bodyJson));
    }

    /** 본문이 없으면 null */
    public String load(Long requestId) {
        return requestId == null ? null : repository.findById(requestId).map(ApprovalRequestDocBody::getBody).orElse(null);
    }

    public void delete(Long requestId) {
        if (requestId != null && repository.existsById(requestId)) {
            repository.deleteById(requestId);
        }
    }
}
