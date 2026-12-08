#!/usr/bin/env node
// 장소 거르기·보상 차등 판정(17단계 A-2): 시드 장소(V900, V902, V903)와 공공데이터를 견줘 갱신 SQL 초안과 리포트를 만든다.
// 네트워크를 쓰지 않는다(카카오 API도 부르지 않는다). 사용법은 scripts/README.md.
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { basename, dirname, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { REGIONS } from './lib/collect-lib.mjs';
import { DATASETS } from './lib/pubdata-lib.mjs';
import {
  CAP_FILE, HERITAGE_CATEGORIES, HERITAGE_NEVER_CATEGORIES, HERITAGE_TOP_KINDS, HIDE_REASONS, MATCH_METERS, NOT_OPEN_WORD, PARK_LOOSE_WORDS, POINTS,
  TUNE_CAPS, demoSeedCheck, finalState, keepNamesOf, seedPlacesFromSql, summarize, toReportMarkdown, toUpdateSql, tunePlaces,
} from './lib/tune-lib.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const SERVER_ROOT = resolve(here, '..');
const OUT_DIR = resolve(here, 'out');
const DEFAULT_SEED_DIR = resolve(SERVER_ROOT, 'src', 'main', 'resources', 'db', 'seed-local');
/** 판정 대상 시드 파일(표시 이름, 파일 이름). */
const SEED_FILES = [
  ['V900', 'V900__seed_places.sql'],
  ['V902', 'V902__seed_places_dongjak.sql'],
  ['V903', 'V903__seed_places_seoul.sql'],
];
/** 장소를 이름으로 쓰는 local 데모 활동 시드(V920~V949). */
const DEMO_SEED_PATTERN = /^V9[2-4]\d__.*\.sql$/;
/** 실서버 데모 활동 시드. 배포 브랜치(feat/server-deploy)에만 있으므로 없으면 --demo-seed로 준다. */
const DEPLOY_DEMO_SEED = resolve(SERVER_ROOT, 'deploy', 'seed-demo', '03-activity.sql');

function usage() {
  return [
    '사용법: node scripts/tune-places.mjs [--demo-seed <sql...>] [--heritage-exact <분류,...>] [--park-ignore-words <말,...>] [--keep <json>]',
    '            [--places <json>] [--library <json>] [--parks <json>] [--heritage <json>] [--seed-dir <폴더>]',
    '            [--sql-out <sql>] [--deploy-sql-out <sql>] [--report <md>] [--report-json <json>]',
    '  --demo-seed <sql...>   장소를 이름으로 쓰는 데모 시드를 더 확인한다(여러 개 가능). 기본: seed-local의 V920~V949와,',
    '                         있으면 deploy/seed-demo/03-activity.sql. 배포 브랜치의 03-activity.sql은 이 옵션으로 준다',
    `  --heritage-exact <분류> 유적지가 아닌 분류도 국가유산과 이름이 정확히 같으면 점수를 준다(예: PARK,MUSEUM). 기본은 없음`,
    `  --park-ignore-words <말> 주요 공원 이름을 견줄 때 더 뺄 말(기본 ${PARK_LOOSE_WORDS.join(',')}). none이면 빼지 않는다`,
    '  --keep <json>          숨김 예외 목록(기본 scripts/tune-keep.json)',
    '  --places <json>        카카오 수집 원본(기본 scripts/out/places-seoul.json). 순번(rank)만 읽는다',
    '  --library, --parks, --heritage <json>  fetch-pubdata.mjs 결과(기본 scripts/out/pubdata-<이름>.json)',
    '  --seed-dir <폴더>      V900, V902, V903이 있는 폴더(기본 src/main/resources/db/seed-local)',
    '  --sql-out <sql>        갱신 SQL(기본 scripts/out/tune-places.sql). local 시드는 src/main/resources/db/seed-local/V904__tune_places.sql로 준다',
    '  --deploy-sql-out <sql> 실서버용 갱신 SQL도 쓴다(같은 UPDATE, 머리말만 다름. 배포 브랜치의 deploy/seed-demo/04-tune-places.sql)',
    '  --report <md>          사람이 읽는 리포트(기본 scripts/out/tune-report.md)',
    '  --report-json <json>   숫자와 목록(기본 scripts/out/tune-report.json)',
  ].join('\n');
}

/** 잘못된 명령줄 인자: 안내를 출력하고 종료 코드 2로 끝낸다. */
function usageError(message) {
  console.error(message);
  console.error(usage());
  process.exit(2);
}

function parseArgs(argv) {
  const a = {
    seedDir: DEFAULT_SEED_DIR,
    places: resolve(OUT_DIR, 'places-seoul.json'),
    library: resolve(OUT_DIR, 'pubdata-library.json'),
    parks: resolve(OUT_DIR, 'pubdata-parks.json'),
    heritage: resolve(OUT_DIR, 'pubdata-heritage.json'),
    keep: resolve(here, 'tune-keep.json'),
    demoSeeds: [],
    heritageExact: [],
    parkIgnoreWords: [...PARK_LOOSE_WORDS],
    sqlOut: resolve(OUT_DIR, 'tune-places.sql'),
    deploySqlOut: null,
    report: resolve(OUT_DIR, 'tune-report.md'),
    reportJson: resolve(OUT_DIR, 'tune-report.json'),
    given: [], // 기본값과 다르게 준 옵션(생성 명령을 주석에 적을 때 쓴다)
  };
  const pathOptions = {
    '--seed-dir': 'seedDir', '--places': 'places', '--library': 'library', '--parks': 'parks', '--heritage': 'heritage',
    '--keep': 'keep', '--sql-out': 'sqlOut', '--deploy-sql-out': 'deploySqlOut', '--report': 'report', '--report-json': 'reportJson',
  };
  for (let i = 0; i < argv.length; i++) {
    const v = argv[i];
    if (Object.hasOwn(pathOptions, v)) {
      if (i + 1 >= argv.length) usageError(`${v} 옵션에는 값이 필요합니다.`);
      a[pathOptions[v]] = resolve(argv[++i]);
      a.given.push(`${v} ${serverRelative(a[pathOptions[v]])}`);
    } else if (v === '--demo-seed') {
      const before = a.demoSeeds.length;
      while (i + 1 < argv.length && !argv[i + 1].startsWith('--')) a.demoSeeds.push(resolve(argv[++i]));
      if (a.demoSeeds.length === before) usageError('--demo-seed 옵션에는 파일이 하나 이상 필요합니다.');
      a.given.push(`--demo-seed ${a.demoSeeds.slice(before).map(serverRelative).join(' ')}`);
    } else if (v === '--heritage-exact') {
      if (i + 1 >= argv.length) usageError('--heritage-exact 옵션에는 값이 필요합니다.');
      a.heritageExact = argv[++i].split(',').map((s) => s.trim()).filter(Boolean);
      const bad = a.heritageExact.filter((c) => HERITAGE_NEVER_CATEGORIES.includes(c) || HERITAGE_CATEGORIES.includes(c) || !/^[A-Z_]+$/.test(c));
      if (bad.length) usageError(`--heritage-exact에 쓸 수 없는 분류: ${bad.join(', ')}`);
      a.given.push(`--heritage-exact ${a.heritageExact.join(',')}`);
    } else if (v === '--park-ignore-words') {
      if (i + 1 >= argv.length) usageError('--park-ignore-words 옵션에는 값이 필요합니다.');
      const words = argv[++i].split(',').map((s) => s.trim()).filter(Boolean);
      if (!words.length) usageError('--park-ignore-words 옵션에는 말이 하나 이상 필요합니다(빼지 않으려면 none).');
      a.parkIgnoreWords = words.length === 1 && words[0] === 'none' ? [] : words;
      a.given.push(`--park-ignore-words ${words.join(',')}`);
    } else if (v === '-h' || v === '--help') {
      console.log(usage());
      process.exit(0);
    } else {
      usageError(`알 수 없는 옵션: ${v}`);
    }
  }
  return a;
}

/** 서버 폴더 기준 상대 경로(슬래시). 생성 명령과 리포트에 적을 때 쓴다. */
function serverRelative(path) {
  return relative(SERVER_ROOT, path).split(sep).join('/');
}

function readText(path, hint) {
  try {
    return readFileSync(path, 'utf8');
  } catch (e) {
    if (e.code !== 'ENOENT') throw e;
    throw new Error(`입력 파일이 없습니다: ${path}${hint ? `\n${hint}` : ''}`);
  }
}

function readPubdata(path, name) {
  const doc = JSON.parse(readText(path, `먼저 받아 둔다: node scripts/fetch-pubdata.mjs --dataset ${name} [--in <파일>]`));
  if (!Array.isArray(doc.rows)) throw new Error(`fetch-pubdata.mjs 결과가 아닙니다(rows가 없음): ${path}`);
  return doc;
}

/** 한국 날짜 "YYYY-MM-DD". 갱신 SQL 머리말에는 날짜만 적어, 같은 날 다시 만들면 파일이 같게 한다. */
function seoulDate(date = new Date()) {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(date);
}

/** 한국 시간 "YYYY-MM-DD HH:mm". */
function seoulDateTime(date = new Date()) {
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  }).format(date);
}

function capsText() {
  return Object.entries(TUNE_CAPS).map(([category, r]) => `${category} ${r.cellDeg}도 칸마다 ${r.cap}곳`).join(', ');
}

/** 리포트의 "출처와 이용 조건" 줄(2026-12-09에 안내 페이지를 읽어 확인한 내용). */
const SOURCE_NOTES = [
  `${DATASETS.library.source}(도서관), ${DATASETS.parks.source}(주요 공원): 데이터 안내 페이지에 "이용허락범위 제한 없음"으로 적혀 있다(2026-12-09 확인). 정식 API의 서비스 이름과 필드 이름은 샘플 키로 확인했고, 인증키로 전체를 받는 것은 미검증이다.`,
  `${DATASETS.heritage.source}: 인증키 없이 부르는 공개 API다. 안내 페이지(khs.go.kr 국가유산검색 Open API)에 이용허락 유형과 호출 제한이 적혀 있지 않아 이용 조건은 미확인이다(금지 조항은 찾지 못했다). 누리집 저작권정책은 공공누리 제1~4유형에 출처 표시를 요구한다.`,
  '공공데이터는 판정(숨김, 점수, 뽈뽈 추천)에만 쓰고 원문(이름, 설명, 좌표)을 DB나 앱에 싣지 않는다.',
];

function main() {
  const args = parseArgs(process.argv.slice(2));

  const places = [];
  const seedCounts = [];
  for (const [file, fileName] of SEED_FILES) {
    const rows = seedPlacesFromSql(file, readText(resolve(args.seedDir, fileName)));
    seedCounts.push(`${file} ${rows.length}곳`);
    places.push(...rows);
  }
  const collected = JSON.parse(readText(args.places, '카카오 수집 원본(places-seoul.json)을 scripts/out에 둔다. 카카오 API를 다시 부르지 않는다.'));
  const pub = {
    library: readPubdata(args.library, 'library'),
    parks: readPubdata(args.parks, 'parks'),
    heritage: readPubdata(args.heritage, 'heritage'),
  };
  const keepNames = keepNamesOf(JSON.parse(readText(args.keep)));

  const result = tunePlaces({
    places,
    candidates: collected.places,
    library: pub.library.rows,
    parks: pub.parks.rows,
    heritage: pub.heritage.rows,
    keepNames,
    bounds: REGIONS.seoul.bounds,
    heritageExactCategories: args.heritageExact,
    parkIgnoreWords: args.parkIgnoreWords,
  });
  if (result.keepUnknown.length) {
    throw new Error(`숨김 예외 목록(${serverRelative(args.keep)})에 시드에 없는 장소 이름이 있습니다: ${result.keepUnknown.join(', ')}\n시드의 장소 이름 그대로 적어야 합니다.`);
  }

  // 데모 시드: seed-local의 V920~V949, 있으면 deploy/seed-demo/03-activity.sql, --demo-seed로 준 파일
  const demoPaths = [
    ...readdirSync(args.seedDir).filter((name) => DEMO_SEED_PATTERN.test(name)).sort().map((name) => resolve(args.seedDir, name)),
    ...(existsSync(DEPLOY_DEMO_SEED) ? [DEPLOY_DEMO_SEED] : []),
    ...args.demoSeeds,
  ];
  const demoFiles = [...new Set(demoPaths)].map((path) => ({ file: basename(path), sql: readText(path) }));
  const demo = demoSeedCheck(result.decisions, demoFiles);
  demo.files = demoFiles.map((f) => f.file);
  demo.missingFiles = demoFiles.some((f) => f.file === basename(DEPLOY_DEMO_SEED))
    ? []
    : [`${serverRelative(DEPLOY_DEMO_SEED)}(배포 브랜치에만 있다. --demo-seed로 준다)`];

  const summary = summarize(result, { library: pub.library.rows, parks: pub.parks.rows, heritage: pub.heritage.rows }, demo);

  const command = `node scripts/tune-places.mjs${args.given.length ? ` ${args.given.join(' ')}` : ''}`;
  const pubLine = (d) => `${d.label} ${d.count}건(${d.source}, ${d.mode === 'api' ? 'API' : `파일 ${d.inputs.join(', ')}`}, ${seoulDate(new Date(d.fetchedAt))} 정리)`;
  const inputs = [
    `시드 ${seedCounts.join(', ')}(${serverRelative(args.seedDir)})`,
    `카카오 수집 원본 ${serverRelative(args.places)}(${seoulDateTime(new Date(collected.collectedAt))} 수집, 후보 ${collected.places.length}곳). 순번(rank)만 쓴다`,
    pubLine(pub.library),
    pubLine(pub.parks),
    pubLine(pub.heritage),
    `숨김 예외 ${serverRelative(args.keep)}: ${keepNames.join(', ')}`,
  ];
  const rules = [
    ...inputs.map((line) => `입력: ${line}`),
    `숨김(active=FALSE): 도서관 중 이름에 "작은도서관"이 있거나 공공데이터 종류가 작은도서관인 곳(${MATCH_METERS.library}m), ${CAP_FILE} 안에서 ${capsText()}만 남김(selectPerCell 순서). 숨김 예외 목록의 장소는 숨기지 않는다`,
    `점수: 유적지가 국가유산과 맞으면(${MATCH_METERS.heritage}m) ${HERITAGE_TOP_KINDS.join('·')} ${POINTS.heritageTop}점+CURATED, 보물·시도 지정 ${POINTS.heritage}점. 주요 공원(${MATCH_METERS.park}m) ${POINTS.park}점+CURATED. 남은 스터디카페 ${POINTS.studyCafe}점`,
    ...(args.heritageExact.length ? [`국가유산과 이름이 정확히 같으면 점수를 주는 분류: ${args.heritageExact.join(', ')}`] : []),
    ...(args.parkIgnoreWords.length ? [`주요 공원 이름을 견줄 때는 ${args.parkIgnoreWords.map((w) => `"${w}"`).join('·')}도 뺀다(공공데이터 "여의도근린공원" = 카카오 "여의도공원")`] : []),
    `이름의 괄호 안에 "${NOT_OPEN_WORD}"이 있는 곳(아직 열지 않은 곳)은 숨긴다(모든 파일, 모든 분류. 칸 상한 계산에도 넣지 않는다). 이번에 ${summary.hideReasons['not-open']}곳`,
    '이름 맞추기: 괄호·"서울"·공백·가운뎃점을 빼고, 같거나 서로 포함하면 같은 곳. 후보가 여럿이면 정확히 같은 이름 먼저',
    `시드에서 이미 비활성인 곳 ${summary.inactiveReconfirmed.length}곳(대형 프랜차이즈 카페)도 active = FALSE로 다시 적는다(원래 비활성 재확인). local 시드에서는 바뀌는 것이 없고, 시드를 그 전 상태로 넣은 DB에서는 그 장소가 숨는다`,
    'kakao_place_id 기준 UPDATE만 쓴다(장소 ID를 바꾸지 않는다). 두 번 돌려도 결과가 같다. 시드에만 있는 SAMPLE 행은 실서버에서 0행이 바뀐다',
    '이 파일은 생성 결과다. 손으로 고치지 말고 규칙이나 숨김 예외 목록을 바꿔 다시 만든다.',
  ];
  const header = [`생성: ${command} (${seoulDate()})`, ...rules];
  const { sql, statements } = toUpdateSql(result.decisions, { header });
  mkdirSync(dirname(args.sqlOut), { recursive: true });
  writeFileSync(args.sqlOut, sql, 'utf8');
  if (args.deploySqlOut) {
    // 실서버용: UPDATE 문은 같고 머리말만 다르다
    const deployHeader = [
      '실서버 장소 거르기·보상 차등(17단계). local 시드 db/seed-local/V904__tune_places.sql과 UPDATE 문이 같다.',
      '적용: psql -v ON_ERROR_STOP=1 -f 04-tune-places.sql (load-demo.sh는 01 다음에 돌린다). 장소 행을 지우거나 더하지 않아 장소 ID가 그대로다.',
      ...header,
    ];
    mkdirSync(dirname(args.deploySqlOut), { recursive: true });
    writeFileSync(args.deploySqlOut, toUpdateSql(result.decisions, { header: deployHeader }).sql, 'utf8');
  }

  const meta = {
    generatedAt: `${seoulDateTime()}(한국 시간)`,
    command,
    inputs,
    notes: SOURCE_NOTES,
    sqlPath: serverRelative(args.sqlOut),
    statements,
    heritageExactCategories: args.heritageExact,
    parkIgnoreWords: args.parkIgnoreWords,
    keepNames,
  };
  mkdirSync(dirname(args.report), { recursive: true });
  writeFileSync(args.report, toReportMarkdown(meta, result, summary) + '\n', 'utf8');

  const brief = (d) => ({ kakaoPlaceId: d.kakaoPlaceId, name: d.name, category: d.category, file: d.file });
  const reportJson = {
    generatedAt: new Date().toISOString(),
    command,
    inputs,
    statements,
    byCategory: summary.byCategory,
    totals: summary.totals,
    hideReasons: summary.hideReasons,
    points: summary.points,
    curatedTotal: summary.curatedTotal,
    curated: Object.fromEntries(Object.entries(summary.curated).map(([k, list]) => [k, list.map((d) => d.name)])),
    curatedHidden: summary.curatedHidden.map((d) => d.name),
    inactiveReconfirmed: summary.inactiveReconfirmed.map(brief),
    kept: summary.kept.map((d) => ({ ...brief(d), wouldHide: d.keptBy.reason })),
    heritageMatches: result.heritageMatches.map((h) => ({ ...brief(h.place), kind: h.match.item.kind, heritageName: h.match.item.name, relation: h.match.relation, distanceM: h.match.distanceM, rule: h.rule })),
    otherCategoryHeritage: result.otherCategoryHeritage.map((h) => ({ ...brief(h.place), kind: h.match.item.kind, heritageName: h.match.item.name, relation: h.match.relation, distanceM: h.match.distanceM, rule: h.rule })),
    parkMatches: result.parkMatches.map((h) => ({ ...brief(h.place), parkName: h.match.item.name, relation: h.match.relation, distanceM: h.match.distanceM })),
    parkLosers: result.parkLosers.map((h) => ({ ...brief(h.place), parkName: h.match.item.name, wonBy: h.wonBy })),
    notOpen: result.notOpen.map((n) => ({ ...brief(n.place), wouldMatch: n.wouldMatch, kept: n.kept })),
    parkLooseExtra: result.parkLooseExtra.map((h) => ({ ...brief(h.place), parkName: h.match.item.name, relation: h.match.relation, distanceM: h.match.distanceM })),
    unmatched: summary.unmatched,
    demo: {
      files: demo.files,
      missingFiles: demo.missingFiles,
      used: demo.used.map((u) => u.name),
      hidden: demo.hidden.map((u) => ({ name: u.name, files: u.files, reasons: u.places.filter((p) => p.hide).map((p) => p.hide.reason) })),
      kept: demo.kept.map((u) => u.name),
      inactive: demo.inactive.map((u) => u.name),
      duplicated: demo.duplicated.map((u) => u.name),
      rescored: demo.rescored.map((u) => u.name),
    },
    changes: result.decisions
      .filter((d) => d.hide || d.score)
      .map((d) => ({ ...brief(d), hide: d.hide?.reason ?? null, ...(d.hide ? {} : { rewardPoint: finalState(d).rewardPoint, hotType: finalState(d).hotType }) })),
  };
  mkdirSync(dirname(args.reportJson), { recursive: true });
  writeFileSync(args.reportJson, JSON.stringify(reportJson, null, 1) + '\n', 'utf8');

  // 화면 요약
  const t = summary.totals;
  console.log(`장소 ${t.total}곳(${seedCounts.join(', ')}): 원래 비활성 ${t.inactiveBefore}, 이번에 숨김 ${t.hidden}, 남음 ${t.remaining}`);
  console.log(`숨김 사유: ${Object.entries(summary.hideReasons).map(([k, v]) => `${HIDE_REASONS[k]} ${v}`).join(', ')}`);
  for (const [category, row] of Object.entries(summary.byCategory)) {
    console.log(`  ${category}: 전체 ${row.total}, 원래 비활성 ${row.inactiveBefore}, 숨김 ${row.hidden}, 남음 ${row.remaining}`);
  }
  const pointText = Object.entries(summary.points)
    .sort((x, y) => (y[0] === 'default' ? -1 : Number(y[0])) - (x[0] === 'default' ? -1 : Number(x[0])))
    .map(([k, v]) => `${k === 'default' ? '기본(NULL)' : `${k}점`} ${v}`)
    .join(', ');
  console.log(`점수별(남는 장소): ${pointText}`);
  console.log(`뽈뽈 추천(CURATED): ${summary.curatedTotal}곳(기존 ${summary.curated.existing.length}, 국보·사적 ${summary.curated.heritage.length}, 주요 공원 ${summary.curated.park.length})`);
  if (demo.hidden.length) {
    console.log(`경고: 데모 시드가 쓰는데 이번에 숨는 장소 ${demo.hidden.length}곳: ${demo.hidden.map((u) => u.name).join(', ')}`);
    console.log(`  숨김 예외 목록(${serverRelative(args.keep)})에 넣거나 데모 시드를 바꾼다.`);
  } else {
    console.log(`데모 시드 확인(${demo.files.length}개 파일, 이름으로 쓰는 장소 ${demo.used.length}곳): 숨는 곳 없음`);
  }
  if (demo.missingFiles.length) console.log(`  확인하지 못한 데모 시드: ${demo.missingFiles.join(', ')}`);
  console.log(`갱신 SQL(UPDATE ${statements}문, 그중 원래 비활성 재확인 ${summary.inactiveReconfirmed.length}곳): ${args.sqlOut}`);
  if (args.deploySqlOut) console.log(`실서버용 갱신 SQL: ${args.deploySqlOut}`);
  if (result.notOpen.length) {
    console.log(`아직 열지 않은 곳 ${result.notOpen.length}곳(숨김 ${summary.hideReasons['not-open']}곳): ${result.notOpen.map((n) => `${n.place.name}${n.kept ? '(숨김 예외로 남김)' : ''}`).join(', ')}`);
  }
  console.log(`리포트: ${args.report}`);
  console.log(`숫자와 목록(JSON): ${args.reportJson}`);
}

try {
  main();
} catch (e) {
  console.error(e.message);
  process.exit(1);
}
