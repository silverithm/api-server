-- 결재 감사 로그 — 켠 회사만 쓰고, 수정·삭제 API는 없다. request_id 는 문서가 지워져도 남도록 FK 를 두지 않는다.
CREATE TABLE approval_audit_logs (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    company_id   BIGINT        NOT NULL,
    request_id   BIGINT        NULL,
    actor_type   VARCHAR(10)   NOT NULL,
    actor_ref_id BIGINT        NULL,
    actor_name   VARCHAR(100)  NOT NULL,
    action       VARCHAR(20)   NOT NULL,
    detail       VARCHAR(2000) NULL,
    ip           VARCHAR(45)   NULL,
    created_at   DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_approval_audit_company_created (company_id, created_at),
    INDEX idx_approval_audit_company_request (company_id, request_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
