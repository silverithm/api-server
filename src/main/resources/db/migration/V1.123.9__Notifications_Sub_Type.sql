-- 알림 세부 종류(approval_reminder 등). 옛 앱이 알아듣는 type(approval)은 그대로 두고 새 클라이언트만 이 값을 본다.
ALTER TABLE notifications ADD COLUMN sub_type VARCHAR(40) NULL, ALGORITHM = INSTANT;
