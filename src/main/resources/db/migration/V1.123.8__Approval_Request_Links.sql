-- 관련 문서 연결 — 결재 문서끼리 서로 참고로 잇는다. 문서가 지워지면 연결도 함께 지워진다.
CREATE TABLE approval_request_links (
    request_id        BIGINT       NOT NULL,
    linked_request_id BIGINT       NOT NULL,
    created_by_name   VARCHAR(100) NOT NULL,
    created_at        DATETIME     NOT NULL,
    PRIMARY KEY (request_id, linked_request_id),
    CONSTRAINT fk_approval_link_request FOREIGN KEY (request_id) REFERENCES approval_requests (id) ON DELETE CASCADE,
    CONSTRAINT fk_approval_link_linked FOREIGN KEY (linked_request_id) REFERENCES approval_requests (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
