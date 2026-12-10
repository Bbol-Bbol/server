-- review 도메인 소유: 한줄평마다 쓴 사람 정보(연령대, 성별, 관심 카테고리)를 함께 보일지 고른다. Notion 명세에 없는 기능이다. H2(PostgreSQL 모드)와 PostgreSQL 17 공용 DDL.
--   share_profile이 TRUE인 한줄평에만 목록에서 쓴 사람 정보를 붙이고, "나와 취향이 비슷한 사람" 고르기에도 그 한줄평만 쓴다.
--   기본은 FALSE(공개 안 함)다. 이미 있는 한줄평도 모두 FALSE가 된다. 고치기는 통째로 바꾸므로 빼고 보내면 FALSE로 돌아간다.
--   공개되는 값은 여기에 저장하지 않고 읽을 때의 회원 정보(users, user_interests)를 쓴다(온보딩을 고치면 바뀐 값이 보인다).
ALTER TABLE place_reviews ADD COLUMN share_profile BOOLEAN NOT NULL DEFAULT FALSE;
