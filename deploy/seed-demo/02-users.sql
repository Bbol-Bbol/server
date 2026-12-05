-- 실서버 데모 계정(PostgreSQL 17). deploy/seed-demo/load-demo.sh가 처음 한 번 넣는다(Flyway 밖). 활동 날짜 새로고침(--refresh-activity) 때는 다시 넣지 않는다.
-- 원본: local 시드 V901(demo1, demo4), V921(집계용 crowd01~12, demo1·demo4의 연령대·성별·관심 카테고리), V940(demo5~12와 관심 카테고리).
-- local과 다른 점
--   - demo2(갓 가입)와 demo3(탈퇴)은 넣지 않는다. 실서버 시연에 필요 없다.
--   - 비밀번호 해시는 SQL에 적지 않는다. load-demo.sh가 실행할 때 사용자가 입력한 비밀번호로 BCrypt 해시를 만들어 psql 변수 pw_hash로 넘긴다.
--     모든 계정(crowd 포함)이 같은 해시를 쓴다. 이 파일만 따로 돌릴 때도 psql 변수 pw_hash가 있어야 한다.
--   - 가입 시각(created_at)은 모두 60일 전이다(V940과 같음). local의 demo1·demo4·crowd는 서버를 띄운 시각이었는데, 활동 시드에 45일 전 기록까지 있어 가입보다 앞서 보였다.
--   - demo1·demo4의 연령대·성별은 V921의 UPDATE 대신 INSERT에 바로 넣었다.
-- 이메일은 모두 @example.com이다(실제로 메일이 가지 않는다). 활동 새로고침(clear-activity.sql)은 @example.com 계정만 데모 계정으로 본다.
-- 행 순서가 id 순서다(랭킹 동점은 가입 순서(id)로 보인다): demo1, demo4, crowd01~12, demo5~12. local(demo1, demo2, demo3, demo4, crowd, demo5~)과 상대 순서가 같다.
SET TIME ZONE 'Asia/Seoul';

INSERT INTO users (email, password_hash, login_type, nickname, nickname_changed_at, status, onboarding_completed, withdrawn_at, age_group, gender, created_at, updated_at)
SELECT v.email, :'pw_hash', 'EMAIL', v.nickname, NULL, 'ACTIVE', TRUE, NULL, v.age_group, v.gender,
       LOCALTIMESTAMP - INTERVAL '60 days', LOCALTIMESTAMP - INTERVAL '60 days'
FROM (VALUES
    -- V901(+ V921의 연령대·성별)
    (1, 'demo1@example.com', '뽈뽈이', 'TWENTIES', 'MALE'),
    (2, 'demo4@example.com', '종로탐험가', 'THIRTIES', 'FEMALE'),
    -- V921 집계용(그룹별 인기 추천이 채워지게 하는 계정. 랭킹에도 나온다)
    (3, 'crowd01@example.com', '골목산책러', 'TWENTIES', 'MALE'),
    (4, 'crowd02@example.com', '시장탐험대', 'TWENTIES', 'MALE'),
    (5, 'crowd03@example.com', '찻집순례자', 'TWENTIES', 'MALE'),
    (6, 'crowd04@example.com', '낙산러너', 'TWENTIES', 'MALE'),
    (7, 'crowd05@example.com', '서촌기록가', 'TWENTIES', 'FEMALE'),
    (8, 'crowd06@example.com', '미술관나들이', 'TWENTIES', 'FEMALE'),
    (9, 'crowd07@example.com', '한옥사진가', 'TWENTIES', 'FEMALE'),
    (10, 'crowd08@example.com', '주말등산객', 'THIRTIES', 'MALE'),
    (11, 'crowd09@example.com', '대학로단골', 'THIRTIES', 'MALE'),
    (12, 'crowd10@example.com', '성곽길걷기', 'THIRTIES', 'MALE'),
    (13, 'crowd11@example.com', '책읽는오후', 'THIRTIES', 'FEMALE'),
    (14, 'crowd12@example.com', '공원피크닉', 'THIRTIES', 'FEMALE'),
    -- V940 랭킹 확인용(demo9는 연령대, demo12는 성별을 비공개로 골랐다)
    (15, 'demo5@example.com', '북촌산책러', 'TWENTIES', 'FEMALE'),
    (16, 'demo6@example.com', '인사동고양이', 'THIRTIES', 'MALE'),
    (17, 'demo7@example.com', '광화문러너', 'TWENTIES', 'MALE'),
    (18, 'demo8@example.com', '한옥카페덕후', 'FORTIES', 'FEMALE'),
    (19, 'demo9@example.com', '서촌탐방가', 'UNDISCLOSED', 'FEMALE'),
    (20, 'demo10@example.com', '궁궐수집가', 'FIFTIES_PLUS', 'MALE'),
    (21, 'demo11@example.com', '도서관메이트', 'TEENS', 'MALE'),
    (22, 'demo12@example.com', '종로뚜벅이', 'THIRTIES', 'UNDISCLOSED')
) AS v(ord, email, nickname, age_group, gender)
ORDER BY v.ord;

-- 관심 카테고리(고른 순서가 sort_order). V921(demo1, demo4), V940(demo5~12). crowd 계정은 관심 카테고리가 없다(local과 같음)
INSERT INTO user_interests (user_id, category_code, sort_order)
SELECT u.id, v.category_code, v.sort_order
FROM (VALUES
    ('demo1@example.com', 'CAFE', 0),
    ('demo1@example.com', 'HERITAGE', 1),
    ('demo4@example.com', 'PARK', 0),
    ('demo5@example.com', 'HERITAGE', 0),
    ('demo5@example.com', 'CAFE', 1),
    ('demo6@example.com', 'SHOPPING', 0),
    ('demo6@example.com', 'CAFE', 1),
    ('demo6@example.com', 'MUSEUM', 2),
    ('demo7@example.com', 'PARK', 0),
    ('demo7@example.com', 'HERITAGE', 1),
    ('demo8@example.com', 'CAFE', 0),
    ('demo8@example.com', 'LIBRARY', 1),
    ('demo9@example.com', 'SHOPPING', 0),
    ('demo9@example.com', 'PARK', 1),
    ('demo10@example.com', 'HERITAGE', 0),
    ('demo10@example.com', 'MUSEUM', 1),
    ('demo11@example.com', 'LIBRARY', 0),
    ('demo11@example.com', 'MOVIE', 1),
    ('demo12@example.com', 'PARK', 0),
    ('demo12@example.com', 'CAFE', 1),
    ('demo12@example.com', 'SHOPPING', 2)
) AS v(email, category_code, sort_order)
JOIN users u ON u.email = v.email;
