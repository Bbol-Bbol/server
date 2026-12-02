-- user 도메인 소유: 프로필 색과 프로필 사진. H2(PostgreSQL 모드)와 PostgreSQL 17 공용 DDL.
-- profile_color는 앱이 고른 발바닥 바탕색(#RRGGBB)이다. 서버는 값만 저장하고 색 목록은 앱이 가진다. NULL = 아직 고르지 않음.
-- profile_image_key는 저장소(FileStorage)의 파일 key다. NULL = 사진 없음. key는 난수이고 한 사용자에 한 장이다. 같은 key가 두 사용자에게 붙는 일을 DB가 막는다.
-- NULL(사진 없음)은 여러 행이 가질 수 있다(H2, PostgreSQL 모두 유니크 인덱스에서 NULL 중복 허용).
ALTER TABLE users ADD COLUMN profile_color VARCHAR(7) NULL;
ALTER TABLE users ADD COLUMN profile_image_key VARCHAR(255) NULL;
CREATE UNIQUE INDEX uk_users_profile_image_key ON users (profile_image_key);
