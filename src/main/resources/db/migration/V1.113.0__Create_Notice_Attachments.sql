-- 공지 첨부 — 이미지(붙여넣기·끌어놓기)와 파일 (2026-11-28 숲속 요청)
CREATE TABLE notice_attachment (
    id         BIGINT        NOT NULL AUTO_INCREMENT,
    notice_id  BIGINT        NOT NULL,
    kind       VARCHAR(10)   NOT NULL COMMENT 'IMAGE | FILE',
    file_url   VARCHAR(1000) NOT NULL,
    file_name  VARCHAR(500)  NOT NULL,
    file_size  BIGINT        NULL,
    mime_type  VARCHAR(100)  NULL,
    sort_order INT           NOT NULL DEFAULT 0,
    created_at DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_notice_attachment_notice (notice_id, sort_order),
    CONSTRAINT fk_notice_attachment_notice FOREIGN KEY (notice_id)
        REFERENCES notices (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
