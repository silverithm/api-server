-- 미결재 알림 기록 — 마지막으로 알린 때와 그 단계에서 알린 횟수(최대 3회)
ALTER TABLE approval_steps
    ADD COLUMN last_reminded_at DATETIME NULL,
    ADD COLUMN reminder_count   INT NOT NULL DEFAULT 0,
    ALGORITHM = INSTANT;
