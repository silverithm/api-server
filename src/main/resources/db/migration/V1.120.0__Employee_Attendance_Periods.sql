-- 하루 두 번 출퇴근 (2026-12-11) — 오전·오후로 나눠 일하는 운전원
--  하루 한 사람의 행(employee_attendance)은 그대로 두고, 그 아래에 근무 구간(출근~퇴근)을 여러 개 둔다.
--  employee_attendance의 check_in_*·check_out_* 칸은 요약(첫 출근 · 마지막 퇴근)으로 계속 채운다.
--  기존 행은 칸 그대로 구간 하나(seq 0)로 옮긴다. 기존 행·칸은 지우거나 바꾸지 않는다.

CREATE TABLE employee_attendance_period (
    id                   BIGINT      NOT NULL AUTO_INCREMENT,
    attendance_id        BIGINT      NOT NULL,
    seq                  INT         NOT NULL COMMENT '그날 안의 순서(0부터)',
    check_in_time        TIME        NULL,
    check_out_time       TIME        NULL,
    check_in_method      VARCHAR(10) NULL COMMENT 'QR | HOME | MANUAL | T_*',
    check_out_method     VARCHAR(10) NULL,
    check_in_distance_m  INT         NULL,
    check_out_distance_m INT         NULL,
    check_in_elderly_id  BIGINT      NULL,
    check_out_elderly_id BIGINT      NULL,
    PRIMARY KEY (id),
    KEY idx_emp_att_period_attendance (attendance_id, seq),
    CONSTRAINT fk_emp_att_period_attendance FOREIGN KEY (attendance_id)
        REFERENCES employee_attendance (id) ON DELETE CASCADE,
    CONSTRAINT fk_emp_att_period_in_elderly FOREIGN KEY (check_in_elderly_id)
        REFERENCES elderly (node_id) ON DELETE SET NULL,
    CONSTRAINT fk_emp_att_period_out_elderly FOREIGN KEY (check_out_elderly_id)
        REFERENCES elderly (node_id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO employee_attendance_period
    (attendance_id, seq, check_in_time, check_out_time, check_in_method, check_out_method,
     check_in_distance_m, check_out_distance_m, check_in_elderly_id, check_out_elderly_id)
SELECT id, 0, check_in_time, check_out_time, check_in_method, check_out_method,
       check_in_distance_m, check_out_distance_m, check_in_elderly_id, check_out_elderly_id
FROM employee_attendance
WHERE check_in_time IS NOT NULL OR check_out_time IS NOT NULL;
