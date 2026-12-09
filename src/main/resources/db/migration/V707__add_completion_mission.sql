-- completion 도메인 소유: 인증 사진과 함께 보낸 장소 임무(사진 임무)의 코드와 판정 결과. Notion 명세에 없는 기능이다(deviation). H2(PostgreSQL 모드)와 PostgreSQL 17 공용 DDL.
--   mission_code: 앱이 그날 그 장소에 낸 임무의 코드(영문 대문자, 숫자, 밑줄 1~40자. 예: CAFE_DRINK). 임무 목록은 앱에 있고 서버는 형식만 확인한다.
--   mission_passed: 휴대폰이 사진을 보고 임무를 통과했다고 판정했는지. 서버는 이 값을 믿는다.
--   둘 다 사진을 붙이는 조건부 갱신(photo_key IS NULL)에서 한 번만 적는다. 임무 없이 올린 사진(옛 앱)과 사진을 올리지 않은 기록은 둘 다 NULL이다(기존 행도 모두 NULL). 탈퇴 정리는 사진 칸만 비우고 임무 칸은 남긴다.
--   임무 보너스 점수는 여기가 아니라 point_histories(type = 'MISSION_BONUS')에 적는다. type은 VARCHAR(20)이고 값 제약이 없어 point_histories는 바꾸지 않는다.
-- ALTER 문은 컬럼마다 나눈다(V705와 같은 방식, H2 호환).
ALTER TABLE completions ADD COLUMN mission_code VARCHAR(40) NULL;
ALTER TABLE completions ADD COLUMN mission_passed BOOLEAN NULL;
