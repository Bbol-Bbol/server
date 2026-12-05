-- 실서버 데모 활동(PostgreSQL 17): 도착 인증, 포인트 내역, 파티 퀘스트(사용자 퀘스트)와 참여·인증. Flyway 밖이다.
-- deploy/seed-demo/load-demo.sh가 쓴다.
--   처음 넣기:              01-places.sql, 02-users.sql 다음에 같은 트랜잭션으로
--   활동 날짜 새로고침:      clear-activity.sql 다음에 같은 트랜잭션으로(--refresh-activity). 같은 파일을 다시 쓴다
-- 원본: local 시드 V920(demo1·demo4 인증), V921·V922(집계용 crowd 인증), V930(파티 퀘스트 5개), V940(demo5~12 인증, 사진 보너스, 성공한 퀘스트 RNKB27).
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
-- 이 파일이 넣은 행(포인트 내역과 참여 행을 그 행에만 만든다)
CREATE TEMP TABLE seed_completion (id BIGINT PRIMARY KEY);
CREATE TEMP TABLE seed_quest (id BIGINT PRIMARY KEY, share_code VARCHAR(6) NOT NULL);

-- ── 1. 도착 인증 109건 ─────────────────────────────────────────────────────────────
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
('demo12@example.com', 5, '마로니에공원(대학로)', 853, TRUE, 12.5);

-- V940 사진 보너스(PHOTO_BONUS 50점): 첫 방문 4건, 인증 20분 뒤에 올린 것으로 한다(마감은 인증 후 1시간). 사진 파일은 없다
INSERT INTO seed_photo_bonus (email, place_name, days_ago) VALUES
('demo5@example.com', '창덕궁', 21),
('demo8@example.com', '정독도서관', 6),
('demo10@example.com', '성균관', 8),
('demo11@example.com', '정독도서관', 1);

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
DO $$
DECLARE
    missing_email TEXT;
    bad_place TEXT;
BEGIN
    SELECT string_agg(DISTINCT e.email, ', ') INTO missing_email
    FROM (SELECT email FROM seed_visit UNION SELECT email FROM seed_photo_bonus UNION SELECT creator_email FROM seed_quest_def) e
    WHERE NOT EXISTS (SELECT 1 FROM users u WHERE u.email = e.email);
    IF missing_email IS NOT NULL THEN
        RAISE EXCEPTION '데모 계정이 없다: %. 02-users.sql을 먼저 넣는다', missing_email;
    END IF;

    SELECT string_agg(n.place_name || '(' || (SELECT count(*) FROM places p WHERE p.name = n.place_name) || '곳)', ', ') INTO bad_place
    FROM (SELECT place_name FROM seed_visit UNION SELECT place_name FROM seed_photo_bonus UNION SELECT place_name FROM seed_quest_def) n
    WHERE (SELECT count(*) FROM places p WHERE p.name = n.place_name) <> 1;
    IF bad_place IS NOT NULL THEN
        RAISE EXCEPTION '장소 이름이 places에 없거나 여러 곳이다: %. 01-places.sql을 확인한다', bad_place;
    END IF;
END $$;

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
    ) x
    ORDER BY x.completed_at, x.ord
    RETURNING id
)
INSERT INTO seed_completion (id) SELECT id FROM ins;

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
-- 세 종류를 한 번에 시각 순서로 넣는다(머리말 4번):
--   QUEST_COMPLETE  이 파일이 넣은 도착 인증마다 한 줄(점수 = 인증 점수, 시각 = 인증 시각)
--   PHOTO_BONUS     위 사진 보너스 4건(50점, 인증 20분 뒤)
--   USER_QUEST_BONUS RNKB27 성공 보너스 3건(퀘스트를 가리키고 completion_id, place_id는 NULL)
INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at)
SELECT e.user_id, e.completion_id, e.place_id, e.user_quest_id, e.type, e.point, e.earned_at
FROM (
    SELECT c.user_id, c.id AS completion_id, c.place_id, CAST(NULL AS BIGINT) AS user_quest_id,
           CAST('QUEST_COMPLETE' AS VARCHAR(20)) AS type, c.earned_point AS point, c.completed_at AS earned_at
    FROM completions c JOIN seed_completion sc ON sc.id = c.id
    UNION ALL
    SELECT c.user_id, c.id, c.place_id, NULL, 'PHOTO_BONUS', 50, c.completed_at + INTERVAL '20 minutes'
    FROM seed_photo_bonus b
    JOIN users u ON u.email = b.email
    JOIN places p ON p.name = b.place_name
    JOIN completions c ON c.user_id = u.id AND c.place_id = p.id AND c.completion_date = CURRENT_DATE - b.days_ago
    JOIN seed_completion sc ON sc.id = c.id
    UNION ALL
    SELECT m.user_id, NULL, NULL, m.user_quest_id, 'USER_QUEST_BONUS', m.reward_point, m.rewarded_at
    FROM user_quest_members m JOIN seed_quest s ON s.id = m.user_quest_id
    WHERE m.reward_point > 0
) e
ORDER BY e.earned_at, e.user_id, e.type;

-- ── 5. 확인 ────────────────────────────────────────────────────────────────────────
DO $$
DECLARE
    want_visits INT := (SELECT count(*) FROM seed_visit);
    got_visits INT := (SELECT count(*) FROM seed_completion);
    want_photos INT := (SELECT count(*) FROM seed_photo_bonus);
    got_photos INT := (SELECT count(*) FROM point_histories h JOIN seed_completion sc ON sc.id = h.completion_id WHERE h.type = 'PHOTO_BONUS');
    skipped TEXT := (SELECT string_agg(d.share_code, ', ' ORDER BY d.ord) FROM seed_quest_def d WHERE d.share_code NOT IN (SELECT share_code FROM seed_quest));
BEGIN
    IF got_visits <> want_visits THEN
        RAISE EXCEPTION '도착 인증이 %건만 들어갔다(%건이어야 함)', got_visits, want_visits;
    END IF;
    IF got_photos <> want_photos THEN
        RAISE EXCEPTION '사진 보너스가 %건만 들어갔다(%건이어야 함)', got_photos, want_photos;
    END IF;
    IF skipped IS NOT NULL THEN
        RAISE NOTICE '초대 코드가 이미 있어 다시 만들지 않은 시드 파티 퀘스트: % (실제 사용자가 참여해 새로고침에서 남겨 둔 것)', skipped;
    END IF;
END $$;
