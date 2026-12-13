-- 문서형 전자결재(시험용) — 회사별 켜기 설정과 기안 본문 보조 열
-- 켜는 법(운영자만): UPDATE company SET approval_doc_enabled = 1 WHERE id = ?;  (앱·웹에는 켜는 화면/API가 없다)
-- 기본값은 전부 "지금과 같음"(끔·잠금 없음·보존기간 제한 없음).
-- 완료일은 approval_requests.processed_at 을 그대로 쓴다(별도 completed_at 열을 만들지 않는다).
ALTER TABLE company
    ADD COLUMN approval_doc_enabled     BOOLEAN NOT NULL DEFAULT FALSE COMMENT '문서형 결재 시험 켜기(운영자가 DB에서만 켠다)',
    ADD COLUMN approval_delete_lock     BOOLEAN NOT NULL DEFAULT FALSE COMMENT '완료(승인·반려)·이관 문서 삭제 잠금',
    ADD COLUMN approval_retention_years INT NULL COMMENT '완료일로부터 N년간 삭제 금지. NULL=제한 없음';

ALTER TABLE approval_requests
    ADD COLUMN doc_rev  INT NOT NULL DEFAULT 0 COMMENT '문서형 임시저장 충돌 감지 번호',
    ADD COLUMN doc_text MEDIUMTEXT NULL COMMENT '문서형 검색용 글자(머리칸 th 제외). 칸 조립식은 NULL';

CREATE INDEX idx_approval_requests_company_status ON approval_requests (company_id, status);
