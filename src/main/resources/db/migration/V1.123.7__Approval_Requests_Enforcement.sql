-- 시행문 — 승인 완료된 결재선 문서를 수신처를 적어 시행(발송) 문서로 만든다. 시행하지 않은 문서는 모두 NULL.
ALTER TABLE approval_requests
    ADD COLUMN recipient_text    VARCHAR(500) NULL COMMENT '시행문 수신처',
    ADD COLUMN enforced_at       DATETIME     NULL COMMENT '시행한 때',
    ADD COLUMN enforced_by_name  VARCHAR(100) NULL COMMENT '시행한 사람',
    ALGORITHM = INSTANT;
