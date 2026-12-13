-- 위임전결·대결 — 결재 권한을 기간 동안 다른 사람에게 맡긴다. 철회는 삭제가 아니라 revoked_at 기록(감사용).
CREATE TABLE approval_delegations (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    company_id         BIGINT       NOT NULL,
    from_type          VARCHAR(10)  NOT NULL COMMENT 'ADMIN | MEMBER — 맡기는 사람',
    from_ref_id        BIGINT       NOT NULL,
    from_name          VARCHAR(100) NOT NULL,
    to_type            VARCHAR(10)  NOT NULL COMMENT '맡는 사람',
    to_ref_id          BIGINT       NOT NULL,
    to_name            VARCHAR(100) NOT NULL,
    start_at           DATETIME     NOT NULL,
    end_at             DATETIME     NOT NULL,
    scope              VARCHAR(10)  NOT NULL COMMENT 'ALL(대결) | TEMPLATE(위임전결)',
    template_id        BIGINT       NULL,
    reason             VARCHAR(200) NULL,
    created_by_type    VARCHAR(10)  NOT NULL,
    created_by_ref_id  BIGINT       NOT NULL,
    created_by_name    VARCHAR(100) NOT NULL,
    created_at         DATETIME     NOT NULL,
    revoked_at         DATETIME     NULL,
    PRIMARY KEY (id),
    INDEX idx_approval_delegations_to (company_id, to_type, to_ref_id, revoked_at),
    INDEX idx_approval_delegations_from (company_id, from_type, from_ref_id, revoked_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
