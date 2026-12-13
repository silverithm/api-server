-- 문서형 전자결재(시험용) — 회사별 켜기·보존 설정. 켜는 법(운영자만): UPDATE company SET approval_doc_enabled = 1 WHERE id = ?;
-- 기본값은 전부 "지금과 같음". 완료일은 approval_requests.processed_at 을 재사용한다.
-- MySQL DDL은 롤백되지 않아 파일을 DDL 단위로 나눴고, 열 추가는 INSTANT(테이블 복사·쓰기 차단 없음)만 허용한다.
ALTER TABLE company
    ADD COLUMN approval_doc_enabled     BOOLEAN NOT NULL DEFAULT FALSE COMMENT '문서형 결재 시험 켜기(운영자가 DB에서만 켠다)',
    ADD COLUMN approval_delete_lock     BOOLEAN NOT NULL DEFAULT FALSE COMMENT '완료(승인·반려)·이관 문서 삭제 잠금',
    ADD COLUMN approval_retention_years INT NULL COMMENT '완료일로부터 N년간 삭제 금지. NULL=제한 없음',
    ALGORITHM = INSTANT;
