-- LOCAL 전용 장소 상세 방문자 통계 시연 시드(db/seed-local). test 프로파일과 운영에서는 로드되지 않는다.
-- 장소 상세(GET /places/{placeId})의 visitorStats는 서로 다른 방문자가 5명 이상이어야 방문자 구성(demographics)을 내려준다.
-- 차마시는뜰(한옥 찻집)은 추천 시드(V921)의 crowd01~04(20대 남성)와 랭킹 시드(V940)의 demo8(40대 여성, 관심: 카페, 도서관)이 방문해 이미 5명이다.
-- 여기서는 crowd01~04의 관심 카테고리와, 다섯 명이 남긴 한줄평과 키워드를 더해 구성과 키워드가 모두 채워지게 한다.
-- 그래서 V921, V940 뒤에 온다(방문 기록과 계정이 있어야 한줄평을 단다).
--
-- 차마시는뜰에서 보이는 값(LocalSeedTest가 고정한다)
--   방문자 5명, 가장 많은 그룹: 20대 남성 80%
--   연령대: 20대 80%, 40대 20%   성별: 남성 80%, 여성 20%
--   관심 카테고리(상위 3개): 카페 80%, 유적지 40%, 공원 20%(쇼핑·도서관과 20% 동점이지만 카테고리 순서가 앞선다)
--   키워드(상위 3개): 고즈넉해요 4, 아늑해요 3, 조용해요 3
-- demo1(20대 남성)은 이곳에 가 본 적이 없어 첫 방문 시연은 그대로다. 점수와 포인트 내역은 바꾸지 않는다.

INSERT INTO user_interests (user_id, category_code, sort_order)
SELECT u.id, v.category_code, v.sort_order
FROM (VALUES
    ('crowd01@example.com', 'CAFE', 0),
    ('crowd01@example.com', 'HERITAGE', 1),
    ('crowd02@example.com', 'CAFE', 0),
    ('crowd02@example.com', 'SHOPPING', 1),
    ('crowd03@example.com', 'CAFE', 0),
    ('crowd04@example.com', 'PARK', 0),
    ('crowd04@example.com', 'HERITAGE', 1)
) AS v(email, category_code, sort_order)
JOIN users u ON u.email = v.email;

-- 한줄평은 그 방문(도착 인증)에 하나씩 단다. 쓴 시각은 인증 시각과 같게 두어 미래 시각이 생기지 않게 한다
INSERT INTO place_reviews (user_id, place_id, completion_id, content, photo_key, created_at, updated_at, hidden, report_count)
SELECT c.user_id, c.place_id, c.id, v.content, NULL, c.completed_at, c.completed_at, FALSE, 0
FROM (VALUES
    ('crowd01@example.com', '마당에 앉아 차 마시니까 시간이 천천히 가요'),
    ('crowd02@example.com', '조용해서 책 읽기 좋았어요'),
    ('crowd03@example.com', '한옥 처마 아래 자리가 사진 맛집'),
    ('crowd04@example.com', '산책하다 들러서 쉬어 가기 좋아요'),
    ('demo8@example.com', '창가 자리가 아늑하고 차가 맛있어요')
) AS v(email, content)
JOIN users u ON u.email = v.email
JOIN places p ON p.name = '차마시는뜰(한옥 찻집)'
JOIN completions c ON c.user_id = u.id AND c.place_id = p.id;

INSERT INTO place_review_tags (review_id, tag_code)
SELECT r.id, v.tag_code
FROM (VALUES
    ('crowd01@example.com', 'TRADITIONAL'),
    ('crowd01@example.com', 'COZY'),
    ('crowd01@example.com', 'RELAXED'),
    ('crowd02@example.com', 'TRADITIONAL'),
    ('crowd02@example.com', 'QUIET'),
    ('crowd03@example.com', 'TRADITIONAL'),
    ('crowd03@example.com', 'PHOTO_SPOT'),
    ('crowd04@example.com', 'QUIET'),
    ('crowd04@example.com', 'COZY'),
    ('crowd04@example.com', 'REST'),
    ('demo8@example.com', 'TRADITIONAL'),
    ('demo8@example.com', 'COZY'),
    ('demo8@example.com', 'QUIET'),
    ('demo8@example.com', 'SEATING')
) AS v(email, tag_code)
JOIN users u ON u.email = v.email
JOIN places p ON p.name = '차마시는뜰(한옥 찻집)'
JOIN place_reviews r ON r.user_id = u.id AND r.place_id = p.id;
