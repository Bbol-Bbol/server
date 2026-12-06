-- review 도메인 소유: 장소 한줄평을 방문(도착 인증 기록)마다 하나씩 쓰도록 바꾼다. H2(PostgreSQL 모드)와 PostgreSQL 17 공용 DDL.
-- V703은 main에 머지되어 적용된 DB가 있으므로 고치지 않고 이 파일에서 바꾼다.
--   이전: 한 사람은 한 장소에 하나(uk_place_reviews_user_place).
--   이후: 방문 하나에 하나(uk_place_reviews_completion). 같은 장소를 여러 번 방문하면 그만큼 쓸 수 있고, 예전 방문에도 나중에 쓸 수 있다.
--   user_id, place_id는 방문 기록(completions)과 같은 값을 서비스가 넣는다(장소별 목록과 탈퇴 정리를 조인 없이 읽으려고 둔다).
--   방문 기록은 지우지 않으므로(포인트 내역이 가리킨다) completion_id는 끝까지 유효하다.

ALTER TABLE place_reviews ADD COLUMN completion_id BIGINT NULL;

-- 이미 쓴 한줄평은 그 사람의 그 장소 첫 방문(인증 시각이 가장 이른 것)에 묶는다. 예전 규칙에서도 인증 기록이 있어야 쓸 수 있었으므로 비는 행은 없다.
UPDATE place_reviews r
SET completion_id = (
    SELECT c.id FROM completions c
    WHERE c.user_id = r.user_id AND c.place_id = r.place_id
    ORDER BY c.completed_at, c.id
    LIMIT 1
);

ALTER TABLE place_reviews ALTER COLUMN completion_id SET NOT NULL;

ALTER TABLE place_reviews DROP CONSTRAINT uk_place_reviews_user_place;
ALTER TABLE place_reviews ADD CONSTRAINT uk_place_reviews_completion UNIQUE (completion_id);
ALTER TABLE place_reviews ADD CONSTRAINT fk_place_reviews_completion FOREIGN KEY (completion_id) REFERENCES completions (id);

-- 탈퇴 정리(user_id = ?). 예전에는 (user_id, place_id) 유니크 인덱스가 이 일을 했다.
CREATE INDEX idx_place_reviews_user_id ON place_reviews (user_id);
