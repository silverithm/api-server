-- QR 출퇴근 (2026-11-28 숲속 요청) — 센터 위치·QR 토큰, 직원 기록의 방식·거리, 찍어 본 모든 시도

CREATE TABLE attendance_site (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    company_id      BIGINT        NOT NULL,
    qr_token        VARCHAR(64)   NOT NULL COMMENT 'QR에 담기는 32자 토큰 — 다시 만들면 옛 포스터는 못 쓴다',
    latitude        DOUBLE        NULL,
    longitude       DOUBLE        NULL,
    radius_m        INT           NOT NULL DEFAULT 100 COMMENT '50·100·200·300·500',
    address_label   VARCHAR(200)  NULL,
    updated_at      DATETIME(6)   NOT NULL,
    updated_by_name VARCHAR(50)   NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_attendance_site_company (company_id),
    UNIQUE KEY uk_attendance_site_token (qr_token),
    CONSTRAINT fk_attendance_site_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE employee_attendance
    ADD COLUMN check_in_method      VARCHAR(10) NULL COMMENT 'QR | MANUAL',
    ADD COLUMN check_out_method     VARCHAR(10) NULL COMMENT 'QR | MANUAL',
    ADD COLUMN check_in_distance_m  INT NULL,
    ADD COLUMN check_out_distance_m INT NULL;

CREATE TABLE attendance_scan_log (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    company_id  BIGINT       NOT NULL,
    member_id   BIGINT       NULL,
    scanned_at  DATETIME(6)  NOT NULL,
    latitude    DOUBLE       NULL,
    longitude   DOUBLE       NULL,
    accuracy_m  DOUBLE       NULL,
    distance_m  INT          NULL,
    result      VARCHAR(30)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_attendance_scan_log_company_time (company_id, scanned_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
