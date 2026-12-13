-- 어르신 댁 위치에 그 자리의 주소(카카오 좌표→주소)를 둔다. 지도에서 정한 댁은 어르신 주소가 비어 있어도 목록·지도에 주소가 보이게.
-- NULL = 아직 안 찾음(서버가 뒤에서 채운다), '' = 찾아봤지만 없음
ALTER TABLE elder_home_location ADD COLUMN place_address VARCHAR(200) NULL;
