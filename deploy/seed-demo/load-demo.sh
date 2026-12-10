#!/usr/bin/env bash
# 실서버 데모 데이터 넣기(PostgreSQL 17, Flyway 밖). VM의 /opt/bbolbbol에서 compose.prod.yml이 떠 있을 때 실행한다.
#
#   처음 한 번:          ./seed-demo/load-demo.sh
#       장소(01, places가 비어 있을 때만) → 장소 거르기·보상 차등(04) → 기간 한정 행사 장소(05) → 데모 계정(02) → 추가 데모 계정(06)
#       → 활동(03)을 한 트랜잭션으로 넣는다. 04와 05는 두 번 돌려도 결과가 같아 장소가 이미 있어도 돌린다.
#       04가 03보다 먼저라 데모 인증 점수도 새 장소 점수(사적 500점 등)로 들어간다.
#       05는 마이그레이션 V705가, 03은 V707(한줄평 V703~V706, 장소 임무 칸 V707)이 있어야 한다.
#       데모 계정 비밀번호를 두 번 묻는다. 데모 계정(demo1@example.com)이 이미 있으면 아무것도 하지 않고 멈춘다.
#   이미 운영 중인 DB(데모 계정이 이미 있음)에는 이 스크립트가 04·05를 넣지 않는다. 백업(./backup.sh)한 뒤 두 파일만 psql로 돌린다
#   (05는 새 jar가 떠서 Flyway V705가 끝난 뒤에). /opt/bbolbbol에서:
#       docker compose -f compose.prod.yml exec -T postgres sh -c 'exec psql -X -q -1 -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -f -' < seed-demo/04-tune-places.sql
#       (05-events.sql도 같은 명령에 파일 이름만 바꾼다)
#   비밀번호 다시 정하기: ./seed-demo/load-demo.sh --reset-password  (데모 계정 비밀번호를 잊었을 때, 데이터는 그대로)
#   활동 날짜 새로고침:  ./seed-demo/load-demo.sh --refresh-activity
#       있는 계정은 그대로 두고, 추가 데모 계정(06-more-users.sql의 demo13~22) 가운데 없는 것만 만든 뒤, @example.com 계정의 활동만 지우고
#       (clear-activity.sql) 오늘 기준으로 다시 넣는다(03). 한 트랜잭션이다. 06은 demo1의 비밀번호 해시를 복사하므로 비밀번호를 묻지 않는다.
#       데모 계정이 22개뿐인 운영 중 DB도 이 명령 한 번이면 계정 10개와 그 활동, 한줄평, 장소 임무 기록까지 들어간다.
#       실제 사용자의 행과 실제 사용자가 걸린 파티 퀘스트·한줄평은 건드리지 않는다. 발표 날 아침에 돌리면 일간·주간 랭킹과 "오늘 수행" 퀘스트가 그날에 맞는다.
#
# 비밀번호 처리
#   - read -s로 받고 화면, 파일, 명령줄 인자에 남기지 않는다. 이 스크립트에 set -x를 넣지 않는다.
#   - BCrypt 해시는 일회용 컨테이너(httpd:2.4-alpine의 htpasswd -B -C 10, 네트워크 없음) 안에서 만든다. 비밀번호는 표준 입력으로만 넘긴다.
#     htpasswd는 $2y$ 해시를 만든다. 서버의 BCryptPasswordEncoder(spring-security-crypto 7.1)는 $2a$, $2b$, $2y$를 모두 받는다
#     (BCRYPT_PATTERN \$2(a|y|b)?\$, BCrypt.checkpw가 y를 올바른 알고리즘으로 검사). 강도 10은 서버 기본값과 같다.
#   - 해시는 psql 표준 입력의 \set pw_hash 로 넘긴다(명령줄 인자나 파일에 남지 않는다). 02-users.sql이 :'pw_hash'로 쓴다.
#     06-more-users.sql은 변수를 받지 않고 DB 안에서 demo1@example.com 행의 해시를 복사한다(해시가 DB 밖으로 나오지 않는다).
#   - 비밀번호 규칙은 앱 회원가입과 같다: 8~20자, 영문·숫자·특수문자 각 1개 이상, 공백 없는 ASCII.
#
# DB 접속은 postgres 컨테이너 안의 POSTGRES_USER, POSTGRES_DB를 쓴다(이 스크립트는 .env를 읽지 않는다).
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEPLOY_DIR="$(dirname "$SCRIPT_DIR")"
COMPOSE_FILE="$DEPLOY_DIR/compose.prod.yml"
HTPASSWD_IMAGE="httpd:2.4-alpine"
DEMO_EMAIL="demo1@example.com"

usage() {
	cat <<'EOF'
사용법:
  load-demo.sh                     처음 한 번: 장소(거르기·보상 차등, 행사 장소 포함), 데모 계정, 활동을 넣는다(비밀번호를 묻는다)
  load-demo.sh --refresh-activity  데모 계정의 활동(인증, 포인트, 한줄평, 파티 퀘스트)만 오늘 기준으로 다시 넣는다. 추가 데모 계정(demo13~22)이 없으면 만든다
  load-demo.sh --reset-password    데모 계정(@example.com, 이메일 가입) 비밀번호만 새로 정한다(데이터는 그대로)
EOF
}

mode=init
case "${1:-}" in
	"") ;;
	--refresh-activity) mode=refresh ;;
	--reset-password) mode=reset ;;
	-h | --help)
		usage
		exit 0
		;;
	*)
		usage >&2
		exit 2
		;;
esac

die() {
	echo "load-demo: $*" >&2
	exit 1
}

[[ -f "$COMPOSE_FILE" ]] || die "$COMPOSE_FILE 이 없다. /opt/bbolbbol(compose.prod.yml이 있는 곳)의 seed-demo/에서 실행한다"
for f in 01-places.sql 02-users.sql 03-activity.sql 04-tune-places.sql 05-events.sql 06-more-users.sql clear-activity.sql; do
	[[ -f "$SCRIPT_DIR/$f" ]] || die "$SCRIPT_DIR/$f 이 없다"
done

compose() {
	docker compose -f "$COMPOSE_FILE" "$@"
}

# postgres 컨테이너 안에서 psql을 돌린다. -X: ~/.psqlrc를 읽지 않음, ON_ERROR_STOP: 첫 오류에서 멈춤
psql_in() {
	compose exec -T postgres sh -c 'exec psql -X -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' psql "$@"
}

# 값 하나를 읽는다. 표준 입력을 막아 두어 이 스크립트의 입력(비밀번호)을 docker가 먹지 않게 한다
scalar() {
	psql_in -tA -c "$1" </dev/null
}

summary() {
	psql_in -c "
SELECT '장소(places)' AS 항목, count(*) AS 개수 FROM places
UNION ALL SELECT '숨긴 장소(active = false)', count(*) FROM places WHERE NOT active
UNION ALL SELECT '행사 장소(SEOUL-EVENT)', count(*) FROM places WHERE kakao_place_id LIKE 'SEOUL-EVENT-%'
UNION ALL SELECT '데모 계정(@example.com)', count(*) FROM users WHERE lower(email) LIKE '%@example.com'
UNION ALL SELECT '데모 도착 인증', count(*) FROM completions c JOIN users u ON u.id = c.user_id WHERE lower(u.email) LIKE '%@example.com'
UNION ALL SELECT '데모 포인트 내역', count(*) FROM point_histories h JOIN users u ON u.id = h.user_id WHERE lower(u.email) LIKE '%@example.com'
UNION ALL SELECT '데모 한줄평', count(*) FROM place_reviews r JOIN users u ON u.id = r.user_id WHERE lower(u.email) LIKE '%@example.com'
UNION ALL SELECT '데모 장소 임무 통과 인증', count(*) FROM completions c JOIN users u ON u.id = c.user_id WHERE lower(u.email) LIKE '%@example.com' AND c.mission_passed
UNION ALL SELECT '데모가 만든 파티 퀘스트', count(*) FROM user_quests q JOIN users u ON u.id = q.creator_id WHERE lower(u.email) LIKE '%@example.com'
UNION ALL SELECT '오늘(한국 시간) 데모 도착 인증', count(*) FROM completions c JOIN users u ON u.id = c.user_id
    WHERE lower(u.email) LIKE '%@example.com' AND c.completion_date = (now() AT TIME ZONE 'Asia/Seoul')::date
" </dev/null
}

# 0. DB가 떠 있고 Flyway가 스키마를 끝까지(V702 이상) 만들었는지 본다
scalar "SELECT 1" >/dev/null 2>&1 || die "postgres 컨테이너에 붙지 못했다. 'docker compose -f compose.prod.yml up -d'로 먼저 띄운다"
no_schema_msg="스키마가 아직 없다. app을 먼저 띄워 Flyway 마이그레이션(V702까지)이 끝난 뒤에 실행한다"
[[ "$(scalar "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL")" == "t" ]] || die "$no_schema_msg"
[[ "$(scalar "SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '702' AND success)")" == "t" ]] || die "$no_schema_msg"
demo_count="$(scalar "SELECT count(*) FROM users WHERE email = '$DEMO_EMAIL'")"

# 활동 시드(03-activity.sql)는 한줄평 표(V703~V706)와 도착 인증의 장소 임무 칸(V707)을 쓰고, 행사 장소(05-events.sql)는 V705를 쓴다.
# 처음 넣기와 새로고침은 비밀번호를 묻거나 지우기 전에 V707까지 끝났는지 본다(--reset-password는 users만 고쳐 보지 않는다)
require_v707() {
	[[ "$(scalar "SELECT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '707' AND success)")" == "t" ]] ||
		die "마이그레이션 V707이 아직 없다. 한줄평·장소 임무(V703~V707)가 든 jar로 app을 띄워 Flyway가 끝난 뒤에 실행한다"
}

# 앱 회원가입 규칙(PasswordPolicy)과 같다. 함수 안에서 검사해 비밀번호가 다른 프로세스의 명령줄 인자로 가지 않게 한다
password_ok() {
	local LC_ALL=C
	local p="$1"
	[[ ${#p} -ge 8 && ${#p} -le 20 ]] || return 1
	[[ $p =~ ^[!-~]+$ ]] || return 1
	[[ $p =~ [A-Za-z] ]] || return 1
	[[ $p =~ [0-9] ]] || return 1
	[[ $p =~ [^A-Za-z0-9] ]] || return 1
}

# 비밀번호를 두 번 받아 규칙을 확인하고 BCrypt 해시를 전역 pw_hash에 남긴다(평문은 지운다)
make_hash() {
	read -r -s -p "데모 계정 비밀번호(모든 데모·집계용 계정 공통): " pw1 || die "비밀번호를 읽지 못했다"
	echo
	read -r -s -p "한 번 더: " pw2 || die "비밀번호를 읽지 못했다"
	echo
	[[ "$pw1" == "$pw2" ]] || die "두 번 입력한 비밀번호가 다르다"
	unset pw2
	if ! password_ok "$pw1"; then
		unset pw1
		die "비밀번호 규칙(8~20자, 영문·숫자·특수문자 각 1개 이상, 공백 없는 ASCII)에 맞지 않는다"
	fi

	echo "BCrypt 해시를 일회용 컨테이너($HTPASSWD_IMAGE)에서 만든다..."
	docker pull -q "$HTPASSWD_IMAGE" >/dev/null
	# printf는 셸 내장 명령이라 비밀번호가 명령줄 인자로 보이지 않는다. htpasswd -i는 표준 입력에서 비밀번호를 읽는다
	hash_line="$(printf '%s' "$pw1" | docker run --rm -i --network none "$HTPASSWD_IMAGE" htpasswd -n -i -B -C 10 demo)"
	unset pw1
	pw_hash="${hash_line#demo:}"
	pw_hash="${pw_hash%%[[:space:]]*}"
	unset hash_line
	[[ "$pw_hash" =~ ^\$2[aby]\$10\$[./A-Za-z0-9]{53}$ ]] || die "htpasswd 결과가 BCrypt 형식이 아니다(값은 출력하지 않는다)"
}

if [[ "$mode" == "reset" ]]; then
	[[ "$demo_count" != "0" ]] || die "데모 계정($DEMO_EMAIL)이 없다. 먼저 인자 없이 실행해 처음 넣기를 한다"
	echo "@example.com 데모·집계용 계정(이메일 가입)의 비밀번호를 모두 새 값으로 바꾼다. 데이터는 그대로다."
	make_hash
	{
		printf "\\\\set pw_hash '%s'\n" "$pw_hash"
		echo "UPDATE users SET password_hash = :'pw_hash', updated_at = CURRENT_TIMESTAMP WHERE lower(email) LIKE '%@example.com' AND login_type = 'EMAIL';"
	} | psql_in -1 -f -
	unset pw_hash
	echo "데모 계정 $(scalar "SELECT count(*) FROM users WHERE lower(email) LIKE '%@example.com' AND login_type = 'EMAIL'")개의 비밀번호를 바꿨다. 새 비밀번호는 시연할 사람에게 따로 전한다."
	exit 0
fi

if [[ "$mode" == "refresh" ]]; then
	[[ "$demo_count" != "0" ]] || die "데모 계정($DEMO_EMAIL)이 없다. 먼저 인자 없이 실행해 처음 넣기를 한다"
	require_v707
	echo "@example.com 데모 계정의 도착 인증, 포인트 내역, 한줄평, 퀘스트 수락, 파티 퀘스트를 지우고 오늘 기준으로 다시 넣는다."
	echo "추가 데모 계정(demo13~22) 가운데 없는 것은 먼저 만든다(비밀번호는 demo1과 같다). 이미 있는 계정은 고치지 않는다."
	echo "실제 사용자의 데이터와 실제 사용자가 걸린 파티 퀘스트·한줄평은 그대로 둔다."
	read -r -p "계속할까요? [y/N] " answer || answer=""
	[[ "$answer" == "y" || "$answer" == "Y" ]] || die "취소했다"
	# 지우기 전에 DB를 백업한다(VM 폴더 구조에서 backup.sh는 seed-demo의 한 단계 위). 백업이 실패하면 멈춘다
	if [[ -x "$SCRIPT_DIR/../backup.sh" ]]; then
		"$SCRIPT_DIR/../backup.sh" || die "백업에 실패해 새로고침을 하지 않았다"
	else
		die "$SCRIPT_DIR/../backup.sh가 없어 백업 없이 지우지 않는다"
	fi
	# 06(없는 추가 계정만 만든다) → 지우기 → 다시 넣기를 한 트랜잭션으로 돌린다. 어디서든 실패하면 계정 추가까지 모두 취소된다
	cat "$SCRIPT_DIR/06-more-users.sql" "$SCRIPT_DIR/clear-activity.sql" "$SCRIPT_DIR/03-activity.sql" | psql_in -1 -f -
	echo "활동을 오늘 기준으로 다시 넣었다."
	summary
	exit 0
fi

# 처음 넣기
[[ "$demo_count" == "0" ]] || die "데모 계정($DEMO_EMAIL)이 이미 있어 멈춘다(두 번 넣지 않는다). 활동 날짜만 새로 고치려면 --refresh-activity, 비밀번호를 잊었으면 --reset-password"
# 행사 장소(05-events.sql)는 V705(EVENT 카테고리, places의 기간·이미지 컬럼)를, 활동(03-activity.sql)은 V707까지를 쓴다. 비밀번호를 묻기 전에 확인한다
require_v707
make_hash

places_count="$(scalar "SELECT count(*) FROM places")"
if [[ "$places_count" == "0" ]]; then
	echo "장소, 데모 계정, 활동을 넣는다(장소가 3천여 곳이라 1분쯤 걸릴 수 있다)..."
else
	echo "places에 이미 ${places_count}곳이 있어 장소(01-places.sql)는 건너뛰고 장소 거르기·보상 차등, 행사 장소, 데모 계정, 활동을 넣는다..."
fi

# 해시 글자는 [./A-Za-z0-9$]뿐이라 작은따옴표 안에 그대로 넣어도 안전하다(위에서 형식을 확인했다)
{
	printf "\\\\set pw_hash '%s'\n" "$pw_hash"
	if [[ "$places_count" == "0" ]]; then
		cat "$SCRIPT_DIR/01-places.sql"
	fi
	# 04(숨김, 점수, 뽈뽈 추천)와 05(행사 장소)는 두 번 돌려도 결과가 같다. 03이 장소 점수로 인증 점수를 계산하므로 03보다 먼저 넣는다
	cat "$SCRIPT_DIR/04-tune-places.sql" "$SCRIPT_DIR/05-events.sql"
	# 06은 02가 만든 demo1의 해시를 복사해 추가 계정을 만든다(02 다음, 03 앞)
	cat "$SCRIPT_DIR/02-users.sql" "$SCRIPT_DIR/06-more-users.sql" "$SCRIPT_DIR/03-activity.sql"
} | psql_in -1 -f -
unset pw_hash

echo "데모 데이터를 넣었다. 데모 계정 비밀번호는 시연할 사람에게 따로 전한다(문서, 채팅, git에 쓰지 않는다)."
summary
