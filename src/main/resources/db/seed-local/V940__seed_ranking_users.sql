-- LOCAL 전용 랭킹 확인용 데모 계정 시드(db/seed-local). test 프로파일과 운영에서는 로드되지 않는다.
-- 휴대폰 시연에서 랭킹 화면(일간, 주간, 월간)을 여러 계정으로 보려고 demo5~demo12 계정 8개와 그들의 도착 인증, 포인트 내역, 성공한 사용자 퀘스트 1개를 넣는다.
-- 비밀번호는 다른 데모 계정과 같은 demo1234!(V901의 demo1과 같은 BCrypt 해시). 모두 ACTIVE이고 온보딩을 마쳤다(demo9는 연령대, demo12는 성별을 비공개로 골랐다).
--
-- 날짜는 서버를 띄운 날 기준 상대값이다(V920처럼 H2 전용 DATEADD, 한국 시간대 PC 기준). 랭킹은 point_histories.earned_at을 기간(일: 오늘, 주: 월~일, 월: 이번 달)으로 묶어
-- 계산하므로 같은 데이터라도 날짜와 요일에 따라 세 순위가 달라진다. 오늘이 월요일이면 주간이 일간과, 1일이면 월간이 일간과 같을 수밖에 없다. 0~8일 전의 모든 날에
-- 이 계정들의 기록이 하나 이상 있어서 그 밖의 날에는 세 순위가 서로 다르게 나온다. 점수는 demo1(1350점)과 demo4(1050점)의 주간, 월간 점수 위아래에 오도록 흩었다(V904의 보상 차등을 적용한 값).
-- demo1, demo4의 기록(V920)은 그대로이고 일간에는 둘 다 오늘 기록이 없어 순위에 없다(오늘 도착 인증을 하면 들어간다). 이 시드의 새 계정 점수 합계는 LocalSeedTest가 고정한다.
-- 추천 시드(V921, V922)의 집계용 계정(crowd01~12)도 최근 기록이 있어 같은 랭킹에 함께 나온다. 이 계정들의 기록은 연령대·성별이 있어
-- 추천의 "인기" 집계(최근 30일, 서로 다른 사용자 3명 이상)에도 들어간다(LocalSeedTest의 추천 시드 단언이 그대로 통과하는지로 확인한다).
--
--   demo5  북촌산책러      20대 여성   오늘부터 이레 연속 방문(연속 참여 7일). 주간에 강하다
--   demo6  인사동고양이    30대 남성   오늘 3곳을 몰아서 방문해 일간 공동 1위(500점, 인증 횟수가 많아 먼저 나온다)
--   demo7  광화문러너      20대 남성   어제 2곳과 사용자 퀘스트 성공 보너스. 주간에 강하다
--   demo8  한옥카페덕후    40대 여성   오늘 한옥 카페 2곳, 어제 퀘스트 보너스. 일간 공동 3위
--   demo9  서촌탐방가      연령대 비공개 여성   소액을 꾸준히
--   demo10 궁궐수집가      50대 이상 남성   이번 달에 궁궐(V904에서 500점)을 몰아서 방문해 월간 1위, 오늘 창덕궁으로 일간 공동 1위, 어제 퀘스트 보너스
--   demo11 도서관메이트    10대 남성   어제 도서관과 사진 보너스. 일간에는 없다
--   demo12 종로뚜벅이      30대 성별 비공개    최근 일주일에는 5일 전 한 번뿐인 새내기. 일간에는 없고 주간에는 토요일 이후에만 나온다
-- 사진 보너스(PHOTO_BONUS 50점)는 첫 방문 4건에 있고, 사용자 퀘스트 성공 보너스(USER_QUEST_BONUS 100점)는 demo7, demo8, demo10이 어제 성공한 퀘스트
-- (초대 코드 RNKB27, 광화문광장 저녁 러닝)에서 받았다. 보너스는 랭킹 점수에 들어가고 도착 인증 횟수(completionCount)에는 들어가지 않는다.
-- 이 퀘스트에는 demo1, demo4가 없다. 만든 시각이 어제보다 이전이라 하루 만들기 한도에 세지 않고, 성공한 퀘스트라 공개 목록에는 나오지 않으며 참여자에게만 보인다.

-- 계정 8개(id는 추천 시드 V921의 집계용 계정 crowd01~12 다음이다. 랭킹 동점의 표시 순서가 가입 순서(id)라 demo5~12 사이의 순서만 의미가 있다)
INSERT INTO users (email, password_hash, login_type, nickname, nickname_changed_at, status, onboarding_completed, withdrawn_at, age_group, gender, created_at, updated_at) VALUES
('demo5@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '북촌산책러', NULL, 'ACTIVE', TRUE, NULL, 'TWENTIES', 'FEMALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo6@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '인사동고양이', NULL, 'ACTIVE', TRUE, NULL, 'THIRTIES', 'MALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo7@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '광화문러너', NULL, 'ACTIVE', TRUE, NULL, 'TWENTIES', 'MALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo8@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '한옥카페덕후', NULL, 'ACTIVE', TRUE, NULL, 'FORTIES', 'FEMALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo9@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '서촌탐방가', NULL, 'ACTIVE', TRUE, NULL, 'UNDISCLOSED', 'FEMALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo10@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '궁궐수집가', NULL, 'ACTIVE', TRUE, NULL, 'FIFTIES_PLUS', 'MALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo11@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '도서관메이트', NULL, 'ACTIVE', TRUE, NULL, 'TEENS', 'MALE', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP)),
('demo12@example.com', '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', '종로뚜벅이', NULL, 'ACTIVE', TRUE, NULL, 'THIRTIES', 'UNDISCLOSED', DATEADD('DAY', -60, LOCALTIMESTAMP), DATEADD('DAY', -60, LOCALTIMESTAMP));

-- 관심 카테고리(고른 순서가 sort_order)
INSERT INTO user_interests (user_id, category_code, sort_order)
SELECT u.id, v.category_code, v.sort_order
FROM (VALUES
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

-- 도착 인증 55건. 형식: (이메일, 며칠 전, 장소 이름, 하루 중 분, 첫 방문). 점수는 첫 방문이면 장소 보상 전액(장소에 값이 없으면 카테고리 값), 재방문이면 절반(내림)이다.
-- 장소는 이름(places.name)으로 찾는다. kakao_place_id는 샘플 값(SAMPLE-NNN)이 실제 카카오 ID로 바뀔 수 있어서다. 이름은 local 시드(V900, V902)에서 유일하다.
-- 오늘 기록은 지금보다 앞선 시각으로 맞춘다(미래 시각 방지). 같은 사용자, 장소, 날짜는 한 번뿐이다(uk_completions_user_place_date).
INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point, lat, lng, accuracy_m)
SELECT x.user_id, x.place_id, x.completion_date,
       GREATEST(x.day_start, LEAST(DATEADD('MINUTE', x.minute_of_day, x.day_start), DATEADD('SECOND', -1, LOCALTIMESTAMP))),
       x.first_visit, x.earned_point, x.lat, x.lng, 12.5
FROM (
  SELECT u.id AS user_id, p.id AS place_id, CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE) AS completion_date,
         CAST(CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP) AS day_start, v.minute_of_day, v.first_visit,
         CASE WHEN v.first_visit THEN COALESCE(p.reward_point, c.reward_point) ELSE COALESCE(p.reward_point, c.reward_point) / 2 END AS earned_point,
         p.lat AS lat, p.lng AS lng
  FROM (VALUES
  ('demo5@example.com', 40, '경복궁', 596, TRUE),
  ('demo5@example.com', 21, '창덕궁', 740, TRUE),
  ('demo5@example.com', 9, '경복궁', 663, FALSE),  -- 재방문
  ('demo5@example.com', 6, '탑골공원', 658, TRUE),
  ('demo5@example.com', 5, '광화문광장', 616, TRUE),
  ('demo5@example.com', 4, '청계천 광화문 구간(청계광장)', 1089, TRUE),
  ('demo5@example.com', 3, '인사동 거리', 1102, TRUE),
  ('demo5@example.com', 2, '통인시장', 1082, TRUE),
  ('demo5@example.com', 1, '낙산공원', 941, TRUE),
  ('demo5@example.com', 0, '북촌한옥마을', 866, TRUE),
  ('demo6@example.com', 41, '서울공예박물관', 950, TRUE),
  ('demo6@example.com', 22, '서울역사박물관', 1094, TRUE),
  ('demo6@example.com', 8, '광장시장', 823, TRUE),
  ('demo6@example.com', 3, '국립민속박물관', 635, TRUE),
  ('demo6@example.com', 0, '인사동 거리', 980, TRUE),
  ('demo6@example.com', 0, '쌈지길', 991, TRUE),
  ('demo6@example.com', 0, '국립현대미술관 서울관', 1035, TRUE),
  ('demo7@example.com', 25, '종묘', 1048, TRUE),
  ('demo7@example.com', 12, '씨네큐브 광화문', 634, TRUE),
  ('demo7@example.com', 7, '청와대', 719, TRUE),
  ('demo7@example.com', 4, '교보문고 광화문점', 703, TRUE),
  ('demo7@example.com', 2, '경복궁', 936, TRUE),
  ('demo7@example.com', 1, '청계천 광화문 구간(청계광장)', 1004, TRUE),
  ('demo7@example.com', 1, '광화문 동네 카페(샘플)', 665, TRUE),
  ('demo7@example.com', 0, '광화문광장', 995, TRUE),
  ('demo8@example.com', 23, '씨네큐브 광화문', 684, TRUE),
  ('demo8@example.com', 10, '윤동주문학관', 1113, TRUE),
  ('demo8@example.com', 6, '정독도서관', 912, TRUE),
  ('demo8@example.com', 2, '광화문 동네 카페(샘플)', 755, TRUE),
  ('demo8@example.com', 1, '스타벅스 종로 일대 매장(샘플)', 691, TRUE),
  ('demo8@example.com', 0, '어니언 안국(한옥 카페)', 616, TRUE),
  ('demo8@example.com', 0, '차마시는뜰(한옥 찻집)', 627, TRUE),
  ('demo9@example.com', 15, '광장시장', 735, TRUE),
  ('demo9@example.com', 8, '쌈지길', 956, TRUE),
  ('demo9@example.com', 5, '마로니에공원(대학로)', 742, TRUE),
  ('demo9@example.com', 2, '서촌 세종마을', 649, TRUE),
  ('demo9@example.com', 2, '교보문고 광화문점', 671, TRUE),
  ('demo9@example.com', 0, '통인시장', 1124, TRUE),
  ('demo10@example.com', 45, '경복궁', 1046, TRUE),
  ('demo10@example.com', 20, '청와대', 949, TRUE),
  ('demo10@example.com', 13, '창경궁', 1082, TRUE),
  ('demo10@example.com', 10, '경희궁', 945, TRUE),
  ('demo10@example.com', 9, '경복궁', 848, FALSE),  -- 재방문
  ('demo10@example.com', 8, '성균관', 894, TRUE),
  ('demo10@example.com', 1, '종묘', 1027, TRUE),
  ('demo10@example.com', 0, '창덕궁', 952, TRUE),
  ('demo11@example.com', 30, '서울역사박물관', 563, TRUE),
  ('demo11@example.com', 14, '국립민속박물관', 833, TRUE),
  ('demo11@example.com', 6, '씨네큐브 광화문', 1034, TRUE),
  ('demo11@example.com', 3, '윤동주문학관', 853, TRUE),
  ('demo11@example.com', 1, '정독도서관', 758, TRUE),
  ('demo12@example.com', 33, '보신각', 561, TRUE),
  ('demo12@example.com', 14, '탑골공원', 771, TRUE),
  ('demo12@example.com', 11, '낙산공원', 590, TRUE),
  ('demo12@example.com', 5, '마로니에공원(대학로)', 853, TRUE)
  ) AS v(email, days_ago, place_name, minute_of_day, first_visit)
  JOIN users u ON u.email = v.email
  JOIN places p ON p.name = v.place_name
  JOIN place_categories c ON c.id = p.category_id
) x;

-- 포인트 내역: 새 도착 인증마다 QUEST_COMPLETE 한 줄(V920의 demo1, demo4 내역은 이미 있다)
INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at)
SELECT c.user_id, c.id, c.place_id, 'QUEST_COMPLETE', c.earned_point, c.completed_at
FROM completions c
WHERE NOT EXISTS (SELECT 1 FROM point_histories h WHERE h.completion_id = c.id);

-- 사진 보너스(PHOTO_BONUS 50점): 첫 방문 4건, 인증 20분 뒤에 올린 것으로 한다(마감은 인증 후 1시간). 사진 파일은 없다
INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at)
SELECT c.user_id, c.id, c.place_id, 'PHOTO_BONUS', 50, DATEADD('MINUTE', 20, c.completed_at)
FROM (VALUES
  ('demo5@example.com', '창덕궁', 21),
  ('demo8@example.com', '정독도서관', 6),
  ('demo10@example.com', '성균관', 8),
  ('demo11@example.com', '정독도서관', 1)
) AS v(email, place_name, days_ago)
JOIN users u ON u.email = v.email
JOIN places p ON p.name = v.place_name
JOIN completions c ON c.user_id = u.id AND c.place_id = p.id AND c.completion_date = CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE);

-- 어제 19:20에 성공한 사용자 퀘스트 1개: demo7이 만들고 demo8, demo10이 참여해 어제(수행일) 셋이 모두 인증했다(demo1, demo4는 없다).
-- 3일 전에 만들어서(하루 만들기 한도는 오늘 만든 것을 센다) 모집 마감은 그저께, 수행일은 어제다. 성공한 퀘스트라 공개 목록에 나오지 않는다.
INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description, quest_date, recruit_until, capacity, show_creator_profile, share_code, succeeded_at, created_at, updated_at)
SELECT u.id, p.id, p.kakao_place_id, p.name, p.address, p.lat, p.lng, p.radius_m, c.code, '광화문광장 저녁 러닝', '광화문광장에서 만나 가볍게 한 바퀴 달려요. 둘 이상 인증하면 성공!',
       CAST(DATEADD('DAY', -1, LOCALTIMESTAMP) AS DATE), CAST(DATEADD('DAY', -2, LOCALTIMESTAMP) AS DATE), 4, TRUE, 'RNKB27',
       DATEADD('MINUTE', 1160, CAST(CAST(DATEADD('DAY', -1, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP)), DATEADD('DAY', -3, LOCALTIMESTAMP),
       DATEADD('MINUTE', 1160, CAST(CAST(DATEADD('DAY', -1, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP))
FROM users u, places p, place_categories c
WHERE u.email = 'demo7@example.com' AND p.name = '광화문광장' AND c.id = p.category_id;

-- 참여자 3명: 어제 19:10, 19:20, 19:30에 광장에서 인증했고 각자 성공 보너스 100점을 받았다. 두 번째 인증(19:20)이 성공 시각이라 앞의 두 사람은
-- 그때 받았고, 성공 뒤에 인증한 세 번째 사람(19:30)은 인증하면서 받았다(받은 시각 = 인증 시각과 성공 시각 가운데 늦은 것).
INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at, verified_at, verified_lat, verified_lng, verified_accuracy_m, reward_point, rewarded_at)
SELECT q.id, u.id, v.is_creator, CASE WHEN v.is_creator THEN q.created_at ELSE DATEADD('DAY', -2, LOCALTIMESTAMP) END,
       DATEADD('MINUTE', v.verified_minute, CAST(CAST(DATEADD('DAY', -1, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP)), q.lat, q.lng, v.accuracy_m, 100,
       GREATEST(q.succeeded_at, DATEADD('MINUTE', v.verified_minute, CAST(CAST(DATEADD('DAY', -1, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP)))
FROM (VALUES
  ('demo7@example.com', TRUE, 1150, 8.0),
  ('demo8@example.com', FALSE, 1160, 11.5),
  ('demo10@example.com', FALSE, 1170, 9.0)
) AS v(email, is_creator, verified_minute, accuracy_m)
JOIN users u ON u.email = v.email
JOIN user_quests q ON q.share_code = 'RNKB27';

-- 성공 보너스 포인트 내역(USER_QUEST_BONUS): 도착 인증이 아니라 퀘스트를 가리킨다(completion_id, place_id는 NULL).
INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at)
SELECT m.user_id, NULL, NULL, m.user_quest_id, 'USER_QUEST_BONUS', m.reward_point, m.rewarded_at
FROM user_quest_members m
JOIN user_quests q ON q.id = m.user_quest_id
WHERE q.share_code = 'RNKB27' AND m.reward_point > 0;
