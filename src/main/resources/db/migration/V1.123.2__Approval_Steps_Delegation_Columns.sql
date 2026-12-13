-- 대결 처리 기록: 원래 결재자(delegated_from_*)와 실제 처리한 사람(processed_by_*). 대결이 아니면 모두 NULL.
ALTER TABLE approval_steps
    ADD COLUMN delegated_from_type   VARCHAR(10)  NULL,
    ADD COLUMN delegated_from_ref_id BIGINT       NULL,
    ADD COLUMN delegated_from_name   VARCHAR(100) NULL,
    ADD COLUMN processed_by_type     VARCHAR(10)  NULL,
    ADD COLUMN processed_by_ref_id   BIGINT       NULL,
    ADD COLUMN processed_by_name     VARCHAR(100) NULL,
    ALGORITHM = INSTANT;
