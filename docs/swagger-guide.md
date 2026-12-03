# Swagger로 API 확인하기

서버를 띄우면 브라우저에서 모든 API의 설명, 요청·응답 모양, 에러 코드를 보고 바로 호출해 볼 수 있습니다. Notion API 명세서와 다르게 구현된 부분은 각 API 설명의 맨 아래 **Notion과 다른 점**에 적혀 있습니다.

## 1. 서버 켜기
Docker와 DB 없이 `local` 프로파일(H2 메모리 DB)로 띄웁니다. JDK 17 이상이 필요하고, Java 21이 없으면 처음 실행할 때 Gradle이 자동으로 받습니다.

```bash
# macOS, Git Bash, PowerShell
./gradlew bootRun --args='--spring.profiles.active=local'
```

```bat
:: Windows 명령 프롬프트(cmd)
gradlew bootRun --args="--spring.profiles.active=local"
```

로그에 `Started ServerApplication`이 나오면 준비된 것입니다. 처음에는 의존성을 받느라 몇 분 걸립니다. 끌 때는 그 창에서 Ctrl+C를 누릅니다. 샘플 데이터와 개발용 토큰은 [local-demo.md](local-demo.md)에 있습니다.

## 2. 화면 구성
http://localhost:8080/swagger-ui.html 을 엽니다.

- **맨 위 설명**: 공통 응답 형식, 토큰 쓰는 법, 날짜 형식, 목록 커서
- **묶음**: 인증, 회원, 장소, 퀘스트, 도착 인증, 포인트, 랭킹, 상태 확인, 사용자 퀘스트(만들기, 같이 인증)
- **API를 펼치면**
  - 설명: 파라미터의 기본값과 범위, 규칙, Notion과 다른 점
  - Parameters / Request body: 보낼 값의 모양
  - Responses: 성공 코드(가입, 퀘스트 수락, 도착 인증, 사진 업로드, 사용자 퀘스트 만들기·참여·인증·신고는 201)와 에러 코드별 예시. 같은 HTTP 상태에 코드가 여러 개면 Examples 목록에서 골라 봅니다.
- **자물쇠**: 자물쇠가 있는 API는 로그인이 필요합니다. 없는 API(로그인, 가입, 중복 확인 등)는 바로 부를 수 있습니다.

## 3. 로그인하고 호출해 보기
1. `POST /auth/login`에서 **Try it out**을 누르고 아래 값으로 **Execute**합니다.
   ```json
   {"email": "demo1@example.com", "password": "demo1234!"}
   ```
2. 응답의 `data.accessToken`을 복사해 오른쪽 위 **Authorize**에 붙여 넣습니다. 앞에 `Bearer `는 붙이지 않습니다.
3. 이제 자물쇠가 있는 API도 호출됩니다. 새로고침해도 토큰이 유지됩니다. access token은 1시간 뒤 만료되니, 그때는 다시 로그인하거나 `POST /auth/reissue`를 부릅니다.

예: 경복궁(`placeId` 1) 도착 인증

`POST /places/1/completions`
```json
{"lat": 37.5776, "lng": 126.9769, "accuracy": 10, "isMockLocation": false}
```

201과 함께 300점이 적립됩니다. 같은 요청을 다시 보내면 409 `COMPLETION409`(오늘 이미 인증)입니다.

## 4. 에러 응답 읽기
- 모든 실패 응답은 `{"success": false, "code": "에러 코드", "message": "문구", "data": ...}` 모양입니다.
- HTTP 상태가 같아도 원인은 `code`로 구분합니다. 예를 들어 같은 400 안에 `COMPLETION4001`(반경 밖)과 `COMPLETION4002`(정확도 낮음)가 있습니다. 앱에서는 `code`로 분기하세요.
- 입력값 오류(`COMMON400`)는 `data.errors`에 `[{"field": "...", "reason": "..."}]` 목록이 옵니다.
- 로그인이 필요한 API에 토큰이 없거나 만료됐으면 `AUTH401`입니다.

## 5. local 프로파일에서 알아 둘 것
- 데이터는 메모리에만 있습니다. 서버를 끄면 처음 상태(샘플 장소 33곳, 데모 계정)로 돌아갑니다.
- 데모 계정은 비밀번호가 모두 `demo1234!`이고 이메일은 모두 `@example.com`입니다.
  - `demo1`, `demo4`: 온보딩 완료. 사용자 퀘스트 시드 5개가 있다(초대 코드 `GBGJ23`, `JDLB45`, `KHMC67`, `SCHJ89`, `BCHG34`, [local-demo.md](local-demo.md)의 "사용자 퀘스트")
  - `demo5`~`demo12`: 온보딩 완료. 랭킹(일간, 주간, 월간)을 여러 계정으로 보려고 넣은 계정이고 점수는 [local-demo.md](local-demo.md)의 "랭킹 확인"에 있다
  - `demo2`: 온보딩 전. 도착 인증하면 `COMPLETION4031`
  - `demo3`: 탈퇴. 로그인하면 `AUTH4011`
- 이메일 인증 코드는 메일로 가지 않고 서버 로그의 `[LOCAL MAIL]` 줄에 찍힙니다.
- 카카오 로그인은 가짜입니다. `POST /auth/kakao`의 `kakaoAccessToken`에 `DEV-KAKAO|<kakaoId>|<이메일>|<닉네임>` 형식을 넣습니다.
- **주의**: 기본 설정에서는 토큰 없이 불러도 고정 사용자(id 1, demo1)로 처리됩니다.
  - 그래서 토큰 없이 `DELETE /users/me`를 부르면 demo1이 탈퇴됩니다. 서버를 다시 켜면 돌아옵니다.
  - 토큰 검사를 실제처럼 하려면 이렇게 띄웁니다.
  ```bash
  ./gradlew bootRun --args='--spring.profiles.active=local --bbolbbol.local.fixed-user-id='
  ```

## 6. 앱에서 이 서버 쓰기
- 에뮬레이터: `http://10.0.2.2:8080/`
- 실기기(USB): `adb reverse tcp:8080 tcp:8080`을 실행한 뒤 `http://localhost:8080/`
- HTTP라서 debug 빌드에서 cleartext(HTTP) 통신을 허용해야 할 수 있습니다.

## 7. 안 될 때
- "사이트에 연결할 수 없음": 서버가 꺼져 있습니다. 1번부터 다시 합니다.
- 8080 포트를 이미 쓰고 있음: `--args='--spring.profiles.active=local --server.port=8081'`로 띄우고 주소도 8081로 바꿉니다.

## 8. API를 추가하거나 바꿀 때 (서버 개발자용)
컨트롤러에 아래 표시를 붙이면 Swagger에 나옵니다. 규칙은 `global/config/swagger/ApiDocAnnotations.kt`에 있습니다.

| 표시 | 하는 일 |
|---|---|
| `@Tag(name = ApiTags.XXX)` | 컨트롤러가 속한 묶음 |
| `@Operation(summary, description)` | API 요약과 설명. 설명은 상수 문자열이어야 해서 여러 줄은 `"...\n" + "..."`로 잇습니다 |
| `@ApiErrorCodes("PLACE404", ...)` | 줄 수 있는 에러 코드. enum의 문구로 예시가 만들어지고, 로그인이 필요한 API에는 `AUTH401`이 자동으로 붙습니다 |
| `@ApiCreated` | 실제로 HTTP 201을 돌려주는 API |
| `@PublicApi` | 로그인 없이 부르는 API. `SecurityConfig`의 공개 경로와 같아야 합니다 |

`OpenApiDocsTest`가 세 가지를 검사합니다.
- 모든 API에 묶음, 요약, 설명이 있는지
- 자물쇠 표시가 실제 보안과 같은지
- 201이 정해진 API에만 있는지

201을 돌려주는 API를 새로 만들면 그 테스트의 목록도 고칩니다.
