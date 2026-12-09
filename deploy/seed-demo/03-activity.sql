-- 실서버 데모 활동(PostgreSQL 17): 도착 인증, 포인트 내역, 파티 퀘스트(사용자 퀘스트)와 참여·인증, 장소 임무 결과, 한줄평. Flyway 밖이다.
-- deploy/seed-demo/load-demo.sh가 쓴다.
--   처음 넣기:              01-places.sql, 02-users.sql, 06-more-users.sql 다음에 같은 트랜잭션으로
--   활동 날짜 새로고침:      06-more-users.sql, clear-activity.sql 다음에 같은 트랜잭션으로(--refresh-activity). 같은 파일을 다시 쓴다
-- 원본: local 시드 V920(demo1·demo4 인증), V921·V922(집계용 crowd 인증), V930(파티 퀘스트 5개), V940(demo5~12 인증, 사진 보너스, 성공한 퀘스트 RNKB27).
-- 추가분(local 시드에 없다, 실서버 전용): demo13~22(06-more-users.sql)의 인증 85건과 사진·임무 보너스, 한줄평 40개(V950의 차마시는뜰 한줄평 5개 가운데 4개 포함).
--   한줄평과 임무 칸은 마이그레이션 V703~V707이 만든 표와 칸을 쓴다(load-demo.sh가 V707까지 끝났는지 먼저 본다).
--
-- 날짜는 이 파일을 실행한 날(Asia/Seoul) 기준 상대값이다. 발표 날 아침에 --refresh-activity로 다시 넣으면 일간·주간 랭킹과 "오늘 수행" 퀘스트가 그날에 맞는다.
-- H2(DATEADD)를 PostgreSQL로 옮긴 규칙(세션 시간대를 Asia/Seoul로 두므로 CURRENT_DATE, LOCALTIMESTAMP가 한국 시간이다):
--   CAST(DATEADD('DAY', -n, LOCALTIMESTAMP) AS DATE)          → CURRENT_DATE - n
--   DATEADD('MINUTE', m, CAST(<날짜> AS TIMESTAMP))             → CAST(<날짜> AS TIMESTAMP) + m * INTERVAL '1 minute'
--   DATEADD('DAY', n, LOCALTIMESTAMP), DATEADD('SECOND', -1, …) → LOCALTIMESTAMP + n * INTERVAL '1 day', LOCALTIMESTAMP - INTERVAL '1 second'
--
-- local 시드와 다른 점
--   1. 장소 바꿈: 실서버에는 SAMPLE 장소 4곳을 넣지 않으므로(01-places.sql), V940에서 그 장소를 쓰던 인증 7건을 같은 분류의 실제 장소로 바꿨다.
--      분류가 같고 장소 보상값이 없어(카테고리 점수) 점수는 그대로다. 바꾼 장소는 그 계정이 처음 가는 곳이고 다른 시드 계정이 거의 안 가서 인기 추천 집계(3명 이상)도 그대로다.
--        청와대(유적지)                          → 운현궁           demo7 7일 전, demo10 20일 전
--        윤동주문학관(박물관)                    → 국립고궁박물관   demo8 10일 전, demo11 3일 전
--        광화문 동네 카페(샘플)(카페)            → 카페이마         demo7 1일 전, demo8 2일 전
--        스타벅스 종로 일대 매장(샘플)(카페)     → 반쥴             demo8 1일 전
--   2. V930 KHMC67("광화문 카페 같이 인증")은 places에 없는 가짜 카카오 장소(FAKE-1001, 뽈뽈 테스트 카페 광화문점)였다. 실서버에 가짜 장소가 보이지 않게
--      places에 있는 실제 장소 카페이마(광화문 일민미술관 카페)로 만든 퀘스트로 바꿨다. 그래서 "뽈뽈에 없는 새 장소로 만든 퀘스트"는 데모 데이터에 없다
--      (앱에서 카카오 검색으로 장소를 골라 직접 만들면 된다. KAKAO_REST_API_KEY 필요).
--   3. 사진 보너스 인증은 사진 파일이 없다(photo_key NULL, local도 같음).
--   4. id 순서: 도착 인증은 시각 순서로 넣어 id 순서가 시간 순서와 같다(실제 데이터처럼). 포인트 내역도 세 종류(도착, 사진, 퀘스트 보너스)를 한 번에 시각 순서로 넣는다.
--      앱의 활동 일지와 포인트 내역이 id 역순이라 local 시드처럼 어제 보너스가 오늘 인증 위에 보이는 일이 없다.
--   5. 실제 사용자 데이터가 있어도 돌 수 있게 했다:
--      - 포인트 내역은 이 파일이 방금 넣은 인증과 퀘스트에만 만든다(local V920은 completions 전체에서 만들었다).
--      - 시드 파티 퀘스트는 같은 초대 코드가 이미 있으면 다시 만들지 않는다. 새로고침 때 실제 사용자가 참여한 데모 퀘스트는 지우지 않고 남기므로
--        (clear-activity.sql) 그 초대 코드는 건너뛰고, 건너뛴 코드를 NOTICE로 알린다.
--      - 장소 이름이나 계정이 없어 빠지는 줄이 있으면 조용히 넘어가지 않고 오류로 멈춘다(트랜잭션 전체가 취소된다).
--      - 새로고침 때 남겨 둔 데모 인증(실제 사용자가 신고한 데모 한줄평이 달린 인증, clear-activity.sql)과 사용자·장소·날짜가 같은 줄은
--        다시 넣지 않고 NOTICE로 알린다. 그 줄에 달린 사진·임무 보너스도 남아 있는 것을 그대로 둔다.
--        남겨 둔 한줄평을 쓴 계정의 그 장소 시드 한줄평도 다시 넣지 않는다(같은 글이 두 번 보이지 않게). 날짜가 달라진 뒤의 새로고침이면
--        그 계정의 그 장소에 남은 옛 인증과 새 인증이 함께 있고, 남은 인증의 점수만큼 그 계정 점수가 시드보다 높다.
--   6. 추가분(demo13~22의 활동, 임무 결과, 한줄평)은 local 시드에 없다. 규칙은 서버 코드와 같게 맞췄다:
--      - 임무 보너스(MISSION_BONUS 30점)는 임무를 통과한 사진을 인증 뒤 1시간 안에 올렸을 때 받는다(CompletionPolicy). 사진을 올린 것이므로
--        첫 방문이면 사진 보너스(PHOTO_BONUS 50점)도 같은 시각에 함께 받고, 재방문이면 임무 보너스만 받는다. 사진 파일은 없다(3번과 같음).
--      - 임무 코드는 앱의 임무 목록(android ui/mission/PlaceMission.kt)에서 사진을 판정하는 임무만 쓴다. 서버는 코드의 형식만 본다.
--      - 한줄평은 방문(도착 인증) 하나에 하나이고 키워드는 최대 3개, 글은 100자까지다(PlaceReviewService). 키워드 코드는 ReviewTag enum 이름이다.
--      - 추가분의 최근 30일 인증은 demo1(20대 남성)·demo4(30대 여성)의 그룹별 인기 추천(3명 이상)에 새 장소가 생기지 않게 골랐다(아래 1번 주석).
SET TIME ZONE 'Asia/Seoul';

-- 임시 표(seed_*)는 psql 세션이 끝나면 사라진다. load-demo.sh는 실행마다 새 세션을 쓰므로 한 세션에서 이 파일을 두 번 돌리지 않는다
CREATE TEMP TABLE seed_visit (
    ord           INT GENERATED ALWAYS AS IDENTITY,
    email         VARCHAR(255)     NOT NULL,
    days_ago      INT              NOT NULL,
    place_name    VARCHAR(100)     NOT NULL,
    minute_of_day INT              NOT NULL,
    first_visit   BOOLEAN          NOT NULL,
    accuracy_m    DOUBLE PRECISION NOT NULL
);
CREATE TEMP TABLE seed_photo_bonus (
    email      VARCHAR(255) NOT NULL,
    place_name VARCHAR(100) NOT NULL,
    days_ago   INT          NOT NULL
);
-- 임무를 통과한 사진(장소 임무, V707). 사진을 올린 시각 = 인증 시각 + minutes_after분(1시간 안)
CREATE TEMP TABLE seed_mission (
    email         VARCHAR(255) NOT NULL,
    place_name    VARCHAR(100) NOT NULL,
    days_ago      INT          NOT NULL,
    minutes_after INT          NOT NULL
);
-- 한줄평(V703~V706). 그 사람의 그 장소 days_ago일 전 방문에 단다. 쓴 시각 = 인증 시각 + minutes_after분(지금보다 늦으면 지금)
CREATE TEMP TABLE seed_review (
    ord           INT GENERATED ALWAYS AS IDENTITY,
    email         VARCHAR(255) NOT NULL,
    place_name    VARCHAR(100) NOT NULL,
    days_ago      INT          NOT NULL,
    minutes_after INT          NOT NULL,
    share_profile BOOLEAN      NOT NULL, -- 쓴 사람 정보(연령대, 성별, 관심 카테고리) 공개
    content       VARCHAR(100) NULL,     -- NULL이면 키워드만
    tags          VARCHAR(100) NOT NULL  -- 키워드 코드(ReviewTag)를 쉼표로, 1~3개
);
CREATE TEMP TABLE seed_quest_def (
    ord                        INT GENERATED ALWAYS AS IDENTITY,
    share_code                 VARCHAR(6)   NOT NULL,
    creator_email              VARCHAR(255) NOT NULL,
    place_name                 VARCHAR(100) NOT NULL,
    title                      VARCHAR(30)  NOT NULL,
    description                VARCHAR(300) NOT NULL,
    quest_in                   INT          NOT NULL, -- 수행일 = 오늘 + quest_in
    recruit_in                 INT          NOT NULL, -- 모집 마감일 = 오늘 + recruit_in
    capacity                   INT          NOT NULL,
    show_creator_profile       BOOLEAN      NOT NULL,
    created_in                 INT          NOT NULL, -- 만든 시각 = 지금 + created_in일(모두 어제 이전: 하루 만들기 한도 3개가 오늘 만든 것을 센다)
    succeeded_yesterday_minute INT          NULL      -- 성공 시각 = 어제 0시 + 이 분(성공한 퀘스트만)
);
-- 이 파일이 넣은 행(포인트 내역, 참여 행, 임무 결과, 한줄평을 그 행에만 만든다)
CREATE TEMP TABLE seed_completion (id BIGINT PRIMARY KEY);
CREATE TEMP TABLE seed_quest (id BIGINT PRIMARY KEY, share_code VARCHAR(6) NOT NULL);
-- 사용자·장소·날짜가 같은 인증이 이미 있어 넣지 않은 seed_visit 줄(새로고침 때 남겨 둔 인증, 머리말 5번)
CREATE TEMP TABLE seed_skipped_visit (email VARCHAR(255) NOT NULL, place_name VARCHAR(100) NOT NULL, days_ago INT NOT NULL);

-- ── 1. 도착 인증 194건(원본 109 + 추가분 85) ───────────────────────────────────────
-- 형식: (이메일, 며칠 전, 장소 이름, 하루 중 분, 첫 방문, GPS 정확도 m).
-- 점수는 첫 방문이면 장소 보상 전액(장소에 값이 없으면 카테고리 값), 재방문이면 절반(내림). 같은 사용자, 장소, 날짜는 한 번뿐이다(uk_completions_user_place_date).
-- 오늘 기록은 지금보다 앞선 시각으로 맞춘다(미래 시각 방지, V940과 같은 규칙).
INSERT INTO seed_visit (email, days_ago, place_name, minute_of_day, first_visit, accuracy_m) VALUES
-- V920: demo1(1050점, 4건. 경복궁은 비워 둬서 첫 방문 시연이 된다)과 demo4(750점, 3건)의 최근 2주 기록
('demo1@example.com', 9, '창덕궁', 630, TRUE, 12.5),
('demo1@example.com', 6, '북촌한옥마을', 840, TRUE, 12.5),
('demo1@example.com', 3, '창덕궁', 660, FALSE, 12.5),
('demo1@example.com', 2, '정독도서관', 920, TRUE, 12.5),
('demo4@example.com', 12, '경복궁', 780, TRUE, 12.5),
('demo4@example.com', 8, '정독도서관', 960, TRUE, 12.5),
('demo4@example.com', 5, '경복궁', 720, FALSE, 12.5),
-- V921: 집계용 계정의 종로 인증 27건(모두 첫 방문, 그날 13시). 그룹별 인기 추천(최근 30일, 서로 다른 사용자 3명 이상)을 채운다.
--   demo1(20대 남성, 관심 카페·유적지): 20대 남성에게 인기 차마시는뜰(4명), 광장시장(3), 통인시장(3) / 20대에게 인기 차마시는뜰, 서촌 세종마을(4) 등 / 남성에게 인기 차마시는뜰, 광장시장, 낙산공원(4)
--   demo4(30대 여성, 관심 공원): 30대 여성에게 인기 정독도서관(crowd11, crowd12 + demo4 = 3명) / 30대에게 인기 정독도서관, 낙산공원, 마로니에공원(3)
('crowd01@example.com', 3, '차마시는뜰(한옥 찻집)', 780, TRUE, 15.0),
('crowd02@example.com', 5, '차마시는뜰(한옥 찻집)', 780, TRUE, 15.0),
('crowd03@example.com', 8, '차마시는뜰(한옥 찻집)', 780, TRUE, 15.0),
('crowd04@example.com', 12, '차마시는뜰(한옥 찻집)', 780, TRUE, 15.0),
('crowd01@example.com', 6, '광장시장', 780, TRUE, 15.0),
('crowd02@example.com', 9, '광장시장', 780, TRUE, 15.0),
('crowd03@example.com', 14, '광장시장', 780, TRUE, 15.0),
('crowd08@example.com', 4, '광장시장', 780, TRUE, 15.0),
('crowd02@example.com', 2, '통인시장', 780, TRUE, 15.0),
('crowd03@example.com', 11, '통인시장', 780, TRUE, 15.0),
('crowd04@example.com', 16, '통인시장', 780, TRUE, 15.0),
('crowd05@example.com', 1, '서촌 세종마을', 780, TRUE, 15.0),
('crowd06@example.com', 7, '서촌 세종마을', 780, TRUE, 15.0),
('crowd07@example.com', 10, '서촌 세종마을', 780, TRUE, 15.0),
('crowd01@example.com', 18, '서촌 세종마을', 780, TRUE, 15.0),
('crowd05@example.com', 4, '국립현대미술관 서울관', 780, TRUE, 15.0),
('crowd06@example.com', 13, '국립현대미술관 서울관', 780, TRUE, 15.0),
('crowd07@example.com', 20, '국립현대미술관 서울관', 780, TRUE, 15.0),
('crowd08@example.com', 2, '낙산공원', 780, TRUE, 15.0),
('crowd09@example.com', 6, '낙산공원', 780, TRUE, 15.0),
('crowd10@example.com', 15, '낙산공원', 780, TRUE, 15.0),
('crowd04@example.com', 9, '낙산공원', 780, TRUE, 15.0),
('crowd11@example.com', 3, '정독도서관', 780, TRUE, 15.0),
('crowd12@example.com', 8, '정독도서관', 780, TRUE, 15.0),
('crowd09@example.com', 5, '마로니에공원(대학로)', 780, TRUE, 15.0),
('crowd11@example.com', 11, '마로니에공원(대학로)', 780, TRUE, 15.0),
('crowd12@example.com', 17, '마로니에공원(대학로)', 780, TRUE, 15.0),
-- V922: 집계용 계정의 동작구(흑석동 근처) 인증 20건(추천은 요청 위치 2~3km 안 장소만 써서 종로 기록은 동작구에서 안 보인다)
--   demo1: 20대 남성에게 인기 블루포트 중앙대학교점(4명), 고구동산(3), 카공족 중앙대정문점(3) / demo4: 30대에게 인기 사육신공원, 상도근린공원(3)
('crowd01@example.com', 2, '블루포트 중앙대학교점', 780, TRUE, 15.0),
('crowd02@example.com', 4, '블루포트 중앙대학교점', 780, TRUE, 15.0),
('crowd03@example.com', 7, '블루포트 중앙대학교점', 780, TRUE, 15.0),
('crowd04@example.com', 10, '블루포트 중앙대학교점', 780, TRUE, 15.0),
('crowd01@example.com', 5, '고구동산', 780, TRUE, 15.0),
('crowd02@example.com', 9, '고구동산', 780, TRUE, 15.0),
('crowd04@example.com', 13, '고구동산', 780, TRUE, 15.0),
('crowd02@example.com', 6, '카공족 중앙대정문점', 780, TRUE, 15.0),
('crowd03@example.com', 11, '카공족 중앙대정문점', 780, TRUE, 15.0),
('crowd04@example.com', 15, '카공족 중앙대정문점', 780, TRUE, 15.0),
('crowd05@example.com', 3, '스노우플라워 중앙대본점', 780, TRUE, 15.0),
('crowd06@example.com', 8, '스노우플라워 중앙대본점', 780, TRUE, 15.0),
('crowd07@example.com', 12, '스노우플라워 중앙대본점', 780, TRUE, 15.0),
('crowd08@example.com', 4, '사육신공원', 780, TRUE, 15.0),
('crowd09@example.com', 10, '사육신공원', 780, TRUE, 15.0),
('crowd10@example.com', 16, '사육신공원', 780, TRUE, 15.0),
('crowd08@example.com', 7, '상도근린공원', 780, TRUE, 15.0),
('crowd11@example.com', 9, '상도근린공원', 780, TRUE, 15.0),
('crowd12@example.com', 14, '상도근린공원', 780, TRUE, 15.0),
('crowd05@example.com', 17, '상도근린공원', 780, TRUE, 15.0),
-- V940: 랭킹 확인용 demo5~12의 인증 55건. 0~8일 전의 모든 날에 기록이 있어 일간·주간·월간 순위가 서로 다르게 나온다(오늘이 월요일이면 주간=일간, 1일이면 월간=일간).
--   demo5 오늘부터 이레 연속 / demo6 오늘 3곳(일간 1위) / demo7 어제 2곳 + 퀘스트 보너스 / demo8 오늘 한옥 카페 2곳 + 어제 퀘스트 보너스
--   demo9 소액을 꾸준히 / demo10 이번 달 궁궐(월간 1위) + 어제 퀘스트 보너스 / demo11 어제 도서관 + 사진 보너스 / demo12 5일 전 한 번뿐인 새내기
--   (일간 1위, 월간 1위는 이 여덟 계정 안에서다. 추가분의 demo18이 일간·주간·월간 모두 그 위에 온다)
--   [바꿈] 표시는 SAMPLE 장소를 실제 장소로 바꾼 줄이다(머리말 1번).
('demo5@example.com', 40, '경복궁', 596, TRUE, 12.5),
('demo5@example.com', 21, '창덕궁', 740, TRUE, 12.5),
('demo5@example.com', 9, '경복궁', 663, FALSE, 12.5),
('demo5@example.com', 6, '탑골공원', 658, TRUE, 12.5),
('demo5@example.com', 5, '광화문광장', 616, TRUE, 12.5),
('demo5@example.com', 4, '청계천 광화문 구간(청계광장)', 1089, TRUE, 12.5),
('demo5@example.com', 3, '인사동 거리', 1102, TRUE, 12.5),
('demo5@example.com', 2, '통인시장', 1082, TRUE, 12.5),
('demo5@example.com', 1, '낙산공원', 941, TRUE, 12.5),
('demo5@example.com', 0, '북촌한옥마을', 866, TRUE, 12.5),
('demo6@example.com', 41, '서울공예박물관', 950, TRUE, 12.5),
('demo6@example.com', 22, '서울역사박물관', 1094, TRUE, 12.5),
('demo6@example.com', 8, '광장시장', 823, TRUE, 12.5),
('demo6@example.com', 3, '국립민속박물관', 635, TRUE, 12.5),
('demo6@example.com', 0, '인사동 거리', 980, TRUE, 12.5),
('demo6@example.com', 0, '쌈지길', 991, TRUE, 12.5),
('demo6@example.com', 0, '국립현대미술관 서울관', 1035, TRUE, 12.5),
('demo7@example.com', 25, '종묘', 1048, TRUE, 12.5),
('demo7@example.com', 12, '씨네큐브 광화문', 634, TRUE, 12.5),
('demo7@example.com', 7, '운현궁', 719, TRUE, 12.5),                 -- [바꿈] 청와대
('demo7@example.com', 4, '교보문고 광화문점', 703, TRUE, 12.5),
('demo7@example.com', 2, '경복궁', 936, TRUE, 12.5),
('demo7@example.com', 1, '청계천 광화문 구간(청계광장)', 1004, TRUE, 12.5),
('demo7@example.com', 1, '카페이마', 665, TRUE, 12.5),               -- [바꿈] 광화문 동네 카페(샘플)
('demo7@example.com', 0, '광화문광장', 995, TRUE, 12.5),
('demo8@example.com', 23, '씨네큐브 광화문', 684, TRUE, 12.5),
('demo8@example.com', 10, '국립고궁박물관', 1113, TRUE, 12.5),       -- [바꿈] 윤동주문학관
('demo8@example.com', 6, '정독도서관', 912, TRUE, 12.5),
('demo8@example.com', 2, '카페이마', 755, TRUE, 12.5),               -- [바꿈] 광화문 동네 카페(샘플)
('demo8@example.com', 1, '반쥴', 691, TRUE, 12.5),                   -- [바꿈] 스타벅스 종로 일대 매장(샘플)
('demo8@example.com', 0, '어니언 안국(한옥 카페)', 616, TRUE, 12.5),
('demo8@example.com', 0, '차마시는뜰(한옥 찻집)', 627, TRUE, 12.5),
('demo9@example.com', 15, '광장시장', 735, TRUE, 12.5),
('demo9@example.com', 8, '쌈지길', 956, TRUE, 12.5),
('demo9@example.com', 5, '마로니에공원(대학로)', 742, TRUE, 12.5),
('demo9@example.com', 2, '서촌 세종마을', 649, TRUE, 12.5),
('demo9@example.com', 2, '교보문고 광화문점', 671, TRUE, 12.5),
('demo9@example.com', 0, '통인시장', 1124, TRUE, 12.5),
('demo10@example.com', 45, '경복궁', 1046, TRUE, 12.5),
('demo10@example.com', 20, '운현궁', 949, TRUE, 12.5),               -- [바꿈] 청와대
('demo10@example.com', 13, '창경궁', 1082, TRUE, 12.5),
('demo10@example.com', 10, '경희궁', 945, TRUE, 12.5),
('demo10@example.com', 9, '경복궁', 848, FALSE, 12.5),
('demo10@example.com', 8, '성균관', 894, TRUE, 12.5),
('demo10@example.com', 1, '종묘', 1027, TRUE, 12.5),
('demo10@example.com', 0, '창덕궁', 952, TRUE, 12.5),
('demo11@example.com', 30, '서울역사박물관', 563, TRUE, 12.5),
('demo11@example.com', 14, '국립민속박물관', 833, TRUE, 12.5),
('demo11@example.com', 6, '씨네큐브 광화문', 1034, TRUE, 12.5),
('demo11@example.com', 3, '국립고궁박물관', 853, TRUE, 12.5),       -- [바꿈] 윤동주문학관
('demo11@example.com', 1, '정독도서관', 758, TRUE, 12.5),
('demo12@example.com', 33, '보신각', 561, TRUE, 12.5),
('demo12@example.com', 14, '탑골공원', 771, TRUE, 12.5),
('demo12@example.com', 11, '낙산공원', 590, TRUE, 12.5),
('demo12@example.com', 5, '마로니에공원(대학로)', 853, TRUE, 12.5),
-- 추가분: demo13~22(06-more-users.sql)의 인증 85건. 랭킹에 사람이 더 보이고 demo1·demo4와 실제 사용자가 가운데쯤에 끼게 점수를 위아래로 흩었다.
--   목요일에 넣었을 때 랭킹에 나오는 데모 계정(원본 22개 + 추가 10개): 일간 6 → 12명(demo13·14·15·17·18·20이 오늘 기록),
--   주간 13 → 20명(위 여섯과 demo16), 월간 20 → 30명. 주간은 요일마다, 월간은 날짜마다 달라진다(월요일이면 주간 = 일간, 1일이면 월간 = 일간).
--   demo13이 0~8일 전을 하루도 빠짐없이 다녀 추가분만 봐도 모든 날에 기록이 있다(V940 블록과 같은 방식).
--   지역: 흑석동·노량진(demo13·14·22), 홍대·연남(demo15), 강남·코엑스(demo16), 잠실·송파(demo17), 종로·정동(demo18·20), 성수·서울숲(demo19), 한강공원(demo21).
--   장소는 모두 active = TRUE인 곳이다(04-tune-places.sql이 숨긴 곳과 행사 장소는 쓰지 않는다. 아래 확인 블록이 본다).
--   그룹별 인기 추천을 흔들지 않는 규칙: 최근 30일 기록은 어느 장소에서도 연령대·성별 그룹(demo1의 20대 남성·20대·남성, demo4의 30대 여성·30대·여성 포함)의
--   "서로 다른 사용자 3명"을 새로 채우지 않게 했다(이미 3명 이상인 곳은 수만 늘고 구역 안 순서가 그대로다). 그래서 경복궁·정독도서관에는 추가 계정의
--   최근 30일 기록이 없고 한줄평용 방문을 34~36일 전에 두었다. 북촌한옥마을·창덕궁의 최근 기록(demo18·demo20)은 어느 그룹도 3명을 채우지 않는다.
--   demo14(30대 남성)가 사육신공원·고구동산뿐 아니라 블루포트와 카공족에도 한 번씩 간 것도 같은 이유다(남성 구역의 동작구 네 곳이 한 명씩 같이 늘어 순서가 그대로다).
--   demo13 흑석카공러: 오늘까지 아흐레 연속(연속 참여 랭킹에도 나온다). 소액을 자주
('demo13@example.com', 22, '김영삼도서관', 850, TRUE, 10.0),
('demo13@example.com', 15, '고구동산', 1010, TRUE, 10.0),
('demo13@example.com', 8, '블루포트 중앙대학교점', 615, TRUE, 10.0),
('demo13@example.com', 7, '카공족 중앙대정문점', 842, TRUE, 10.0),
('demo13@example.com', 6, '중앙대학교 서울캠퍼스 중앙도서관', 905, TRUE, 10.0),
('demo13@example.com', 5, '스노우플라워 중앙대본점', 968, TRUE, 10.0),
('demo13@example.com', 4, '사계스터디카페 중앙대점', 1125, TRUE, 10.0),
('demo13@example.com', 3, '블루포트 중앙대학교점', 662, FALSE, 10.0),
('demo13@example.com', 2, '카공족 중앙대정문점', 794, FALSE, 10.0),
('demo13@example.com', 1, '도로도로커피숍 노량진점', 703, TRUE, 10.0),
('demo13@example.com', 0, '이공커피 노량진점', 572, TRUE, 10.0),
('demo13@example.com', 0, '블루포트 중앙대학교점', 641, FALSE, 10.0),
--   demo14 노량진산책러: 동네 공원을 걷고 가끔 궁에 간다. 오늘 사육신공원 재방문(오늘 점수가 가장 낮은 쪽)
('demo14@example.com', 33, '창덕궁', 655, TRUE, 14.0),
('demo14@example.com', 27, '용산가족공원', 931, TRUE, 14.0),
('demo14@example.com', 16, '서달산근린공원', 1012, TRUE, 14.0),
('demo14@example.com', 12, '카공족 중앙대정문점', 1178, TRUE, 14.0),
('demo14@example.com', 9, '사육신공원', 437, TRUE, 14.0),
('demo14@example.com', 7, '블루포트 중앙대학교점', 781, TRUE, 14.0),
('demo14@example.com', 6, '송학대공원(노량진근린공원)', 425, TRUE, 14.0),
('demo14@example.com', 5, '이공커피 노량진점', 512, TRUE, 14.0),
('demo14@example.com', 4, '고구동산', 1003, TRUE, 14.0),
('demo14@example.com', 1, '송학대공원(노량진근린공원)', 431, FALSE, 14.0),
('demo14@example.com', 0, '사육신공원', 446, FALSE, 14.0),
--   demo15 홍대영화광: 홍대·연남 영화관과 카페. 오늘 3곳
('demo15@example.com', 31, 'CGV 홍대', 1215, TRUE, 9.0),
('demo15@example.com', 18, '롯데시네마 홍대입구', 1184, TRUE, 9.0),
('demo15@example.com', 8, '롯데시네마 홍대입구', 1236, FALSE, 9.0),
('demo15@example.com', 7, 'CGV 연남', 1142, TRUE, 9.0),
('demo15@example.com', 5, 'AK플라자 홍대', 873, TRUE, 9.0),
('demo15@example.com', 3, '앤트러사이트 서교점', 1020, TRUE, 9.0),
('demo15@example.com', 3, 'CGV 홍대', 1171, FALSE, 9.0),
('demo15@example.com', 0, '와우공원', 548, TRUE, 9.0),
('demo15@example.com', 0, '얼스어스 연남', 634, TRUE, 9.0),
('demo15@example.com', 0, 'KT&G 상상마당 시네마', 742, TRUE, 9.0),
--   demo16 강남퇴근러: 평일 저녁 강남·코엑스. 오늘 기록은 없다
('demo16@example.com', 24, '스타필드 코엑스몰', 1132, TRUE, 16.5),
('demo16@example.com', 24, '별마당도서관 스타필드코엑스몰', 1151, TRUE, 16.5),
('demo16@example.com', 12, '메가박스 코엑스', 1178, TRUE, 16.5),
('demo16@example.com', 8, '썸띵어바웃커피', 1125, TRUE, 16.5),
('demo16@example.com', 5, '루프808', 887, TRUE, 16.5),
('demo16@example.com', 3, '메가박스 강남', 1164, TRUE, 16.5),
('demo16@example.com', 1, '도산근린공원', 1146, TRUE, 16.5),
--   demo17 잠실나들이: 주말 가족 나들이(4·5일 전에 몰아서), 오늘 3곳
('demo17@example.com', 29, '롯데월드 민속박물관', 684, TRUE, 11.5),
('demo17@example.com', 20, '송파나루공원', 912, TRUE, 11.5),
('demo17@example.com', 13, '롯데에비뉴엘 잠실점', 846, TRUE, 11.5),
('demo17@example.com', 5, '한국광고박물관', 652, TRUE, 11.5),
('demo17@example.com', 5, '롯데월드 민속박물관', 743, FALSE, 11.5),
('demo17@example.com', 5, '롯데시네마 월드타워', 915, TRUE, 11.5),
('demo17@example.com', 4, '아시아공원', 668, TRUE, 11.5),
('demo17@example.com', 4, '잠실한강공원', 934, TRUE, 11.5),
('demo17@example.com', 0, '올림픽공원', 561, TRUE, 11.5),
('demo17@example.com', 0, '송파나루공원', 655, FALSE, 11.5),
('demo17@example.com', 0, '롯데백화점 잠실점', 723, TRUE, 11.5),
--   demo18 고궁마니아: 궁과 박물관만 다녀 점수가 가장 높다. 오늘 덕수궁과 서울도서관
('demo18@example.com', 34, '경복궁', 573, TRUE, 8.5),
('demo18@example.com', 19, '창경궁', 621, TRUE, 8.5),
('demo18@example.com', 11, '창덕궁', 608, TRUE, 8.5),
('demo18@example.com', 8, '종묘', 644, TRUE, 8.5),
('demo18@example.com', 5, '조계사', 597, TRUE, 8.5),
('demo18@example.com', 2, '국립고궁박물관', 615, TRUE, 8.5),
('demo18@example.com', 2, '북촌한옥마을', 802, TRUE, 8.5),
('demo18@example.com', 0, '덕수궁', 566, TRUE, 8.5),
('demo18@example.com', 0, '서울도서관', 671, TRUE, 8.5),
--   demo19 서울숲피크닉: 성수·서울숲, 지난 주말에 삼청동. 이번 주 기록은 4일 전이 마지막이다
('demo19@example.com', 32, '북촌한옥마을', 884, TRUE, 13.0),
('demo19@example.com', 26, '서울숲', 792, TRUE, 13.0),
('demo19@example.com', 17, '뚝섬한강공원', 1048, TRUE, 13.0),
('demo19@example.com', 9, '성수동구두테마공원', 765, TRUE, 13.0),
('demo19@example.com', 6, '서울숲', 826, FALSE, 13.0),
('demo19@example.com', 4, '삼청공원', 701, TRUE, 13.0),
('demo19@example.com', 4, '어니언 안국(한옥 카페)', 822, TRUE, 13.0),
--   demo20 유물탐정: 박물관과 유적지를 하나씩 채운다. 오늘 국립한글박물관
('demo20@example.com', 36, '경복궁', 812, TRUE, 12.0),
('demo20@example.com', 23, '국립중앙박물관', 695, TRUE, 12.0),
('demo20@example.com', 14, '대한민국역사박물관', 878, TRUE, 12.0),
('demo20@example.com', 9, '서울공예박물관', 934, TRUE, 12.0),
('demo20@example.com', 6, '북촌한옥마을', 651, TRUE, 12.0),
('demo20@example.com', 3, '성균관', 987, TRUE, 12.0),
('demo20@example.com', 1, '국립중앙박물관', 1004, FALSE, 12.0),
('demo20@example.com', 0, '국립한글박물관', 628, TRUE, 12.0),
--   demo21 한강라이더: 가끔 한강공원 한 곳씩(점수가 낮은 쪽)
('demo21@example.com', 28, '반포한강공원', 1081, TRUE, 20.0),
('demo21@example.com', 14, '여의도한강공원', 1057, TRUE, 20.0),
('demo21@example.com', 8, '송학대공원(노량진근린공원)', 1113, TRUE, 20.0),
('demo21@example.com', 6, '망원한강공원', 1095, TRUE, 20.0),
--   demo22 동네책방지기: 동작구 도서관과 동네 카페(점수가 낮은 쪽)
('demo22@example.com', 35, '정독도서관', 853, TRUE, 15.5),
('demo22@example.com', 25, '서울특별시교육청 동작도서관', 644, TRUE, 15.5),
('demo22@example.com', 12, '까망돌도서관', 902, TRUE, 15.5),
('demo22@example.com', 9, '김영삼도서관', 668, TRUE, 15.5),
('demo22@example.com', 7, '이공커피 노량진점', 936, TRUE, 15.5),
('demo22@example.com', 6, '블루포트 중앙대학교점', 951, TRUE, 15.5);

-- V940 사진 보너스(PHOTO_BONUS 50점): 첫 방문 4건, 인증 20분 뒤에 올린 것으로 한다(마감은 인증 후 1시간). 사진 파일은 없다
-- 추가분 3건(아래 셋): 영화관과 도서관은 앱이 사진을 판정하지 않는 임무라 사진 보너스만 받는다(임무 칸은 NULL)
INSERT INTO seed_photo_bonus (email, place_name, days_ago) VALUES
('demo5@example.com', '창덕궁', 21),
('demo8@example.com', '정독도서관', 6),
('demo10@example.com', '성균관', 8),
('demo11@example.com', '정독도서관', 1),
('demo15@example.com', 'CGV 연남', 7),
('demo16@example.com', '별마당도서관 스타필드코엑스몰', 24),
('demo22@example.com', '까망돌도서관', 12);

-- 추가분: 장소 임무를 통과한 사진 10건(V707의 mission_code, mission_passed와 MISSION_BONUS 30점). 모두 추가 계정의 어제 이전 인증이다
-- (기존 계정의 점수는 바꾸지 않는다. 오늘 인증에 두면 보너스 시각이 지금보다 늦을 수 있다).
--   서버 규칙(CompletionService.uploadPhoto, CompletionPolicy): 사진을 붙일 때 임무 코드와 휴대폰 판정 결과를 같이 적고, 통과이고 인증 뒤 1시간 안이면 30점.
--   첫 방문 8건은 사진 보너스 50점도 같은 시각에 받고(합 80점), 재방문 2건(demo13 블루포트, demo14 송학대공원)은 임무 보너스 30점만 받는다.
--   임무 코드는 도착 인증을 넣은 바로 뒤에 장소 분류로 정한다(앱 PlaceMission.kt의 판정하는 임무). 사진 파일은 없어 photo_key는 NULL로 둔다(머리말 3번).
--   앱에서는 포인트 내역의 "임무 보너스" 거르기와 방문 줄의 "사진·임무 보너스 포함", 활동 일지의 합계 점수로 보인다.
INSERT INTO seed_mission (email, place_name, days_ago, minutes_after) VALUES
('demo13@example.com', '카공족 중앙대정문점', 7, 6),
('demo13@example.com', '블루포트 중앙대학교점', 3, 9),
('demo13@example.com', '도로도로커피숍 노량진점', 1, 12),
('demo14@example.com', '사육신공원', 9, 14),
('demo14@example.com', '송학대공원(노량진근린공원)', 1, 8),
('demo17@example.com', '아시아공원', 4, 21),
('demo18@example.com', '종묘', 8, 17),
('demo18@example.com', '북촌한옥마을', 2, 26),
('demo19@example.com', '어니언 안국(한옥 카페)', 4, 11),
('demo20@example.com', '성균관', 3, 15);

-- 추가분: 한줄평 40개(place_reviews, place_review_tags). 형식: (이메일, 장소, 방문이 며칠 전, 인증 몇 분 뒤에 썼는지, 쓴 사람 정보 공개, 글, 키워드).
--   시연 장소에 3~5개씩 몰았다: 경복궁 5, 북촌한옥마을 4, 창덕궁 4, 정독도서관 4, 차마시는뜰 4, 블루포트 중앙대학교점 4, 고구동산 3, 사육신공원 3,
--   이공커피 노량진점 3(시연 휴대폰 위치에서 가장 가까운 카페). 나머지 6개는 홍대·강남·잠실·정동·성수·용산에 하나씩이다.
--   7개는 글 없이 키워드만 있다. 쓴 사람 정보 공개(share_profile)는 30개가 켰다. 사진은 없다. demo1·demo4는 한줄평이 없다(시연에서 직접 쓴다).
--   차마시는뜰 4개는 local 시드 V950의 글이다(V950의 5개 가운데 crowd02 것은 뺐고, demo8의 키워드 4개는 서비스 한도 3개에 맞춰 줄였다.
--   V950이 crowd01~04에 넣는 관심 카테고리는 넣지 않는다. 기존 계정 행은 고치지 않는다).
--   "나와 취향이 비슷한 사람"(SimilarReviewPicker): 그 장소의 숨기지 않은, 쓴 사람 정보를 공개한 남의 한줄평 가운데 쓴 사람과 보는 사람의 관심 카테고리가
--   하나 이상 겹치는 것을 쓴 사람마다 하나씩, (겹친 수 x 2 + 연령대가 같으면 1)이 큰 순으로 최대 3개 고른다. 관심 카테고리가 없는 crowd 계정은 뽑히지 않는다.
--   demo1(20대, 카페·유적지)에게 장소마다 비지 않게 공개 한줄평을 넣었다(괄호 안은 점수):
--     경복궁 demo5(5)·demo7(3)·demo18(2) / 북촌한옥마을 demo5(5)·demo19(3)·demo20(2) / 창덕궁 demo5(5)·demo18(2)·demo14(2)
--     정독도서관 demo8(2)·demo22(2) / 차마시는뜰 demo8(2) / 블루포트 demo13(3)·demo22(2) / 고구동산 demo13(3)·demo14(2)
--     사육신공원 demo14(2) / 이공커피 노량진점 demo13(3)·demo14(2)·demo22(2)
--   demo4(30대, 공원)에게는 경복궁 demo7, 북촌한옥마을 demo19, 창덕궁·고구동산·사육신공원·이공커피 demo14가 뽑힌다(정독도서관, 차마시는뜰, 블루포트는 비어 있다).
INSERT INTO seed_review (email, place_name, days_ago, minutes_after, share_profile, content, tags) VALUES
-- 경복궁 5
('demo10@example.com', '경복궁', 45, 95, TRUE, '근정전 앞에 서면 왜 법궁인지 알겠어요. 해설 시간에 맞춰 가세요', 'GUIDE,SIGHTS,INFORMATIVE'),
('demo5@example.com', '경복궁', 40, 40, TRUE, '경회루 연못에 비친 하늘이 예뻐서 한참 서 있었어요', 'PHOTO_SPOT,TRADITIONAL,WALK'),
('demo20@example.com', '경복궁', 36, 130, FALSE, NULL, 'INFORMATIVE,SPACIOUS,FRIENDS'),
('demo18@example.com', '경복궁', 34, 150, TRUE, '아침 일찍 가면 한적해요. 수문장 교대식도 꼭 보세요', 'MORNING,SIGHTS,PARENTS'),
('demo7@example.com', '경복궁', 2, 35, TRUE, '달리기 전에 한 바퀴 걸었는데 생각보다 훨씬 넓어요', 'SPACIOUS,WALK'),
-- 북촌한옥마을 4
('demo19@example.com', '북촌한옥마을', 32, 55, TRUE, '골목마다 한옥 지붕이 겹쳐 보여서 사진이 잘 나와요', 'PHOTO_SPOT,SENTIMENTAL,COUPLE'),
('demo20@example.com', '북촌한옥마을', 6, 70, TRUE, '언덕이 꽤 있어요. 편한 신발 신고 가세요', 'WALK,SIGHTS'),
('demo18@example.com', '북촌한옥마을', 2, 45, FALSE, NULL, 'TRADITIONAL,QUIET,WALK'),
('demo5@example.com', '북촌한옥마을', 0, 25, TRUE, '오늘도 산책 겸 다녀왔어요. 주민들이 사는 곳이라 조용히 걸어요', 'WALK,QUIET'),
-- 창덕궁 4
('demo14@example.com', '창덕궁', 33, 110, TRUE, '후원 예약은 금방 마감돼요. 궁만 둘러봐도 충분히 좋았어요', 'TRADITIONAL,RELAXED,SEASONAL'),
('demo5@example.com', '창덕궁', 21, 60, TRUE, '단풍 들 때 제일 예쁜 궁이에요', 'SEASONAL,PHOTO_SPOT'),
('demo18@example.com', '창덕궁', 11, 125, TRUE, '낙선재 쪽이 조용해서 오래 머물렀어요. 해설 듣는 걸 추천해요', 'GUIDE,QUIET,LONG_STAY'),
('demo10@example.com', '창덕궁', 0, 30, FALSE, NULL, 'TRADITIONAL,SIGHTS,INFORMATIVE'),
-- 정독도서관 4
('demo22@example.com', '정독도서관', 35, 140, TRUE, '오래된 도서관 특유의 분위기가 좋아요. 정원 산책도 추천', 'TRADITIONAL,WALK,SOLO'),
('crowd12@example.com', '정독도서관', 8, 50, FALSE, NULL, 'QUIET,REST,SOLO'),
('demo8@example.com', '정독도서관', 6, 90, TRUE, '열람실이 조용하고 창밖으로 북촌이 보여요', 'QUIET,CLEAN,VIEW'),
('demo11@example.com', '정독도서관', 1, 180, TRUE, '시험 기간엔 자리가 빨리 차요. 오전에 가세요', 'MORNING,SEATING,FRIENDS'),
-- 차마시는뜰(한옥 찻집) 4 (V950)
('crowd04@example.com', '차마시는뜰(한옥 찻집)', 12, 40, FALSE, '산책하다 들러서 쉬어 가기 좋아요', 'QUIET,COZY,REST'),
('crowd03@example.com', '차마시는뜰(한옥 찻집)', 8, 30, TRUE, '한옥 처마 아래 자리가 사진 맛집', 'TRADITIONAL,PHOTO_SPOT'),
('crowd01@example.com', '차마시는뜰(한옥 찻집)', 3, 55, TRUE, '마당에 앉아 차 마시니까 시간이 천천히 가요', 'TRADITIONAL,COZY,RELAXED'),
('demo8@example.com', '차마시는뜰(한옥 찻집)', 0, 20, TRUE, '창가 자리가 아늑하고 차가 맛있어요', 'TRADITIONAL,COZY,QUIET'),
-- 블루포트 중앙대학교점 4
('crowd04@example.com', '블루포트 중앙대학교점', 10, 25, TRUE, '수업 사이에 들르기 좋아요. 콘센트 자리가 많아요', 'SEATING,QUICK_STOP'),
('demo22@example.com', '블루포트 중앙대학교점', 6, 75, TRUE, '학생들 사이에서 책 읽다 왔어요. 커피가 싸고 맛있어요', 'VALUE,LIVELY,SOLO'),
('demo13@example.com', '블루포트 중앙대학교점', 3, 100, TRUE, '공강 때마다 오는 곳. 창가 자리가 제일 좋아요', 'COZY,SEATING,FRIENDS'),
('crowd01@example.com', '블루포트 중앙대학교점', 2, 15, FALSE, NULL, 'VALUE,FRIENDS'),
-- 고구동산 3
('demo13@example.com', '고구동산', 15, 35, TRUE, '노을 질 때 올라가면 한강이 다 보여요', 'VIEW,NIGHT,WALK'),
('crowd02@example.com', '고구동산', 9, 20, TRUE, NULL, 'VIEW,WALK,REST'),
('demo14@example.com', '고구동산', 4, 45, TRUE, '동네 뒷산인데 전망이 기대 이상이에요', 'VIEW,WALK,QUICK_STOP'),
-- 사육신공원 3
('crowd10@example.com', '사육신공원', 16, 30, FALSE, NULL, 'QUIET,WALK'),
('demo14@example.com', '사육신공원', 9, 50, TRUE, '한강 쪽 전망대가 숨은 명소예요. 역사 공부도 돼요', 'VIEW,INFORMATIVE,WALK'),
('crowd08@example.com', '사육신공원', 4, 40, TRUE, '산책로가 깔끔하고 벤치가 많아요', 'CLEAN,REST,WALK'),
-- 이공커피 노량진점 3
('demo22@example.com', '이공커피 노량진점', 7, 85, TRUE, '조용해서 작업하기 좋은 카페예요. 라떼 추천', 'QUIET,COZY,SOLO'),
('demo14@example.com', '이공커피 노량진점', 5, 30, TRUE, '산책하고 들르는 곳인데 사장님이 친절해요', 'KIND,QUICK_STOP'),
('demo13@example.com', '이공커피 노량진점', 0, 40, TRUE, '노량진에서 드물게 자리가 넉넉해요', 'SEATING,VALUE,FRIENDS'),
-- 그 밖의 지역 6
('demo15@example.com', 'CGV 홍대', 31, 160, TRUE, '심야 영화를 보고 나와도 주변이 밝아서 좋아요', 'NIGHT,TRANSIT,FRIENDS'),
('demo19@example.com', '서울숲', 26, 120, TRUE, '돗자리 펴고 누워 있기 좋아요. 주말엔 사람이 많아요', 'REST,SPACIOUS,FRIENDS'),
('demo16@example.com', '별마당도서관 스타필드코엑스몰', 24, 35, FALSE, '퇴근하고 잠깐 앉아 있기 좋아요. 사진은 2층에서 찍으세요', 'PHOTO_SPOT,SPACIOUS,QUICK_STOP'),
('demo20@example.com', '국립중앙박물관', 23, 200, TRUE, '하루에 다 못 봐요. 사유의 방은 꼭 가 보세요', 'INFORMATIVE,SIGHTS,LONG_STAY'),
('demo17@example.com', '올림픽공원', 0, 50, FALSE, '아이들이 뛰어놀기 좋아요. 나홀로나무 앞은 사진 명소예요', 'KIDS,FAMILY,PHOTO_SPOT'),
('demo18@example.com', '덕수궁', 0, 60, FALSE, '석조전에서 돌담길까지 묶어서 걸으면 반나절 코스예요', 'WALK,SIGHTS,PARENTS');

-- ── 2. 파티 퀘스트 6개 ────────────────────────────────────────────────────────────
-- V930(모집 중 3, 오늘 수행 1, 끝남 1). 초대 코드는 헷갈리는 글자(0, O, 1, I)를 뺀 6자리다. 장소 스냅숏은 places 값을 그대로 복사한다.
--   BCHG34  demo4 "북촌 골목 사진 산책"(그저께 수행, 사흘 전 마감). demo1이 참여했지만 아무도 인증하지 않아 끝났다: 내 퀘스트 목록에는 보이고 진행 중·공개 목록에는 안 보임
--   GBGJ23  demo4 "경복궁 같이 산책"(모레 수행, 내일까지 모집). demo1은 아직 참여 안 함: 공개 목록이나 코드로 찾아 참여하는 시연
--   JDLB45  demo1 "정독도서관 조용히 책 읽기"(3일 뒤 수행, 모레까지 모집): 내가 만든 퀘스트 시연
--   SCHJ89  demo4 "서촌 시장 구경"(5일 뒤 수행, 3일 뒤까지 모집, 내 정보 공개 끔): 만든 사람 정보 가림 시연
--   KHMC67  demo4 "광화문 카페 같이 인증"(오늘 수행, 어제 마감). demo1이 참여해 있고 demo4는 오늘 이미 인증했다:
--           demo1이 카페이마(광화문)에서 인증하면 두 번째 인증이라 성공하고 둘 다 100점을 받는 시연. [바꿈] 원본은 places에 없는 FAKE-1001 장소(머리말 2번)
-- V940
--   RNKB27  demo7 "광화문광장 저녁 러닝"(어제 수행, 그저께 마감, 어제 19:20 성공). demo8, demo10이 참여했고 셋 다 인증해 각자 성공 보너스 100점을 받았다.
--           성공한 퀘스트라 공개 목록에 안 나오고 참여자에게만 보인다(demo1, demo4는 없다)
-- 순서는 local과 같다(V930의 넣는 순서, 그다음 V940).
INSERT INTO seed_quest_def (share_code, creator_email, place_name, title, description, quest_in, recruit_in, capacity, show_creator_profile, created_in, succeeded_yesterday_minute) VALUES
('BCHG34', 'demo4@example.com', '북촌한옥마을', '북촌 골목 사진 산책', '북촌 골목에서 사진을 찍고 같이 인증해요.', -2, -3, 3, TRUE, -5, NULL),
('GBGJ23', 'demo4@example.com', '경복궁', '경복궁 같이 산책', '경복궁에서 만나 한 바퀴 돌아요. 편한 신발을 신고 오세요!', 2, 1, 4, TRUE, -1, NULL),
('JDLB45', 'demo1@example.com', '정독도서관', '정독도서관 조용히 책 읽기', '각자 책을 읽고 도서관 앞에서 인증해요.', 3, 2, 3, TRUE, -1, NULL),
('SCHJ89', 'demo4@example.com', '통인시장', '서촌 시장 구경', '통인시장에서 도시락 카페 구경해요. 내 정보 공개를 끈 퀘스트입니다.', 5, 3, 5, FALSE, -1, NULL),
('KHMC67', 'demo4@example.com', '카페이마', '광화문 카페 같이 인증', '카페 앞에서 같이 인증하면 둘 다 점수를 받아요.', 0, -1, 3, TRUE, -2, NULL),
('RNKB27', 'demo7@example.com', '광화문광장', '광화문광장 저녁 러닝', '광화문광장에서 만나 가볍게 한 바퀴 달려요. 둘 이상 인증하면 성공!', -1, -2, 4, TRUE, -3, 1160);

-- 시드가 가리키는 계정과 장소가 모두 있고, 장소 이름이 places에서 하나뿐인지 먼저 본다(이름으로 조인하므로 겹치면 인증이 두 번 들어간다)
-- 인증 장소가 숨긴 곳이나 기간 한정 장소가 아닌지, 사진·임무·한줄평 줄이 seed_visit의 방문을 가리키는지, 임무와 한줄평이 서버 규칙에 맞는지도 본다
DO $$
DECLARE
    missing_email TEXT;
    bad_place TEXT;
    hidden_place TEXT;
    no_visit TEXT;
    bad_bonus TEXT;
    bad_mission TEXT;
    bad_review TEXT;
    bad_tag TEXT;
    -- 한줄평 키워드 코드(서버 ReviewTag enum 이름). 여기에 없는 코드가 DB에 들어가면 서버가 그 장소의 한줄평 목록을 읽지 못한다
    known_tags CONSTANT TEXT[] := ARRAY[
        'COZY', 'QUIET', 'RELAXED', 'LIVELY', 'SENTIMENTAL', 'TRADITIONAL', 'TRENDY', 'UNIQUE',
        'SOLO', 'FRIENDS', 'COUPLE', 'FAMILY', 'KIDS', 'PARENTS', 'PET',
        'INFORMATIVE', 'SIGHTS', 'HANDS_ON', 'PHOTO_SPOT', 'VIEW', 'WALK', 'REST',
        'CLEAN', 'SPACIOUS', 'SEATING', 'RESTROOM', 'TRANSIT', 'PARKING', 'ACCESSIBLE',
        'KIND', 'GUIDE', 'VALUE',
        'MORNING', 'NIGHT', 'RAINY_DAY', 'SEASONAL', 'QUICK_STOP', 'LONG_STAY'];
BEGIN
    SELECT string_agg(DISTINCT e.email, ', ') INTO missing_email
    FROM (SELECT email FROM seed_visit UNION SELECT email FROM seed_photo_bonus UNION SELECT creator_email FROM seed_quest_def
          UNION SELECT email FROM seed_mission UNION SELECT email FROM seed_review) e
    WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.email = e.email);
    IF missing_email IS NOT NULL THEN
        RAISE EXCEPTION '데모 계정이 없다: %. 02-users.sql과 06-more-users.sql을 먼저 넣는다', missing_email;
    END IF;

    SELECT string_agg(n.place_name || '(' || (SELECT count(*) FROM places p WHERE p.name = n.place_name) || '곳)', ', ') INTO bad_place
    FROM (SELECT place_name FROM seed_visit UNION SELECT place_name FROM seed_photo_bonus UNION SELECT place_name FROM seed_quest_def
          UNION SELECT place_name FROM seed_mission UNION SELECT place_name FROM seed_review) n
    WHERE (SELECT count(*) FROM places p WHERE p.name = n.place_name) <> 1;
    IF bad_place IS NOT NULL THEN
        RAISE EXCEPTION '장소 이름이 places에 없거나 여러 곳이다: %. 01-places.sql을 확인한다', bad_place;
    END IF;

    -- 인증 장소는 지금 열린 곳만 쓴다: 숨긴 곳(active = FALSE, 04-tune-places.sql)과 기간 한정 장소(행사)는 안 된다
    SELECT string_agg(DISTINCT p.name, ', ') INTO hidden_place
    FROM seed_visit v JOIN places p ON p.name = v.place_name
    WHERE NOT p.active OR p.available_from IS NOT NULL OR p.available_until IS NOT NULL;
    IF hidden_place IS NOT NULL THEN
        RAISE EXCEPTION '숨긴 장소나 기간 한정 장소에 데모 인증을 넣으려 했다: %. 04-tune-places.sql이 숨기지 않는 장소로 바꾼다', hidden_place;
    END IF;

    -- 사진 보너스, 임무, 한줄평은 seed_visit에 있는 방문(계정, 장소, 날짜)에만 단다. 한 방문에 사진 줄과 임무 줄을 같이 두지 않고, 한줄평은 방문 하나에 하나다
    SELECT string_agg(x.what || ' ' || x.email || ' ' || x.place_name || ' ' || x.days_ago || '일 전(' || x.visits || '건)', ', ') INTO no_visit
    FROM (
        SELECT t.what, t.email, t.place_name, t.days_ago,
               (SELECT count(*) FROM seed_visit v WHERE v.email = t.email AND v.place_name = t.place_name AND v.days_ago = t.days_ago) AS visits,
               count(*) AS same_rows
        FROM (SELECT '사진' AS what, email, place_name, days_ago FROM seed_photo_bonus
              UNION ALL SELECT '사진', email, place_name, days_ago FROM seed_mission
              UNION ALL SELECT '한줄평', email, place_name, days_ago FROM seed_review) t
        GROUP BY t.what, t.email, t.place_name, t.days_ago
    ) x
    WHERE x.visits <> 1 OR x.same_rows <> 1;
    IF no_visit IS NOT NULL THEN
        RAISE EXCEPTION '사진·임무·한줄평 줄이 seed_visit의 방문 하나와 맞지 않는다(없거나 겹침): %', no_visit;
    END IF;

    -- 사진 보너스는 첫 방문만 받는다(재방문은 0점). 보너스 시각이 지금보다 늦지 않게 사진과 임무는 어제 이전 방문에만 둔다
    SELECT string_agg(t.email || ' ' || t.place_name || ' ' || t.days_ago || '일 전', ', ') INTO bad_bonus
    FROM (SELECT email, place_name, days_ago, TRUE AS photo_only FROM seed_photo_bonus
          UNION ALL SELECT email, place_name, days_ago, FALSE FROM seed_mission) t
    JOIN seed_visit v ON v.email = t.email AND v.place_name = t.place_name AND v.days_ago = t.days_ago
    WHERE t.days_ago < 1 OR (t.photo_only AND NOT v.first_visit);
    IF bad_bonus IS NOT NULL THEN
        RAISE EXCEPTION '사진 보너스가 재방문에 있거나, 사진·임무가 오늘 방문에 있다: %', bad_bonus;
    END IF;

    -- 임무 보너스는 인증 뒤 1시간 안에 올린 사진만 받고, 앱이 사진을 판정하는 분류의 장소에만 임무 통과 기록이 생긴다
    SELECT string_agg(m.email || ' ' || m.place_name || '(' || c.code || ', ' || m.minutes_after || '분 뒤)', ', ') INTO bad_mission
    FROM seed_mission m
    JOIN places p ON p.name = m.place_name
    JOIN place_categories c ON c.id = p.category_id
    WHERE m.minutes_after NOT BETWEEN 0 AND 60 OR c.code NOT IN ('CAFE', 'PARK', 'STUDY_CAFE', 'HERITAGE', 'MUSEUM');
    IF bad_mission IS NOT NULL THEN
        RAISE EXCEPTION '임무 줄이 규칙에 맞지 않는다(1시간 안, 판정하는 분류의 장소): %', bad_mission;
    END IF;

    -- 한줄평: 계정·장소마다 하나, 키워드 1~3개(같은 키워드 두 번 금지), 글은 없거나 앞뒤 공백 없는 1~100자, 쓴 시각이 인증보다 앞서지 않게
    SELECT string_agg(r.email || ' ' || r.place_name, ', ') INTO bad_review
    FROM seed_review r
    WHERE cardinality(string_to_array(r.tags, ',')) NOT BETWEEN 1 AND 3
       OR cardinality(string_to_array(r.tags, ',')) <> (SELECT count(DISTINCT t) FROM unnest(string_to_array(r.tags, ',')) AS t)
       OR r.content = '' OR r.content <> btrim(r.content)
       OR r.minutes_after < 0
       OR (SELECT count(*) FROM seed_review o WHERE o.email = r.email AND o.place_name = r.place_name) <> 1;
    IF bad_review IS NOT NULL THEN
        RAISE EXCEPTION '한줄평 줄이 규칙에 맞지 않는다(계정·장소마다 하나, 키워드 1~3개, 글은 없거나 1~100자): %', bad_review;
    END IF;
    SELECT string_agg(DISTINCT t, ', ') INTO bad_tag
    FROM seed_review r, unnest(string_to_array(r.tags, ',')) AS t
    WHERE t <> ALL (known_tags);
    IF bad_tag IS NOT NULL THEN
        RAISE EXCEPTION '서버 ReviewTag에 없는 한줄평 키워드 코드: %', bad_tag;
    END IF;
END $$;

-- 사용자·장소·날짜가 같은 인증이 이미 있는 줄은 넣지 않는다(uk_completions_user_place_date). 새로고침 때 clear-activity.sql이 남겨 둔 데모 인증
-- (실제 사용자가 신고한 데모 한줄평이 달린 것)이 날짜가 밀려 시드 줄과 겹칠 때만 생긴다. 처음 넣을 때는 한 줄도 없다
INSERT INTO seed_skipped_visit (email, place_name, days_ago)
SELECT v.email, v.place_name, v.days_ago
FROM seed_visit v
JOIN users u ON u.email = v.email
JOIN places p ON p.name = v.place_name
WHERE EXISTS (SELECT 1 FROM completions e WHERE e.user_id = u.id AND e.place_id = p.id AND e.completion_date = CURRENT_DATE - v.days_ago);

-- 도착 인증: 시각 순서(같은 시각이면 위 목록 순서)로 넣는다
WITH ins AS (
    INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point, lat, lng, accuracy_m)
    SELECT x.user_id, x.place_id, x.completion_date, x.completed_at, x.first_visit, x.earned_point, x.lat, x.lng, x.accuracy_m
    FROM (
        SELECT u.id AS user_id, p.id AS place_id, CURRENT_DATE - v.days_ago AS completion_date,
               GREATEST(CAST(CURRENT_DATE - v.days_ago AS TIMESTAMP),
                        LEAST(CAST(CURRENT_DATE - v.days_ago AS TIMESTAMP) + v.minute_of_day * INTERVAL '1 minute',
                              LOCALTIMESTAMP - INTERVAL '1 second')) AS completed_at,
               v.first_visit,
               CASE WHEN v.first_visit THEN COALESCE(p.reward_point, c.reward_point) ELSE COALESCE(p.reward_point, c.reward_point) / 2 END AS earned_point,
               p.lat, p.lng, v.accuracy_m, v.ord
        FROM seed_visit v
        JOIN users u ON u.email = v.email
        JOIN places p ON p.name = v.place_name
        JOIN place_categories c ON c.id = p.category_id
        WHERE NOT EXISTS (SELECT 1 FROM seed_skipped_visit s WHERE s.email = v.email AND s.place_name = v.place_name AND s.days_ago = v.days_ago)
    ) x
    ORDER BY x.completed_at, x.ord
    RETURNING id
)
INSERT INTO seed_completion (id) SELECT id FROM ins;

-- 장소 임무 결과(V707): 임무를 통과한 사진이 붙은 것으로 적는다. 코드는 앱이 그날 그 장소에 내는 임무다(android ui/mission/PlaceMission.kt의 missionFor).
--   카페는 임무가 둘이라 (장소 id + 1970-01-01부터의 날 수)가 짝수면 CAFE_DRINK, 홀수면 CAFE_DESSERT다. 나머지 분류는 임무가 하나다.
--   사진 파일이 없어 photo_key, photo_uploaded_at은 NULL로 둔다(머리말 3번). 넣지 않은 방문(seed_skipped_visit)은 건드리지 않는다
UPDATE completions c
SET mission_code = CASE cat.code
                       WHEN 'CAFE' THEN CASE WHEN (c.place_id + (c.completion_date - DATE '1970-01-01')) % 2 = 0 THEN 'CAFE_DRINK' ELSE 'CAFE_DESSERT' END
                       WHEN 'PARK' THEN 'PARK_SKY_TREE'
                       WHEN 'STUDY_CAFE' THEN 'STUDY_CAFE_SEAT'
                       WHEN 'HERITAGE' THEN 'HERITAGE_ROOF_SKY'
                       WHEN 'MUSEUM' THEN 'MUSEUM_EXHIBIT'
                   END,
    mission_passed = TRUE
FROM seed_mission m
JOIN users u ON u.email = m.email
JOIN places p ON p.name = m.place_name
JOIN place_categories cat ON cat.id = p.category_id
WHERE c.user_id = u.id AND c.place_id = p.id AND c.completion_date = CURRENT_DATE - m.days_ago
  AND c.id IN (SELECT id FROM seed_completion);

-- 파티 퀘스트: 같은 초대 코드가 이미 있으면(새로고침 때 남겨 둔 퀘스트) 건너뛴다
WITH ins AS (
    INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description,
                             quest_date, recruit_until, capacity, show_creator_profile, share_code, succeeded_at, created_at, updated_at)
    SELECT u.id, p.id, p.kakao_place_id, p.name, p.address, p.lat, p.lng, p.radius_m, c.code, d.title, d.description,
           CURRENT_DATE + d.quest_in, CURRENT_DATE + d.recruit_in, d.capacity, d.show_creator_profile, d.share_code,
           t.succeeded_at, t.created_at, COALESCE(t.succeeded_at, t.created_at)
    FROM seed_quest_def d
    CROSS JOIN LATERAL (
        SELECT CAST(CURRENT_DATE - 1 AS TIMESTAMP) + d.succeeded_yesterday_minute * INTERVAL '1 minute' AS succeeded_at,
               LOCALTIMESTAMP + d.created_in * INTERVAL '1 day' AS created_at
    ) t
    JOIN users u ON u.email = d.creator_email
    JOIN places p ON p.name = d.place_name
    JOIN place_categories c ON c.id = p.category_id
    WHERE NOT EXISTS (SELECT 1 FROM user_quests q WHERE q.share_code = d.share_code)
    ORDER BY d.ord
    RETURNING id, share_code
)
INSERT INTO seed_quest (id, share_code) SELECT id, share_code FROM ins;

-- ── 3. 파티 퀘스트 참여와 인증 ─────────────────────────────────────────────────────
-- V930: 만든 사람은 늘 첫 참여자다(참여 시각 = 만든 시각)
INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at)
SELECT q.id, q.creator_id, TRUE, q.created_at
FROM user_quests q JOIN seed_quest s ON s.id = q.id
WHERE s.share_code IN ('BCHG34', 'GBGJ23', 'JDLB45', 'SCHJ89', 'KHMC67')
ORDER BY q.id;

-- V930: KHMC67, BCHG34에는 demo1이 참여해 있다(만든 지 하루 뒤, 모집 마감 전)
INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at)
SELECT q.id, u.id, FALSE, q.created_at + INTERVAL '1 day'
FROM user_quests q JOIN seed_quest s ON s.id = q.id, users u
WHERE s.share_code IN ('KHMC67', 'BCHG34') AND u.email = 'demo1@example.com'
ORDER BY q.id;

-- V930: KHMC67의 demo4는 오늘(수행일) 이미 인증했다. 시각은 오늘 0시와 한 시간 전 가운데 늦은 것(자정 직후에 돌려도 수행일 안), 좌표는 퀘스트 장소
UPDATE user_quest_members m
SET verified_at = GREATEST(CAST(CURRENT_DATE AS TIMESTAMP), LOCALTIMESTAMP - INTERVAL '1 hour'),
    verified_lat = q.lat, verified_lng = q.lng, verified_accuracy_m = 12.5
FROM user_quests q JOIN seed_quest s ON s.id = q.id
WHERE m.user_quest_id = q.id AND s.share_code = 'KHMC67'
  AND m.user_id = (SELECT id FROM users WHERE email = 'demo4@example.com');

-- V940: RNKB27 참여자 3명. 어제 19:10, 19:20, 19:30에 광장에서 인증했다. 두 번째 인증(19:20)이 성공 시각이라 앞의 두 사람은 그때 받았고,
-- 성공 뒤에 인증한 세 번째 사람은 인증하면서 받았다(받은 시각 = 인증 시각과 성공 시각 가운데 늦은 것)
INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at, verified_at, verified_lat, verified_lng, verified_accuracy_m, reward_point, rewarded_at)
SELECT q.id, u.id, v.is_creator,
       CASE WHEN v.is_creator THEN q.created_at ELSE LOCALTIMESTAMP - INTERVAL '2 days' END,
       CAST(CURRENT_DATE - 1 AS TIMESTAMP) + v.verified_minute * INTERVAL '1 minute', q.lat, q.lng, v.accuracy_m, 100,
       GREATEST(q.succeeded_at, CAST(CURRENT_DATE - 1 AS TIMESTAMP) + v.verified_minute * INTERVAL '1 minute')
FROM (VALUES
    (1, 'demo7@example.com', TRUE, 1150, 8.0),
    (2, 'demo8@example.com', FALSE, 1160, 11.5),
    (3, 'demo10@example.com', FALSE, 1170, 9.0)
) AS v(ord, email, is_creator, verified_minute, accuracy_m)
JOIN users u ON u.email = v.email
JOIN user_quests q ON q.share_code = 'RNKB27'
JOIN seed_quest s ON s.id = q.id
ORDER BY v.ord;

-- ── 4. 포인트 내역 ─────────────────────────────────────────────────────────────────
-- 네 종류를 한 번에 시각 순서로 넣는다(머리말 4번):
--   QUEST_COMPLETE  이 파일이 넣은 도착 인증마다 한 줄(점수 = 인증 점수, 시각 = 인증 시각)
--   PHOTO_BONUS     위 사진 보너스 7건(50점, 인증 20분 뒤)과, 임무 사진 가운데 첫 방문 8건(50점, 사진을 올린 시각)
--   MISSION_BONUS   임무를 통과한 사진 10건(30점, 사진을 올린 시각 = 인증 + minutes_after분). 같은 사진의 PHOTO_BONUS 바로 다음에 넣는다(서버가 적는 순서)
--   USER_QUEST_BONUS RNKB27 성공 보너스 3건(퀘스트를 가리키고 completion_id, place_id는 NULL)
INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at)
SELECT e.user_id, e.completion_id, e.place_id, e.user_quest_id, e.type, e.point, e.earned_at
FROM (
    SELECT c.user_id, c.id AS completion_id, c.place_id, CAST(NULL AS BIGINT) AS user_quest_id,
           CAST('QUEST_COMPLETE' AS VARCHAR(20)) AS type, c.earned_point AS point, c.completed_at AS earned_at, 1 AS seq
    FROM completions c JOIN seed_completion sc ON sc.id = c.id
    UNION ALL
    SELECT c.user_id, c.id, c.place_id, NULL, 'PHOTO_BONUS', 50, c.completed_at + INTERVAL '20 minutes', 2
    FROM seed_photo_bonus b
    JOIN users u ON u.email = b.email
    JOIN places p ON p.name = b.place_name
    JOIN completions c ON c.user_id = u.id AND c.place_id = p.id AND c.completion_date = CURRENT_DATE - b.days_ago
    JOIN seed_completion sc ON sc.id = c.id
    UNION ALL
    SELECT c.user_id, c.id, c.place_id, NULL, b.type, b.point, c.completed_at + m.minutes_after * INTERVAL '1 minute', b.seq
    FROM seed_mission m
    JOIN users u ON u.email = m.email
    JOIN places p ON p.name = m.place_name
    JOIN completions c ON c.user_id = u.id AND c.place_id = p.id AND c.completion_date = CURRENT_DATE - m.days_ago
    JOIN seed_completion sc ON sc.id = c.id
    JOIN (VALUES ('PHOTO_BONUS', 50, 2, TRUE), ('MISSION_BONUS', 30, 3, FALSE)) AS b(type, point, seq, first_visit_only)
      ON c.first_visit OR NOT b.first_visit_only
    UNION ALL
    SELECT m.user_id, NULL, NULL, m.user_quest_id, 'USER_QUEST_BONUS', m.reward_point, m.rewarded_at, 4
    FROM user_quest_members m JOIN seed_quest s ON s.id = m.user_quest_id
    WHERE m.reward_point > 0
) e
ORDER BY e.earned_at, e.user_id, e.seq;

-- ── 5. 한줄평 ──────────────────────────────────────────────────────────────────────
-- 이 파일이 넣은 방문에만 단다(방문 하나에 하나, uk_place_reviews_completion). user_id, place_id는 방문 기록의 값이다(서버와 같음).
-- 그 계정이 그 장소에 쓴 한줄평이 이미 남아 있으면 넣지 않는다(새로고침 때 clear-activity.sql이 남겨 둔, 실제 사용자가 신고한 데모 한줄평.
-- 같은 글이 한 장소에 두 번 보이지 않게 한다. 처음 넣을 때는 해당 없음).
CREATE TEMP TABLE seed_review_target AS
SELECT r.ord, c.id AS completion_id, c.user_id, c.place_id, r.content, r.share_profile, r.tags,
       LEAST(c.completed_at + r.minutes_after * INTERVAL '1 minute', LOCALTIMESTAMP) AS written_at
FROM seed_review r
JOIN users u ON u.email = r.email
JOIN places p ON p.name = r.place_name
JOIN completions c ON c.user_id = u.id AND c.place_id = p.id AND c.completion_date = CURRENT_DATE - r.days_ago
JOIN seed_completion sc ON sc.id = c.id
WHERE NOT EXISTS (SELECT 1 FROM place_reviews e WHERE e.user_id = c.user_id AND e.place_id = c.place_id);

-- 쓴 시각 순서로 넣어 id 순서가 시간 순서와 같다(목록이 id 역순 = 최신순). 쓴 시각이 지금보다 늦으면 지금으로 맞춘다(오늘 방문).
-- 숨김 없음(hidden FALSE, report_count 0), 사진 없음(photo_key NULL), 고친 적 없음(updated_at = created_at)
INSERT INTO place_reviews (user_id, place_id, completion_id, content, photo_key, created_at, updated_at, hidden, report_count, share_profile)
SELECT t.user_id, t.place_id, t.completion_id, t.content, NULL, t.written_at, t.written_at, FALSE, 0, t.share_profile
FROM seed_review_target t
ORDER BY t.written_at, t.ord;

INSERT INTO place_review_tags (review_id, tag_code)
SELECT pr.id, x.tag_code
FROM seed_review_target t
JOIN place_reviews pr ON pr.completion_id = t.completion_id
CROSS JOIN LATERAL unnest(string_to_array(t.tags, ',')) AS x(tag_code)
ORDER BY pr.id, x.tag_code;

-- ── 6. 확인 ────────────────────────────────────────────────────────────────────────
-- 넣지 않은 방문(seed_skipped_visit)에 달린 사진·임무 줄과, 넣지 않은 한줄평(seed_review_target에 없는 줄)은 세지 않는다(남아 있는 옛 행을 그대로 둔다)
DO $$
DECLARE
    skipped_visits INT := (SELECT count(*) FROM seed_skipped_visit);
    skipped_list TEXT := (SELECT string_agg(s.email || ' ' || s.place_name || ' ' || s.days_ago || '일 전', ', ') FROM seed_skipped_visit s);
    want_visits INT := (SELECT count(*) FROM seed_visit) - (SELECT count(*) FROM seed_skipped_visit);
    got_visits INT := (SELECT count(*) FROM seed_completion);
    want_photos INT := (
        SELECT count(*)
        FROM (SELECT email, place_name, days_ago FROM seed_photo_bonus
              UNION ALL
              SELECT m.email, m.place_name, m.days_ago
              FROM seed_mission m JOIN seed_visit v ON v.email = m.email AND v.place_name = m.place_name AND v.days_ago = m.days_ago
              WHERE v.first_visit) b
        WHERE NOT EXISTS (SELECT 1 FROM seed_skipped_visit s WHERE s.email = b.email AND s.place_name = b.place_name AND s.days_ago = b.days_ago));
    got_photos INT := (SELECT count(*) FROM point_histories h JOIN seed_completion sc ON sc.id = h.completion_id WHERE h.type = 'PHOTO_BONUS');
    want_missions INT := (
        SELECT count(*) FROM seed_mission m
        WHERE NOT EXISTS (SELECT 1 FROM seed_skipped_visit s WHERE s.email = m.email AND s.place_name = m.place_name AND s.days_ago = m.days_ago));
    got_missions INT := (SELECT count(*) FROM point_histories h JOIN seed_completion sc ON sc.id = h.completion_id WHERE h.type = 'MISSION_BONUS');
    got_mission_marks INT := (SELECT count(*) FROM completions c JOIN seed_completion sc ON sc.id = c.id WHERE c.mission_passed AND c.mission_code IS NOT NULL);
    want_reviews INT := (SELECT count(*) FROM seed_review_target);
    got_reviews INT := (SELECT count(*) FROM place_reviews pr JOIN seed_completion sc ON sc.id = pr.completion_id);
    want_tags INT := (SELECT COALESCE(sum(cardinality(string_to_array(t.tags, ','))), 0) FROM seed_review_target t);
    got_tags INT := (SELECT count(*) FROM place_review_tags t JOIN place_reviews pr ON pr.id = t.review_id JOIN seed_completion sc ON sc.id = pr.completion_id);
    skipped_reviews INT := (SELECT count(*) FROM seed_review) - (SELECT count(*) FROM seed_review_target);
    skipped_review_list TEXT := (
        SELECT string_agg(r.email || ' ' || r.place_name, ', ' ORDER BY r.ord) FROM seed_review r
        WHERE NOT EXISTS (SELECT 1 FROM seed_review_target t WHERE t.ord = r.ord));
    skipped TEXT := (SELECT string_agg(d.share_code, ', ' ORDER BY d.ord) FROM seed_quest_def d WHERE d.share_code NOT IN (SELECT share_code FROM seed_quest));
BEGIN
    IF got_visits <> want_visits THEN
        RAISE EXCEPTION '도착 인증이 %건만 들어갔다(%건이어야 함)', got_visits, want_visits;
    END IF;
    IF got_photos <> want_photos THEN
        RAISE EXCEPTION '사진 보너스가 %건만 들어갔다(%건이어야 함)', got_photos, want_photos;
    END IF;
    IF got_missions <> want_missions OR got_mission_marks <> want_missions THEN
        RAISE EXCEPTION '임무 보너스 %건, 임무 통과 기록 %건이 들어갔다(둘 다 %건이어야 함)', got_missions, got_mission_marks, want_missions;
    END IF;
    IF got_reviews <> want_reviews OR got_tags <> want_tags THEN
        RAISE EXCEPTION '한줄평 %개, 키워드 %개가 들어갔다(%개, %개여야 함)', got_reviews, got_tags, want_reviews, want_tags;
    END IF;
    IF skipped_visits > 0 THEN
        RAISE NOTICE '같은 날 같은 장소 인증이 이미 있어 다시 넣지 않은 데모 인증 %건: % (실제 사용자가 신고한 한줄평이 달려 새로고침에서 남겨 둔 것)', skipped_visits, skipped_list;
    END IF;
    IF skipped_reviews > 0 THEN
        RAISE NOTICE '그 계정이 그 장소에 쓴 한줄평이 남아 있어 다시 넣지 않은 데모 한줄평 %개: %', skipped_reviews, skipped_review_list;
    END IF;
    IF skipped IS NOT NULL THEN
        RAISE NOTICE '초대 코드가 이미 있어 다시 만들지 않은 시드 파티 퀘스트: % (실제 사용자가 참여해 새로고침에서 남겨 둔 것)', skipped;
    END IF;
END $$;
