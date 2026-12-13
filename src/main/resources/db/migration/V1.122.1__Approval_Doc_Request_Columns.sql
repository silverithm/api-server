-- 문서형 기안 보조 열: 임시저장 충돌 감지 번호, 검색용 글자(칸 조립식은 NULL)
ALTER TABLE approval_requests
    ADD COLUMN doc_rev  INT NOT NULL DEFAULT 0 COMMENT '문서형 임시저장 충돌 감지 번호',
    ADD COLUMN doc_text MEDIUMTEXT NULL COMMENT '문서형 검색용 글자(머리칸 th 제외). 칸 조립식은 NULL',
    ALGORITHM = INSTANT;
