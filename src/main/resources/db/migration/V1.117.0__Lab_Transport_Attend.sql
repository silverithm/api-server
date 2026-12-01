-- 실험실 '송영 출퇴근' (2026-12-01)
-- 송영 기사는 센터에 먼저 오지 않고 집이나 어르신 댁에서 하루를 시작한다. 사무실 QR 대신 쓸 다섯 방식
-- (어르신 댁 근처·사진·송영 담당 예외·차량 QR·송영 출발/끝)을 하나씩 켜고 꺼 보며 비교하는 표들이다.
-- employee_attendance는 바꾸지 않는다 — check_in_method(길이 10)에 T_HOME·T_PHOTO·T_FREE·T_CAR·T_TRIP을 쓴다.

-- 1) 기관 설정: 기관마다 1줄
CREATE TABLE lab_transport_attend_settings (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    company_id       BIGINT        NOT NULL,
    home_on          BOOLEAN       NOT NULL DEFAULT TRUE,
    photo_on         BOOLEAN       NOT NULL DEFAULT TRUE,
    free_on          BOOLEAN       NOT NULL DEFAULT TRUE,
    vehicle_qr_on    BOOLEAN       NOT NULL DEFAULT TRUE,
    trip_on          BOOLEAN       NOT NULL DEFAULT TRUE,
    home_radius_m    INT           NOT NULL DEFAULT 150 COMMENT '100 | 150 | 200 | 300',
    area_km          INT           NOT NULL DEFAULT 10 COMMENT '3 | 5 | 10 | 20 | 30 - 센터에서 송영 구역 반경',
    trip_attendance  BOOLEAN       NOT NULL DEFAULT TRUE COMMENT '송영 출발/끝을 출퇴근으로 인정',
    free_member_ids  VARCHAR(1000) NULL COMMENT '위치 확인 없이 출근하는 송영 담당 직원 id, 쉼표로 이음',
    updated_at       DATETIME(6)   NULL,
    updated_by_name  VARCHAR(50)   NULL,

    PRIMARY KEY (id),
    UNIQUE KEY uk_lab_transport_attend_settings_company (company_id),
    CONSTRAINT fk_lab_transport_attend_settings_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2) 어르신 댁 위치: 기관 x 어르신 1건
CREATE TABLE lab_transport_homes (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    company_id   BIGINT       NOT NULL,
    elderly_id   BIGINT       NOT NULL,
    latitude     DOUBLE       NOT NULL,
    longitude    DOUBLE       NOT NULL,
    accuracy_m   DOUBLE       NULL,
    source       VARCHAR(8)   NOT NULL COMMENT 'DRIVER | TRIP | ADMIN',
    set_by_name  VARCHAR(50)  NULL,
    set_at       DATETIME(6)  NOT NULL,

    PRIMARY KEY (id),
    UNIQUE KEY uk_lab_transport_homes_elder (company_id, elderly_id),
    CONSTRAINT fk_lab_transport_homes_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE,
    CONSTRAINT fk_lab_transport_homes_elderly FOREIGN KEY (elderly_id)
        REFERENCES elderly (node_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3) 차량 QR: 차량마다 토큰 1개(다시 만들면 옛 토큰 무효)
CREATE TABLE lab_transport_vehicle_qr (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    company_id  BIGINT       NOT NULL,
    vehicle_id  BIGINT       NOT NULL,
    token       VARCHAR(32)  NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,

    PRIMARY KEY (id),
    UNIQUE KEY uk_lab_transport_vehicle_qr_vehicle (vehicle_id),
    UNIQUE KEY uk_lab_transport_vehicle_qr_token (token),
    CONSTRAINT fk_lab_transport_vehicle_qr_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE,
    CONSTRAINT fk_lab_transport_vehicle_qr_vehicle FOREIGN KEY (vehicle_id)
        REFERENCES lab_transport_vehicles (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4) 송영 운행: 기사 한 명의 등원/하원 한 번
CREATE TABLE lab_transport_trips (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    company_id  BIGINT       NOT NULL,
    member_id   BIGINT       NOT NULL,
    vehicle_id  BIGINT       NULL,
    direction   VARCHAR(8)   NOT NULL COMMENT 'PICKUP | DROPOFF',
    run_date    DATE         NOT NULL,
    started_at  DATETIME(6)  NOT NULL,
    ended_at    DATETIME(6)  NULL,
    start_lat   DOUBLE       NULL,
    start_lng   DOUBLE       NULL,
    end_lat     DOUBLE       NULL,
    end_lng     DOUBLE       NULL,
    status      VARCHAR(8)   NOT NULL COMMENT 'ACTIVE | ENDED',

    PRIMARY KEY (id),
    KEY idx_lab_transport_trips_day (company_id, run_date),
    KEY idx_lab_transport_trips_member (member_id, status),
    CONSTRAINT fk_lab_transport_trips_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5) 찍은 기록: 성공과 실패를 모두 남긴다
CREATE TABLE lab_transport_checks (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    company_id       BIGINT        NOT NULL,
    member_id        BIGINT        NOT NULL,
    checked_at       DATETIME(6)   NOT NULL,
    mode             VARCHAR(3)    NOT NULL COMMENT 'IN | OUT',
    method           VARCHAR(12)   NOT NULL COMMENT 'HOME | PHOTO | FREE | VEHICLE_QR | TRIP',
    result           VARCHAR(24)   NOT NULL,
    latitude         DOUBLE        NULL,
    longitude        DOUBLE        NULL,
    accuracy_m       DOUBLE        NULL,
    distance_m       INT           NULL,
    home_elderly_id  BIGINT        NULL,
    vehicle_id       BIGINT        NULL,
    trip_id          BIGINT        NULL,
    photo_path       VARCHAR(300)  NULL,
    photo_latitude   DOUBLE        NULL,
    photo_longitude  DOUBLE        NULL,
    photo_taken_at   DATETIME(6)   NULL,
    location_source  VARCHAR(5)    NULL COMMENT 'LIVE | PHOTO',
    detail           VARCHAR(200)  NULL,

    PRIMARY KEY (id),
    KEY idx_lab_transport_checks_day (company_id, checked_at),
    CONSTRAINT fk_lab_transport_checks_company FOREIGN KEY (company_id)
        REFERENCES company (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6) 운행 중 위치 점
CREATE TABLE lab_transport_trip_points (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    trip_id      BIGINT       NOT NULL,
    recorded_at  DATETIME(6)  NOT NULL,
    latitude     DOUBLE       NOT NULL,
    longitude    DOUBLE       NOT NULL,
    accuracy_m   DOUBLE       NULL,

    PRIMARY KEY (id),
    KEY idx_lab_transport_trip_points_trip (trip_id),
    CONSTRAINT fk_lab_transport_trip_points_trip FOREIGN KEY (trip_id)
        REFERENCES lab_transport_trips (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7) 운행 중 태움·내림
CREATE TABLE lab_transport_trip_stops (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    trip_id     BIGINT       NOT NULL,
    elderly_id  BIGINT       NOT NULL,
    kind        VARCHAR(6)   NOT NULL COMMENT 'BOARD | ALIGHT',
    stop_at     DATETIME(6)  NOT NULL,
    latitude    DOUBLE       NULL,
    longitude   DOUBLE       NULL,
    accuracy_m  DOUBLE       NULL,

    PRIMARY KEY (id),
    KEY idx_lab_transport_trip_stops_trip (trip_id),
    CONSTRAINT fk_lab_transport_trip_stops_trip FOREIGN KEY (trip_id)
        REFERENCES lab_transport_trips (id) ON DELETE CASCADE,
    CONSTRAINT fk_lab_transport_trip_stops_elderly FOREIGN KEY (elderly_id)
        REFERENCES elderly (node_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
