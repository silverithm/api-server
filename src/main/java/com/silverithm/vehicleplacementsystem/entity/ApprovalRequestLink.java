package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.*;
import lombok.*;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 관련 문서 연결 — request 가 linked 를 참고 문서로 가리킨다 (한 방향) */
@Entity
@Table(name = "approval_request_links")
@IdClass(ApprovalRequestLink.Key.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ApprovalRequestLink {

    @Id
    @Column(name = "request_id")
    private Long requestId;

    @Id
    @Column(name = "linked_request_id")
    private Long linkedRequestId;

    @Column(name = "created_by_name", nullable = false, length = 100)
    private String createdByName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private Long requestId;
        private Long linkedRequestId;
    }
}
