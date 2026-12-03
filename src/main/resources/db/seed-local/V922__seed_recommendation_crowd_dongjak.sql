-- LOCAL 전용 추천 시연 시드(db/seed-local). test 프로파일과 운영에서는 로드되지 않는다.
-- 추천은 요청 위치에서 반지름 2km(모자라면 3km) 안 장소만 쓰므로, V921의 인기 기록(모두 종로)은 동작구에서 보이지 않는다.
-- 그래서 V921의 집계용 사용자(crowd01~12)가 테스트 지역(동작구, V902) 장소를 인증한 기록을 더 넣는다.
--
-- 흑석동(중앙대 근처)에서 demo1(20대 남성, 관심: 카페, 유적지)에게 보이는 구역
--   20대 남성에게 인기: 블루포트 중앙대학교점(4명), 고구동산(3), 카공족 중앙대정문점(3)
--   20대에게 인기:      블루포트(4), 고구동산·카공족·스노우플라워 중앙대본점(3)
--   남성에게 인기:      블루포트(4), 고구동산·카공족·사육신공원(3)
--   유적지 구역은 3km 안에 유적지가 없어서 나오지 않는다.
-- demo4(30대 여성, 관심: 공원)에게 보이는 구역
--   30대에게 인기: 사육신공원(3), 상도근린공원(3)
--   여성에게 인기: 스노우플라워 중앙대본점(3), 상도근린공원(3)
--   30대 여성에게 인기는 동작구에 없다(30대 여성 집계 사용자가 2명뿐이고 demo4 점수를 바꾸지 않으려고 demo4 인증은 넣지 않음).
-- demo1·demo4는 동작구 장소를 하나도 안 가봐서 첫 방문 시연이 되고, 두 계정의 점수는 바뀌지 않는다.
-- 날짜는 서버를 띄운 날 기준 상대값이다(H2 전용 DATEADD). 모두 최근 30일 안이다.

-- 모두 첫 방문이라 점수는 전액(장소 값 > 카테고리 기본 값). 인증 시각은 그날 13시
INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point, lat, lng, accuracy_m)
SELECT u.id, p.id,
       CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE),
       DATEADD('HOUR', 13, CAST(CAST(DATEADD('DAY', -v.days_ago, LOCALTIMESTAMP) AS DATE) AS TIMESTAMP)),
       TRUE, COALESCE(p.reward_point, pc.reward_point), p.lat, p.lng, 15.0
FROM (VALUES
    ('crowd01@example.com', '블루포트 중앙대학교점', 2),
    ('crowd02@example.com', '블루포트 중앙대학교점', 4),
    ('crowd03@example.com', '블루포트 중앙대학교점', 7),
    ('crowd04@example.com', '블루포트 중앙대학교점', 10),
    ('crowd01@example.com', '고구동산', 5),
    ('crowd02@example.com', '고구동산', 9),
    ('crowd04@example.com', '고구동산', 13),
    ('crowd02@example.com', '카공족 중앙대정문점', 6),
    ('crowd03@example.com', '카공족 중앙대정문점', 11),
    ('crowd04@example.com', '카공족 중앙대정문점', 15),
    ('crowd05@example.com', '스노우플라워 중앙대본점', 3),
    ('crowd06@example.com', '스노우플라워 중앙대본점', 8),
    ('crowd07@example.com', '스노우플라워 중앙대본점', 12),
    ('crowd08@example.com', '사육신공원', 4),
    ('crowd09@example.com', '사육신공원', 10),
    ('crowd10@example.com', '사육신공원', 16),
    ('crowd08@example.com', '상도근린공원', 7),
    ('crowd11@example.com', '상도근린공원', 9),
    ('crowd12@example.com', '상도근린공원', 14),
    ('crowd05@example.com', '상도근린공원', 17)
) AS v(email, place_name, days_ago)
JOIN users u ON u.email = v.email
JOIN places p ON p.name = v.place_name
JOIN place_categories pc ON pc.id = p.category_id;

-- 앞 시드들이 이미 포인트 내역을 만든 인증은 빼고, 이번에 넣은 인증의 내역만 만든다
INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at)
SELECT c.user_id, c.id, c.place_id, 'QUEST_COMPLETE', c.earned_point, c.completed_at
FROM completions c
WHERE NOT EXISTS (SELECT 1 FROM point_histories h WHERE h.completion_id = c.id);
