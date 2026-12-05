#!/usr/bin/env bash
# PC(Git Bash)에서 실서버로 배포한다: ./gradlew bootJar → 묶음(build/deploy-bundle) → scp로 VM /opt/bbolbbol에 올림
#   → VM에서 백업(backup.sh, postgres가 떠 있을 때) → docker compose -f compose.prod.yml up -d --build app → app이 healthy가 될 때까지 기다림.
# VM(메모리 2GB)에서는 Gradle을 돌리지 않는다. 이미지는 VM에서 jar만 얹어 만든다(Dockerfile).
#
#   DEPLOY_HOST=ubuntu@<고정 IP> DEPLOY_KEY=<개인 키 파일 경로> deploy/push-jar.sh
#   deploy/push-jar.sh --bundle-only   # 올리지 않고 build/deploy-bundle만 만든다(PC 리허설: docs/deploy.md "PC 리허설")
#   deploy/push-jar.sh --skip-build    # bootJar를 다시 만들지 않고 build/libs의 jar를 쓴다
#
# - DEPLOY_HOST, DEPLOY_KEY는 기본값이 없다. 실제 IP와 키 경로는 docs/deploy.md의 예시처럼 각자 환경변수로 준다. 키 파일 내용은 읽거나 출력하지 않는다.
# - .env는 올리지 않는다(VM에서만 만든다). 묶음에는 .env.example만 들어간다.
# - 팀 main에 병합된 앱 코드만 배포한다: src와 Gradle 설정이 origin/main과 다르면 멈춘다(마이그레이션 번호가 실서버 DB에 영구로 남기 때문). --bundle-only는 검사하지 않는다.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BUNDLE="$REPO_ROOT/build/deploy-bundle"
JAR="$REPO_ROOT/build/libs/server-0.0.1-SNAPSHOT.jar"
REMOTE_DIR="/opt/bbolbbol"

die() {
	echo "push-jar: $*" >&2
	exit 1
}

bundle_only=false
skip_build=false
for arg in "$@"; do
	case "$arg" in
		--bundle-only) bundle_only=true ;;
		--skip-build) skip_build=true ;;
		-h | --help)
			sed -n '2,13p' "${BASH_SOURCE[0]}"
			exit 0
			;;
		*) die "모르는 인자: $arg (--bundle-only, --skip-build)" ;;
	esac
done

if ! $bundle_only; then
	[[ -n "${DEPLOY_HOST:-}" ]] || die "DEPLOY_HOST(예: ubuntu@<고정 IP>)를 환경변수로 준다"
	[[ -n "${DEPLOY_KEY:-}" ]] || die "DEPLOY_KEY(SSH 개인 키 파일 경로)를 환경변수로 준다"
	[[ -f "$DEPLOY_KEY" ]] || die "DEPLOY_KEY 파일이 없다: $DEPLOY_KEY"

	# 팀 main만 배포한다
	git -C "$REPO_ROOT" fetch --quiet origin main
	app_paths=(src build.gradle.kts settings.gradle.kts gradle)
	if ! git -C "$REPO_ROOT" diff --quiet FETCH_HEAD -- "${app_paths[@]}"; then
		die "앱 코드(src, Gradle 설정)가 팀 main(origin/main)과 다르다. 팀 main에 병합된 코드만 배포한다"
	fi
	if [[ -n "$(git -C "$REPO_ROOT" ls-files --others --exclude-standard -- "${app_paths[@]}")" ]]; then
		die "src나 Gradle 설정에 git이 모르는 새 파일이 있다. 팀 main에 병합된 코드만 배포한다"
	fi
fi

# 1. jar 만들기(테스트는 돌리지 않는다. 배포 전에 팀 main CI가 초록인지 본다)
if ! $skip_build; then
	echo "[1/4] ./gradlew bootJar"
	(cd "$REPO_ROOT" && ./gradlew bootJar --console=plain -q)
fi
[[ -f "$JAR" ]] || die "jar가 없다: $JAR (./gradlew bootJar)"

# 2. 묶음 만들기. VM의 /opt/bbolbbol과 같은 모양(평평한 폴더)이다
echo "[2/4] 묶음 만들기: $BUNDLE"
rm -rf "$BUNDLE"
mkdir -p "$BUNDLE/seed-demo"
cp "$REPO_ROOT/Dockerfile" "$REPO_ROOT/.dockerignore" "$BUNDLE/"
cp "$JAR" "$BUNDLE/app.jar"
cp "$REPO_ROOT/deploy/compose.prod.yml" "$REPO_ROOT/deploy/Caddyfile" "$REPO_ROOT/deploy/.env.example" "$REPO_ROOT/deploy/backup.sh" "$BUNDLE/"
cp "$REPO_ROOT"/deploy/seed-demo/*.sql "$REPO_ROOT/deploy/seed-demo/load-demo.sh" "$BUNDLE/seed-demo/"
# Windows 줄바꿈(CRLF)이 섞이면 VM의 bash와 Compose가 오작동한다(.gitattributes가 LF로 고정하지만 한 번 더 막는다).
# -U: Git Bash의 grep은 기본으로 CR을 지우고 비교하므로 바이너리 모드로 읽게 한다(Linux에서는 영향 없음)
# CR은 변수에 담아 넘긴다(큰따옴표 안의 $(...)에서는 $'\r'이 풀리지 않는 bash가 있다)
cr=$'\r'
crlf_files="$(grep -rlIU "$cr" "$BUNDLE" --exclude=app.jar || true)"
if [[ -n "$crlf_files" ]]; then
	die "묶음에 CRLF 줄바꿈 파일이 있다: $(echo "$crlf_files" | tr '\n' ' ')"
fi

if $bundle_only; then
	echo "묶음만 만들었다. PC 리허설: cd build/deploy-bundle && cp .env.example .env (값 채우기) && docker compose -f compose.prod.yml up -d --build"
	exit 0
fi

ssh_opts=(-i "$DEPLOY_KEY" -o IdentitiesOnly=yes)

# 3. 올리기(.env는 묶음에 없으므로 VM의 .env는 그대로다). 글롭 *는 점으로 시작하는 파일을 빼므로 .dockerignore, .env.example은 따로 적는다
echo "[3/4] 올리기: $DEPLOY_HOST:$REMOTE_DIR"
ssh "${ssh_opts[@]}" "$DEPLOY_HOST" "mkdir -p '$REMOTE_DIR/seed-demo'"
scp "${ssh_opts[@]}" -q -r "$BUNDLE"/* "$BUNDLE/.dockerignore" "$BUNDLE/.env.example" "$DEPLOY_HOST:$REMOTE_DIR/"

# 4. VM에서 백업 → app 다시 빌드·시작 → healthy 기다리기
echo "[4/4] VM에서 다시 시작"
ssh "${ssh_opts[@]}" "$DEPLOY_HOST" bash -s -- "$REMOTE_DIR" <<'REMOTE'
set -euo pipefail
cd "$1"
chmod 755 backup.sh seed-demo/load-demo.sh
if [[ ! -f .env ]]; then
	echo "VM에 .env가 없다. 처음 배포라면 docs/deploy.md '처음 배포'대로 .env를 만든 뒤 'docker compose -f compose.prod.yml up -d --build'로 전체를 띄운다." >&2
	exit 1
fi
compose() { docker compose -f compose.prod.yml "$@"; }
if [[ -n "$(compose ps --status running -q postgres)" ]]; then
	./backup.sh
fi
compose up -d --build app
cid="$(compose ps -q app)"
for _ in $(seq 1 40); do
	status="$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "$cid")"
	if [[ "$status" == "healthy" ]]; then
		compose ps
		echo "app healthy"
		docker image prune -f >/dev/null
		exit 0
	fi
	sleep 5
done
echo "app이 200초 안에 healthy가 되지 않았다(상태: $status). 최근 로그:" >&2
compose logs --tail 80 app >&2
exit 1
REMOTE
