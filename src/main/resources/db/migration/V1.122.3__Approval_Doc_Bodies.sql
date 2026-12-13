-- 문서형 본문(최대 약 6MB)을 결재 요청 행과 따로 둔다. 목록 쿼리가 요청 행을 읽을 때마다 큰 본문을 끌어오지 않게 하려는 것.
-- 문서형 요청의 approval_requests.form_data 에는 작은 표식만 들어가고, 칸 조립식은 지금처럼 form_data 에 그대로 있다.
CREATE TABLE approval_request_doc_bodies (
    request_id BIGINT     NOT NULL,
    body       MEDIUMTEXT NOT NULL COMMENT '{"__v":1,"__doc":"<소독된 HTML>","__o":"portrait|landscape"}',
    PRIMARY KEY (request_id),
    CONSTRAINT fk_approval_doc_body_request FOREIGN KEY (request_id) REFERENCES approval_requests (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
