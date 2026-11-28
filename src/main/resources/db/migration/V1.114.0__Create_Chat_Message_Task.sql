-- 채팅 팀 멘션 → 업무 (2026-11-28 숲속 요청) — "@요양팀 목욕 순서 확인" 같은 글에 맡기·전달·완료 단추를 단다.
CREATE TABLE chat_message_task (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    message_id        BIGINT       NOT NULL,
    room_id           BIGINT       NOT NULL,
    company_id        BIGINT       NOT NULL,
    teams             VARCHAR(200) NOT NULL COMMENT '불린 팀 — 쉼표로 이은 이름',
    status            VARCHAR(10)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN | ASSIGNED | DONE',
    assignee_id       VARCHAR(40)  NULL,
    assignee_name     VARCHAR(50)  NULL,
    assigned_by_name  VARCHAR(50)  NULL,
    assigned_at       DATETIME(6)  NULL,
    completed_by_id   VARCHAR(40)  NULL,
    completed_by_name VARCHAR(50)  NULL,
    completed_at      DATETIME(6)  NULL,
    work_task_id      BIGINT       NULL COMMENT '업무진행도의 짝 업무',
    PRIMARY KEY (id),
    UNIQUE KEY uk_chat_message_task_message (message_id),
    KEY idx_chat_message_task_room (room_id),
    CONSTRAINT fk_chat_message_task_message FOREIGN KEY (message_id)
        REFERENCES chat_messages (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE work_tasks
    ADD COLUMN source_chat_room_id    BIGINT NULL COMMENT '채팅에서 만들어진 업무의 방',
    ADD COLUMN source_chat_message_id BIGINT NULL COMMENT '채팅에서 만들어진 업무의 글';
