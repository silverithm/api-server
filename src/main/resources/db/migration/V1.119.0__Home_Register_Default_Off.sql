-- 어르신 댁 위치를 직원 휴대폰 위치로 등록하는 '댁 앞에서 위치 등록'은 기본으로 끈다 (2026-12-08)
-- 휴대폰 위치는 오차가 있고 다른 자리에서 누르면 그곳이 어르신 댁이 돼 정확하지 않다 — 위치는 주소(엑셀·주소 검색)로 넣는다.
-- 기관이 원하면 웹 출퇴근 → 어르신 댁 설정에서 다시 켤 수 있다.
ALTER TABLE attendance_site ALTER COLUMN home_register_on SET DEFAULT 0;
-- 아직 어르신 댁 출퇴근을 켜지 않은 기관은 같이 끔으로 맞춘다(켜 둔 기관의 선택은 그대로 둔다)
UPDATE attendance_site SET home_register_on = 0 WHERE home_check_on = 0;
