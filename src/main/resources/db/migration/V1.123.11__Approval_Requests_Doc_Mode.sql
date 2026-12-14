-- 폼·혼합 양식을 '문서로 쓰기'로 기안한 요청 표시. 문자 칸 없음(콜레이션 영향 없음).
ALTER TABLE approval_requests ADD COLUMN doc_mode TINYINT(1) NOT NULL DEFAULT 0, ALGORITHM = INSTANT;
