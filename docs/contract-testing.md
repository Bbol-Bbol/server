# 앱-서버 계약 테스트

앱과 서버(Kotlin, Spring Boot, Jackson 3)가 주고받는 JSON의 키 이름, 타입, null 여부가 어긋나면 **사람이 아니라 테스트가** 잡게 한다. 서버가 만든 골든 파일이 계약이다. 골든은 프로토타입 앱(Kotlin, Retrofit + kotlinx-serialization)이 보내고 읽는 모양을 기준으로 만들었다.

## 무엇을 지키나
- 응답: 서버 `ContractGoldenTest`가 엔드포인트를 실제로 호출하고, 응답을 "모양"(키 경로 -> 타입, null 가능 여부)으로 줄여 `contract/responses/*.json`과 비교한다. 값(id, 토큰, 시각, 점수)은 기록하지 않는다. 에러 응답(COMMON400 `data.errors[]`, AUTH401, 엔드포인트별 업무 에러)도 같다.
- 요청: `contract/requests/<id>.json`이 앱이 보내는 메서드, 경로, 쿼리, 본문의 계약이다. 서버는 이 값을 그대로 보내 받아들여지는지 확인하고, 본문 키와 필수 쿼리를 하나씩 빼서 COMMON400 + `data.errors[].field`가 나오는지 본다. `auth: true`면 토큰 없이 호출해 AUTH401이 나오는지도 본다.
- 앱 쪽 검증은 이 저장소에 없다. 앱이 골든을 복사해 가서 자기 DTO와 API 호출에 대어 보면(서버 키를 DTO가 모르는지, 서버가 null을 줄 수 있는데 DTO가 non-null인지, 요청의 메서드·경로·쿼리·본문 키가 같은지) 양쪽이 같은 계약을 쓰게 된다. 팀 앱이 이 골든을 쓸지는 이슈 #11에서 정한다.

## 명령
```
# 골든 비교(기본). 의도한 변경이면 갱신 후 git diff로 검토해 커밋
./gradlew test --tests '*ContractGoldenTest'
./gradlew test --tests '*ContractGoldenTest' -Dcontract.update=true
```
`ContractAuthFlowTest`도 같은 방법으로 돌리고 갱신한다. 순서: 서버 변경 -> 골든 갱신 -> `git diff`로 모양 변화 검토 -> 커밋. 앱이 골든을 쓴다면 그다음 앱이 새 골든을 받아 확인한다.

## 새 엔드포인트 추가 절차
1. `contract/requests/<id>.json` 작성(`method`, `path`, `auth`, `query`, `requiredQuery`, 본문이 있으면 `body`). `<id>`는 `kebab-case`(예: `photos-upload`).
2. `ContractGoldenTest.responseContracts`에 단계를 추가한다: 성공 호출과 주요 에러(`golden(spec, "success", 200, "COMMON200", 표본...)`, `"error-<코드>"`). null 가능한 필드는 값이 있는 표본과 null인 표본을 함께 넘기면 `string|null`로 합쳐진다. 빈 배열만 나오는 표본은 원소 모양이 비므로 데이터를 채워서 호출한다.
3. `-Dcontract.update=true`로 골든을 만들고 diff를 읽어 의도한 모양인지 확인한 뒤 커밋한다. 필수 키 누락 테스트는 요청 골든에서 자동으로 만들어진다.
4. 앱이 골든을 쓴다면 새 골든을 앱 쪽으로 옮겨 DTO와 호출을 맞춘다.

## 서버 골든 규칙 추가분
- 요청 골든의 `requiredBody`: 빠지면 COMMON400이어야 하는 본문 키. 없으면 본문 키 전부, PATCH처럼 전부 선택이면 `[]`(예: 온보딩 저장).
- `multipart`: JSON 본문이 없는 업로드(`completions-photo`, `users-me-profile-image`)는 파트 이름, 허용 content-type, 최대 크기로 계약을 적는다. 서버 테스트가 파트 누락, 다른 파트 이름, 비이미지, 허용 밖 타입(gif), 10MB 초과를 에러 골든(FILE4001, FILE413)으로 만든다. `optionalFields`는 파일과 함께 보낼 수 있는 선택 폼 필드와 예시 값이다(`completions-photo`의 장소 임무 `missionCode`, `missionPassed`. 파일 이름이 없는 평문 파트로 보낸다). 서버 테스트가 필드를 하나만 보낸 요청과 따옴표가 붙은 값을 에러 골든(COMMON400)으로, 둘 다 보낸 요청과 둘 다 뺀 요청을 성공 골든으로 만든다.
- 서버 테스트는 둘로 나뉜다: `ContractGoldenTest`(조회, 프로필 색·사진, 퀘스트 수락·포기·목록, 도착 인증, 사진, 통계, 랭킹, 온보딩, 사용자 퀘스트, 장소 한줄평)와 `ContractAuthFlowTest`(이메일 인증, 비밀번호 재설정, 재발급, 로그아웃, 카카오, 탈퇴: 상태를 바꾸는 흐름이라 `AuthFlowTest` 틀을 쓴다). 담당 id는 `ContractSupport.authFlowIds`.
- 도착 인증은 온보딩을 마친 사용자만 된다(COMPLETION4031). 계약 테스트의 사용자는 `PATCH /users/me/onboarding`으로 온보딩을 마친다. 새 도착 인증 표본을 만들 때도 같다.

- 사용자 퀘스트(만들기, 같이 인증) 골든 13개(`user-quests-*`, `users-me-user-quests`)는 한 흐름으로 만든다(`ContractGoldenTest`의 `user-quests-*` 단계). 계약 사용자 셋(token의 사용자가 만든 사람, 계약타인, 계약셋째)이 퀘스트 3개(카페, 뽈뽈 장소, 편의점)를 만들고 참여, 취소, 인증, 내보내기, 수정, 신고, 삭제를 거치므로 **단계 순서를 바꾸면 에러 표본(성공으로 끝남 USERQUEST4094, 모집 끝남 USERQUEST4007, 모집 실패·수행일 지남 USERQUEST4008, 수행일 아님 USERQUEST4001 등)이 깨진다**. 세 퀘스트는 모두 오늘 수행하고 오늘 모집이 끝난다. 모집 끝남, 모집 실패(만든 사람 혼자인 `CONTR1`), 수행일 지남은 시계를 옮기지 않고(토큰이 만료된다) DB의 `recruit_until`·`quest_date`를 바꿔 만든다. 내 목록 요청 골든은 홈이 보내는 `active=true`이고, 성공 표본에는 `active`를 뺀 호출(끝난 것까지 모두)도 넣었다. 카카오 검색은 test 프로파일의 `FakeKakaoLocalClient`(고정 데이터)를 쓰고 키와 네트워크는 쓰지 않는다. 하루 3개 한도 때문에 만들기 성공 표본은 3개이고 4번째가 USERQUEST429 표본이다. 카카오 호출 제한(USERQUEST4291, 장소 검색 분당 30회, 카카오 장소로 만들기 분당 10회)은 시계가 멈춰 있어 창이 끝나지 않으므로 다른 단계와 섞이지 않게 새 사용자(계약제한)로 `user-quests-rate-limit` 단계에서 만든다(골든은 장소 검색과 만들기에 하나씩).
- 이 골든은 서버 응답을 기준으로 만들었다(앱에는 아직 이 기능이 없다). 에러 코드 번호(USERQUEST*)는 명세에 없는 임시 번호라 정해지면 바뀔 수 있다.
- 장소 한줄평 골든 8개(`review-tags`, `places-reviews`, `completions-review`, `reviews*`)는 사용자 퀘스트 다음의 한 흐름으로 만든다(쓰기 -> 사진 -> 목록 -> 고치기 -> 사진 지우기 -> 신고 -> 지우기). 한줄평은 방문 하나에 하나라 쓰기는 방문 id로 한다. token의 사용자가 계약궁 첫 방문(사진 있음)과 계약카페(키워드만)에 쓰고 계약궁 재방문에는 쓰지 않는다(`canWrite` true, `writableVisits` 표본). 계약타인이 계약궁을 인증해 글만 쓴다(목록의 다음 쪽 표본, `REVIEW403` 대상). 계약타인의 프로필 사진 key는 DB로 넣어 `profileImageUrl` 값 표본을 만든다. 쓰기 응답의 `photoUrl`은 늘 null(사진은 쓴 뒤 따로 올린다)이라 골든에 `null`로만 남는다. 에러 코드 번호(REVIEW*)는 임시 번호다.
- 한줄평의 쓴 사람 정보 공개(`shareProfile`, `writer`, `matchedInterests`, `similarItems`): 쓰기와 고치기 요청 골든은 `shareProfile: true`를 보낸다(선택 칸이라 `requiredBody`는 그대로 `[]`). 그래서 흐름의 세 한줄평은 모두 공개로 써진다. 목록 단계(`places-reviews`)에서 계약타인의 관심 카테고리를 온보딩 수정(`PATCH /users/me/onboarding`)으로 유적지·공원으로 넣어 token의 사용자(카페·유적지)와 유적지가 겹치게 한다. 이렇게 해서 `items[].writer` 값과 `matchedInterests[]` 원소, `similarItems[]` 원소(token이 본 계약궁, 계약타인이 본 계약궁과 계약카페: 사진 있음·없음, `content` 값·null) 표본이 남는다. `writer.ageGroup`·`writer.gender`의 null 표본은 계약타인의 연령대와 성별을 DB에서 잠깐 비공개(`UNDISCLOSED`, API가 새로 받지 않는 값)로 바꿔 만들고 되돌린다. `writer`의 null 표본은 단계 끝에서 계약타인이 `shareProfile`을 빼고 고쳐(통째로 바꾸므로 공개가 꺼진다) 만든다. **이 순서를 바꾸면 `writer`나 `similarItems[]`의 표본이 비어 골든이 `null`·빈 배열로만 남는다.** `similarItems`는 첫 쪽에서만 채워지므로 다음 쪽(cursor) 표본에서는 빈 배열이다.

- 장소 골든(`places`, `places-detail`, `places-recommendations`)의 `availableFrom`·`availableUntil`(상세는 `imageUrl`도)은 기간 한정 장소 표본(`계약축제`, 행사)에서 값이 나오고 다른 장소에서는 null이라 `date|null`, `string|null`로 남는다. 계약축제의 기간(2026-11-01~11-30)은 계약 테스트의 날짜를 모두 덮는다.

## 알아 둘 한계
- 값은 비교하지 않는다. 문구(message), enum 값 목록(`hotType`, `type`, `loginType`), 정수 폭(Int/Long), 시각의 시간대 의미는 계약에 넣지 않았다. 시각은 문자열 모양(`yyyy-MM-ddTHH:mm:ss`, 시간대 없음)만 본다.
- 표본에 한 번도 나오지 않은 변형(예: 항상 null인 `photoUrl`)은 타입을 알 수 없어 `null`로만 기록된다. 값이 생기면 골든이 바뀌어 테스트가 알려 준다.
- 앱이 모르는 키를 무시하도록 만들어져 있으면(예: kotlinx-serialization의 `ignoreUnknownKeys`) 서버가 키를 추가해도 런타임에는 깨지지 않는다. 그때는 이 테스트가 키 추가를 알려 주는 장치가 된다.
- 서버에서 지원하지만 앱이 보내지 않는 쿼리(예: `excludeCompletedToday`)는 요청 골든에 넣지 않는다. 앱이 쓰기 시작하면 골든에 추가한다.
- 사용자 퀘스트 공개 목록(`GET /user-quests`)은 `hasNext`가 true이면 `items`가 `size`보다 적거나 비어 있어도 `nextCursor`로 이어 받는다(반경 필터로 거른 뒤 한 쪽을 못 채우고 읽기를 멈출 수 있다). 골든은 모양만 보므로 이 동작은 `UserQuestReadApiTest`의 `publicListScanLimit`가 확인하고, 앱은 `hasNext`만 보고 이어 받는다.
- 사용자 퀘스트의 상세(`GET /user-quests/{id}`, 초대 코드 찾기)는 성공했거나 끝났거나 모집에 실패한(`CANCELLED`) 퀘스트를 참여자에게만 보여 주고(참여자가 아니면 `USERQUEST404`), 참여하지 않은 사람에게는 진행 중인 퀘스트도 `members`를 빈 배열로 준다. 골든의 `members[]` 키는 참여자 표본에서, 빈 배열은 참여하지 않은 사람의 표본에서 나온다.
- 사용자 퀘스트의 수정(PATCH) 성공 응답은 표본 퀘스트가 모두 카카오 새 장소라 `placeId`와 `succeededAt`이 null로만 기록된다. 두 필드의 전체 모양은 상세 골든(`user-quests-detail.success.json`)을 본다. 만들기 요청 골든(`user-quests-create.json`)은 카카오 장소로 만드는 본문이고, 뽈뽈 장소로 만들 때는 `kakaoPlaceId`, `placeName`, `lat`, `lng` 대신 `placeId`를 보낸다.
