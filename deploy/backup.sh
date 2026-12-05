#!/usr/bin/env bash
# PostgreSQL 백업: pg_dump(평문 SQL) → gzip → /opt/bbolbbol/backups/bbolbbol-YYYYmmdd-HHMMSS.sql.gz, 최근 7개만 남긴다.
# VM의 /opt/bbolbbol에서 compose.prod.yml이 떠 있을 때 실행한다. 매일 돌리는 cron 줄과 복원 방법은 docs/deploy.md "백업과 복원".
#   ./backup.sh                  # 기본: /opt/bbolbbol/backups, 7개 보관
#   KEEP=14 ./backup.sh          # 보관 개수 바꾸기
# 사진(uploads 볼륨)은 이 백업에 들어가지 않는다(Lightsail 스냅숏으로 디스크째 남긴다).
# DB 접속은 postgres 컨테이너 안의 POSTGRES_USER, POSTGRES_DB를 쓴다(이 스크립트는 .env를 읽지 않는다).
set -euo pipefail
umask 077

DEPLOY_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
COMPOSE_FILE="$DEPLOY_DIR/compose.prod.yml"
BACKUP_DIR="${BACKUP_DIR:-$DEPLOY_DIR/backups}"
KEEP="${KEEP:-7}"

[[ -f "$COMPOSE_FILE" ]] || { echo "backup: $COMPOSE_FILE 이 없다" >&2; exit 1; }
[[ "$KEEP" =~ ^[1-9][0-9]*$ ]] || { echo "backup: KEEP은 1 이상의 정수여야 한다" >&2; exit 1; }

mkdir -p "$BACKUP_DIR"
stamp="$(TZ=Asia/Seoul date +%Y%m%d-%H%M%S)"
out="$BACKUP_DIR/bbolbbol-$stamp.sql.gz"
part="$out.part"
# 중간에 실패하면 덜 쓴 파일을 지운다(완성된 백업만 .sql.gz 이름을 가진다)
trap 'rm -f "$part"' EXIT

docker compose -f "$COMPOSE_FILE" exec -T postgres \
	sh -c 'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --no-owner --no-privileges' </dev/null \
	| gzip -9 >"$part"
mv "$part" "$out"

# 오래된 백업 지우기(이름에 시각이 들어 있어 이름 역순 = 최신 순)
mapfile -t old < <(find "$BACKUP_DIR" -maxdepth 1 -type f -name 'bbolbbol-*.sql.gz' | sort -r | tail -n +"$((KEEP + 1))")
if ((${#old[@]} > 0)); then
	rm -f -- "${old[@]}"
fi

echo "백업: $out ($(du -h "$out" | cut -f1)), 보관 $(find "$BACKUP_DIR" -maxdepth 1 -type f -name 'bbolbbol-*.sql.gz' | wc -l)개"
