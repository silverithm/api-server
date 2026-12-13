package com.silverithm.vehicleplacementsystem.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 문서형 결재 본문 — 요청 행과 따로 저장해 목록 조회가 큰 본문을 읽지 않게 한다 */
@Entity
@Table(name = "approval_request_doc_bodies")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ApprovalRequestDocBody {

    @Id
    @Column(name = "request_id")
    private Long requestId;

    @Column(name = "body", nullable = false, columnDefinition = "MEDIUMTEXT")
    private String body;
}
