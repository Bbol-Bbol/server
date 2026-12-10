# 카카오 장소 수집 스크립트

Gray Area A2: 서울 종로구 장소를 카카오 로컬 API로 **한 번** 수집해 DB에 넣고 팀이 검토한다. 서버는 실시간으로 카카오를 호출하지 않는다.
`--region`으로 수집 지역을 고른다. 기본은 서비스 지역인 종로구이고, 동작구는 리허설용 테스트 지역, 서울은 서울 전체(12단계)다.
Node 18+ 필요(내장 `fetch` 사용). 외부 패키지 없음.
수집한 장소를 공공데이터로 거르고 보상 점수를 정하는 스크립트(17단계, `fetch-pubdata.mjs`·`tune-places.mjs`)는 맨 아래 "장소 거르기·보상 차등" 절에 있다.

## 지역

| `--region` | 지역 | 용도 | 기본 출력 파일(`scripts/out/`) |
| --- | --- | --- | --- |
| `jongno` (기본) | 서울 종로구 | 서비스 지역 | `places-jongno.json`, `places-jongno.sql` |
| `dongjak` | 서울 동작구 | 리허설용 테스트 지역(서비스 지역 아님) | `places-dongjak.json`, `places-dongjak.sql` |
| `seoul` | 서울특별시(동작구 제외) | 서울 어디서든 주변 퀘스트가 있게(12단계). 고르기 모드가 기본 | `places-seoul.json`, `places-seoul.sql`, `places-seoul-report.json` |

- `--region`을 주지 않으면 종로구를 수집한다.
- 출력 파일은 지역마다 따로 생기므로 한 지역을 수집해도 다른 지역의 결과를 덮어쓰지 않는다.
- 지역을 더하려면 `scripts/lib/collect-lib.mjs`의 `REGIONS` 표에 한 줄을 더한다.
  예: `mapo: { label: '서울 마포구', prefix: '서울 마포구', bounds: { minX: ..., minY: ..., maxX: ..., maxY: ... } }`
  - 이름(`mapo`)은 `--region` 값과 출력 파일 이름에 쓰이므로 영문 소문자로 짓는다.
  - `prefix`는 주소 접두어, `bounds`는 그 지역의 행정경계 범위에 네 방향 400m 이상 여유를 둔 사각형(x는 경도, y는 위도)이다. 사각형 밖의 장소는 수집되지 않는다.
  - `exclude`(선택)는 뺄 주소 접두어 목록이다. 지번·도로명 중 하나라도 이것으로 시작하면 뺀다(서울은 `['서울 동작구']`).
  - `select: true`(선택)면 그 지역은 고르기 모드가 기본이다(서울).
  - `franchise`, `franchiseBasis`(선택)는 고르기 `--sql`의 프랜차이즈 카페 방침과 기준 기본값이다(없으면 `exclude`, `category`. 지금은 모든 지역이 이 값을 쓴다).
  - 도움말, 오류 문구의 지원 지역 목록, 기본 파일 이름은 표를 따라 바뀐다.

## 사용법 (저장소 루트에서)

```bash
# 1) 계획만 확인(네트워크, 키 불필요)
node scripts/collect-places.mjs --dry-run
node scripts/collect-places.mjs --region dongjak --dry-run

# 2) 수집(키는 환경변수로만. 파일, 코드, 로그에 적지 않는다)
KAKAO_REST_API_KEY=<REST API 키> node scripts/collect-places.mjs
#    -> scripts/out/places-jongno.json
KAKAO_REST_API_KEY=<REST API 키> node scripts/collect-places.mjs --region dongjak
#    -> scripts/out/places-dongjak.json

# 3) 검토용 SQL 시드 생성(네트워크 불필요). 수집할 때와 같은 --region을 준다
node scripts/collect-places.mjs --sql
#    -> scripts/out/places-jongno.sql
node scripts/collect-places.mjs --region dongjak --sql
#    -> scripts/out/places-dongjak.sql

# 단위 테스트(네트워크 없음). Node 24는 디렉터리 인자가 실패하므로 파일 패턴을 준다
node --test scripts/test/*.test.mjs
```

키는 카카오 디벨로퍼스 [내 애플리케이션] > [앱 키]의 **REST API 키**다(네이티브 앱 키, JavaScript 키가 아니다).
셸마다 환경변수를 넣는 문법이 다르다. 위 예시는 bash(Git Bash) 문법이다.

PowerShell:

```powershell
$env:KAKAO_REST_API_KEY = "<REST API 키>"; node scripts/collect-places.mjs --region dongjak
```

cmd(명령 프롬프트, 프롬프트가 `C:\...>`):

```bat
set "KAKAO_REST_API_KEY=<REST API 키>" && node scripts/collect-places.mjs --region dongjak
```

- cmd에서는 `set "이름=값"`처럼 따옴표로 전체를 감싼다. `$env:`(PowerShell 문법)는 cmd에서 동작하지 않는다.
- 같은 창에서 다시 실행할 때는 `set`을 생략해도 된다. 창을 닫으면 키가 사라진다.

옵션: `--region <지역>`, `--out <json>`, `--in <json>`, `--sql-out <sql>`. 경로 옵션을 직접 주면 지역별 기본 파일 대신 그 값을 쓴다.
서울(고르기 모드) 옵션: `--select`/`--no-select`, `--franchise`, `--franchise-basis`, `--caps`, `--report`, 종로 보정 `--fix-sample`, `--apply-fix`, `--decisions`(아래 절). 전체 목록은 `--help`.
키가 없으면 한국어 안내와 함께 종료 코드 1로 끝난다(`--dry-run`, `--sql` 제외). 모르는 지역이나 옵션은 안내와 함께 종료 코드 2로 끝난다.
`scripts/out/`은 git에서 제외된다(`scripts/.gitignore`).

## 서울 전체 수집(12단계)

순서: **종로 보정 → 서울 수집 → 보정 반영(V900) → SQL 생성(V903)**. 수집 두 번은 키가 있는 사람이 PowerShell에서 직접 실행한다. 3), 4)는 네트워크 없이 돈다.

```powershell
# 0) 계획 확인(네트워크, 키 불필요)
node scripts/collect-places.mjs --fix-sample --dry-run
node scripts/collect-places.mjs --region seoul --dry-run

# 1) 종로 보정(V900의 SAMPLE 행마다 1회. 2026-12-03에는 33회, 반영 뒤에는 남은 4곳) -> scripts/out/jongno-fix.json
$env:KAKAO_REST_API_KEY = "<키>"; node scripts/collect-places.mjs --fix-sample

# 2) 서울 수집(같은 창이면 키를 다시 넣지 않아도 된다) -> scripts/out/places-seoul.json
node scripts/collect-places.mjs --region seoul

# 3) 종로 보정 반영(네트워크 불필요): scripts/jongno-fix-decisions.json대로 V900의 주소·좌표·카카오 id·URL만 바꾼다
node scripts/collect-places.mjs --apply-fix --dry-run   # 바뀔 내용만 출력
node scripts/collect-places.mjs --apply-fix

# 4) 고르기와 SQL(네트워크 불필요) -> V903, scripts/out/places-seoul-report.json
node scripts/collect-places.mjs --region seoul --sql --sql-out src/main/resources/db/seed-local/V903__seed_places_seoul.sql
```

- 4)를 `--sql-out` 없이 돌리면 `scripts/out/places-seoul.sql`에 쓴다. V903은 이 명령의 결과 그대로이고 손으로 고치지 않는다(맨 위 주석에 생성 명령, 날짜, 상한, 제외 방침이 있다).
- 3)을 4)보다 먼저 한다. 4)는 V900의 id와 결정 파일의 채택 id를 겹침 빼기에 쓰므로 순서가 바뀌어도 id가 겹치지는 않지만, V900을 반영한 상태로 만드는 것이 기준이다.

### 호출 수와 시간
- 질의마다 칸 크기가 다르다. 촘촘한 분류(카페 `CE7`, 스터디카페, 공원)는 1km 칸(0.01도), 드문 분류(도서관, 영화관, 박물관, 고궁, 유적지, 백화점, 쇼핑센터)는 3km 칸(0.03도). 정의는 `QUERIES`의 `cellDeg`다.
- 칸·질의마다 **첫 쪽(15개)만** 부른다. 결과가 45개를 넘어도 칸을 쪼개거나 2~3쪽을 부르지 않는다(칸마다 몇 곳만 고르므로).
- **서울 밖 칸 건너뛰기**: 1km 칸마다 카페를 먼저 부르고, 결과가 있는데 서울 주소(동작구 제외)가 하나도 없으면 그 칸을 서울 밖으로 표시해 스터디카페·공원을 건너뛴다. 결과가 0개인 칸(산, 강)은 건너뛰지 않는다. 3km 칸은 그 안의 1km 칸이 모두 서울 밖일 때 건너뛴다.
- `--dry-run --region seoul`(2026-12-03): 1km 칸 1,247개, 3km 칸 150개. 최대 4,791회(약 12분), 서울 경계 다각형으로 추정한 예상 **3,134회(약 7.8분)** + 종로 보정 33회. 시간은 호출 사이 150ms 대기만 센 값이라 실제로는 응답 시간만큼 더 걸린다.
  - 예상은 `scripts/lib/seoul-outline.mjs`의 대략적인 서울 경계(OpenStreetMap, 점 36개)로 칸 중심이 서울 밖인지 센 값이다. 실제 건너뛰기는 카페 결과로 판정하므로, 카페가 없는 서울 밖 칸(산 등)만큼 실제 호출이 늘 수 있다.
- **카카오 일일 한도**는 수집 전에 카카오 디벨로퍼스 [내 애플리케이션]에서 그 앱의 API 사용량·한도를 확인한다. 한도를 넘으면 오류로 멈추고(진행은 저장된다), 다음 날 같은 명령으로 이어 받는다.

### 중간 저장과 이어 받기
- 진행 파일 `scripts/out/places-seoul.progress.json`에 정제된 후보, 끝난 (질의, 칸) 키, 서울 밖 칸 판정을 50호출마다와 질의가 끝날 때 저장한다. 오류로 멈출 때도 저장한다.
- 끊기면(창 닫기, 오류, 한도 초과) **같은 명령을 다시 실행**하면 끝난 키는 건너뛰고 이어 받는다. 마지막 저장 뒤 최대 50호출은 다시 부를 수 있다.
- 다 받은 뒤에도 진행 파일은 남겨 둔다. 다시 실행하면 호출 없이 같은 결과를 다시 쓴다. 처음부터 다시 받으려면 진행 파일을 지운다.
- 수집 JSON(`places-seoul.json`)에는 거른 후보를 **모두** 남긴다(질의 이름 `query`, 정확도 순번 `rank`, 수집 칸 `cell`, 카카오 분류 `kakaoCategory` 포함). 상한, 프랜차이즈, 겹침 빼기는 `--sql`에서 하므로 방침을 바꿔도 카카오를 다시 부르지 않는다.

### 고르기(`--sql`)
1km 칸(장소 좌표로 정한다)마다 분류별 상한까지, 카카오 정확도 순번이 앞선 것부터 고른다. 기본 상한:

| 분류 | CAFE | STUDY_CAFE | PARK | LIBRARY | MOVIE | MUSEUM | HERITAGE | SHOPPING |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1km 칸 상한 | 3 | 1 | 2 | 2 | 3 | 3 | 3 | 3 |

- 바꾸려면 `--caps CAFE=2,PARK=1`(적은 분류만 덮어쓴다).
- **카카오 분류 제외**(12-03 승인): 카카오 분류(`category_name`)의 마디에 `키즈카페`(`서울형키즈카페` 포함)나 `무인카페`가 들어 있으면 뺀다(`EXCLUDED_KAKAO_CATEGORY_PARTS`). 상한을 차지하지 않고 말마다 따로 센다. `작은도서관`, `공원시설물`, `공원관리운영`은 빼지 않는다.
- **유적 이름 제외**(12-03 승인, 유적 `HERITAGE`에만): 아래에 걸리면 뺀다. 상한을 차지하지 않으므로 같은 칸의 다음 후보가 들어올 수 있다. 빠진 이름과 규칙은 `places-seoul-report.json`의 `heritageDropped`에 남는다.
  1. 이름이 기존 시드(V900, V902) 이름이나 다른 유적 후보 이름 뒤에 공백이 붙은 것으로 시작한다(궁 안 건물: `경복궁 연생전`, `덕수궁 즉조당`, `창덕궁 후원`). 괄호가 붙은 이름은 괄호 앞 부분으로 비교한다.
  2. 이름이 부속 건물 이름 `정자각`, `비각`, `범종각`, `영각`, `홍살문`, `재실`로 끝난다(`헌인릉 정자각`, `봉은사 범종각`, `하마비와 탕평비각`).
  3. 이름이 `터`, `현장`, `장소`로 끝난다(표지석: `돈의문터`, `이한열피격현장`, `강경대 열사 산화장소`). `유적지`로 끝나는 이름(`삼일독립선언유적지`)은 남긴다.
- 공원은 이름에 `어린이공원`·`소공원`이 들어가면 뺀다(도착 인증 대상으로 너무 작다).
- **프랜차이즈 카페** `--franchise <keep|cap1|exclude>`: `keep` 그대로, `cap1` 1km 칸마다 프랜차이즈 카페 1곳까지(카페 상한 3 안), `exclude` 모두 뺀다. 카페 외 분류는 건드리지 않는다. 기본은 지역 표(`REGIONS`)의 값이고 없으면 `exclude`다. **모든 지역이 `exclude`**(서울 12-03 승인, 대형 프랜차이즈 카페 제외 결정으로 종로·동작까지 넓힘).
  - 판정은 브랜드 목록(`FRANCHISE_BRANDS`: 스타벅스, 이디야, 메가MGC커피, 투썸플레이스, 빽다방, 컴포즈커피 등)을 이름 앞부분이나 카카오 분류 끝 마디에서 찾는다.
  - 브랜드 목록, 일반 하위 분류(`genericCafeSegments`), 일반 하위 분류 끝 글자(`genericCafeSuffixes`)는 `src/main/resources/franchise-cafes.json`에 있다. 서버(사용자 퀘스트 장소 고르기)도 같은 파일을 읽으므로 **브랜드를 더하거나 뺄 때는 이 파일만 고친다.**
  - `--franchise-basis category`면 목록에 없어도 카카오 분류 끝 마디가 일반 하위 분류(`카페`, `커피전문점`, `테마카페` 등)가 아닌 것을 브랜드 후보로 보고 함께 거른다. 기본은 지역 표의 값이고 없으면 `category`다. **모든 지역이 `category`**: 서울 실제 수집에서 카카오 분류 끝 마디에 브랜드가 붙는 것을 확인했다(예: `음식점 > 카페 > 커피전문점 > 메가MGC커피`, 만화카페 체인 벌툰·놀숲, 설빙).
  - `places-seoul-report.json`에 목록 브랜드별 개수, 목록 밖 브랜드 후보, 카페 분류 끝 마디 분포, 분류 제외 개수를 남긴다.
- **기존 시드와 겹침 빼기**: `src/main/resources/db/seed-local/V900__seed_places.sql`(종로 33곳), `V902__seed_places_dongjak.sql`(동작구 24곳)의 `kakao_place_id`와 장소 이름을 읽어, id나 이름이 같은 후보를 뺀다. 종로 보정 결정 파일(`scripts/jongno-fix-decisions.json`, `--decisions`로 바꿈)에서 반영하기로 한 카카오 id도 뺀다. 채택하지 않은 보정 첫 결과(청와대 사랑채, 해온 등)는 빼지 않는다.
  - id가 겹치면 `uk_places_kakao_place_id` 때문에 local 기동이 실패한다. 이름이 겹치면 V920~V930 시드가 `p.name = '…'`으로 장소를 찾아 기록이 두 번 들어간다.
  - 같은 이름이 새 데이터 안에서 여러 번 나오는 것(체인 지점 등)은 빼지 않는다.
  - **위치 겹침**(12-03 리뷰 반영, 모든 분류): V900(보정 뒤 좌표), V902 장소와 도로명 주소가 같거나 25m 안(`NEAR_SEED_METERS`)인 후보도 뺀다. 같은 시설의 다른 이름(`경복공원`, `경희궁공원`)이나 시설 안 공간(`국립민속박물관 어린이박물관`, `불교중앙박물관`)이 시드와 따로 들어가지 않게 하려는 것이다. 시드의 도로명 주소가 NULL이면 거리만 본다. 상한을 차지하기 전에 빼므로 같은 칸의 다음 후보가 들어올 수 있다. 빠진 이름, 이유(`road`/`near`), 가장 가까운 시드와 거리는 `places-seoul-report.json`의 `nearSeedRemoved`에 남는다.
  - `kakao_place_id`가 `SAMPLE-`로 시작하는 V900 행(보정하지 않은 대략 좌표 4곳)은 위치 기준에서 뺀다(거리·도로명 모두). 처음 60m로 돌렸을 때 그 근처의 다른 장소(`세종로공원`, `스타벅스 종로R점`, `풍류`)와 번화가의 이웃 가게(`해온`, `코튼 서울`, `한옥찻집` 등)가 빠져서 25m로 좁혔다(12-03 메인 결정). 25m 안의 것(`탑골공원 팔각정` 16m, `전통찻집지대방` 15m, `국립현대미술관 서울 미술도서관` 14m)은 그대로 빠진다.
- 화면에 분류별·구별 개수와 빠진 개수(겹침 id·이름·위치, 카카오 분류, 유적 이름, 공원 이름, 프랜차이즈, 상한)를 출력한다. 생성된 SQL 맨 위 주석에 생성 명령, 날짜, 상한, 프랜차이즈 방침을 적는다.
- `--select`로 다른 지역도 고르기 모드로 받을 수 있다. 고르기 모드로 받은 JSON은 `--sql`이 알아서 고르기를 한다. `jongno`, `dongjak`의 기본 동작(쪼개 가며 끝까지 받기, `--sql`은 고르기 없음)은 그대로다.

### 종로 보정(`--fix-sample`)
- V900의 샘플 장소(`kakao_place_id`가 `SAMPLE-`) 33곳마다 키워드 검색 1회: 검색어는 이름에서 괄호 부분을 뺀 것(`어니언 안국(한옥 카페)` → `어니언 안국`), `x`·`y`는 지금 좌표, `radius` 500m, 정렬은 카카오 기본(정확도). 첫 결과를 고른다.
- 결과 `scripts/out/jongno-fix.json`(배열): 순번, SAMPLE id, 이름, 검색어, 옛 주소·좌표, 고른 카카오 이름·id·URL(https)·지번·도로명·좌표, 옛 좌표와의 거리(m, 하버사인), 상태, 표시, 2~5번째 결과(`alternatives`).
  - 상태: `ok` 결과 있고 300m 이내, `far` 300m 초과, `none` 결과 없음. 표시: `name-mismatch` 이름이 크게 다름, `not-jongno` 고른 장소 주소가 종로구가 아님.
- 화면에 33줄 표와 ok/far/none 개수를 출력한다. **V900 파일은 고치지 않는다.** 반영은 결과를 검토하고 승인한 뒤에 `--apply-fix`로 한다.
- 결과 파일이 이미 있으면 덮어쓰지 않고 멈춘다. V900을 반영한 뒤 다시 돌리면 남은 샘플 4곳만 찾아서, `--apply-fix`가 다시 읽을 29곳의 값이 사라지기 때문이다. 다시 받으려면 그 파일을 옮기거나 `--out`을 준다.

### 종로 보정 반영(`--apply-fix`)
- 결정 파일 `scripts/jongno-fix-decisions.json`(커밋한다): 키는 V900의 SAMPLE id, 값은 `name`(V900 이름), `action`(`replace` 바꿈, `keep` 그대로), `source`(`picked` 보정 첫 결과, `alternatives` 보정 2~5번째 결과, `places-seoul` 서울 수집 후보), `kakaoPlaceId`, `kakaoName`, `note`(근거: 상태, 옛 좌표와의 거리).
- 2026-12-03 결정: 바꿈 29곳(첫 결과 27곳, 차마시는뜰은 2번째 결과 `차마시는뜰 차뜰`, 청계천 광화문 구간은 서울 수집의 `청계광장`(주소 중구)), 그대로 4곳(청와대, 윤동주문학관, 샘플 카페 2곳).
- 값은 `scripts/out/jongno-fix.json`(`--in`으로 바꿈)과, `places-seoul` 결정이 있으면 `scripts/out/places-seoul.json`에서 카카오 id로 찾는다. 찾은 장소 이름이 결정의 `kakaoName`과 다르면 멈춘다(보정을 다시 받아 결과가 바뀐 경우).
- V900 행은 **이름으로** 찾고 `address`, `road_address`, `lat`, `lng`, `kakao_place_id`, `kakao_place_url`만 바꾼다. 카카오에 도로명 주소가 없으면 NULL이다. 이름, 카테고리, 반경, 포인트, `hot_type`, `active`, 행 순서는 바꾸지 않는다(V920~V940이 이름으로 조인한다). 바꾼 뒤 다시 읽어 다른 열과 행 순서가 그대로인지, `kakao_place_id`가 모두 다른지 확인하고 아니면 쓰지 않는다.
- V900 맨 위 주석의 대략값·SAMPLE 설명 줄을 보정 설명(`-- 종로 보정`으로 시작하는 줄)으로 바꾼다. 다시 돌려도 결과가 같다(이미 반영됐으면 "바뀐 것이 없습니다").

## 동작(종로구, 동작구 기본 모드)
- 카카오 검색은 질의당 최대 45개(15개 x 3페이지)만 돌려주므로, 지역을 감싸는 사각형을 약 0.01도(약 1km) 셀로 나눠 셀마다 질의한다(종로구 72셀, 동작구 60셀).
  `meta.total_count`가 45를 넘는 셀은 4등분해 재귀하고, 최소 셀(0.0005도)에서도 넘으면 경고를 출력한다(일부 누락 가능).
- 질의: 카페는 카테고리 그룹 `CE7`, 나머지(스터디카페, 공원, 도서관, 영화관, 박물관, 고궁/유적지, 백화점/쇼핑센터)는 키워드 검색이다. 정의는 `scripts/lib/collect-lib.mjs`의 `QUERIES`이고 모든 지역이 같이 쓴다.
  키워드 결과는 `category_name`에 힌트 문자열이 있는 것만 채택한다(잡음 제거).
- 카카오 장소 id로 중복을 제거하고(먼저 선언된 질의의 카테고리가 우선), 지번 주소나 도로명 주소가 지역의 주소 접두어(`서울 종로구`, `서울 동작구`)로 시작하는 것만 남긴다. 사각형에 걸린 이웃 구의 장소는 여기서 빠진다.
- 이름이 비었거나 100자를 넘는 장소, 지번·도로명 주소가 모두 없는 장소는 뺀다(지번이 비면 도로명으로 채운다). 30자를 넘는 전화번호는 NULL로 둔다(`places` 열 길이).
- `kakaoPlaceUrl`은 https로 바꿔 저장한다. 카카오 `category_name`은 JSON에만 `kakaoCategory`로 남기고 SQL에는 넣지 않는다.
- 호출 사이 150ms 대기, 429와 5xx는 지수 백오프로 최대 5회 재시도.
- 카테고리 코드는 `place_categories`(CAFE, PARK, SHOPPING, MOVIE, LIBRARY, STUDY_CAFE, MUSEUM, HERITAGE)와 같다.

## 수집 후 검토할 것
`places-<지역>.sql`은 기본값(`radius_m=100`, `notify_radius_m=200`, `reward_point=NULL`, `hot_type=NULL`)으로 만든다. 검토하며 다음을 고친다.
폐업 장소 제거, 궁궐과 큰 공원의 반경(300/400), 특별 카페 `reward_point=150`, 뽈뽈 추천 15곳 `hot_type='CURATED'`.
확정된 시드는 `src/main/resources/db/seed-local`(개발용) 또는 V900+ 기준 데이터 마이그레이션에 둔다(PostgreSQL 17과 H2 PostgreSQL 모드에서 모두 돌아야 한다).
서울(`places-seoul.sql`)은 손으로 고치지 않고 옵션을 바꿔 다시 만든다.

## 검증 상태
- 순수 함수(그리드, 분할, 중복 제거, 지역 표와 지역 필터, 지역별 파일 이름, SQL 변환)는 `node --test`로 검증했다.
- 서울 고르기 모드(지역 제외, `normalizeDoc` 보강, 칸별 고르기, 프랜차이즈 판정과 세 방침, 시드 SQL 읽기와 겹침 빼기, 호출 수 계산, 첫 쪽 전용 수집 루프와 서울 밖 건너뛰기·이어 받기, 종로 보정 판정)도 `node --test`로 검증했다. 수집 루프는 가짜 검색 함수로 돌렸다.
- 실제 카카오 API 호출: 2026-11-30 동작구(`--region dongjak`)를 처음 실제로 수집했다. 호출 938회, 셀 분할 53회, 45개 상한을 못 벗어난 셀 5개, 결과 955건(카페 674, 스터디카페 110, 공원 87, 도서관 80, 영화관 3, 박물관 1. 고궁/유적지와 백화점/쇼핑센터는 0건).
- 종로 보정 반영(결정 파일 읽기, 값 찾기, V900의 6개 열만 바꾸기와 스스로 확인, 머리 주석 바꾸기, 다시 돌려도 같음)과 분류 제외도 `node --test`로 검증했다.
- 종로구 기본 모드(`--region jongno`, 쪼개 가며 끝까지 받기) 실제 수집은 하지 않았다(UNVERIFIED). 종로구 장소는 서울 수집(아래)에 들어 있다.
- 2026-12-03 실제 수집(사용자 실행):
  - 종로 보정(`--fix-sample`): 호출 33회. ok 27(이름 다름 표시 1: 서촌 세종마을 → 세종마을음식문화거리 297m), far 2(청와대 → 청와대 사랑채 458m, 차마시는뜰 → 해온 329m), none 4(청계천 광화문 구간, 윤동주문학관, 샘플 카페 2곳).
  - 서울(`--region seoul`): 호출 **3,989회**(카페 1,247, 스터디카페·공원 각 867, 드문 분류 7개 각 144). dry-run 예상 3,134회보다 많은 것은 서울 밖으로 판정된 1km 칸이 380개(추정 615개)였기 때문이다. 카페가 하나도 없는 서울 밖 칸(산, 강, 경기 외곽)은 건너뛰지 않는다. 후보 **12,075곳**.
  - 카카오 분류 끝 마디에 브랜드가 붙는다(`> 스타벅스`, `> 메가MGC커피`, 영화관 `> CGV` 등). 카페 후보 6,489곳 중 목록 브랜드(36종) 1,656곳, 목록 밖 브랜드 후보 74종 439곳.
  - 고르기(`--sql`, 프랜차이즈 `exclude`·`category`, 분류 제외 키즈카페·무인카페, 유적 이름 제외, 위치 겹침 제외, 기본 상한): **3,682곳**(카페 1,487, 공원 825, 도서관 683, 스터디카페 362, 박물관 150, 영화관 88, 쇼핑 54, 유적 33). 구별 88(금천구)~281(강남구)곳, 동작구 0. 빠진 것: 겹침 id 15·이름 1·위치 37(같은 도로명 36, 25m 안 1), 카카오 분류 331(키즈카페 225, 무인카페 106), 유적 이름 34(다른 이름으로 시작 2, 부속 건물 15, 표지석 17), 공원 이름 1,064, 프랜차이즈 809, 상한 6,102.

## 장소 거르기·보상 차등(17단계)

서울 시드(V900 33곳, V902 24곳, V903 3,682곳)를 공공데이터와 견줘 **숨길 곳(`active = FALSE`)과 보상 점수(`reward_point`), 뽈뽈 추천(`hot_type = 'CURATED'`)을 정한다.** 장소 행은 지우거나 더하지 않는다.
순서: **공공데이터 받기(`fetch-pubdata.mjs`, 3번) → 판정(`tune-places.mjs`) → 리포트 숫자 확인 → 같은 명령에 `--sql-out`·`--deploy-sql-out`을 줘서 V904와 실서버용 SQL 쓰기**. 카카오 API는 부르지 않는다(12단계 수집 원본 `scripts/out/places-seoul.json`의 순번만 다시 읽는다).

### 1) 공공데이터 받기(`fetch-pubdata.mjs`)

| `--dataset` | 데이터 | 출처 | 결과(`scripts/out/`) |
| --- | --- | --- | --- |
| `library` | 서울시 도서관 현황(작은도서관 포함) | 서울 열린데이터광장 OA-15481 | `pubdata-library.json` |
| `parks` | 서울시 주요 공원 현황 | 서울 열린데이터광장 OA-394 | `pubdata-parks.json` |
| `heritage` | 국가유산 목록(서울) | 국가유산청 오픈API `SearchKindOpenapiList.do` | `pubdata-heritage.json` |

```powershell
# 계획만 확인(네트워크, 키 불필요)
node scripts/fetch-pubdata.mjs --dataset all --dry-run

# (가) 미리 받아 둔 파일로 정리(네트워크 없음). 2026-12-09에 쓴 방법
node scripts/fetch-pubdata.mjs --dataset library --in scripts/out/pubdata/smalllib.json
node scripts/fetch-pubdata.mjs --dataset parks --in scripts/out/pubdata/parks.json
node scripts/fetch-pubdata.mjs --dataset heritage --in "scripts/out/pubdata/heritage_*.xml"

# (나) 정식 API로 받기. 열린데이터광장 인증키는 환경변수로만 준다(파일, 코드, 로그에 적지 않는다)
$env:SEOUL_OPEN_API_KEY = "<인증키>"; node scripts/fetch-pubdata.mjs --dataset all
```

- `library`, `parks`는 환경변수 `SEOUL_OPEN_API_KEY`가 있으면 정식 API(`openapi.seoul.go.kr:8088/{KEY}/json/<서비스>/<시작>/<끝>`)를 200줄씩 부르고, 없으면 `--in`이 필요하다(둘 다 없으면 안내와 함께 종료 코드 1). 인증키는 화면과 오류 문구에 `{KEY}`로만 나온다.
- `heritage`는 인증키가 없는 API라 `--in`이 없으면 바로 받는다(서울 `ccbaCtcd=11`, 500건씩).
- `--in`은 여러 파일과 파일 이름의 `*`를 받는다(PowerShell은 `*`를 풀어 주지 않아 스크립트가 푼다). 화면용 주소(`dataView.do`) 응답, 정식 API 응답, 줄 배열 JSON을 모두 읽는다.
- 응답 처리: 따옴표 없는 키, 끝에 남은 쉼표, 문자열 안의 제어 문자를 고쳐 읽는다(`eval` 없음). 화면용 응답은 같은 줄이 되풀이되므로 고유 키(도서관 `LBRRY_SEQ_NO`, 공원 `SN`)로 중복을 뺀다. 공원 좌표는 `YCRD`(위도)·`XCRD`(경도)를 쓴다(`*_G`는 다른 좌표계). 좌표가 뒤바뀌어 있으면 바로잡고 우리나라 범위 밖이면 좌표 없음으로 둔다.
- 도서관 정식 API는 서비스가 둘이라 합쳐서 받는다: `SeoulSmallLibraryInfo`(작은도서관), `SeoulPublicLibraryInfo`(공공도서관). 화면용 파일에는 전문·국립·장애인 도서관까지 있어 건수가 다르다(2026-12-09: 화면용 고유 1,536건, 정식 1,157 + 217건). 판정에는 "작은도서관인지"만 쓰므로 결과는 같아야 하지만 정식 API 전체로 다시 판정해 보지는 않았다.
- 결과 JSON: `{ dataset, label, source, mode('file'|'api'), inputs, fetchedAt, rawCount, duplicates, noCoords, count, rows }`. 줄은 도서관 `{ id, name, type, gu, address, lat, lng }`, 공원 `{ id, name, gu, address, lat, lng }`, 국가유산 `{ id, kind, name, gu, lat, lng, cancelled }`.

### 2) 판정(`tune-places.mjs`)

```powershell
node scripts/tune-places.mjs
# 배포 브랜치의 데모 활동 시드까지 확인(2026-12-09에 쓴 명령, 경로는 작업 폴더에 맞춘다)
node scripts/tune-places.mjs --demo-seed ../deploy/deploy/seed-demo/03-activity.sql
```

결과(모두 `scripts/out/`, git 제외): 갱신 SQL 초안 `tune-places.sql`, 사람이 읽는 리포트 `tune-report.md`, 숫자와 목록 `tune-report.json`. 같은 입력이면 SQL은 날짜 줄만 빼고 같다.

리포트 숫자를 확인한 뒤 시드 파일을 쓴다(2026-12-09에 쓴 명령). V904와 실서버용 04는 UPDATE 문이 같고 머리말만 다르다. 둘 다 손으로 고치지 않는다.

```powershell
node scripts/tune-places.mjs --demo-seed ../deploy/deploy/seed-demo/03-activity.sql `
  --sql-out src/main/resources/db/seed-local/V904__tune_places.sql `
  --deploy-sql-out ../deploy/deploy/seed-demo/04-tune-places.sql
```

규칙(상수는 `scripts/lib/tune-lib.mjs`):

| 대상 | 규칙 | 결과 |
| --- | --- | --- |
| 모든 분류(모든 시드) | 이름의 괄호 안에 "예정"이 있다(아직 열지 않은 곳). 다른 숨김 규칙보다 먼저 본다 | 숨김 |
| 도서관(모든 시드) | 이름에 "작은도서관"(공백 무시)이 있거나, 공공데이터 도서관과 맞고(이름 같거나 포함, 80m 안) 그 종류가 작은도서관 | 숨김 |
| 카페(V903만) | 1km 칸(0.01도)마다 카카오 정확도 순번이 가장 앞선 1곳만 남김 | 나머지 숨김 |
| 스터디카페(V903만) | 3km 칸(0.03도)마다 1곳만 남김 | 나머지 숨김 |
| 유적지 | 국가유산과 맞고(이름 같거나 포함, 1,000m 안) 종목이 국보·사적·사적및명승 | 500점 + 뽈뽈 추천 |
| 유적지 | 같은 방법으로 맞고 종목이 보물이거나 시도 지정(`시도…`) | 400점 |
| 공원 | 주요 공원과 맞음(이름 같거나 포함, 500m 안. 이름의 "근린"·"도시자연"도 빼고 견줌). 주요 공원 하나에 시드 한 곳만 | 200점 + 뽈뽈 추천 |
| 스터디카페(남은 곳) | 상한 뒤에도 남은 곳(V902 포함) | 100점 |

- **이름 견주기**: 괄호 안(`(…)`, `[…]`), `서울특별시`·`서울`, 공백, 가운뎃점을 빼고 소문자로 바꾼 뒤 같으면 "정확히 같음", 한쪽이 다른 쪽을 포함하면 "포함"이다. 거리 기준 안의 후보가 여럿이면 **정확히 같은 이름을 먼저**, 그다음 가까운 것을 고른다(경복궁이 궁 안의 보물 건물에 붙지 않게).
- **칸 상한**은 12단계 고르기와 같은 함수(`selectPerCell`)와 같은 순서(순번 → 질의 순서 → 카카오 id)를 쓴다. V900·V902와 시드에서 이미 비활성인 곳은 상한 대상이 아니다.
- **숨김 예외 목록** `scripts/tune-keep.json`(커밋한다, `--keep`으로 바꿈): 데모 시드가 이름으로 찾는 장소는 어느 규칙에 걸려도 숨기지 않는다. 예외 장소는 칸의 자리를 차지하지 않는다(그 칸의 1순위는 그대로 남는다). 시드에 없는 이름이 있으면 멈춘다(종료 코드 1). 2026-12-09 기준 7곳이고 실제로 규칙에 걸리는 곳은 `카페이마`, `반쥴`(카페 상한)이다.
- **주요 공원 이름**은 "근린"·"도시자연"도 빼고 견준다(2026-12-09 사용자 결정). 공공데이터는 `여의도근린공원`·`인왕산도시자연공원`, 카카오는 `여의도공원`·`인왕산공원`으로 적기 때문이다(이 규칙으로 30곳이 더 붙는다). 끄려면 `--park-ignore-words none`.
- **아직 열지 않은 곳**: 이름의 괄호 안에 "예정"이 있으면(`온수근린공원 (2026년 12월 예정)`) **숨긴다**(2026-12-09 사용자 결정. 처음에는 점수와 추천만 주지 않았다가 같은 날 숨기기로 바꿨다). 파일과 분류를 가리지 않고, 칸 상한 계산에도 넣지 않는다. 숨김 예외 목록에 있으면 남기되 점수와 추천은 주지 않고 주요 공원 자리도 차지하지 않는다. 리포트 1절에 목록이 남는다(2026-12-09 기준 5곳: 온수근린공원, 신세계백화점 수서역점, 증권박물관, 국립한국문학관, 서울시립김병주도서관).
- 점수와 추천은 **남는 장소에만** 준다. 규칙이 겹치면 높은 점수를 주고, 추천은 넣기만 하고 빼지 않는다(V900·V902의 기존 추천과 특별 카페 150점은 그대로).
- **데모 시드 확인**: `seed-local`의 `V920`~`V949`와, 있으면 `deploy/seed-demo/03-activity.sql`, `--demo-seed`로 준 파일의 문자열 값 가운데 시드 장소 이름과 같은 것을 찾는다. 그 장소가 숨으면 리포트 7절에 **경고**로 적는다(숨김 예외 목록에 더한 뒤 다시 돌린다). 점수가 바뀌는 데모 장소도 적는다.
- 갱신 SQL은 `UPDATE places SET active = FALSE WHERE kakao_place_id = '…';`와 `UPDATE places SET reward_point = N[, hot_type = 'CURATED'] WHERE kakao_place_id = '…';` 두 가지뿐이다(H2 PostgreSQL 모드와 PostgreSQL 17에서 같이 도는 문법, 줄 끝 주석에 장소 이름). 두 번 돌려도 결과가 같다. `--sql-out`을 주지 않으면 초안을 `scripts/out/`에만 쓴다.
- **원래 비활성 재확인**: 시드에서 이미 `active = FALSE`인 곳(대형 프랜차이즈 카페 6곳)도 갱신 SQL 맨 앞 묶음에 `active = FALSE`로 다시 적는다. 상한과 점수 판정에는 넣지 않는다. local 시드에서는 바뀌는 것이 없고, 시드를 비활성으로 바꾸기 전 상태로 넣은 DB(배포 브랜치의 `deploy/seed-demo/01-places.sql`은 프랜차이즈 카페를 빼기 전의 사본이라 모두 활성이다)에서 그 장소를 숨긴다. 리포트 1절에 "원래 비활성 재확인 N곳"으로 남는다.
- local은 V904가 데모 활동 시드(V920~V940)보다 먼저 돈다. 그래서 점수가 바뀐 장소의 데모 인증 점수와 랭킹 합계도 새 점수로 들어간다(리포트 7절 "점수가 바뀌는 곳").

선택 옵션(주면 SQL 머리 주석의 생성 명령에 남는다):

- `--heritage-exact PARK,MUSEUM`: 유적지가 아닌 분류도 국가유산과 이름이 **정확히 같을 때만** 위 유적지 점수를 준다(탑골공원, 효창공원 등). 기본으로는 유적지 분류에만 점수를 주고 다른 분류에서 맞은 곳은 리포트 4절에 참고로만 적는다. 모든 분류에 붙이면 유적 이름이 들어간 가게(`덕수궁 리에제와플`, `더로스팅 정릉점`)가 사적으로 잡히기 때문이다. `CAFE`, `STUDY_CAFE`는 넣을 수 없다.
- `--park-ignore-words <말,...>`: 주요 공원 이름을 견줄 때 더 뺄 말(기본 `근린,도시자연`). `none`이면 빼지 않고, 그 말을 빼야 붙는 곳을 리포트 5절에 참고로만 적는다.
- `--deploy-sql-out <sql>`: 실서버용 갱신 SQL도 쓴다(배포 브랜치의 `deploy/seed-demo/04-tune-places.sql`).
- 그 밖의 경로 옵션(`--places`, `--library`, `--parks`, `--heritage`, `--seed-dir`, `--sql-out`, `--report`, `--report-json`)은 `--help`.

### 검증 상태(17단계)
- 순수 함수(느슨한 JSON 읽기, 중복 빼기, 좌표 바로잡기, 정식 API 주소·쪽 나누기·오류 응답, 국가유산 XML 읽기, 이름 정규화, 거리 기준과 정확 이름 우선, 칸 상한, 숨김 예외, 점수 규칙, 주요 공원 한 곳만 붙이기, 아직 열지 않은 곳 제외, 갱신 SQL 모양, 데모 시드 확인, 리포트 숫자)는 `node --test`로 검증했다(`scripts/test/pubdata-lib.test.mjs`, `scripts/test/tune-lib.test.mjs`).
- 2026-12-09 실제 실행(미리 받아 둔 파일): 도서관 고유 1,536건, 주요 공원 133건(좌표 없음 1), 국가유산 2,331건(지정 해제 154). 판정 결과 숨김 1,614곳(작은도서관 367, 카페 949, 스터디카페 293, 아직 열지 않은 곳 5), 남음 2,119곳, 500점 11·400점 5·200점 86·100점 74곳, 뽈뽈 추천 109곳(기존 18, 사적 8, 주요 공원 83), UPDATE 1,796문(원래 비활성 재확인 6곳 포함). 데모 시드가 쓰는 41곳 중 숨는 곳 없음.
- 정식 API(`SEOUL_OPEN_API_KEY`)로 전체를 받는 것은 **미검증**이다(인증키 없음). 서비스 이름과 필드 이름은 열린데이터광장의 공개 샘플 키로 한 줄씩만 확인했다.
- 갱신 SQL은 local 시드 `db/seed-local/V904__tune_places.sql`로 옮겨 H2에서 돌려 확인했다(`LocalSeedTest`의 `tunedPlaces`: 숨김 수, 점수별 수, 뽈뽈 추천 수, 데모 시드 장소가 숨지 않음). 2026-12-09 local 서버로도 확인했다(종로·강남·홍대·노원·잠실·여의도 `/places`에 작은도서관 없음, 경복궁 500점, 여섯 곳 모두 추천에 뽈뽈 추천 구역이 나옴). PostgreSQL에서 돌려 보는 것은 **미검증**이다(확인한 날 Docker 엔진이 꺼져 있었다).
- 이용 조건: 서울 열린데이터광장 두 데이터는 안내 페이지에 "이용허락범위 제한 없음"(2026-12-09 확인). 국가유산청 오픈API는 안내 페이지에 이용허락 유형과 호출 제한이 적혀 있지 않아 **미확인**이다. 공공데이터는 판정에만 쓰고 원문을 DB나 앱에 싣지 않는다.

## 기간 한정 행사 장소(17단계, `collect-events.mjs`)

서울시 문화행사 정보(서울 열린데이터광장 OA-15486)에서 **축제와 짧은 무료 전시**를 골라 기간 한정 장소(카테고리 `EVENT`, V705)의 INSERT를 만든다. 카카오 API는 부르지 않는다.
행사 장소는 기간(`available_from`~`available_until`, 양 끝 포함) 밖의 날에는 목록, 추천, 상세, 수락, 도착 인증에 나오지 않는다. 날짜가 지나면 저절로 안 보이고, 새 행사는 스크립트를 다시 돌려야 들어온다(실행한 날의 사본이다).

```powershell
# 계획만 확인(네트워크, 키 불필요)
node scripts/collect-events.mjs --dry-run

# (가) 미리 받아 둔 파일로 고르기(네트워크 없음). --in을 주지 않으면 scripts/out/pubdata/events/events.json을 읽는다
node scripts/collect-events.mjs --today 2026-12-09
#    -> scripts/out/events.sql(초안), scripts/out/events-report.md, scripts/out/events-report.json

# (나) 정식 API로 받기. 열린데이터광장 인증키는 환경변수로만 준다(파일, 코드, 로그에 적지 않는다)
$env:SEOUL_OPEN_API_KEY = "<인증키>"; node scripts/collect-events.mjs

# 리포트를 확인한 뒤 시드 파일 쓰기(2026-12-09에 쓴 명령, 경로는 작업 폴더에 맞춘다)
node scripts/collect-events.mjs --today 2026-12-09 `
  --sql-out src/main/resources/db/seed-local/V905__seed_places_events.sql `
  --deploy-sql-out ../deploy/deploy/seed-demo/05-events.sql
```

- 입력 순서: `--in <json...>`(여러 파일, 화면용 주소 응답이나 줄 배열) → 환경변수 `SEOUL_OPEN_API_KEY`가 있으면 정식 API(서비스 `culturalEventInfo`, 200줄씩) → 없으면 기본 파일. 인증키는 화면과 오류 문구에 `{KEY}`로만 나온다. 받기 함수(`scripts/lib/pubdata-fetch.mjs`)는 `fetch-pubdata.mjs`와 같이 쓴다.
- `--today`(기본: 오늘, 한국 시간)부터 `--until`(기본: 그 해 12-31)까지를 "창"이라 하고, 이 사이에 하루라도 열리는 행사만 본다. 같은 결과를 다시 만들려면 `--today`를 고정한다.

고르는 기준(상수는 `scripts/lib/events-lib.mjs`):

| 단계 | 기준 |
| --- | --- |
| 중복 | 행사 번호(`HMPG_ADDR`의 `cultcode`)가 같으면 하나만. 번호가 없는 줄은 뺀다 |
| 기간 | `STRTDATE`·`END_DATE`가 있고 뒤집히지 않았으며 창과 겹친다 |
| 종류 | 분류(`CODENAME`)가 `축제-`로 시작하면 모두. `전시/미술`은 `IS_FREE`가 `무료`이고 31일 이하(시작일·종료일 포함)만. 공연과 교육/체험은 넣지 않는다 |
| 좌표 | 서울 범위(위도 37.4~37.72, 경도 126.7~127.2) 안. 원본은 `LAT`·`LOT`가 뒤바뀐 줄이 있어 바로잡고, 숫자 뒤의 군더더기는 버린다 |
| 길이 | 이름 100자(넘으면 앞의 `[주최]`를 빼고 자름), 행사 주소 255자와 포스터 주소 500자(넘으면 그 행사를 뺌) |
| 이름 | 기존 장소 시드(V900, V902, V903)나 먼저 고른 행사와 이름이 같으면 뺀다(데모 시드가 장소를 이름으로 찾는다) |
| 같은 자리 | 좌표가 10m 안인 행사끼리는 하나만 남긴다. 종료일이 늦은 것이 남고, 같으면 행사 번호가 작은 것(`SAME_SPOT_METERS`). 같은 건물에서 이어 열리는 행사는 좌표가 똑같아 핀이 겹친다 |

- 장소 행: `kakao_place_id = 'SEOUL-EVENT-<행사 번호>'`, `kakao_place_url = HMPG_ADDR`(서울문화포털 행사 상세. 컬럼 이름은 카카오지만 값은 행사 링크다, deviation), `image_url = MAIN_IMG`, 점수는 NULL(카테고리 기본 500점), `hot_type = 'CURATED'`. 축제는 인증 반경 300m·알림 500m, 전시는 100m·200m.
- 주소(`address`)는 원본에 주소가 없어 `서울 <자치구> <장소 이름>`으로 만든 표시용 값이다(장소 이름에 이미 자치구나 "서울시 …" 주소가 있으면 그대로). 전화는 문의 값이 전화번호 하나로 깨끗할 때만 넣는다.
- local 시드(`--sql-out`)는 평범한 `INSERT … VALUES`, 실서버용(`--deploy-sql-out`)은 `INSERT … SELECT … WHERE NOT EXISTS (같은 kakao_place_id)`라 두 번 돌려도 한 번만 들어간다(이미 넣은 행사의 이름과 날짜는 고치지 않는다). 실서버용은 다른 실서버 시드처럼 첫 문장으로 세션 시간대를 한국으로 맞춘다. 둘 다 손으로 고치지 않는다.
- 기존 장소와 가까운 행사는 **빼지 않는다**. 행사 좌표에서 50m 안(`NEAR_PLACE_METERS`)에 기존 장소(V900, V902, V903)가 있으면 리포트 4절에 적기만 한다(제야의 종 타종행사와 보신각처럼 원래 같은 곳이다). 시드 폴더에 `V904__tune_places.sql`이 있으면 거기서 숨긴 장소를 "숨긴 곳"으로 표시한다.
- 리포트(`events-report.md`): 숫자, 고른 행사(종류, 분류, 이름, 기간, 주소, 반경), 뺀 것과 이유(같은 자리라 뺀 것은 남긴 행사 이름까지), 기존 장소와 50m 안에 있는 행사, 참고(이름이나 좌표를 고친 행사).
- **출처 표시**: 공공누리 제1유형이라 앱의 행사 화면에 "행사 정보: 서울 열린데이터광장"을 적는다. 포스터는 서울문화포털 주소를 그대로 쓴다(이미지 이용 조건이 따로 있으면 `image_url`만 NULL로 바꾼다).

### 검증 상태(행사)
- 순수 함수(행사 번호·날짜 읽기, 기간 계산, 이름·주소·전화 다듬기, 종류 판정, 고르기와 제외 이유, 같은 자리 하나만 남기기, 가까운 기존 장소 찾기, 두 가지 SQL 모양, 리포트 숫자)는 `node --test`로 검증했다(`scripts/test/events-lib.test.mjs`).
- 2026-12-09 실제 실행(미리 받아 둔 파일, `--today 2026-12-09`): 원본 39,596줄 → 고유 19,848건, 창과 겹치는 행사 264건, **고른 것 38건(축제 10, 무료 전시 28)**. 뺀 것은 축제·전시가 아닌 행사 153건, 31일을 넘는 전시 61건, 무료가 아닌 전시 8건, 같은 자리라 뺀 전시 4건(한강플플, 구립증산도서관, 마포 갤러리 지하, DDP에서 하나씩)이고, 좌표·길이·이름 때문에 뺀 것은 없다. 기존 장소와 50m 안에 있는 행사는 9건이다(보신각, 운현궁, 서울도서관, 서울광장, 여의도한강공원 등. 빼지 않았다).
- local 시드 `V905__seed_places_events.sql`은 H2에서 돌려 확인했다(`LocalSeedTest`의 `eventPlaces`).
- 정식 API(`SEOUL_OPEN_API_KEY`)로 받는 것은 **미검증**이다(인증키 없음). 필드 이름이 화면용 파일과 같다고 보고 읽는다.
- 실서버용 SQL을 PostgreSQL에서 두 번 돌려 보는 것은 **미검증**이다(확인한 날 Docker 엔진이 꺼져 있었다). 같은 모양의 문장을 `PostgresSpecificIT`(`BBOL_IT_PG` opt-in)에 넣어 두었다.
