-- place 도메인 소유: 기간 한정 장소(행사)를 위한 컬럼과 카테고리. H2(PostgreSQL 모드)와 PostgreSQL 17 공용 DDL.
--   available_from, available_until: 장소가 열리는 첫날과 마지막 날(둘 다 그날을 포함, 한국 날짜). NULL이면 그쪽 제한이 없다(기존 장소는 모두 NULL).
--     오늘이 이 기간 밖이면 목록, 추천, 상세, 퀘스트 수락, 도착 인증에서 없는 장소처럼 다룬다(PLACE404). 과거 인증 기록과 랭킹에는 그대로 남는다.
--   image_url: 장소 상세에 보여 줄 대표 이미지의 외부 주소(행사 포스터). NULL이면 이미지가 없다.
--   EVENT 카테고리: 행사 장소. 기본 점수 500점. Notion 명세의 카테고리 8개에 더한 것이다(deviation, 17단계 결정).
-- 행사 장소 행은 kakao_place_id에 'SEOUL-EVENT-<문화포털 행사 번호>', kakao_place_url에 행사 상세 주소를 넣는다(컬럼 이름은 카카오지만 값은 행사 링크다).

ALTER TABLE places ADD COLUMN available_from DATE NULL;
ALTER TABLE places ADD COLUMN available_until DATE NULL;
ALTER TABLE places ADD COLUMN image_url VARCHAR(500) NULL;

INSERT INTO place_categories (code, name, reward_point) VALUES ('EVENT', '행사', 500);
