# 로컬 데모 실행 (local 프로파일)

Docker, PostgreSQL, Redis, 카카오 키 없이 H2(메모리, PostgreSQL 호환 모드)로 서버를 띄우고 샘플 데이터를 확인한다. 서버를 끄면 데이터는 사라지고 다시 켜면 시드가 새로 들어간다.

## 서버 시작
```
SPRING_PROFILES_ACTIVE=local ./gradlew bootRun
# 포트를 바꾸려면
SPRING_PROFILES_ACTIVE=local ./gradlew bootRun --args='--server.port=8099'
```
- 기본 포트 8080. 에뮬레이터 앱은 `http://10.0.2.2:8080`(바꿨다면 해당 포트)으로 접속한다.
- 시드는 `src/main/resources/db/seed-local/`(V900+)이며 `local` 프로파일에서만 Flyway가 읽는다. test와 실제 DB에는 들어가지 않는다.
- local은 H2 DB 이름이 `bbolbbol-local`, test는 `bbolbbol-test`로 달라서 시드가 테스트로 새지 않는다.

## 데모 계정
공통 비밀번호(개발용 가짜 값): `demo1234!`

| 이메일 | 상태 |
| --- | --- |
| demo1@example.com | ACTIVE, 닉네임 `뽈뽈이`, 온보딩 완료 (id 1, local 고정 userId와 같음) |
| demo2@example.com | ACTIVE, 닉네임 없음, 온보딩 전 |
| demo3@example.com | WITHDRAWN. 로그인하면 401 `AUTH4011` |
| demo4@example.com | ACTIVE, 닉네임 `종로탐험가`, 온보딩 완료 |

로그인: `POST /auth/login` `{"email":"demo1@example.com","password":"demo1234!"}`

## 추천 시연 데이터 (V921, V922)
- demo1: 20대 남성, 관심 카테고리 카페·유적지. demo4: 30대 여성, 관심 카테고리 공원.
- 집계용 계정 `crowd01@example.com` ~ `crowd12@example.com`(비밀번호는 위와 같음): 20대 남성 4명, 20대 여성 3명, 30대 남성 3명, 30대 여성 2명. 서버를 띄운 날 기준 최근 20일 안의 인증이 종로 27건(V921), 동작구 20건(V922) 있다.
- 그래서 `GET /places/recommendations`에서 demo1에게는 경복궁 근처에서 `AGE_GENDER`(20대 남성에게 인기: 차마시는뜰, 광장시장, 통인시장), `INTEREST`(카페, 유적지), `AGE`, `GENDER`, `CURATED` 구역이 모두 나온다.
- 흑석동(중앙대 근처)에서는 `AGE_GENDER`(블루포트 중앙대학교점, 고구동산, 카공족 중앙대정문점), `INTEREST`(카페), `AGE`, `GENDER`, `CURATED`가 나온다. 3km 안에 유적지가 없어 유적지 구역은 빠진다.
- 인기는 최근 30일 동안 서로 다른 사용자 3명 이상이 인증한 곳만 친다. 집계용 계정은 랭킹에도 나온다.
- 추천 후보는 요청 좌표(`lat`, `lng`)에서 2km 안 장소다. 어떤 구역이 2km 안에서 `size`개를 못 채우면 그 구역만 3km 안까지 보고, 3km 안에도 없으면 그 구역은 빠진다. 시연 위치에 맞춰 바꾸려면 환경변수 `RECOMMEND_RADIUS_M`(기본 2000), `RECOMMEND_FALLBACK_RADIUS_M`(기본 3000)을 넣고 서버를 다시 띄운다.

## 회원가입 확인용 개발 토큰
signup의 `verificationToken`에 `<고정값>:<가입할 이메일>`을 넣는다. 고정값은 `application-local.yml`의 `bbolbbol.local.verification-token`(개발용 가짜 값 `DEV-ONLY-FAKE-verification-token`)이다.
예: `DEV-ONLY-FAKE-verification-token:new1@example.com`

## 샘플 장소
**서울 어디서든 주변 장소가 있다**(종로구 33곳, 동작구 24곳, 서울 나머지 약 3,700곳).

종로구 장소 33곳(궁, 북촌, 인사동, 시장, 박물관, 카페 등, `V900__seed_places.sql`), 그중 12곳이 뽈뽈 추천(CURATED). 29곳은 2026-12-03 카카오 로컬 API 값으로 주소, 좌표, `kakao_place_id`, 카카오 링크를 맞췄다(이름, 반경, 포인트, 추천 표시는 그대로). 청와대, 윤동주문학관, 샘플 카페 2곳(`스타벅스 종로 일대 매장(샘플)`, `광화문 동네 카페(샘플)`)은 아직 `SAMPLE-NNN`, example.com 가짜 링크, **대략값 좌표라 팀 검토가 필요하다**(인증 반경 판정에 쓰기 전에 확인). 보정 근거는 `scripts/jongno-fix-decisions.json`.

테스트 지역(리허설용, 서비스 지역 아님): 서울 동작구 흑석동(중앙대)·상도동·노량진동 24곳, 그중 6곳이 뽈뽈 추천(지역마다 2곳). `V902__seed_places_dongjak.sql`이고 카카오 수집 결과(`scripts/collect-places.mjs --region dongjak`)의 실제 id, 링크, 좌표를 쓴다. 반경은 기본 100/200, 공원과 캠퍼스 건물 200/300이다. 추천 목록(`GET /places/recommendations`)은 아직 가 보지 않은 곳을 가까운 순으로 주므로 동작구에서는 이 6곳이 먼저 나온다.

서울 전체(동작구 제외) 3,682곳: `V903__seed_places_seoul.sql`. 2026-12-03 카카오 로컬 API 수집 결과(`scripts/collect-places.mjs --region seoul --sql`, 손으로 고치지 않는다)에서 약 1km 칸마다 분류별로 몇 곳씩 고른 것이다(프랜차이즈 카페, 키즈카페, 무인카페, 어린이공원·소공원, 궁·왕릉 안 부속 건물과 표지석(○○터, ○○현장), 종로·동작구 시드 장소와 도로명 주소가 같거나 25m 안에 있는 장소는 뺐다). 반경은 기본 100/200, 포인트는 카테고리 기본 점수다.
- 새 지역(종로·동작구 시드에서 3km 넘게 떨어진 곳, 예: 강남역, 홍대입구역, 노원역)에서는 추천 목록에 **관심사 구역(`INTEREST`)만** 나온다. 뽈뽈 추천(`CURATED`)은 종로·동작구 시드에만 있고, 인기 구역(`AGE_GENDER`, `AGE`, `GENDER`)은 그 근처의 인증 기록이 없어 비기 때문이다. 관심사 카테고리 장소가 3km 안에 없으면 그 구역도 빠진다.
- `GET /places`의 반경을 크게(최대 5km) 잡으면 한 번에 많이 읽는다. 도심(종로·중구 근처)에서 5km면 서버가 바운딩 박스 안 장소 약 770곳을 읽어 거리로 거르고(반경 안 약 660곳), 응답은 `size`(기본 100, 최대 200)개까지다. 1km(기본)면 수십 곳이다.
- 종로·동작구 시드 장소와 같은 시설의 다른 이름이나 시설 안 공간(경복공원, 종묘 시민광장, 국립민속박물관 어린이박물관, 불교중앙박물관 등)은 위치 규칙(같은 도로명 주소, 25m 안)으로 뺐다. 유적은 궁 안 건물(경복궁 연생전, 창덕궁 후원 등)을 이름으로도 뺐다.
- 위치 규칙은 보정하지 않은 샘플 4곳(대략 좌표)을 기준으로 쓰지 않는다. 25m 안의 다른 장소(전통찻집지대방, 탑골공원 팔각정 등)는 시드와 붙어 있어 빠졌다.

## 에뮬레이터 위치
경복궁 근처로 맞추려면(경도, 위도 순서):
```
adb emu geo fix 126.9769 37.5776
```

## 퀘스트 수락
장소 하나가 퀘스트 하나다. 수락하면 그날(한국 시간)이 끝날 때까지 "진행 중인 퀘스트"가 된다. 경복궁(`placeId` 1)으로 해 보면:
1. `POST /places/1/quest`(본문 없음) -> 201. `expiresAt`은 다음 날 00:00:00이다.
2. `GET /users/me/quests` -> 진행 중인 퀘스트 목록에 경복궁이 나온다.
3. `DELETE /places/1/quest` -> 포기. 같은 날 다시 수락할 수 있다.

- 지금은 수락하지 않아도 도착 인증(`POST /places/1/completions`)을 할 수 있다.
- 이미 수락한 장소를 다시 수락하면 409 `QUEST409`, 오늘 이미 인증한 장소를 수락하면 409 `COMPLETION409`, 진행 중이 아닌 퀘스트를 포기하면 404 `QUEST404`다.
- 도착 인증(`POST /places/1/completions`)을 마친 퀘스트와 날짜가 바뀐 퀘스트는 목록에서 빠진다.
- 진행 중인 퀘스트의 장소는 `GET /places`, `GET /places/{placeId}`, `GET /places/recommendations` 응답에서 `isAccepted`가 true다.
- 시드에는 수락 기록이 없다. 수락 기록도 메모리에만 있어서 서버를 다시 켜면 사라진다.

## 서버 종료
bootRun을 띄운 터미널에서 Ctrl+C. 백그라운드로 띄웠다면 해당 프로세스만 종료한다. `netstat -ano | grep :8080`으로 PID를 보고 그 PID만 `taskkill //PID <pid> //F` 한다. 다른 java 프로세스를 일괄 종료하지 않는다.

## 이메일 인증, 카카오 (local 프로파일 개발용)
- 메일은 보내지 않고 서버 로그에 남는다(`LoggingEmailSender`). 코드는 `[LOCAL MAIL] to=... body=...` 줄에서 읽는다.
  `POST /auth/email-verifications` -> 로그의 6자리 코드 -> `POST /auth/email-verifications/confirm` -> 받은 `verificationToken`으로 `/auth/signup` 또는 `/auth/password-reset`.
  위 고정 개발 토큰(`<고정값>:<이메일>`)도 계속 가입에 쓸 수 있다.
- 카카오는 가짜(`FakeKakaoClient`)다. `POST /auth/kakao`의 `kakaoAccessToken`에 `DEV-KAKAO|<kakaoId>|<이메일, 비우면 이메일 없음>|<카카오 닉네임>` 형식을 넣는다.
  예: `DEV-KAKAO|1001|kakao1@example.com|뽈뽈 탐험가!`. `DEV-KAKAO-EXPIRED`는 KAKAO401, `DEV-KAKAO-DOWN`은 KAKAO502.
- 주의: local에서는 유효한 토큰이 없으면 고정 사용자(id 1, demo1)로 인증된다. 토큰 없이(또는 잘못된 토큰으로) `DELETE /users/me`를 부르면 demo1이 탈퇴 처리된다.
- 로그인은 같은 IP에서 1분에 10번 실패하면 429 `AUTH429`다. 재발급은 옛 refresh token을 20초 동안 한 번 더 받아 준다.

## 프로필 색
프로필(발바닥 아이콘)의 바탕색이다. 아이콘 그림과 고를 수 있는 색 목록은 앱에 있고, 서버는 고른 색 값 하나만 저장한다.
1. `GET /users/me` -> 처음에는 `profileColor`가 null이다(앱이 기본색으로 그린다).
2. `PATCH /users/me/profile` `{"profileColor":"#dceaff"}` -> 200. 응답과 저장된 값은 대문자(`#DCEAFF`)다.
3. `GET /users/me` -> `profileColor`가 `#DCEAFF`다.

- 형식은 `#RRGGBB`(16진수 6자리)다. `#FFF`, `DCEAFF`, `red` 같은 값은 400 `COMMON400`이다.
- 다시 바꾸는 데 제한이 없다. 색을 지우는 기능은 없으니 기본색으로 돌리려면 기본색 값을 보낸다.
- 닉네임을 바꾸거나 온보딩을 저장해도 색은 그대로다. 탈퇴하면 지워진다.
- 시드 계정은 모두 색이 없다(null). 색도 메모리에만 있어서 서버를 다시 켜면 사라진다.

## 프로필 사진
사진이 있으면 앱이 색 발바닥 대신 사진을 그린다. 올리는 방식과 주소 형식은 인증 사진과 같다(multipart 파트 이름 `photo`, `/files/...` 상대 경로).
1. `POST /users/me/profile-image`(multipart, 파트 `photo`) -> 201. 응답의 `profileImageUrl`이 `/files/profiles/<난수>.jpg`다.
   ```
   curl -X POST http://localhost:8080/users/me/profile-image -H "Authorization: Bearer <accessToken>" -F "photo=@me.jpg;type=image/jpeg"
   ```
2. `GET /users/me` -> `profileImageUrl`에 같은 주소가 나온다(사진이 없으면 null).
3. `GET /files/profiles/<난수>.jpg`(Authorization 헤더 필요) -> 저장된 JPEG. 서버가 위치 정보(EXIF)를 지우고 긴 변 512px 이하로 줄인 사진이다.
4. 다시 올리면 사진이 바뀐다. 주소가 바뀌고 옛 파일은 지워진다(옛 주소는 404).
5. `DELETE /users/me/profile-image` -> 200. 사진이 없어도 200이다.

- JPEG·PNG만 받고 10MB 이하다. 그 밖의 형식이나 이미지가 아닌 파일은 400 `FILE4001`, 10MB 초과는 413 `FILE413`, 사진 처리 요청이 몰리면 503 `FILE503`이다. 실패하면 기존 사진은 그대로다.
- 10MB 이하여도 화소 수가 1600만(약 4600x3450)을 넘거나 한 변이 16,384px을 넘는 사진은 400 `FILE4001`이다(인증 사진 업로드도 같다). 큰 사진은 줄여서 올린다.
- 닉네임이나 색을 바꾸거나 온보딩을 저장해도 사진은 그대로다. 탈퇴하면 파일과 함께 지워진다.
- 파일은 `storage.local.base-dir`(기본 `./uploads`)의 `profiles` 폴더에 생긴다. DB는 메모리라 서버를 다시 켜면 사진 정보가 사라지는데 파일은 남으니, 필요하면 `uploads` 폴더를 직접 지운다.
