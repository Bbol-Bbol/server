-- 데모 계정의 활동 지우기(PostgreSQL 17). load-demo.sh --refresh-activity가 03-activity.sql 바로 앞에, 같은 트랜잭션에서 돌린다.
-- 이 파일만 돌리지 않는다(지운 뒤 다시 넣는 03-activity.sql과 한 트랜잭션이어야 중간 상태가 남지 않는다).
--
-- 데모 계정 = 이메일이 @example.com인 계정(02-users.sql의 demo1, demo4, demo5~12, crowd01~12). 그 밖의 계정은 실제 사용자로 본다
-- (탈퇴해서 이메일이 비워진 계정도 실제 사용자 쪽이다). example.com으로는 가입 인증 메일을 받을 수 없어 실제 사용자가 이 주소로 가입할 수 없다.
--
-- 지우는 것(데모 계정 것만)
--   - 도착 인증(completions)과 그 포인트 내역, 퀘스트 수락(quest_acceptances)
--   - 데모 계정이 만들었고 실제 사용자가 걸려 있지 않은 파티 퀘스트(user_quests)와 그 참여(user_quest_members), 신고(user_quest_reports), 보너스 내역
-- 건드리지 않는 것
--   - 사용자 행(users, user_interests, 프로필 색·사진), 장소
--   - 실제 사용자의 모든 행
--   - "남기는 파티 퀘스트": 실제 사용자가 만들었거나, 실제 사용자가 참여·신고했거나, 실제 사용자의 포인트 내역이 가리키는 퀘스트.
--     데모 계정이 만든 퀘스트라도 남기고, 그 퀘스트의 데모 계정 참여 행과 보너스 내역도 그대로 둔다(03-activity.sql은 그 초대 코드를 다시 만들지 않는다)
-- 사진 파일: 지운 도착 인증에 사진이 있었으면 파일은 uploads 볼륨에 남는다(데모 시드에는 사진이 없다. 시연 중에 데모 계정으로 올린 사진만 해당)
-- 외래 키 순서: point_histories → user_quest_reports, user_quest_members → user_quests → quest_acceptances, completions
SET TIME ZONE 'Asia/Seoul';

CREATE TEMP TABLE demo_user AS
SELECT id FROM users WHERE lower(email) LIKE '%@example.com';

CREATE TEMP TABLE kept_quest AS
SELECT q.id
FROM user_quests q
WHERE q.creator_id NOT IN (SELECT id FROM demo_user)
   OR EXISTS (SELECT 1 FROM user_quest_members m WHERE m.user_quest_id = q.id AND m.user_id NOT IN (SELECT id FROM demo_user))
   OR EXISTS (SELECT 1 FROM user_quest_reports r WHERE r.user_quest_id = q.id AND r.reporter_id NOT IN (SELECT id FROM demo_user))
   OR EXISTS (SELECT 1 FROM point_histories h WHERE h.user_quest_id = q.id AND h.user_id NOT IN (SELECT id FROM demo_user));

CREATE TEMP TABLE cleared_quest AS
SELECT q.id
FROM user_quests q
WHERE q.creator_id IN (SELECT id FROM demo_user)
  AND q.id NOT IN (SELECT id FROM kept_quest);

DO $$
DECLARE
    demo_count INT := (SELECT count(*) FROM demo_user);
    kept_demo TEXT := (
        SELECT string_agg(q.share_code, ', ' ORDER BY q.id)
        FROM user_quests q
        WHERE q.id IN (SELECT id FROM kept_quest) AND q.creator_id IN (SELECT id FROM demo_user)
    );
BEGIN
    IF demo_count = 0 THEN
        RAISE EXCEPTION '@example.com 데모 계정이 없다. 새로고침 전에 처음 넣기(load-demo.sh, 인자 없이)를 한다';
    END IF;
    IF kept_demo IS NOT NULL THEN
        RAISE NOTICE '실제 사용자가 걸려 있어 지우지 않고 남기는 데모 파티 퀘스트: %', kept_demo;
    END IF;
END $$;

-- 1. 포인트 내역: 데모 계정의 도착 인증을 가리키는 줄, 그리고 데모 계정의 줄 가운데 남기는 퀘스트의 보너스가 아닌 것
DELETE FROM point_histories h
WHERE h.completion_id IN (SELECT c.id FROM completions c WHERE c.user_id IN (SELECT id FROM demo_user))
   OR (h.user_id IN (SELECT id FROM demo_user)
       AND (h.user_quest_id IS NULL OR h.user_quest_id NOT IN (SELECT id FROM kept_quest)));

-- 2. 지울 파티 퀘스트의 신고와 참여, 그다음 퀘스트(지울 퀘스트에는 실제 사용자의 신고·참여·보너스 내역이 없다)
DELETE FROM user_quest_reports WHERE user_quest_id IN (SELECT id FROM cleared_quest);
DELETE FROM user_quest_members WHERE user_quest_id IN (SELECT id FROM cleared_quest);
DELETE FROM user_quests WHERE id IN (SELECT id FROM cleared_quest);

-- 3. 퀘스트 수락과 도착 인증
DELETE FROM quest_acceptances WHERE user_id IN (SELECT id FROM demo_user);
DELETE FROM completions WHERE user_id IN (SELECT id FROM demo_user);
