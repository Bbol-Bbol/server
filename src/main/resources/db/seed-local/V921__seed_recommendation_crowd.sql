-- LOCAL 전용 추천 시연 시드(db/seed-local). test 프로파일과 운영에서는 로드되지 않는다.
-- 그룹별 인기 추천(최근 30일, 서로 다른 사용자 3명 이상)이 실제로 채워지도록 데모 계정의 온보딩 정보와
-- 집계용 사용자 12명(crowd01~12), 그들의 도착 인증을 넣는다. 비밀번호는 demo 계정과 같다(docs/local-demo.md).
--
-- demo1(20대 남성, 관심: 카페, 유적지)에게 보이는 구역
--   20대 남성에게 인기: 차마시는뜰(4명), 광장시장(3), 통인시장(3)
--   20대에게 인기:      차마시는뜰(4), 서촌 세종마을(4), 광장시장·통인시장·국립현대미술관(3)
--   남성에게 인기:      차마시는뜰·광장시장·낙산공원(4), 통인시장(3)
-- demo4(30대 여성, 관심: 공원)에게 보이는 구역
--   30대 여성에게 인기: 정독도서관(crowd11, crowd12 + demo4 = 3명)
--   30대에게 인기:      정독도서관(3), 낙산공원(3), 마로니에공원(3)
--   여성에게 인기:      서촌 세종마을, 국립현대미술관, 정독도서관(3)
-- demo1이 인기 장소를 하나도 안 가봐서 첫 방문 시연이 된다. demo1·demo4의 기존 점수(1050, 750)는 바뀌지 않는다.
-- 날짜는 서버를 띄운 날 기준 상대값이다(H2 전용 DATEADD).

UPDATE users SET age_group = 'TWENTIES', gender = 'MALE' WHERE email = 'demo1@example.com';
UPDATE users SET age_group = 'THIRTIES', gender = 'FEMALE' WHERE email = 'demo4@example.com';
INSERT INTO user_interests (user_id, category_code, sort_order) SELECT id, 'CAFE', 0 FROM users WHERE email = 'demo1@example.com';
INSERT INTO user_interests (user_id, category_code, sort_order) SELECT id, 'HERITAGE', 1 FROM users WHERE email = 'demo1@example.com';
INSERT INTO user_interests (user_id, category_code, sort_order) SELECT id, 'PARK', 0 FROM users WHERE email = 'demo4@example.com';

INSERT INTO users (email, password_hash, login_type, nickname, nickname_changed_at, status, onboarding_completed, withdrawn_at, created_at, updated_at, age_group, gender)
SELECT v.email, '$2a$10$e1Pr15zSNx1c0aWn9ENr5O2BQkn2F5Ps2/jffH1MImK4YTI0/opTy', 'EMAIL', v.nickname, NULL, 'ACTIVE', TRUE, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, v.age_group, v.gender
FROM (VALUES
    ('crowd01@example.com', '골목산책러', 'TWENTIES', 'MALE'),
    ('crowd02@example.com', '시장탐험대', 'TWENTIES', 'MALE'),
    ('crowd03@example.com', '찻집순례자', 'TWENTIES', 'MALE'),
    ('crowd04@example.com', '낙산러너', 'TWENTIES', 'MALE'),
    ('crowd05@example.com', '서촌기록가', 'TWENTIES', 'FEMALE'),
    ('crowd06@example.com', '미술관나들이', 'TWENTIES', 'FEMALE'),
    ('crowd07@example.com', '한옥사진가', 'TWENTIES', 'FEMALE'),
    ('crowd08@example.com', '주말등산객', 'THIRTIES', 'MALE'),
    ('crowd09@example.com', '대학로단골', 'THIRTIES', 'MALE'),
    ('crowd10@example.com', '성곽길걷기', 'THIRTIES', 'MALE'),
    ('crowd11@example.com', '책읽는오후', 'THIRTIES', 'FEMALE'),
    ('crowd12@example.com', '공원피크닉', 'THIRTIES', 'FEMALE')
) AS v(email, nickname, age_group, gender);

-- 모두 첫 방문이라 점수는 전액(장소 값 > 카테고리 기본 값). 인증 시각은 그날 13시
INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point, lat, lng, accuracy_m)
SELECT u.id, p.id,
       CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE),
       DATEADD('HOUR', 13, CAST(CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP)),
       TRUE, COALESCE(p.reward_point, pc.reward_point), p.lat, p.lng, 15.0
FROM (VALUES
    ('crowd01@example.com', '차마시는뜰(한옥 찻집)', 3),
    ('crowd02@example.com', '차마시는뜰(한옥 찻집)', 5),
    ('crowd03@example.com', '차마시는뜰(한옥 찻집)', 8),
    ('crowd04@example.com', '차마시는뜰(한옥 찻집)', 12),
    ('crowd01@example.com', '광장시장', 6),
    ('crowd02@example.com', '광장시장', 9),
    ('crowd03@example.com', '광장시장', 14),
    ('crowd08@example.com', '광장시장', 4),
    ('crowd02@example.com', '통인시장', 2),
    ('crowd03@example.com', '통인시장', 11),
    ('crowd04@example.com', '통인시장', 16),
    ('crowd05@example.com', '서촌 세종마을', 1),
    ('crowd06@example.com', '서촌 세종마을', 7),
    ('crowd07@example.com', '서촌 세종마을', 10),
    ('crowd01@example.com', '서촌 세종마을', 18),
    ('crowd05@example.com', '국립현대미술관 서울관', 4),
    ('crowd06@example.com', '국립현대미술관 서울관', 13),
    ('crowd07@example.com', '국립현대미술관 서울관', 20),
    ('crowd08@example.com', '낙산공원', 2),
    ('crowd09@example.com', '낙산공원', 6),
    ('crowd10@example.com', '낙산공원', 15),
    ('crowd04@example.com', '낙산공원', 9),
    ('crowd11@example.com', '정독도서관', 3),
    ('crowd12@example.com', '정독도서관', 8),
    ('crowd09@example.com', '마로니에공원(대학로)', 5),
    ('crowd11@example.com', '마로니에공원(대학로)', 11),
    ('crowd12@example.com', '마로니에공원(대학로)', 17)
) AS v(email, place_name, days_ago)
JOIN users u ON u.email = v.email
JOIN places p ON p.name = v.place_name
JOIN place_categories pc ON pc.id = p.category_id;

-- V920은 그때까지의 인증 전부로 포인트 내역을 만들었으므로 여기서는 새 인증(crowd 사용자)만 넣는다
INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at)
SELECT c.user_id, c.id, c.place_id, 'QUEST_COMPLETE', c.earned_point, c.completed_at
FROM completions c JOIN users u ON u.id = c.user_id
WHERE u.email LIKE 'crowd%@example.com';
