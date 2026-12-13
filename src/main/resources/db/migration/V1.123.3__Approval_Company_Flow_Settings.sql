-- 결재 흐름 회사 설정: 감사 로그 켜기(기본 끔), 미결재 알림 시간(NULL=끔)
ALTER TABLE company
    ADD COLUMN approval_audit_enabled BOOLEAN NOT NULL DEFAULT FALSE COMMENT '결재 열람·처리 감사 로그 기록',
    ADD COLUMN approval_remind_hours  INT NULL COMMENT '미결재 N시간 넘으면 결재자에게 알림. NULL=끔',
    ALGORITHM = INSTANT;
