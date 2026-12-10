-- 실서버 데모 계정 추가분(PostgreSQL 17, Flyway 밖): demo13~demo22 10개. 랭킹과 한줄평이 시연 때 비어 보이지 않게 계정을 늘린다(활동은 03-activity.sql).
-- deploy/seed-demo/load-demo.sh가 쓴다.
--   처음 넣기:          02-users.sql 다음, 03-activity.sql 앞에 같은 트랜잭션으로
--   활동 날짜 새로고침:  clear-activity.sql 앞에 같은 트랜잭션으로(--refresh-activity). 이미 운영 중인 DB(데모 계정 22개)에는 이 길로 들어간다
-- 두 번 돌려도 결과가 같다(멱등): 같은 이메일이 이미 있으면 그 계정은 건너뛰고, 관심 카테고리는 이번에 새로 만든 계정에만 넣는다.
--   이미 있는 계정의 닉네임, 연령대, 성별, 관심 카테고리, 프로필 색·사진, 비밀번호는 고치지 않는다(시연 중에 앱에서 바꾼 값이 남는다).
-- 02-users.sql과 다른 점
--   - 비밀번호를 묻지 않는다. psql 변수 pw_hash를 받지 않고 demo1@example.com 행의 password_hash를 그대로 복사한다
--     (모든 데모 계정이 같은 비밀번호를 쓴다. --reset-password는 @example.com 계정을 모두 바꾸므로 그 뒤에도 같다). 해시는 이 파일에 적지 않는다.
--   - 종로 밖 사람들이다: 흑석동·노량진(중앙대 근처), 홍대, 강남, 잠실, 성수, 한강. 연령대·성별·관심 카테고리를 고르게 나눴다.
--   - 연령대·성별에 UNDISCLOSED(비공개)를 쓰지 않는다(지금 온보딩은 비공개를 받지 않는다).
-- 가입 시각(created_at)은 넣는 날 기준 60일 전이다(02와 같음. 활동 시드의 가장 오래된 기록이 45일 전이다).
-- 이메일은 모두 @example.com이라 clear-activity.sql과 --reset-password가 데모 계정으로 본다.
-- 닉네임은 서버 규칙(한글·영문·숫자 2~10자, 금칙어 없음)에 맞고 02-users.sql의 22개와 겹치지 않는다.
-- 행 순서가 id 순서다: demo13 ~ demo22.
SET TIME ZONE 'Asia/Seoul';

-- 임시 표(seed_more_*)는 psql 세션이 끝나면 사라진다. 한 세션에서 이 파일을 두 번 돌리지 않는다(load-demo.sh는 실행마다 새 세션을 쓴다)
CREATE TEMP TABLE seed_more_user (
    ord       INT          NOT NULL,
    email     VARCHAR(255) NOT NULL,
    nickname  VARCHAR(30)  NOT NULL,
    age_group VARCHAR(20)  NOT NULL,
    gender    VARCHAR(20)  NOT NULL
);
CREATE TEMP TABLE seed_more_interest (
    email         VARCHAR(255) NOT NULL,
    category_code VARCHAR(30)  NOT NULL,
    sort_order    INT          NOT NULL
);

-- 계정의 성격(활동은 03-activity.sql의 "추가분" 줄)
--   demo13 흑석카공러      20대 여성  중앙대·노량진 카페와 스터디카페를 아흐레 연속으로 다닌다(소액을 자주)
--   demo14 노량진산책러    30대 남성  사육신공원·고구동산 같은 동네 공원 산책, 가끔 궁
--   demo15 홍대영화광      20대 남성  홍대·연남 영화관과 카페. 오늘 3곳
--   demo16 강남퇴근러      30대 여성  강남·코엑스 퇴근길(영화, 쇼핑, 카페)
--   demo17 잠실나들이      40대 남성  잠실·올림픽공원 가족 나들이. 오늘 3곳
--   demo18 고궁마니아      50대 이상 여성  궁과 박물관만 다녀 점수가 가장 높다(일간·주간·월간 맨 위)
--   demo19 서울숲피크닉    20대 여성  성수·서울숲, 가끔 북촌 한옥 카페
--   demo20 유물탐정        10대 남성  박물관과 유적지 도장 깨기
--   demo21 한강라이더      30대 남성  한강공원을 가끔 한 곳씩(점수가 낮은 쪽)
--   demo22 동네책방지기    40대 여성  동작구 도서관과 동네 카페(점수가 낮은 쪽)
INSERT INTO seed_more_user (ord, email, nickname, age_group, gender) VALUES
(1, 'demo13@example.com', '흑석카공러', 'TWENTIES', 'FEMALE'),
(2, 'demo14@example.com', '노량진산책러', 'THIRTIES', 'MALE'),
(3, 'demo15@example.com', '홍대영화광', 'TWENTIES', 'MALE'),
(4, 'demo16@example.com', '강남퇴근러', 'THIRTIES', 'FEMALE'),
(5, 'demo17@example.com', '잠실나들이', 'FORTIES', 'MALE'),
(6, 'demo18@example.com', '고궁마니아', 'FIFTIES_PLUS', 'FEMALE'),
(7, 'demo19@example.com', '서울숲피크닉', 'TWENTIES', 'FEMALE'),
(8, 'demo20@example.com', '유물탐정', 'TEENS', 'MALE'),
(9, 'demo21@example.com', '한강라이더', 'THIRTIES', 'MALE'),
(10, 'demo22@example.com', '동네책방지기', 'FORTIES', 'FEMALE');

-- 관심 카테고리(고른 순서가 sort_order, 최대 3개). "나와 취향이 비슷한 사람"(한줄평)은 관심 카테고리가 겹치는 사람을 고른다:
-- demo1(카페·유적지)과는 CAFE나 HERITAGE가 있는 demo13·14·15·16·18·19·20·22가, demo4(공원)와는 PARK가 있는 demo14·17·19·21이 겹친다
INSERT INTO seed_more_interest (email, category_code, sort_order) VALUES
('demo13@example.com', 'STUDY_CAFE', 0),
('demo13@example.com', 'CAFE', 1),
('demo13@example.com', 'LIBRARY', 2),
('demo14@example.com', 'PARK', 0),
('demo14@example.com', 'HERITAGE', 1),
('demo15@example.com', 'MOVIE', 0),
('demo15@example.com', 'CAFE', 1),
('demo16@example.com', 'CAFE', 0),
('demo16@example.com', 'SHOPPING', 1),
('demo16@example.com', 'MOVIE', 2),
('demo17@example.com', 'PARK', 0),
('demo17@example.com', 'SHOPPING', 1),
('demo17@example.com', 'MUSEUM', 2),
('demo18@example.com', 'HERITAGE', 0),
('demo18@example.com', 'MUSEUM', 1),
('demo19@example.com', 'PARK', 0),
('demo19@example.com', 'CAFE', 1),
('demo20@example.com', 'MUSEUM', 0),
('demo20@example.com', 'HERITAGE', 1),
('demo20@example.com', 'LIBRARY', 2),
('demo21@example.com', 'PARK', 0),
('demo22@example.com', 'LIBRARY', 0),
('demo22@example.com', 'CAFE', 1);

-- 비밀번호를 복사해 올 demo1이 있는지, 이번에 만들 계정의 닉네임을 다른 계정이 쓰고 있지 않은지 먼저 본다(조용히 넘어가지 않고 오류로 멈춘다)
DO $$
DECLARE
    source_count INT := (SELECT count(*) FROM users WHERE email = 'demo1@example.com' AND password_hash IS NOT NULL);
    taken TEXT := (
        SELECT string_agg(v.nickname, ', ' ORDER BY v.ord)
        FROM seed_more_user v
        WHERE NOT EXISTS (SELECT 1 FROM users e WHERE e.email = v.email)
          AND EXISTS (SELECT 1 FROM users u WHERE lower(u.nickname) = lower(v.nickname))
    );
BEGIN
    IF source_count <> 1 THEN
        RAISE EXCEPTION 'demo1@example.com 계정(비밀번호 해시 포함)이 없다. 02-users.sql을 먼저 넣는다(load-demo.sh, 인자 없이)';
    END IF;
    IF taken IS NOT NULL THEN
        RAISE EXCEPTION '추가 데모 계정의 닉네임을 다른 계정이 이미 쓰고 있다: %. 06-more-users.sql의 닉네임을 바꾼 뒤 다시 돌린다', taken;
    END IF;
END $$;

-- 계정: 같은 이메일이 없을 때만 만든다. 관심 카테고리는 이번에 만든 계정에만 넣는다(이미 있던 계정의 관심 카테고리는 건드리지 않는다)
WITH new_user AS (
    INSERT INTO users (email, password_hash, login_type, nickname, nickname_changed_at, status, onboarding_completed, withdrawn_at, age_group, gender, created_at, updated_at)
    SELECT v.email, s.password_hash, 'EMAIL', v.nickname, NULL, 'ACTIVE', TRUE, NULL, v.age_group, v.gender,
           LOCALTIMESTAMP - INTERVAL '60 days', LOCALTIMESTAMP - INTERVAL '60 days'
    FROM seed_more_user v
    CROSS JOIN (SELECT password_hash FROM users WHERE email = 'demo1@example.com') s
    WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.email = v.email)
    ORDER BY v.ord
    RETURNING id, email
)
INSERT INTO user_interests (user_id, category_code, sort_order)
SELECT n.id, i.category_code, i.sort_order
FROM seed_more_interest i
JOIN new_user n ON n.email = i.email;

-- 확인: 이 파일의 계정 10개가 모두 있어야 한다(이번에 만들었거나 전에 만들어 둔 것)
DO $$
DECLARE
    want INT := (SELECT count(*) FROM seed_more_user);
    got INT := (SELECT count(*) FROM users u JOIN seed_more_user v ON v.email = u.email);
BEGIN
    IF got <> want THEN
        RAISE EXCEPTION '추가 데모 계정이 %개만 있다(%개여야 함)', got, want;
    END IF;
END $$;
