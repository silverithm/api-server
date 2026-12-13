-- 공람 — 열람 대상 행에 "공람으로 보낸 때·보낸 사람·읽은 때"를 남긴다. 공람이 아닌 기존 행은 모두 NULL.
ALTER TABLE approval_request_viewers
    ADD COLUMN circulated_at      DATETIME     NULL,
    ADD COLUMN circulated_by_name VARCHAR(100) NULL,
    ADD COLUMN read_at            DATETIME     NULL,
    ALGORITHM = INSTANT;
