-- V1.122.3·V1.123.1·V1.123.4·V1.123.8 은 'DEFAULT CHARSET = utf8mb4' 만 적어서
-- MySQL 8 의 utf8mb4 기본값(utf8mb4_0900_ai_ci)으로 만들어졌다. 기존 표는 모두 utf8mb4_unicode_ci 라
-- approval_delegations.from_type = approval_steps.approver_type 비교에서 'Illegal mix of collations' 가 나
-- 결재 목록(GET /api/v1/approvals)이 모든 기관에서 500 이었다(2026-12-14 05시~10시 18분).
-- 운영은 10시 18분에 같은 문장으로 맞췄다. 다시 돌아도 결과는 같다.
ALTER TABLE approval_delegations CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE approval_audit_logs CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE approval_request_doc_bodies CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
ALTER TABLE approval_request_links CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
