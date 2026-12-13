-- 합의·병렬 결재 — 같은 값이면 같은 묶음(함께 결재). NULL = 지금처럼 순차. role_label 은 VARCHAR(20)이라 AGREE 값은 열 변경 없이 쓴다.
ALTER TABLE approval_steps
    ADD COLUMN parallel_group INT NULL COMMENT '병렬 결재 묶음 번호. NULL=순차',
    ALGORITHM = INSTANT;
