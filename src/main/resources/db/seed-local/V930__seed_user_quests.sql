-- LOCAL 전용 사용자 퀘스트 시드(db/seed-local). test 프로파일과 운영에서는 로드되지 않는다.
-- demo1, demo4의 온보딩 값(연령대, 성별, 관심 카테고리)은 추천 시드(V921)가 정한 것을 그대로 쓴다(demo1 20대 남성 카페·유적지, demo4 30대 여성 공원).
-- 여기서 바꾸면 추천 시연(20대 남성에게 인기 등)이 깨지고, 같은 관심 카테고리를 또 넣으면 user_interests의 기본 키에 걸린다.
-- 사용자 퀘스트 5개(모집 중 3, 오늘 수행 1, 끝남 1). 포인트 내역은 넣지 않는다(성공한 퀘스트를 넣으면 LocalSeedTest의 포인트 고정값이 깨진다.
--     성공한 퀘스트는 랭킹 시드 V940의 RNKB27이다).
--     날짜는 서버를 띄운 날 기준 상대값이다(V920처럼 H2 전용 DATEADD, 한국 시간대 PC 기준). 초대 코드는 헷갈리는 글자(0, O, 1, I)를 뺀 6자리다.
--     quest_date는 수행일(이날만 인증), recruit_until은 모집 마감일(이날까지 참여, 수행일과 같거나 앞)이다.
--     만든 시각(created_at)은 모두 어제 이전이다. 하루 만들기 한도(3개)는 오늘 만든 퀘스트를 세므로, 시드가 오늘 만든 것으로 들어가면 서버를 켠 날
--     demo1과 demo4가 퀘스트를 3개 못 만든다. 참여 행의 참여 시각(joined_at)도 퀘스트를 만든 시각 뒤, 오늘 전으로 맞춘다.
--   GBGJ23  demo4가 만든 "경복궁 같이 산책"(모레 수행, 내일까지 모집). demo1은 아직 참여하지 않았다: 공개 목록이나 코드로 찾아 참여하는 시연
--   JDLB45  demo1이 만든 "정독도서관 조용히 책 읽기"(3일 뒤 수행, 모레까지 모집). 내가 만든 퀘스트 시연
--   KHMC67  demo4가 만든 "광화문 카페 같이 인증"(오늘 수행, 어제 모집 마감, places에 없는 새 장소). demo1이 참여해 있고 demo4는 오늘 이미 인증했다:
--           demo1이 장소(37.5725, 126.9765)에서 인증하면 두 번째 인증이라 성공하고 둘 다 100점을 받는 시연
--   SCHJ89  demo4가 만든 "서촌 시장 구경"(5일 뒤 수행, 3일 뒤까지 모집, 내 정보 공개를 끈 퀘스트). 만든 사람 정보 가림 시연
--   BCHG34  demo4가 만든 "북촌 골목 사진 산책"(그저께 수행, 사흘 전 모집 마감). demo1이 참여했지만 아무도 인증하지 않아 끝났다(ENDED, 점수 없음):
--           내 퀘스트 목록에는 보이고 active=true(홈의 진행 중 목록)와 공개 목록에는 안 보이는 시연
-- 뽈뽈에 있는 장소로 만든 퀘스트(장소 스냅숏은 places의 값을 그대로 복사한다)
INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at)
SELECT u.id, p.id, p.kakao_place_id, p.name, p.address, p.lat, p.lng, p.radius_m, c.code, '북촌 골목 사진 산책', '북촌 골목에서 사진을 찍고 같이 인증해요.',
       DATEADD('DAY', -2, CAST(LOCALTIMESTAMP AS DATE)), DATEADD('DAY', -3, CAST(LOCALTIMESTAMP AS DATE)), 3, TRUE, 'BCHG34', DATEADD('DAY', -5, LOCALTIMESTAMP), DATEADD('DAY', -5, LOCALTIMESTAMP)
FROM users u, places p, place_categories c WHERE u.email = 'demo4@example.com' AND p.name = '북촌한옥마을' AND c.id = p.category_id;
INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at)
SELECT u.id, p.id, p.kakao_place_id, p.name, p.address, p.lat, p.lng, p.radius_m, c.code, '경복궁 같이 산책', '경복궁에서 만나 한 바퀴 돌아요. 편한 신발을 신고 오세요!',
       DATEADD('DAY', 2, CAST(LOCALTIMESTAMP AS DATE)), DATEADD('DAY', 1, CAST(LOCALTIMESTAMP AS DATE)), 4, TRUE, 'GBGJ23', DATEADD('DAY', -1, LOCALTIMESTAMP), DATEADD('DAY', -1, LOCALTIMESTAMP)
FROM users u, places p, place_categories c WHERE u.email = 'demo4@example.com' AND p.name = '경복궁' AND c.id = p.category_id;
INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at)
SELECT u.id, p.id, p.kakao_place_id, p.name, p.address, p.lat, p.lng, p.radius_m, c.code, '정독도서관 조용히 책 읽기', '각자 책을 읽고 도서관 앞에서 인증해요.',
       DATEADD('DAY', 3, CAST(LOCALTIMESTAMP AS DATE)), DATEADD('DAY', 2, CAST(LOCALTIMESTAMP AS DATE)), 3, TRUE, 'JDLB45', DATEADD('DAY', -1, LOCALTIMESTAMP), DATEADD('DAY', -1, LOCALTIMESTAMP)
FROM users u, places p, place_categories c WHERE u.email = 'demo1@example.com' AND p.name = '정독도서관' AND c.id = p.category_id;
INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at)
SELECT u.id, p.id, p.kakao_place_id, p.name, p.address, p.lat, p.lng, p.radius_m, c.code, '서촌 시장 구경', '통인시장에서 도시락 카페 구경해요. 내 정보 공개를 끈 퀘스트입니다.',
       DATEADD('DAY', 5, CAST(LOCALTIMESTAMP AS DATE)), DATEADD('DAY', 3, CAST(LOCALTIMESTAMP AS DATE)), 5, FALSE, 'SCHJ89', DATEADD('DAY', -1, LOCALTIMESTAMP), DATEADD('DAY', -1, LOCALTIMESTAMP)
FROM users u, places p, place_categories c WHERE u.email = 'demo4@example.com' AND p.name = '통인시장' AND c.id = p.category_id;

-- 뽈뽈에 없는 새 장소로 만든 퀘스트(카카오 검색 결과로 고른 장소. place_id가 없고 카카오 값을 스냅숏으로 저장한다. FakeKakaoLocalClient의 FAKE-1001과 같은 장소)
INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at)
SELECT u.id, NULL, 'FAKE-1001', '뽈뽈 테스트 카페 광화문점', '서울 종로구 세종로 100', 37.5725, 126.9765, 100, 'CAFE', '광화문 카페 같이 인증', '카페 앞에서 같이 인증하면 둘 다 점수를 받아요.',
       CAST(LOCALTIMESTAMP AS DATE), DATEADD('DAY', -1, CAST(LOCALTIMESTAMP AS DATE)), 3, TRUE, 'KHMC67', DATEADD('DAY', -2, LOCALTIMESTAMP), DATEADD('DAY', -2, LOCALTIMESTAMP)
FROM users u WHERE u.email = 'demo4@example.com';

-- 참여자: 만든 사람은 늘 첫 참여자다. KHMC67, BCHG34에는 demo1이 참여해 있다. KHMC67의 demo4는 오늘(수행일) 이미 인증했다
-- (오늘 0시와 한 시간 전 가운데 늦은 시각. 서버를 자정 직후에 켜도 인증 시각이 수행일 안에 있다).
INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at)
SELECT q.id, q.creator_id, TRUE, q.created_at FROM user_quests q WHERE q.share_code IN ('GBGJ23', 'JDLB45', 'KHMC67', 'SCHJ89', 'BCHG34');
INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at)
SELECT q.id, u.id, FALSE, DATEADD('DAY', 1, q.created_at) FROM user_quests q, users u WHERE q.share_code IN ('KHMC67', 'BCHG34') AND u.email = 'demo1@example.com';
UPDATE user_quest_members
SET verified_at = GREATEST(CAST(CAST(LOCALTIMESTAMP AS DATE) AS TIMESTAMP), DATEADD('HOUR', -1, LOCALTIMESTAMP)),
    verified_lat = 37.5725, verified_lng = 126.9765, verified_accuracy_m = 12.5
WHERE user_id = (SELECT id FROM users WHERE email = 'demo4@example.com') AND user_quest_id = (SELECT id FROM user_quests WHERE share_code = 'KHMC67');
