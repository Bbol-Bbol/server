# 실서버 배포 (AWS Lightsail 한 대 + Docker Compose)

뽈뽈 서버를 AWS 서울 리전의 Lightsail 인스턴스 한 대에 올리는 방법이다. 앱 실행 파일(APK)을 깐 휴대폰이 LTE에서도 붙을 수 있고, 진짜 카카오 로그인, 가입 인증 메일, PostgreSQL에 남는 데이터를 쓴다.

- 배포하는 코드는 **팀 main에 병합된 것만**이다. 마이그레이션 번호가 실서버 DB의 `flyway_schema_history`에 영구로 남기 때문이다(`db/migration/README.md` 규칙 5, 6). `deploy/push-jar.sh`가 `src`와 Gradle 설정이 `origin/main`과 같은지 확인한다.
- 비밀값(DB 비밀번호, `JWT_SECRET`, Gmail 앱 비밀번호, 카카오 키, 데모 계정 비밀번호)은 VM의 `/opt/bbolbbol/.env`(권한 600)와 사람의 머릿속에만 둔다. 이 문서, git, 채팅, 로그에 쓰지 않는다. 아래 IP(`203.0.113.10`, 문서용 예시 대역)와 키 경로는 예시다.

## 1. 구조

```
 휴대폰 앱(SERVER_URL=https://<DOMAIN>) / 브라우저(Swagger)
            │  HTTPS 443  (HTTP 80은 HTTPS로 돌려보냄)
            ▼
 ┌─ Lightsail 인스턴스: Ubuntu 24.04, Small 2GB(+스왑 2GB), 서울, 고정 IP ───────────────────┐
 │                                                                                           │
 │  caddy:2        자동 HTTPS(Let's Encrypt), 요청 본문 11MB 상한, 접근 로그                 │
 │    │            밖에서 온 X-Forwarded-For를 버리고 실제 접속 IP로 다시 채움               │
 │    │ http://app:8080   ← Compose 내부망(bbolbbol_default, 172.16.0.0/12 등 사설 대역)     │
 │    ▼                                                                                      │
 │  app            Temurin 21 JRE + bootJar, 기본 프로파일, mem_limit 1g(힙 60%)             │
 │    ├── postgres:17   pg-data 볼륨, mem_limit 512m                                         │
 │    ├── redis:7.4     redis-data 볼륨(AOF), mem_limit 128m                                 │
 │    └── uploads 볼륨  /data/uploads(인증 사진, 프로필 사진)                                │
 │                                                                                           │
 └───────────────────────────────────────────────────────────────────────────────────────────┘
 밖으로 열린 포트: 80, 443(전체), 22(사용자 IP만). 8080, 5432, 6379는 호스트에 열지 않는다.
```

| 파일(저장소) | VM 위치(`/opt/bbolbbol`) | 역할 |
| --- | --- | --- |
| `Dockerfile`, `.dockerignore` | 같은 이름 | 실행 전용 이미지(빌드 단계 없음). jar는 PC에서 만든다 |
| `build/libs/server-0.0.1-SNAPSHOT.jar` | `app.jar` | `./gradlew bootJar` 결과 |
| `deploy/compose.prod.yml` | `compose.prod.yml` | 네 서비스, 볼륨, healthcheck, 메모리 상한 |
| `deploy/Caddyfile` | `Caddyfile` | 리버스 프록시와 인증서 |
| `deploy/.env.example` | `.env.example` → `.env`(VM에서 만듦) | 키 이름만 있는 본보기 |
| `deploy/backup.sh` | `backup.sh` | `pg_dump` 압축본 7개 보관 |
| `deploy/seed-demo/*` | `seed-demo/*` | 데모 데이터 SQL과 `load-demo.sh` |
| `deploy/push-jar.sh` | (PC에서만) | bootJar → 올리기 → 다시 시작 |

VM 폴더는 평평하다(`compose.prod.yml`과 `Dockerfile`, `app.jar`가 한 폴더). `push-jar.sh`가 PC의 `build/deploy-bundle/`에 같은 모양을 만들어 통째로 올린다. 저장소의 `deploy/`에서 바로 `docker compose`를 돌리면 Dockerfile과 jar가 없어 빌드되지 않는다.

## 2. 처음 배포

### 2.1 콘솔에서 준비(사용자)
- Lightsail 인스턴스: 서울(`ap-northeast-2`), Linux/Unix, OS 전용 Ubuntu 24.04, Small 2GB(공인 IPv4).
- 고정 IP를 만들어 인스턴스에 붙인다(붙어 있으면 무료, 떼어 두면 요금이 나간다).
- 네트워킹 탭 방화벽(IPv4, IPv6 모두): 22는 내 IP만, 80과 443(TCP)은 전체. 8080, 5432, 6379는 열지 않는다.
- SSH 키: Lightsail 기본 키를 내려받아 PC의 `~/.ssh/`에 둔다(예: `~/.ssh/LightsailDefaultKey-ap-northeast-2.pem`). 키 파일 내용은 어디에도 붙여 넣지 않는다.
- 도메인: 고정 IP의 점을 대시로 바꾼 `sslip.io` 이름을 쓴다(예: 고정 IP `203.0.113.10` → `203-0-113-10.sslip.io`). 도메인을 사지 않는다. 나중에 도메인을 사면 `.env`의 `DOMAIN`만 바꾼다.

### 2.2 VM 기본 설정(SSH)
```bash
ssh -i ~/.ssh/LightsailDefaultKey-ap-northeast-2.pem ubuntu@203.0.113.10

# 시간대(로그와 cron을 한국 시간으로)
sudo timedatectl set-timezone Asia/Seoul

# 스왑 2GB(메모리 2GB에 컨테이너 네 개를 올린다)
sudo fallocate -l 2G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
free -h

# Docker Engine + Compose 플러그인(Docker 공식 apt 저장소)
sudo apt-get update
sudo apt-get install -y ca-certificates curl
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt-get update
sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo usermod -aG docker ubuntu     # 로그아웃 후 다시 접속해야 sudo 없이 docker를 쓴다

# 배포 폴더
sudo mkdir -p /opt/bbolbbol
sudo chown ubuntu:ubuntu /opt/bbolbbol
```

### 2.3 PC에서 묶음 올리기
서버 저장소 클론에서 팀 main 최신을 받은 뒤 실행한다(Git Bash).
```bash
git switch main && git pull
DEPLOY_HOST=ubuntu@203.0.113.10 DEPLOY_KEY=~/.ssh/LightsailDefaultKey-ap-northeast-2.pem deploy/push-jar.sh
```
> 이 배포 파일이 팀 main에 병합되기 전에는 `push-jar.sh`가 `feat/server-deploy` 브랜치에만 있다. 그동안은 `git switch main && git pull` 대신 `git switch feat/server-deploy && git fetch origin && git rebase origin/main`으로 팀 main 최신 위에 올린 뒤 실행한다(`push-jar.sh`는 `src`·Gradle 설정이 `origin/main`과 같은지만 본다).
처음에는 VM에 `.env`가 없어서 올리기까지만 하고 "VM에 .env가 없다"며 멈춘다. 정상이다.

### 2.4 VM에서 `.env` 만들기
값을 화면에 출력하지 않는다. 비밀값은 명령으로 만들어 바로 파일에 덧붙인다(`printf`는 셸 내장 명령이라 값이 다른 프로세스의 명령줄에도 보이지 않는다).
```bash
cd /opt/bbolbbol
umask 077
cp .env.example .env
chmod 600 .env
printf 'DB_PASSWORD=%s\n' "$(openssl rand -hex 24)" >> .env
printf 'JWT_SECRET=%s\n' "$(openssl rand -base64 48)" >> .env
nano .env    # DOMAIN(예: 203-0-113-10.sslip.io)과 DB_USERNAME(예: bbolbbol)을 채운다
```
- `MAIL_USERNAME`, `MAIL_PASSWORD`(Gmail 앱 비밀번호 16자, 공백 없이), `KAKAO_ADMIN_KEY`, `KAKAO_REST_API_KEY`는 **사용자가 직접** `nano .env`로 넣는다.
- `JWT_SECRET` 길이: `JwtProperties`가 UTF-8 32바이트 미만이면 서버 시작을 막는다(HS256의 최소 키 256비트). `JwtProvider`는 문자열 바이트를 그대로 HMAC 키로 쓰고(`Keys.hmacShaKeyFor(secret.toByteArray())`, base64를 풀지 않음), jjwt는 키 길이에 맞춰 알고리즘을 고른다(256비트 이상 HS256, 384 이상 HS384, 512 이상 HS512). `openssl rand -base64 48`은 64자(512비트)라 HS512로 서명한다. 바꾸면 발급된 토큰이 모두 무효가 되어 모두 다시 로그인한다.
- 값에 따옴표를 붙이지 않고 `$`를 쓰지 않는다(Compose가 `.env`의 `$`를 변수로 읽는다). 위 생성 명령은 `$` 없는 값만 만든다.
- `DB_USERNAME`, `DB_PASSWORD`, `DB_NAME`은 postgres가 **처음 뜰 때(빈 볼륨)** 계정과 DB를 만드는 데 쓰인다. 그 뒤에 `.env`만 바꾸면 app이 접속하지 못한다.

값 없이 키만 확인한다.
```bash
awk -F= '!/^#/ && NF > 1 { print $1, (length($2) > 0 ? "채움" : "비어 있음") }' .env
stat -c '%a %n' .env     # 600
```

### 2.5 띄우기
```bash
cd /opt/bbolbbol
docker compose -f compose.prod.yml up -d --build
docker compose -f compose.prod.yml ps                 # app, postgres, redis가 healthy
docker compose -f compose.prod.yml logs -f caddy      # "certificate obtained successfully"가 보이면 인증서 발급 끝
```
처음 뜰 때 app이 Flyway로 스키마(`db/migration`, V0~)를 만든다. 데모 시드(`db/seed-local`)는 `local` 프로파일에서만 읽으므로 실서버 DB에는 들어가지 않는다.

PC에서 확인한다.
```bash
curl https://203-0-113-10.sslip.io/actuator/health            # {"status":"UP"...}
curl -i https://203-0-113-10.sslip.io/users/me                # 401
# 브라우저: https://203-0-113-10.sslip.io/swagger-ui.html
```

### 2.6 데모 데이터
4절대로 `load-demo.sh`를 한 번 돌린다.

### 2.7 백업 cron
백업 폴더를 먼저 만든다(없으면 cron의 로그 리다이렉트가 실패해 백업이 아예 돌지 않는다). 그다음 5절의 cron 한 줄을 넣는다.
```bash
mkdir -p /opt/bbolbbol/backups
```

## 3. 다시 배포
팀 main에 새 기능이 병합되면 PC에서 같은 명령을 돌린다.
```bash
git switch main && git pull
DEPLOY_HOST=ubuntu@203.0.113.10 DEPLOY_KEY=~/.ssh/LightsailDefaultKey-ap-northeast-2.pem deploy/push-jar.sh
```
> 이 배포 파일이 팀 main에 병합되기 전에는 `push-jar.sh`가 `feat/server-deploy` 브랜치에만 있다. 그동안은 `git switch main && git pull` 대신 `git switch feat/server-deploy && git fetch origin && git rebase origin/main`으로 팀 main 최신 위에 올린 뒤 실행한다(`push-jar.sh`는 `src`·Gradle 설정이 `origin/main`과 같은지만 본다).
`push-jar.sh`가 하는 일:
1. `src`, `build.gradle.kts`, `settings.gradle.kts`, `gradle/`이 `origin/main`과 다르거나 git이 모르는 새 파일이 있으면 멈춘다.
2. `./gradlew bootJar`(테스트는 돌리지 않는다. 팀 main CI가 초록인지 먼저 본다).
3. `build/deploy-bundle/`에 VM 모양의 묶음을 만들고(CRLF가 섞이면 멈춤) `scp`로 `/opt/bbolbbol`에 올린다. `.env`는 올리지 않는다.
4. VM에서 `backup.sh`로 DB를 먼저 백업하고 `docker compose -f compose.prod.yml up -d --build app`, app이 healthy가 될 때까지 최대 200초 기다린다. 안 되면 app 로그 끝부분을 보여 주고 실패로 끝난다.

- 새 마이그레이션은 app이 뜰 때 Flyway가 적용한다. 적용된 마이그레이션은 되돌릴 수 없으므로, 문제가 생기면 이전 jar로 돌아가는 것만으로는 부족하고 직전 백업으로 DB를 복원해야 할 수 있다(5절).
- `Caddyfile`, `compose.prod.yml`을 바꿨으면 VM에서 `docker compose -f compose.prod.yml up -d`로 전체에 반영한다(`push-jar.sh`는 app만 다시 만든다).
- 옵션: `--skip-build`(이미 만든 jar 사용), `--bundle-only`(올리지 않고 묶음만, 6절).

## 4. 데모 데이터 넣기와 새로고침
랭킹, 인기 추천, 파티 퀘스트, 한줄평이 비어 보이지 않게 장소, 시연 계정, 활동 기록을 넣는다. 원본은 local 시드(`db/seed-local`)이고 PostgreSQL 문법으로 옮겨 `deploy/seed-demo/`에 두었다. **Flyway 밖**에서 `psql`로 넣는다(시드를 Flyway로 넣으면 V9xx가 적용 기록에 남아 그보다 작은 V7xx·V8xx 마이그레이션이 모두 거절된다).

| 파일 | 내용 | 언제 |
| --- | --- | --- |
| `01-places.sql` | 장소 3,735곳: 종로구 29(V900, SAMPLE 4곳 뺌), 동작구 24(V902), 서울 나머지 3,682(V903) | 처음 한 번, `places`가 비어 있을 때만 |
| `04-tune-places.sql` | 장소 거르기·보상 차등(17단계): 숨김 1,614곳(작은도서관, 카페·스터디카페 상한, 이름 괄호 안에 "예정"이 있는 아직 열지 않은 곳 5곳)과 대형 프랜차이즈 카페 숨김(01은 이 카페들을 빼기 전 사본이라 모든 행이 활성이다. local 시드에서 이미 비활성인 6곳을 여기서 다시 숨긴다. 그중 01에 있는 것은 5곳), 점수(사적 500, 시도 지정 400, 주요 공원 200, 스터디카페 100), 뽈뽈 추천 추가. `kakao_place_id` 기준 UPDATE 1,796문이라 두 번 돌려도 같다 | 처음 넣기(01 다음), 운영 중인 DB에는 4.1.2 |
| `05-events.sql` | 기간 한정 행사 장소 38곳(축제 10, 무료 전시 28, 서울 열린데이터광장 2026-12-09 사본. 같은 자리에 겹친 행사는 종료일이 늦은 것 하나만). 카테고리 `EVENT`와 기간 컬럼(V705)이 있어야 한다. 같은 `kakao_place_id`가 있으면 넣지 않아 두 번 돌려도 같다 | 처음 넣기(04 다음), 운영 중인 DB에는 4.1.2 |
| `02-users.sql` | 데모 계정 22개: demo1, demo4, crowd01~12, demo5~12(모두 `@example.com`, 온보딩 완료), 관심 카테고리 | 처음 한 번 |
| `06-more-users.sql` | 추가 데모 계정 10개: demo13~22(종로 밖 사람들: 흑석동·노량진, 홍대, 강남, 잠실, 성수, 한강. `@example.com`, 온보딩 완료), 관심 카테고리. 비밀번호는 묻지 않고 demo1 행의 해시를 DB 안에서 복사한다. 같은 이메일이 있으면 건너뛰고 있는 계정은 고치지 않아 두 번 돌려도 같다 | 처음 넣기(02 다음), 새로고침 때마다(지우기 전에, 없는 계정만 만든다) |
| `03-activity.sql` | 도착 인증 194건(원본 109 + demo13~22의 85), 포인트 내역 222줄(인증 194, 사진 보너스 15, 임무 보너스 10, 파티 퀘스트 보너스 3), 장소 임무 통과 기록 10건, 한줄평 40개(키워드 111개), 파티 퀘스트 6개와 참여 10명. 한줄평 표(V703~V706)와 장소 임무 칸(V707)을 쓴다 | 처음, 그리고 새로고침 때마다 |
| `clear-activity.sql` | 데모 계정 활동 지우기(도착 인증, 포인트 내역, 한줄평, 퀘스트 수락, 파티 퀘스트) | 새로고침 때 03 바로 앞 |
| `load-demo.sh` | 위 파일을 순서대로 한 트랜잭션에 넣는 스크립트 | |

### 4.1 처음 넣기
app이 한 번 떠서 마이그레이션(V707 이상. 행사 장소가 V705의 컬럼을, 활동 시드가 한줄평 표(V703~V706)와 장소 임무 칸(V707)을 쓴다. 없으면 스크립트가 비밀번호를 묻기 전에 멈춘다)이 끝난 뒤 VM에서 실행한다. 순서는 01(장소) → 04(거르기·보상 차등) → 05(행사 장소) → 02(계정) → 06(추가 계정) → 03(활동)이다.
```bash
cd /opt/bbolbbol
./seed-demo/load-demo.sh
```
- 데모 계정 비밀번호를 두 번 묻는다(화면에 보이지 않음). 모든 데모·집계용 계정이 같은 비밀번호를 쓴다. 규칙은 앱 회원가입과 같다(8~20자, 영문·숫자·특수문자 각 1개 이상, 공백 없는 ASCII). **local의 개발용 비밀번호와 다르게 새로 정하고**, 시연할 사람에게만 따로 전한다.
- 해시는 일회용 컨테이너 `httpd:2.4-alpine`의 `htpasswd -n -i -B -C 10`(네트워크 없음)으로 만든다. 비밀번호는 표준 입력으로만 넘기고 해시는 `psql` 표준 입력의 `\set pw_hash`로 넘긴다. 비밀번호와 해시는 화면, 파일, 명령줄 인자에 남지 않는다.
  - htpasswd는 `$2y$` 해시를 만든다. 서버의 `BCryptPasswordEncoder`(spring-security-crypto 7.1.2)는 `$2a$`, `$2b$`, `$2y$`를 모두 받는다(`BCRYPT_PATTERN`이 `\$2(a|y|b)?\$`이고 `BCrypt.checkpw`가 `y`를 버그 보정 없는 올바른 알고리즘으로 검사). 강도 10은 서버 기본값과 같다.
- 데모 계정(`demo1@example.com`)이 이미 있으면 아무것도 하지 않고 멈춘다(두 번 넣지 않는다).
- 장소, 계정, 활동이 한 트랜잭션이라 중간에 실패하면 아무것도 남지 않는다. 장소 이름이나 계정이 빠져 줄이 조용히 사라지는 일이 없게 SQL이 개수를 확인하고 틀리면 멈춘다.
- 끝나면 장소 수, 숨긴 장소 수, 행사 장소 수, 데모 계정 수, 활동 수를 보여 준다(처음이면 장소 3773(3,735 + 행사 38), 숨김 1619(04가 숨긴 1,614곳 + 대형 프랜차이즈 카페 5곳), 행사 38, 계정 32, 인증 194, 포인트 내역 222, 한줄평 40, 장소 임무 통과 인증 10, 파티 퀘스트 6).
- 04가 03보다 먼저 들어가 데모 인증 점수도 새 장소 점수로 계산된다(예: 경복궁 첫 방문 500점).
- 공개 가입보다 먼저 넣는다. 가입한 사용자가 데모 닉네임(예: 뽈뽈이)을 먼저 쓰면 `uk_users_nickname`에 걸려 전체가 롤백된다.
- 넣다가 오류가 나면 psql 오류 문맥과 `docker compose logs postgres`에 비밀번호 해시가 찍힐 수 있다. 그 출력은 공유하지 않는다.

### 4.1.2 이미 운영 중인 DB에 04·05 넣기(17단계)
데모 계정이 이미 있는 DB에서는 `load-demo.sh`가 멈추므로 두 파일만 `psql`로 돌린다. **미검증**: 2026-12-09에는 Docker 엔진이 꺼져 있어 PostgreSQL에서 돌려 보지 못했다(H2로만 확인). 실서버에 넣기 전에 PostgreSQL 17 컨테이너에서 한 번, 두 번 돌려 본다.
```bash
cd /opt/bbolbbol
./backup.sh
# 04: 새 jar 없이도 돈다(기존 컬럼만 쓴다)
docker compose -f compose.prod.yml exec -T postgres sh -c 'exec psql -X -q -1 -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' < seed-demo/04-tune-places.sql
# 05: 17단계 jar가 떠서 Flyway V705가 끝난 뒤에
docker compose -f compose.prod.yml exec -T postgres sh -c 'exec psql -X -q -1 -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' < seed-demo/05-events.sql
```
- 둘 다 한 트랜잭션(`-1`)이고 두 번 돌려도 결과가 같다. 04는 장소 행을 지우거나 더하지 않아 장소 ID가 그대로다.
- 04 뒤에는 장소 점수가 바뀌지만 **이미 들어간 데모 인증의 점수는 그대로다**(예: 경복궁 인증 300점). 새 점수로 맞추려면 `--refresh-activity`를 돌린다(4.2).
- 실제 사용자가 이미 인증한 장소가 숨겨져도 기록, 포인트, 유저 랭킹 점수는 남는다. 숨긴 장소는 지도, 추천, 상세, 수락, 인증, 인기 장소 랭킹에서 빠진다.
- 행사는 넣은 날의 사본이다. 기간이 지나면 저절로 안 보이고, 새 행사는 `scripts/collect-events.mjs`로 05를 다시 만들어 넣는다(이미 넣은 행사는 건너뛴다).
- 확인: `GET /place-categories`에 `EVENT`, `GET /places?category=EVENT`(광화문 근처 좌표), 행사 상세의 `availableUntil`·`imageUrl`·배지, 경복궁 `rewardPoint` 500.

### 4.1.3 이미 운영 중인 DB에 계정·활동·한줄평 추가분 넣기(2026-12-10)
데모 계정이 22개인 DB(2026-12-10 이전에 넣은 것)에 추가분(계정 10개, 그 활동, 한줄평, 장소 임무 기록)을 넣는 방법이다. 마이그레이션이 V707까지 끝난 DB면 되고 새 jar는 필요 없다.
1. PC에서 `deploy/seed-demo/`의 바뀐 파일 4개(`03-activity.sql`, `06-more-users.sql`, `clear-activity.sql`, `load-demo.sh`)를 VM의 `/opt/bbolbbol/seed-demo/`에 올린다(`push-jar.sh`를 돌리면 묶음에 같이 올라간다). 파일만 올렸으면 줄바꿈이 LF인지, `load-demo.sh`가 실행 권한(755)인지 본다.
2. VM에서 새로고침을 한 번 돌린다. 계정 추가까지 같은 트랜잭션에서 된다(4.2).
```bash
cd /opt/bbolbbol
./seed-demo/load-demo.sh --refresh-activity   # y로 확인. 비밀번호는 묻지 않는다
```
- 끝나면 요약에 계정 32, 인증 194, 포인트 내역 222, 한줄평 40, 장소 임무 통과 인증 10이 보인다(실제 사용자가 걸려 남긴 것이 있으면 조금 다르다).
- 추가 계정의 비밀번호는 기존 데모 계정과 같다(demo1 행의 해시를 복사). 나중에 `--reset-password`를 돌리면 32개가 함께 바뀐다.
- 기존 22개 계정의 인증 줄(109건)과 사진 보너스 4건은 그대로다. 점수는 그날의 장소 점수로 다시 계산되므로, 04(보상 차등)보다 먼저 넣었던 활동이면 이때 새 점수가 된다(4.1.2). 기존 계정에 새로 생기는 것은 한줄평뿐이다(18개. demo1·demo4에는 없다).
- 랭킹에 보이는 데모 계정 수(새로고침 직후): 일간 6 → 12명, 월간은 10일 이후면 20 → 30명 안팎. 주간은 요일마다 다르다(월 12, 화 15, 수 19, 목 20, 금 21, 토 24, 일 26명).
- PostgreSQL 17 컨테이너에서 확인했다(2026-12-10): 처음 넣기 순서(01 → 04 → 05 → 02 → 06 → 03), 계정 22개와 옛 활동이 있는 DB에서 새로고침 두 번, 실제 사용자 흉내 행(인증, 포인트, 한줄평, 신고, 파티 퀘스트 참여)이 새로고침 뒤에도 그대로인지. **미검증**: 실서버에서 돌리는 것, `load-demo.sh` 자체(리허설은 같은 SQL을 같은 순서로 `psql -1`에 넣었다), 앱 화면.

### 4.1.1 데모 비밀번호를 잊었을 때(`--reset-password`)
비밀번호는 해시로만 저장돼서 되찾을 수 없다. 새로 정한다. 데이터(활동, 프로필)는 그대로다.
```bash
cd /opt/bbolbbol
./seed-demo/load-demo.sh --reset-password   # 새 비밀번호를 두 번 입력
```
- `@example.com` 이메일 가입 계정(데모·집계용 32개)의 비밀번호를 한 트랜잭션으로 모두 바꾼다. 실제 사용자 계정은 건드리지 않는다.
- 이미 로그인해 있던 기기의 토큰은 만료될 때까지 그대로 쓰인다.

### 4.2 활동 날짜 새로고침(`--refresh-activity`)
데모 활동의 날짜는 **넣은 날 기준 상대값**이다(일간 랭킹은 "오늘", 주간은 "이번 주 월요일부터", "오늘 수행" 파티 퀘스트 등). 배포 날 넣은 데이터는 발표 날(12-12 이후)에는 낡는다. 발표 날 아침(또는 리허설 전)에 돌린다.
```bash
cd /opt/bbolbbol
./seed-demo/load-demo.sh --refresh-activity   # y로 확인
```
- 지우기 전에 `backup.sh`를 스스로 먼저 돌리고, 백업이 실패하면 멈춘다.
- 이미 있는 계정 행(닉네임, 프로필 색·사진, 관심사)은 그대로 둔다. 추가 데모 계정(demo13~22) 가운데 없는 것은 지우기 전에 먼저 만든다(`06-more-users.sql`, 비밀번호는 demo1과 같고 묻지 않는다).
- `@example.com` 계정의 도착 인증(장소 임무 결과 포함), 포인트 내역, 한줄평(키워드, 신고 포함), 퀘스트 수락, 그 계정들이 만든 파티 퀘스트(참여, 신고 포함)를 지우고 `03-activity.sql`을 오늘 기준으로 다시 넣는다. 계정 추가, 지우기, 다시 넣기가 한 트랜잭션이라 중간에 실패하면 아무것도 바뀌지 않는다.
- 마이그레이션 V707까지 끝난 DB여야 한다(아니면 지우기 전에 멈춘다).
- **실제 사용자(`@example.com`이 아닌 계정)의 행은 건드리지 않는다.** 실제 사용자가 만든 파티 퀘스트, 그리고 데모 계정이 만들었어도 실제 사용자가 참여·신고했거나 실제 사용자 포인트 내역이 가리키는 파티 퀘스트는 남긴다. 남긴 퀘스트와 같은 초대 코드(예: 실제 사용자가 GBGJ23에 참여했다면 GBGJ23)는 다시 만들지 않고 알림(NOTICE)으로 보여 준다.
- 한줄평도 같다. 실제 사용자가 쓴 한줄평과 신고는 건드리지 않는다. **실제 사용자가 신고한 데모 한줄평**은 지우면 그 신고까지 사라지므로 남기고, 그 한줄평이 달린 데모 인증과 포인트 내역도 함께 남긴다(NOTICE로 닉네임, 장소, 날짜를 보여 준다). 남긴 한줄평을 쓴 계정의 그 장소 시드 한줄평은 다시 넣지 않는다(같은 글이 두 번 보이지 않게). 날짜가 바뀐 뒤의 새로고침이면 그 계정의 그 장소에 옛 인증과 새 인증이 함께 남아, 남은 인증 점수만큼 그 계정 점수가 시드보다 높다. 데모 계정이 실제 사용자의 한줄평에 넣은 신고도 그대로 둔다(신고 수·숨김과 맞물려 있다).
- 시연 중 데모 계정으로 쓴 한줄평과 그 인증은 새로고침 때 지워진다(실제 사용자가 신고한 것만 남는다).
- 시연 중 데모 계정으로 올린 인증 사진과 한줄평 사진은 기록만 지워지고 파일은 `uploads` 볼륨에 남는다.

### 4.3 데모 데이터에서 시연할 수 있는 것
- 계정: demo1(20대 남성, 관심 카페·유적지, 1350점), demo4(30대 여성, 관심 공원, 1050점), demo5~12(랭킹용), crowd01~12(그룹별 인기 추천 집계용, 랭킹에도 나옴). 점수는 04(보상 차등)가 적용된 값이다(04를 넣기 전 장소 점수로는 1050점, 750점). 각 계정의 성격은 `docs/local-demo.md`의 표와 같다(demo2, demo3은 실서버에 없다).
- 추가 계정 demo13~22(실서버 전용, local 시드에는 없다). 점수는 목요일에 넣었을 때의 일간/주간/월간/전체다.

  | 계정 | 닉네임 | 연령대·성별 | 관심 카테고리 | 활동 | 점수 |
  | --- | --- | --- | --- | --- | --- |
  | demo13 | 흑석카공러 | 20대 여성 | 스터디카페, 카페, 도서관 | 중앙대·노량진 카페를 오늘까지 9일 연속, 임무 통과 3건 | 150/460/1240/1640 |
  | demo14 | 노량진산책러 | 30대 남성 | 공원, 유적지 | 사육신공원·고구동산 같은 동네 공원, 오늘 재방문 | 100/180/860/1760 |
  | demo15 | 홍대영화광 | 20대 남성 | 영화관, 카페 | 홍대·연남 영화관과 카페, 오늘 3곳 | 600/850/1450/2050 |
  | demo16 | 강남퇴근러 | 30대 여성 | 카페, 쇼핑, 영화관 | 강남·코엑스 저녁, 오늘 기록 없음 | 0/500/700/1450 |
  | demo17 | 잠실나들이 | 40대 남성 | 공원, 쇼핑, 박물관 | 잠실·올림픽공원 나들이, 오늘 3곳 | 400/400/1530/2130 |
  | demo18 | 고궁마니아 | 50대 이상 여성 | 유적지, 박물관 | 궁과 박물관만 다녀 일간·주간·월간 모두 맨 위 | 800/1480/2460/3960 |
  | demo19 | 서울숲피크닉 | 20대 여성 | 공원, 카페 | 성수·서울숲, 지난 주말 삼청동(이번 주 기록 없음) | 0/0/630/1230 |
  | demo20 | 유물탐정 | 10대 남성 | 박물관, 유적지, 도서관 | 박물관과 유적지를 하나씩, 오늘 국립한글박물관 | 300/1030/1630/2730 |
  | demo21 | 한강라이더 | 30대 남성 | 공원 | 가끔 한강공원 한 곳씩(점수가 낮은 쪽) | 0/0/200/400 |
  | demo22 | 동네책방지기 | 40대 여성 | 도서관, 카페 | 동작구 도서관과 동네 카페(점수가 낮은 쪽) | 0/0/500/1450 |
- 랭킹: 일간·주간·월간이 서로 다르게 나온다(오늘이 월요일이면 주간=일간, 1일이면 월간=일간). 새로고침 직후 데모 계정만으로 일간 12명, 주간은 요일에 따라 12~26명(목요일 20명), 월간은 10일 이후면 30명 안팎이다. 목요일 기준 demo1은 주간 20명 가운데 10번째(550점), 월간 30명 가운데 7번째(1350점)이고 demo4는 월간 19번째(550점)다. 오늘 경복궁을 처음 인증한 계정(500점)은 일간 3위(demo6·demo10과 동점)에 들어간다.
- 한줄평 40개: 경복궁 5, 북촌한옥마을·창덕궁·정독도서관·차마시는뜰·블루포트 중앙대학교점 4개씩, 고구동산·사육신공원·이공커피 노량진점 3개씩, 그 밖에 CGV 홍대, 서울숲, 별마당도서관, 국립중앙박물관, 올림픽공원, 덕수궁에 하나씩. 7개는 키워드만 있고 30개는 쓴 사람 정보를 공개했다. demo1·demo4는 쓴 한줄평이 없어 인증한 뒤 직접 쓰는 시연이 된다.
  - "나와 취향이 비슷한 사람": demo1(20대, 카페·유적지)에게는 위 아홉 곳 모두에서 1~3개가 뽑힌다(예: 경복궁은 demo5·demo7·demo18). demo4(30대, 공원)에게는 경복궁, 북촌한옥마을, 창덕궁, 고구동산, 사육신공원, 이공커피 노량진점에서 1개씩 뽑히고 정독도서관, 차마시는뜰, 블루포트에서는 비어 있다. 기준은 관심 카테고리가 하나 이상 겹치고 쓴 사람 정보를 공개한 한줄평이다(`SimilarReviewPicker`).
- 장소 임무: 추가 계정의 어제 이전 인증 10건에 임무 통과 기록과 임무 보너스 30점이 있다(첫 방문 8건은 사진 보너스 50점도 함께). 포인트 내역의 임무 보너스 줄과 활동 일지의 합계 점수로 보인다. 사진 파일은 없고, demo1·demo4에는 임무 기록이 없다(점수를 바꾸지 않으려고).
- 추천: 경복궁 근처에서 demo1에게 "20대 남성에게 인기"(차마시는뜰, 광장시장, 통인시장) 등, 흑석동(중앙대) 근처에서도 인기 구역이 나온다. 추가 계정의 최근 30일 인증은 그룹별 인기 장소(3명 이상)에 새 장소가 생기지 않게 골라, 경복궁·중앙대·노량진 근처의 인기 구역(연령대·성별 조합 전부)이 추가 전과 같다.
- 파티 퀘스트: GBGJ23(demo4, 모집 중, demo1이 참여하는 시연), JDLB45(demo1이 만든 것), SCHJ89(만든 사람 정보 가림), KHMC67(오늘 수행, demo4는 이미 인증, demo1이 **카페이마(광화문)** 에서 인증하면 성공해 둘 다 100점), BCHG34(끝남), RNKB27(어제 성공, demo7·8·10).

### 4.4 local 시드와 다른 점
- SAMPLE 장소 4곳(청와대, 윤동주문학관, 스타벅스 종로 일대 매장(샘플), 광화문 동네 카페(샘플))을 넣지 않는다. 대략값 좌표와 example.com 가짜 링크라 실제 도착 인증 반경 판정에 쓸 수 없다. 이 장소를 쓰던 랭킹 인증 7건은 같은 분류의 실제 장소(운현궁, 국립고궁박물관, 카페이마, 반쥴)로 바꿨다(점수와 인기 집계는 그대로). 청와대·윤동주문학관을 넣으려면 카카오 값으로 좌표와 id를 먼저 보정한다.
- KHMC67은 places에 없는 가짜 카카오 장소(FAKE-1001)였는데 실제 장소 카페이마로 바꿨다. "뽈뽈에 없는 새 장소로 만든 퀘스트"는 앱에서 카카오 검색으로 직접 만들어 시연한다(`KAKAO_REST_API_KEY` 필요).
- demo2(갓 가입), demo3(탈퇴)은 넣지 않는다. 가입 시각은 모두 60일 전이다.
- 도착 인증과 포인트 내역의 id 순서가 시간 순서와 같다(앱의 활동 일지, 포인트 내역이 id 역순이다).
- 사진 보너스 인증에는 사진 파일이 없다(local도 같음).
- demo13~22의 계정과 활동, 장소 임무 통과 기록, 한줄평 40개는 실서버 시드에만 있다. local 시드의 한줄평은 V950의 차마시는뜰 5개뿐이고 그 가운데 4개의 글을 여기에도 넣었다(V950이 crowd01~04에 넣는 관심 카테고리는 넣지 않았다).

## 5. 백업과 복원

### 5.1 백업
`backup.sh`는 `pg_dump`(평문 SQL, `--no-owner --no-privileges`)를 gzip으로 묶어 `/opt/bbolbbol/backups/bbolbbol-YYYYmmdd-HHMMSS.sql.gz`에 남기고 최근 7개만 둔다(`KEEP=14 ./backup.sh`로 바꿀 수 있다). 덜 쓴 파일은 남기지 않는다.

매일 새벽 4시(VM 시간대를 2.2에서 Asia/Seoul로 바꿨다는 전제)에 돌린다. 서버의 탈퇴 정리 스케줄러(기본 04:30)와 겹치지 않게 30분 앞에 둔다. `ubuntu` 사용자로 `crontab -e`에 한 줄을 넣는다.
```
0 4 * * * /opt/bbolbbol/backup.sh >> /opt/bbolbbol/backups/backup.log 2>&1
```
- 백업 파일에는 개인정보(이메일, 비밀번호 해시, 인증 좌표)가 들어 있다. PC로 가져올 때(`scp -i <키> ubuntu@203.0.113.10:/opt/bbolbbol/backups/bbolbbol-*.sql.gz .`) 공유 폴더나 git에 두지 않는다(`.gitignore`가 `*.sql.gz`, `backups/`를 막는다).
- 사진(`uploads` 볼륨)은 이 백업에 없다. 디스크째 남기려면 Lightsail 스냅숏을 쓰거나 아래처럼 묶는다.
  ```bash
  docker run --rm -v bbolbbol_uploads:/data:ro -v /opt/bbolbbol/backups:/backup alpine \
    tar czf /backup/uploads-$(date +%Y%m%d).tar.gz -C /data .
  ```

### 5.2 복원(DB를 백업 시점으로 되돌림)
되돌린 시점 뒤의 데이터는 사라진다. 복원 전에 지금 상태도 `./backup.sh`로 남긴다.
```bash
cd /opt/bbolbbol
docker compose -f compose.prod.yml stop app
docker compose -f compose.prod.yml exec -T postgres sh -c 'dropdb -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
gunzip -c backups/bbolbbol-YYYYmmdd-HHMMSS.sql.gz \
  | docker compose -f compose.prod.yml exec -T postgres sh -c 'psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
docker compose -f compose.prod.yml start app
```
백업에 `flyway_schema_history`도 들어 있으므로, 백업 뒤에 병합된 마이그레이션은 app이 뜰 때 다시 적용된다.

## 6. PC 리허설(`DOMAIN=localhost`)
실서버에 올리기 전에 PC의 Docker Desktop에서 같은 구성을 띄워 볼 수 있다(80, 443 포트가 비어 있어야 하고, Git Bash에서 `docker`가 PATH에 있어야 한다).
```bash
deploy/push-jar.sh --bundle-only          # build/deploy-bundle/ 에 VM과 같은 묶음
cd build/deploy-bundle
umask 077 && cp .env.example .env
printf 'DB_PASSWORD=%s\n' "$(openssl rand -hex 24)" >> .env
printf 'JWT_SECRET=%s\n' "$(openssl rand -base64 48)" >> .env
# .env에 DOMAIN=localhost, DB_USERNAME=bbolbbol 을 넣는다(메일·카카오 키는 비워 둬도 뜬다)
docker compose -f compose.prod.yml up -d --build
curl -k https://localhost/actuator/health
./seed-demo/load-demo.sh
docker compose -f compose.prod.yml down -v   # 끝나면 컨테이너와 볼륨까지 지운다(리허설 전용, 실서버에서는 -v 금지)
```
- `DOMAIN=localhost`면 Caddy가 Let's Encrypt 대신 **자기 내부 CA로 localhost 인증서**를 만든다. PC와 휴대폰이 그 CA를 믿지 않으므로 `curl -k`로 확인한다. Caddy가 "루트 인증서를 시스템 신뢰 저장소에 설치하지 못했다"고 경고할 수 있는데 컨테이너 안이라 그렇고 무시해도 된다.
- 사진 주소는 local과 같은 상대 경로 `/files/...`다. 휴대폰은 PC의 localhost에 닿지 않으므로 휴대폰 확인은 실서버에서 한다.
- `build/`는 git이 무시하므로 묶음 안의 `.env`도 올라가지 않는다. 그래도 리허설용 값만 쓴다.

## 7. 로그와 상태
```bash
cd /opt/bbolbbol
docker compose -f compose.prod.yml ps
docker compose -f compose.prod.yml logs -f --tail 200 app
docker compose -f compose.prod.yml logs -f --tail 200 caddy     # 접근 로그와 인증서
docker compose -f compose.prod.yml logs --tail 100 postgres
docker stats --no-stream                                        # 컨테이너별 메모리
free -h                                                         # 스왑 사용량
```
- 로그는 컨테이너마다 10MB x 3개에서 돌려 쓴다(`compose.prod.yml`의 `x-logging`). 디스크가 로그로 차지 않는다.
- Caddy 접근 로그에는 접속 IP와 요청 경로·쿼리(예: `/places?lat=...&lng=...`의 위치)가 남는다. `Authorization` 헤더 값은 Caddy가 기본으로 가린다. 로그를 통째로 공유하지 않는다.
- 메모리가 모자라 컨테이너가 다시 시작되면(`docker compose ps`의 재시작 횟수, `dmesg | grep -i oom`) 사용자에게 Medium 4GB(월 $24)로 올릴지 묻는다.

## 8. 클라이언트 IP(로그인 실패 제한, 메일 인증 IP 제한)
로그인 시도 제한(`LoginRateLimiter`, 같은 IP 1분 10번)과 메일 인증 코드 확인의 IP 상한(`EmailVerificationService`)은 서블릿 `remoteAddr`만 쓴다(`AuthController.kt`의 `http.remoteAddr`, 헤더는 직접 읽지 않음). 앞에 Caddy를 두면 Tomcat이 보는 접속 주소가 모두 Caddy 컨테이너 IP 하나가 되어, 한 사람의 실패가 모두를 막는다. 그래서 아래처럼 맞췄다.

1. `compose.prod.yml`이 app에 `SERVER_FORWARD_HEADERS_STRATEGY=native`(= `server.forward-headers-strategy=native`)를 준다. Spring Boot 4.1.2의 `TomcatWebServerFactoryCustomizer`는 이때 Tomcat `RemoteIpValve`를 엔진에 붙인다.
2. Valve가 믿는 프록시(`internalProxies`)는 Spring Boot 기본값 `10.0.0.0/8, 192.168.0.0/16, 169.254.0.0/16, 100.64.0.0/10, fc00::/7, 172.16.0.0/12, ::1/128, 127.0.0.0/8, fe80::/10`이다(`TomcatServerProperties.Remoteip`). 바로 앞 접속 주소가 이 범위일 때만 `X-Forwarded-For`를 읽고, 오른쪽부터 믿는 프록시가 아닌 첫 주소를 `remoteAddr`로 바꾼다. 그래서 컨트롤러의 `http.remoteAddr`가 실제 접속 IP가 된다(Valve가 요청 객체의 `remoteAddr`를 바꾼 뒤 서블릿에 넘긴다).
3. Compose가 만드는 내부망(`bbolbbol_default`)은 Docker 기본 주소 풀(172.17.0.0/16~172.31.0.0/16, 다음은 192.168.0.0/16을 /20으로 나눔)에서 받으므로 Caddy 컨테이너 주소는 위 범위 안이다. VM에서 확인: `docker network inspect bbolbbol_default --format '{{(index .IPAM.Config 0).Subnet}}'`. Docker 데몬의 `default-address-pools`를 바꿨다면 범위를 다시 본다.
4. 밖에서 `X-Forwarded-For`를 위조해도 app까지 가지 않는다. Caddy `reverse_proxy`는 `trusted_proxies`를 정하지 않으면 들어온 `X-Forwarded-For`, `X-Forwarded-Proto`, `X-Forwarded-Host`를 믿지 않고 실제 접속 IP와 값으로 새로 채운다(Caddy 문서 reverse_proxy "Defaults"). 이 구성은 `trusted_proxies`를 두지 않았다.
5. app의 8080은 호스트에 열지 않으므로 Caddy를 거치지 않고 app에 헤더를 직접 보낼 길이 없다.
6. `X-Forwarded-Proto: https`도 같은 Valve가 읽어 요청이 https로 보인다(Swagger의 서버 주소 등).

남는 한계: 같은 공인 IP 뒤의 여러 사람(통신사 NAT, 학교 와이파이)은 한 IP로 보여 제한을 함께 쓴다.

확인(배포 뒤): 일부러 로그인을 11번 틀려 `AUTH429`를 받은 뒤, 다른 회선(휴대폰 LTE)에서는 바로 로그인되는지 본다. `-H 'X-Forwarded-For: 1.2.3.4'`를 붙여 다시 시도해도 같은 회선에서는 계속 `AUTH429`인지 본다.

## 9. 비용과 정리
- Lightsail Small 2GB(Linux, 공인 IPv4)는 월 $12이고 계정의 가입 크레딧에서 먼저 차감된다(무료 플랜은 가입 6개월 뒤나 크레딧을 다 쓰면 끝난다. 만료일은 결제 → 크레딧). 전송량 월 3TB 포함, 고정 IP는 인스턴스에 붙어 있으면 무료, 스냅숏은 저장 용량만큼 요금이 나간다.
- 계속 쓸지 학기 말에, 늦어도 크레딧·무료 플랜이 끝나기 전에 정한다. 계속 쓰려면 유료 플랜 전환이 필요하다.

안 쓰기로 했으면 정리한다(되돌릴 수 없다).
1. 남길 데이터가 있으면 `./backup.sh` 후 PC로 가져온다(5.1).
2. Lightsail 콘솔 → 인스턴스 삭제.
3. **네트워킹 → 고정 IP 삭제.** 인스턴스를 지워도 고정 IP는 남고, 어디에도 붙지 않은 고정 IP는 요금이 나간다.
4. 스냅숏 → 인스턴스·디스크 스냅숏 삭제.
5. 다음 날 결제 화면에서 Lightsail 요금이 더 쌓이지 않는지 본다.

## 10. 로컬(`local` 프로파일)과 다른 점

| 항목 | local 프로파일(PC) | 실서버(이 구성) |
| --- | --- | --- |
| 프로파일 | `SPRING_PROFILES_ACTIVE=local` | 기본 프로파일. `compose.prod.yml`이 빈 값으로 못박아 `.env`로 local이 켜지지 않는다 |
| DB | H2 메모리, 재시작하면 사라짐 | PostgreSQL 17(`pg-data` 볼륨), 재시작·재배포에도 남음 |
| 스키마와 시드 | Flyway가 `db/migration` + `db/seed-local`(V900~V940)을 읽음 | Flyway는 `db/migration`만. 데모 데이터는 `deploy/seed-demo`를 `load-demo.sh`로 한 번(4절) |
| Redis | 없어도 뜸(메모리 저장소) | redis:7.4(AOF). refresh token, 인증 코드, 로그인 실패 횟수 |
| 카카오 로그인 | 가짜(`FakeKakaoClient`) | 진짜(`RestKakaoClient`, 실서버에서 처음 실제 호출). 앱 서명 키 해시가 카카오 앱에 등록돼 있어야 함 |
| 카카오 장소 검색(파티 퀘스트) | 키가 없으면 가짜 | 키(`KAKAO_REST_API_KEY`)가 없으면 KAKAO502 |
| 메일 | 로그로만(`LoggingEmailSender`) | Gmail SMTP(`MAIL_*`) |
| 가입 인증 | 개발용 고정 토큰도 받음 | 메일로 받은 코드만 |
| 토큰 없는 요청 | 고정 사용자(userId 1)로 인증 | 401 |
| JWT 키 | `application-local.yml`의 개발용 값 | `.env`의 `JWT_SECRET`(64자, HS512) |
| 사진 | `./uploads`, 주소 `/files/...` | `uploads` 볼륨(`/data/uploads`), 주소는 local과 같은 `/files/...`(상대 경로) |
| 클라이언트 IP | 직접 접속 주소 | Caddy가 채운 `X-Forwarded-For`를 Tomcat이 믿음(8절) |
| 시간대 | PC 시간대 | app·postgres 컨테이너 `TZ=Asia/Seoul`, 데모 SQL은 `SET TIME ZONE 'Asia/Seoul'` |
| 데모 계정 | demo1~12, crowd01~12, 개발용 비밀번호(`docs/local-demo.md`) | demo1, demo4~12, crowd01~12. 비밀번호는 배포 때 정하고 문서에 없음 |
| 데모 장소 | 종로 33(SAMPLE 4 포함) + 동작구 24 + 서울 3,682 | 종로 29 + 동작구 24 + 서울 3,682 |
| HTTPS | 없음(http://) | Caddy 자동 HTTPS, http는 https로 돌려보냄 |

README "배포 전 확인" 항목은 이 구성에서 이렇게 처리된다.
- 사진 저장소: S3 없이 `storage.type=local` + 이름 있는 볼륨(`uploads`)이라 컨테이너를 다시 만들어도 사진이 남는다. VM 디스크가 사라지면 사진도 사라지므로 스냅숏이나 5.1의 묶음으로 남긴다.
- 탈퇴한 사용자의 사진 재정리: 예약 실행은 이번에도 없다(그대로 남은 과제).
- Swagger UI: 프론트가 실서버 Swagger를 쓰므로 공개로 둔다(배포 계획에서 정함). API 목록이 공개된다는 점은 알고 둔다.
- H2와 local 설정: 프로파일을 빈 값으로 못박았다. H2 jar는 이미지에 들어 있지만 쓰이지 않는다.
- Flyway: 빈 PostgreSQL에서 시작하므로 `ddl-auto=update`로 만든 테이블과 부딪히지 않는다.
- 비밀값: VM의 `.env`(권한 600)에만 있다.

## 11. 문제 해결
- **인증서가 안 나온다**: `docker compose -f compose.prod.yml logs caddy`. Lightsail 방화벽에서 80, 443이 IPv4·IPv6 모두 열렸는지, `.env`의 `DOMAIN`이 지금 고정 IP와 맞는지(`nslookup 203-0-113-10.sslip.io`) 본다. Let's Encrypt 발급 횟수 제한이 있으니 `caddy-data` 볼륨을 지우지 않는다.
- **app이 healthy가 안 된다**: `docker compose -f compose.prod.yml logs --tail 200 app`. "JWT_SECRET이 설정되지 않았거나 너무 짧음"이면 2.4. DB 인증 실패면 postgres를 처음 띄운 뒤 `DB_*`를 바꾼 것이다(볼륨의 계정은 처음 값 그대로).
- **로그인은 되는데 사진이 안 보인다**: 응답의 `photoUrl`이 상대 경로 `/files/...`인지 본다. 팀 앱(`PhotoLoader`)은 상대 경로일 때만 `SERVER_URL`을 앞에 붙이고 토큰을 붙여 받는다. `http`로 시작하는 주소는 외부 주소로 보고 토큰 없이 받으므로, `STORAGE_PUBLIC_BASE_URL`을 넣으면 `/files/**`가 401이 되어 사진이 안 보인다(2026-12-06 배포 중 발견).
- **파티 퀘스트 장소 검색이 KAKAO502**: `.env`에 `KAKAO_REST_API_KEY`를 넣고 `docker compose -f compose.prod.yml up -d app`.
- **메모리 부족**: 7절.
