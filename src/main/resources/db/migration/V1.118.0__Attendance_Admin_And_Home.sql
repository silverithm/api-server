-- 관리자 출퇴근 + 어르신 댁 출퇴근 (2026-12-06 숲속 요청)
--  1) 관리자 계정(app_user)도 출퇴근을 남긴다 — employee_attendance 한 행은 직원 또는 관리자 중 하나
--  2) 송영 담당이 어르신 댁 근처에서 출퇴근한다 — 어르신 댁 위치, 송영 담당 목록, 기관 설정

ALTER TABLE employee_attendance
    MODIFY COLUMN member_id BIGINT NULL,
    ADD COLUMN admin_user_id        BIGINT NULL COMMENT '관리자 계정(app_user)이 찍은 행 — member_id와 둘 중 하나만',
    ADD COLUMN check_in_elderly_id  BIGINT NULL COMMENT 'HOME으로 출근한 어르신 댁',
    ADD COLUMN check_out_elderly_id BIGINT NULL COMMENT 'HOME으로 퇴근한 어르신 댁',
    ADD UNIQUE KEY uk_emp_att_admin_date (admin_user_id, date),
    ADD CONSTRAINT fk_emp_att_admin_user FOREIGN KEY (admin_user_id)
        REFERENCES app_user (id) ON DELETE CASCADE,
    ADD CONSTRAINT fk_emp_att_in_elderly FOREIGN KEY (check_in_elderly_id)
        REFERENCES elderly (node_id) ON DELETE SET NULL,
    ADD CONSTRAINT fk_emp_att_out_elderly FOREIGN KEY (check_out_elderly_id)
        REFERENCES elderly (node_id) ON DELETE SET NULL;

ALTER TABLE attendance_scan_log
    ADD COLUMN admin_user_id BIGINT      NULL,
    ADD COLUMN method        VARCHAR(10) NULL COMMENT 'QR | HOME',
    ADD COLUMN elderly_id    BIGINT      NULL COMMENT 'HOME이면 가장 가까운 어르신';

ALTER TABLE attendance_site
    ADD COLUMN home_check_on    TINYINT(1) NOT NULL DEFAULT 0   COMMENT '어르신 댁 근처 출퇴근 켜기',
    ADD COLUMN home_radius_m    INT        NOT NULL DEFAULT 150 COMMENT '100 | 150 | 200 | 300',
    ADD COLUMN home_register_on TINYINT(1) NOT NULL DEFAULT 1   COMMENT '송영 담당이 댁 앞에서 위치를 등록할 수 있다';

CREATE TABLE attendance_transport_staff (
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    company_id  BIGINT      NOT NULL,
    person_key  VARCHAR(20) NOT NULL COMMENT '직원 "12" / 관리자 "admin_3" — 채팅 식별자와 같은 꼴',
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_attendance_transport_staff (company_id, person_key),
    CONSTRAINT fk_attendance_transport_staff_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE elder_home_location (
    elderly_id   BIGINT      NOT NULL,
    company_id   BIGINT      NOT NULL,
    latitude     DOUBLE      NOT NULL,
    longitude    DOUBLE      NOT NULL,
    source       VARCHAR(8)  NOT NULL COMMENT 'ADDRESS | MAP | DRIVER',
    set_by_name  VARCHAR(50) NULL,
    set_at       DATETIME(6) NOT NULL,
    PRIMARY KEY (elderly_id),
    KEY idx_elder_home_location_company (company_id),
    CONSTRAINT fk_elder_home_location_elderly FOREIGN KEY (elderly_id)
        REFERENCES elderly (node_id) ON DELETE CASCADE,
    CONSTRAINT fk_elder_home_location_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
