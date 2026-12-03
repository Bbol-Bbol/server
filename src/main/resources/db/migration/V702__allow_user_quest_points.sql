-- point 도메인 소유: point_histories가 사용자 퀘스트 성공 보너스(USER_QUEST_BONUS)를 담을 수 있게 넓힌다. H2(PostgreSQL 모드)와 PostgreSQL 17 공용 DDL.
-- 번호가 V4xx가 아니라 V702인 이유: V600(quest), V701(userquest)을 이미 적용한 DB에 앞 번호(V401)를 뒤늦게 넣으면 Flyway 검증이 실패한다
-- (outOfOrder를 쓰지 않는다, db/migration/README.md 규칙 6). 그래서 point의 추가 변경도 V700~V899 공용 구역에 "지금 가장 큰 번호 + 1"로 둔다.
--
-- 성공 보너스 줄은 도착 인증(completions)도 장소(places)도 가리키지 않고 퀘스트(user_quests)를 가리킨다:
--   completion_id, place_id는 NULL을 허용하고(보너스 줄의 place_id는 늘 NULL), user_quest_id를 더한다.
--   기존 도착 인증, 사진 보너스 줄은 completion_id와 place_id가 그대로 채워진다.
-- (user_quest_id, user_id, type) 유니크는 같은 퀘스트의 같은 보너스를 한 사람에게 두 번 주지 못하게 하는 두 번째 방어선이다
-- (첫 번째는 퀘스트 행 잠금). NULL은 서로 다른 값으로 취급되므로 user_quest_id가 NULL인 기존 줄에는 영향이 없다.
-- CHECK는 completion_id나 user_quest_id 중 하나는 있어야 한다는 뜻이다(어디서 온 점수인지 모르는 줄을 막는다).
ALTER TABLE point_histories ALTER COLUMN completion_id DROP NOT NULL;
ALTER TABLE point_histories ALTER COLUMN place_id DROP NOT NULL;
ALTER TABLE point_histories ADD COLUMN user_quest_id BIGINT NULL;
ALTER TABLE point_histories ADD CONSTRAINT fk_point_histories_user_quest FOREIGN KEY (user_quest_id) REFERENCES user_quests (id);
ALTER TABLE point_histories ADD CONSTRAINT uk_point_histories_user_quest_user_type UNIQUE (user_quest_id, user_id, type);
ALTER TABLE point_histories ADD CONSTRAINT ck_point_histories_source CHECK (completion_id IS NOT NULL OR user_quest_id IS NOT NULL);
