-- 채팅 업무 ↔ 업무진행도 동기화 (2026-11-29)
-- work_content_auto: 채팅이 마지막으로 써 넣은 업무진행도 내용. 업무진행도에서 사람이 고쳤으면(둘이 다르면) 채팅 글 수정이 덮어쓰지 않는다.
-- progress_before_done: 완료하기 직전 수행도. 채팅에서 되돌리면 이 값으로 되돌린다.
ALTER TABLE chat_message_task
    ADD COLUMN work_content_auto VARCHAR(260) NULL,
    ADD COLUMN progress_before_done INT NULL;
