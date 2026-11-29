-- 팀 만들기 + 채팅 업무 허점 고치기 (2026-11-29)
-- 팀은 이제 기관이 직접 만든다. 처음 읽을 때 직책·부서로 기본 팀을 한 번만 채운다(company_team_seed가 표시).
CREATE TABLE company_team (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    company_id BIGINT      NOT NULL,
    name       VARCHAR(20) NOT NULL,
    sort_order INT         NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_company_team_name (company_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE company_team_member (
    id        BIGINT NOT NULL AUTO_INCREMENT,
    team_id   BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_company_team_member (team_id, member_id),
    KEY idx_company_team_member_member (member_id),
    CONSTRAINT fk_company_team_member_team FOREIGN KEY (team_id)
        REFERENCES company_team (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE company_team_seed (
    company_id BIGINT      NOT NULL,
    seeded_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (company_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 채팅 업무: 동시에 누른 버튼을 가리는 낙관적 잠금, 그리고 '업무 아님' 상태
ALTER TABLE chat_message_task
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0 COMMENT '낙관적 잠금',
    MODIFY COLUMN status VARCHAR(10) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN | ASSIGNED | DONE | DISMISSED';
