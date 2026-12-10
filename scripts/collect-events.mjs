#!/usr/bin/env node
// 기간 한정 행사 장소 고르기(17단계 B-1): 서울시 문화행사 정보에서 축제와 짧은 무료 전시를 골라 장소 시드 SQL과 리포트를 만든다.
// 열린데이터광장 인증키는 환경변수 SEOUL_OPEN_API_KEY로만 받는다. 화면, 로그, 결과 파일 어디에도 쓰지 않는다. 사용법은 scripts/README.md.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { basename, dirname, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  EVENT_BOUNDS, EVENT_ID_PREFIX, EVENT_RADIUS, EVENT_SOURCE, EXCLUDE_REASONS, EXHIBITION_CODENAME, FESTIVAL_PREFIX, KIND_LABELS,
  MAX_EXHIBITION_DAYS, NEAR_PLACE_METERS, SAME_SPOT_METERS, dateOf, selectEvents, summarizeEvents, toDeploySql, toReportMarkdown, toSeedSql,
} from './lib/events-lib.mjs';
import { fetchOpenApiService } from './lib/pubdata-fetch.mjs';
import { PAGE_ROWS, extractRows, maskKey, maskedOpenApiUrl, parseLooseJson } from './lib/pubdata-lib.mjs';
import { hiddenIdsOfUpdateSql, seedPlacesFromSql } from './lib/tune-lib.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const SERVER_ROOT = resolve(here, '..');
const OUT_DIR = resolve(here, 'out');
const KEY_ENV = 'SEOUL_OPEN_API_KEY';
const DEFAULT_INPUT = resolve(OUT_DIR, 'pubdata', 'events', 'events.json');
const DEFAULT_SEED_DIR = resolve(SERVER_ROOT, 'src', 'main', 'resources', 'db', 'seed-local');
/** 이름이 겹치는지, 좌표가 가까운지 볼 기존 장소 시드(표시 이름, 파일 이름). */
const SEED_FILES = [
  ['V900', 'V900__seed_places.sql'],
  ['V902', 'V902__seed_places_dongjak.sql'],
  ['V903', 'V903__seed_places_seoul.sql'],
];
/** 장소 거르기 갱신 SQL(tune-places.mjs가 만든다). 시드 폴더에 있으면 숨긴 장소를 읽어 리포트의 가까운 장소 목록에 "숨긴 곳"으로 적는다. */
const TUNE_SQL_FILE = 'V904__tune_places.sql';

function usage() {
  return [
    '사용법: node scripts/collect-events.mjs [--in <json...>] [--today <YYYY-MM-DD>] [--until <YYYY-MM-DD>] [--seed-dir <폴더>]',
    '            [--sql-out <sql>] [--deploy-sql-out <sql>] [--report <md>] [--report-json <json>] [--dry-run]',
    `  --in <json...>         미리 받아 둔 ${EVENT_SOURCE.label} 파일(줄 배열이나 화면용 주소 응답). 여러 개 가능. 네트워크 호출 없음`,
    `                         주지 않으면: 환경변수 ${KEY_ENV}가 있으면 정식 API(${EVENT_SOURCE.service})를 ${PAGE_ROWS}줄씩 부르고,`,
    '                         없으면 scripts/out/pubdata/events/events.json을 읽는다',
    '  --today <날짜>         실행일(기본: 오늘, 한국 시간). 이날 끝나는 행사는 넣고 전날 끝난 행사는 뺀다',
    '  --until <날짜>         이날까지 시작하는 행사를 본다(기본: 실행일이 든 해의 12-31)',
    '  --seed-dir <폴더>      기존 장소 시드(V900, V902, V903)가 있는 폴더(기본 src/main/resources/db/seed-local). 이름이 같은 행사를 빼고,',
    `                         행사와 ${NEAR_PLACE_METERS}m 안에 있는 장소를 리포트에 적는다(빼지 않음). 같은 폴더에 ${TUNE_SQL_FILE}이 있으면 숨긴 장소를 표시한다`,
    '  --sql-out <sql>        장소 INSERT(기본 scripts/out/events.sql). local 시드는 src/main/resources/db/seed-local/V905__seed_places_events.sql로 준다',
    '  --deploy-sql-out <sql> 실서버용 INSERT도 쓴다(같은 kakao_place_id가 있으면 넣지 않는다. 배포 브랜치의 deploy/seed-demo/05-events.sql)',
    '  --report <md>          사람이 읽는 리포트(기본 scripts/out/events-report.md)',
    '  --report-json <json>   숫자와 목록(기본 scripts/out/events-report.json)',
    '  --dry-run              네트워크 호출과 파일 쓰기 없이 계획만 출력',
  ].join('\n');
}

/** 잘못된 명령줄 인자: 안내를 출력하고 종료 코드 2로 끝낸다. */
function usageError(message) {
  console.error(message);
  console.error(usage());
  process.exit(2);
}

/** 서버 폴더 기준 상대 경로(슬래시). 생성 명령과 리포트에 적을 때 쓴다. */
function serverRelative(path) {
  return relative(SERVER_ROOT, path).split(sep).join('/');
}

/** 한국 날짜 "YYYY-MM-DD". */
function seoulDate(date = new Date()) {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(date);
}

/** 한국 시간 "YYYY-MM-DD HH:mm". */
function seoulDateTime(date = new Date()) {
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  }).format(date);
}

function parseArgs(argv) {
  const a = {
    in: [],
    today: null,
    until: null,
    seedDir: DEFAULT_SEED_DIR,
    sqlOut: resolve(OUT_DIR, 'events.sql'),
    deploySqlOut: null,
    report: resolve(OUT_DIR, 'events-report.md'),
    reportJson: resolve(OUT_DIR, 'events-report.json'),
    dryRun: false,
    given: [], // 기본값과 다르게 준 옵션(생성 명령을 주석에 적을 때 쓴다)
  };
  const pathOptions = {
    '--seed-dir': 'seedDir', '--sql-out': 'sqlOut', '--deploy-sql-out': 'deploySqlOut', '--report': 'report', '--report-json': 'reportJson',
  };
  const dateOptions = { '--today': 'today', '--until': 'until' };
  for (let i = 0; i < argv.length; i++) {
    const v = argv[i];
    if (Object.hasOwn(pathOptions, v)) {
      if (i + 1 >= argv.length) usageError(`${v} 옵션에는 값이 필요합니다.`);
      a[pathOptions[v]] = resolve(argv[++i]);
      a.given.push(`${v} ${serverRelative(a[pathOptions[v]])}`);
    } else if (Object.hasOwn(dateOptions, v)) {
      if (i + 1 >= argv.length) usageError(`${v} 옵션에는 값이 필요합니다.`);
      const date = dateOf(argv[++i]);
      if (!date || date !== argv[i]) usageError(`${v} 옵션은 YYYY-MM-DD 모양의 날짜여야 합니다: ${argv[i]}`);
      a[dateOptions[v]] = date;
      a.given.push(`${v} ${date}`);
    } else if (v === '--in') {
      const before = a.in.length;
      while (i + 1 < argv.length && !argv[i + 1].startsWith('--')) a.in.push(resolve(argv[++i]));
      if (a.in.length === before) usageError('--in 옵션에는 파일이 하나 이상 필요합니다.');
      a.given.push(`--in ${a.in.slice(before).map(serverRelative).join(' ')}`);
    } else if (v === '--dry-run') {
      a.dryRun = true;
    } else if (v === '-h' || v === '--help') {
      console.log(usage());
      process.exit(0);
    } else {
      usageError(`알 수 없는 옵션: ${v}`);
    }
  }
  a.today ??= seoulDate();
  a.until ??= `${a.today.slice(0, 4)}-12-31`;
  if (a.until < a.today) usageError(`--until(${a.until})이 실행일(${a.today})보다 앞입니다.`);
  return a;
}

function readText(path, hint) {
  try {
    return readFileSync(path, 'utf8');
  } catch (e) {
    if (e.code !== 'ENOENT') throw e;
    throw new Error(`입력 파일이 없습니다: ${path}${hint ? `\n${hint}` : ''}`);
  }
}

/** 입력을 정한다: --in 파일 -> (인증키가 있으면) 정식 API -> 기본 파일. */
function inputPlan(args, key) {
  if (args.in.length) return { mode: 'file', files: args.in };
  if (key) return { mode: 'api', files: [] };
  if (existsSync(DEFAULT_INPUT)) return { mode: 'file', files: [DEFAULT_INPUT] };
  return { mode: 'none', files: [] };
}

function describeInput(plan) {
  if (plan.mode === 'api') return `${EVENT_SOURCE.label}(${EVENT_SOURCE.source}), 정식 API ${maskedOpenApiUrl(EVENT_SOURCE.service, '<시작>', '<끝>')}`;
  return `${EVENT_SOURCE.label}(${EVENT_SOURCE.source}), 파일 ${plan.files.map(serverRelative).join(', ')}`;
}

async function readRows(plan, key) {
  if (plan.mode === 'api') return fetchOpenApiService(key, EVENT_SOURCE.service);
  return plan.files.flatMap((path) => extractRows(parseLooseJson(readText(path))));
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const key = process.env[KEY_ENV] || null;
  const plan = inputPlan(args, key);
  if (plan.mode === 'none') {
    console.error(
      `입력이 없습니다. 환경변수 ${KEY_ENV}(열린데이터광장 인증키)를 넣거나, 미리 받아 둔 파일을 --in으로 주거나 ${serverRelative(DEFAULT_INPUT)}에 둡니다.`,
    );
    process.exit(1);
  }
  if (args.dryRun) {
    console.log(`입력: ${describeInput(plan)}`);
    console.log(`창: ${args.today}(실행일) ~ ${args.until}`);
    console.log(`장소 INSERT: ${args.sqlOut}`);
    if (args.deploySqlOut) console.log(`실서버용 INSERT: ${args.deploySqlOut}`);
    console.log(`리포트: ${args.report}, ${args.reportJson}`);
    return;
  }

  const seedPlaces = [];
  for (const [file, fileName] of SEED_FILES) seedPlaces.push(...seedPlacesFromSql(file, readText(resolve(args.seedDir, fileName))));
  const tuneSqlPath = resolve(args.seedDir, TUNE_SQL_FILE);
  const hiddenIds = new Set(existsSync(tuneSqlPath) ? hiddenIdsOfUpdateSql(readText(tuneSqlPath)) : []);
  // 지금 지도에 나오지 않는 곳: 시드에서 비활성이거나 장소 거르기(V904)로 숨긴 곳
  const existingPlaces = seedPlaces.map((p) => ({ name: p.name, lat: p.lat, lng: p.lng, hidden: !p.active || hiddenIds.has(p.kakaoPlaceId) }));
  const rawRows = await readRows(plan, key);
  const result = selectEvents(rawRows, { today: args.today, windowEnd: args.until, existingNames: seedPlaces.map((p) => p.name) });
  const summary = summarizeEvents(result, { existingPlaces });
  if (!result.selected.length) throw new Error('고른 행사가 없습니다. 입력 파일과 날짜(--today, --until)를 확인하세요.');

  const command = `node scripts/collect-events.mjs${args.given.length ? ` ${args.given.join(' ')}` : ''}`;
  const b = EVENT_BOUNDS;
  const rules = [
    `입력: ${describeInput(plan)}. 원본 ${result.counts.raw}줄, 행사 번호로 중복을 빼고 ${result.counts.unique}건`,
    `창: ${args.today}(실행일) ~ ${args.until}에 하루라도 열리는 행사 ${result.counts.inWindow}건 가운데 ${result.counts.selected}건(${Object.entries(summary.byKind).map(([k, v]) => `${KIND_LABELS[k]} ${v}`).join(', ')})`,
    `고르는 기준: 분류가 "${FESTIVAL_PREFIX}"로 시작하면 모두, "${EXHIBITION_CODENAME}"은 무료이고 ${MAX_EXHIBITION_DAYS}일 이하(시작일·종료일 포함)만. 공연과 교육/체험은 넣지 않는다`,
    `좌표가 서울 범위(위도 ${b.minLat}~${b.maxLat}, 경도 ${b.minLng}~${b.maxLng}) 안이고, 이름이 기존 장소(V900, V902, V903)나 다른 행사와 같지 않은 것만`,
    `같은 자리(좌표 ${SAME_SPOT_METERS}m 안)에 행사가 여럿이면 종료일이 늦은 것 하나만 남긴다(같으면 행사 번호가 작은 것). 이번에 뺀 것 ${result.counts.sameSpot}건`,
    `카테고리 EVENT(V705), kakao_place_id = '${EVENT_ID_PREFIX}<문화포털 행사 번호>', kakao_place_url = 문화포털 행사 상세 주소(카카오 주소가 아니다)`,
    `축제는 인증 반경 ${EVENT_RADIUS.festival.radiusM}m·알림 ${EVENT_RADIUS.festival.notifyRadiusM}m, 전시는 ${EVENT_RADIUS.exhibition.radiusM}m·${EVENT_RADIUS.exhibition.notifyRadiusM}m. 점수는 NULL(카테고리 기본 점수), 뽈뽈 추천(CURATED)`,
    'available_from~available_until 밖의 날에는 목록, 추천, 상세, 수락, 도착 인증에 나오지 않는다',
    '출처 표시: 행사 정보는 서울 열린데이터광장(공공누리 제1유형)',
    '이 파일은 생성 결과다. 손으로 고치지 말고 스크립트를 다시 돌린다(행사는 실행한 날의 사본이다).',
  ];
  const header = [`생성: ${command} (${seoulDate()})`, 'local 프로파일 전용 시드(db/seed-local)다. test 프로파일과 운영 DB에는 Flyway로 들어가지 않는다.', ...rules];
  const seed = toSeedSql(result.selected, { header });
  mkdirSync(dirname(args.sqlOut), { recursive: true });
  writeFileSync(args.sqlOut, seed.sql, 'utf8');
  if (args.deploySqlOut) {
    const deployHeader = [
      '실서버 기간 한정 행사 장소(17단계). local 시드 db/seed-local/V905__seed_places_events.sql과 같은 행사다.',
      '적용: psql -v ON_ERROR_STOP=1 -f 05-events.sql (load-demo.sh는 04 다음에 돌린다). 마이그레이션 V705(EVENT 카테고리, 기간 컬럼)가 먼저 들어가 있어야 한다.',
      '같은 kakao_place_id가 이미 있으면 넣지 않는다. 두 번 돌려도 결과가 같고, 이미 넣은 행사의 날짜와 이름은 고치지 않는다.',
      `생성: ${command} (${seoulDate()})`,
      ...rules,
    ];
    mkdirSync(dirname(args.deploySqlOut), { recursive: true });
    writeFileSync(args.deploySqlOut, toDeploySql(result.selected, { header: deployHeader }).sql, 'utf8');
  }

  const meta = {
    generatedAt: `${seoulDateTime()}(한국 시간)`,
    command,
    input: describeInput(plan),
    today: args.today,
    windowEnd: args.until,
    sqlPath: serverRelative(args.sqlOut),
    deploySqlPath: args.deploySqlOut ? serverRelative(args.deploySqlOut) : null,
    notes: [
      `출처와 이용 조건: ${EVENT_SOURCE.source}. 앱의 행사 화면에 "행사 정보: 서울 열린데이터광장"을 적는다(공공누리 제1유형 출처 표시).`,
      '정식 API(인증키)로 전체를 받는 것은 미검증이다. 필드 이름은 화면용 주소로 받은 파일과 같다고 보고 읽는다.',
    ],
  };
  mkdirSync(dirname(args.report), { recursive: true });
  writeFileSync(args.report, toReportMarkdown(meta, result, summary) + '\n', 'utf8');

  const reportJson = {
    generatedAt: new Date().toISOString(),
    command,
    input: meta.input,
    today: args.today,
    windowEnd: args.until,
    counts: result.counts,
    byKind: summary.byKind,
    byCodename: summary.byCodename,
    excludedByReason: summary.excludedByReason,
    otherKindByCodename: summary.otherKindByCodename,
    selected: result.selected.map((s) => ({ kind: s.kind, codename: s.event.codename, title: s.event.title, ...s.place })),
    excluded: result.excluded.map((x) => ({
      reason: x.reason, codename: x.event.codename, title: x.event.title, from: x.event.from, until: x.event.until, cultcode: x.event.cultcode,
      ...(x.keptName ? { keptName: x.keptName } : {}),
    })),
    nearPlaces: summary.nearPlaces.map(({ item, near }) => ({ kakaoPlaceId: item.place.kakaoPlaceId, name: item.place.name, near })),
  };
  mkdirSync(dirname(args.reportJson), { recursive: true });
  writeFileSync(args.reportJson, JSON.stringify(reportJson, null, 1) + '\n', 'utf8');

  // 화면 요약
  const c = result.counts;
  console.log(`입력: ${plan.mode === 'api' ? '정식 API' : plan.files.map((p) => basename(p)).join(', ')} ${c.raw}줄 -> 고유 ${c.unique}건(중복 ${c.duplicates}줄)`);
  console.log(`창 ${args.today} ~ ${args.until}: 겹치는 행사 ${c.inWindow}건, 고를 종류 ${c.candidates}건, 고른 것 ${c.selected}건`);
  console.log(`  종류별: ${Object.entries(summary.byKind).map(([k, v]) => `${KIND_LABELS[k]} ${v}`).join(', ')}`);
  console.log(`  분류별: ${Object.entries(summary.byCodename).map(([k, v]) => `${k} ${v}`).join(', ')}`);
  for (const [reason, n] of Object.entries(summary.excludedByReason)) console.log(`  뺌: ${EXCLUDE_REASONS[reason]} ${n}건`);
  for (const x of summary.listed) {
    console.log(`    - ${EXCLUDE_REASONS[x.reason]}: ${x.name || x.event.title} (${x.event.from} ~ ${x.event.until})${x.keptName ? ` <- 남긴 행사: ${x.keptName}` : ''}`);
  }
  console.log(`  기존 장소와 ${NEAR_PLACE_METERS}m 안(빼지 않음): ${summary.nearPlaces.length}건`);
  for (const { item, near } of summary.nearPlaces) {
    console.log(`    - ${item.place.name}: ${near.map((n) => `${n.name}(${n.meters}m${n.hidden ? ', 숨긴 곳' : ''})`).join(', ')}`);
  }
  console.log(`장소 INSERT(${seed.statements}문): ${args.sqlOut}`);
  if (args.deploySqlOut) console.log(`실서버용 INSERT: ${args.deploySqlOut}`);
  console.log(`리포트: ${args.report}`);
  console.log(`숫자와 목록(JSON): ${args.reportJson}`);
}

main().catch((e) => {
  console.error(maskKey(e.message, process.env[KEY_ENV] || null));
  process.exit(1);
});
