# 카카오 장소 수집 스크립트

Gray Area A2: 서울 종로구 장소를 카카오 로컬 API로 **한 번** 수집해 DB에 넣고 팀이 검토한다. 서버는 실시간으로 카카오를 호출하지 않는다.
`--region`으로 수집 지역을 고른다. 기본은 서비스 지역인 종로구이고, 동작구는 리허설용 테스트 지역이다.
Node 18+ 필요(내장 `fetch` 사용). 외부 패키지 없음.

## 지역

| `--region` | 지역 | 용도 | 기본 출력 파일(`scripts/out/`) |
| --- | --- | --- | --- |
| `jongno` (기본) | 서울 종로구 | 서비스 지역 | `places-jongno.json`, `places-jongno.sql` |
| `dongjak` | 서울 동작구 | 리허설용 테스트 지역(서비스 지역 아님) | `places-dongjak.json`, `places-dongjak.sql` |

- `--region`을 주지 않으면 종로구를 수집한다.
- 출력 파일은 지역마다 따로 생기므로 한 지역을 수집해도 다른 지역의 결과를 덮어쓰지 않는다.
- 지역을 더하려면 `scripts/lib/collect-lib.mjs`의 `REGIONS` 표에 한 줄을 더한다.
  예: `mapo: { label: '서울 마포구', prefix: '서울 마포구', bounds: { minX: ..., minY: ..., maxX: ..., maxY: ... } }`
  - 이름(`mapo`)은 `--region` 값과 출력 파일 이름에 쓰이므로 영문 소문자로 짓는다.
  - `prefix`는 주소 접두어, `bounds`는 그 지역의 행정경계 범위에 네 방향 400m 이상 여유를 둔 사각형(x는 경도, y는 위도)이다. 사각형 밖의 장소는 수집되지 않는다.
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

# 단위 테스트(네트워크 없음)
cd scripts && node --test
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
키가 없으면 한국어 안내와 함께 종료 코드 1로 끝난다(`--dry-run`, `--sql` 제외). 모르는 지역이나 옵션은 안내와 함께 종료 코드 2로 끝난다.
`scripts/out/`은 git에서 제외된다(`scripts/.gitignore`).

## 동작
- 카카오 검색은 질의당 최대 45개(15개 x 3페이지)만 돌려주므로, 지역을 감싸는 사각형을 약 0.01도(약 1km) 셀로 나눠 셀마다 질의한다(종로구 72셀, 동작구 60셀).
  `meta.total_count`가 45를 넘는 셀은 4등분해 재귀하고, 최소 셀(0.0005도)에서도 넘으면 경고를 출력한다(일부 누락 가능).
- 질의: 카페는 카테고리 그룹 `CE7`, 나머지(스터디카페, 공원, 도서관, 영화관, 박물관, 고궁/유적지, 백화점/쇼핑센터)는 키워드 검색이다. 정의는 `scripts/lib/collect-lib.mjs`의 `QUERIES`이고 모든 지역이 같이 쓴다.
  키워드 결과는 `category_name`에 힌트 문자열이 있는 것만 채택한다(잡음 제거).
- 카카오 장소 id로 중복을 제거하고(먼저 선언된 질의의 카테고리가 우선), 지번 주소나 도로명 주소가 지역의 주소 접두어(`서울 종로구`, `서울 동작구`)로 시작하는 것만 남긴다. 사각형에 걸린 이웃 구의 장소는 여기서 빠진다.
- `kakaoPlaceUrl`은 https로 바꿔 저장한다.
- 호출 사이 150ms 대기, 429와 5xx는 지수 백오프로 최대 5회 재시도.
- 카테고리 코드는 `place_categories`(CAFE, PARK, SHOPPING, MOVIE, LIBRARY, STUDY_CAFE, MUSEUM, HERITAGE)와 같다.

## 수집 후 검토할 것
`places-<지역>.sql`은 기본값(`radius_m=100`, `notify_radius_m=200`, `reward_point=NULL`, `hot_type=NULL`)으로 만든다. 검토하며 다음을 고친다.
폐업 장소 제거, 궁궐과 큰 공원의 반경(300/400), 특별 카페 `reward_point=150`, 뽈뽈 추천 15곳 `hot_type='CURATED'`.
확정된 시드는 `src/main/resources/db/seed-local`(개발용) 또는 V900+ 기준 데이터 마이그레이션에 둔다(PostgreSQL 17과 H2 PostgreSQL 모드에서 모두 돌아야 한다).

## 검증 상태
- 순수 함수(그리드, 분할, 중복 제거, 지역 표와 지역 필터, 지역별 파일 이름, SQL 변환)는 `node --test`로 검증했다.
- 실제 카카오 API 호출: 2026-11-30 동작구(`--region dongjak`)를 처음 실제로 수집했다. 호출 938회, 셀 분할 53회, 45개 상한을 못 벗어난 셀 5개, 결과 955건(카페 674, 스터디카페 110, 공원 87, 도서관 80, 영화관 3, 박물관 1. 고궁/유적지와 백화점/쇼핑센터는 0건).
- 종로구 실제 수집은 아직 하지 않았다(UNVERIFIED). 수집하면 키워드 힌트의 잡음/누락과 상한 셀 경고를 확인한다.
