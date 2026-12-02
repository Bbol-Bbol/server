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
- `multipart`: JSON 본문이 없는 업로드(`completions-photo`, `users-me-profile-image`)는 파트 이름, 허용 content-type, 최대 크기로 계약을 적는다. 서버 테스트가 파트 누락, 다른 파트 이름, 비이미지, 허용 밖 타입(gif), 10MB 초과를 에러 골든(FILE4001, FILE413)으로 만든다.
- 서버 테스트는 둘로 나뉜다: `ContractGoldenTest`(조회, 프로필 색·사진, 퀘스트 수락·포기·목록, 도착 인증, 사진, 통계, 랭킹, 온보딩)와 `ContractAuthFlowTest`(이메일 인증, 비밀번호 재설정, 재발급, 로그아웃, 카카오, 탈퇴: 상태를 바꾸는 흐름이라 `AuthFlowTest` 틀을 쓴다). 담당 id는 `ContractSupport.authFlowIds`.
- 도착 인증은 온보딩을 마친 사용자만 된다(COMPLETION4031). 계약 테스트의 사용자는 `PATCH /users/me/onboarding`으로 온보딩을 마친다. 새 도착 인증 표본을 만들 때도 같다.

## 알아 둘 한계
- 값은 비교하지 않는다. 문구(message), enum 값 목록(`hotType`, `type`, `loginType`), 정수 폭(Int/Long), 시각의 시간대 의미는 계약에 넣지 않았다. 시각은 문자열 모양(`yyyy-MM-ddTHH:mm:ss`, 시간대 없음)만 본다.
- 표본에 한 번도 나오지 않은 변형(예: 항상 null인 `photoUrl`)은 타입을 알 수 없어 `null`로만 기록된다. 값이 생기면 골든이 바뀌어 테스트가 알려 준다.
- 앱이 모르는 키를 무시하도록 만들어져 있으면(예: kotlinx-serialization의 `ignoreUnknownKeys`) 서버가 키를 추가해도 런타임에는 깨지지 않는다. 그때는 이 테스트가 키 추가를 알려 주는 장치가 된다.
- 서버에서 지원하지만 앱이 보내지 않는 쿼리(예: `excludeCompletedToday`)는 요청 골든에 넣지 않는다. 앱이 쓰기 시작하면 골든에 추가한다.
