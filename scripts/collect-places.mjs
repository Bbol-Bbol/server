#!/usr/bin/env node
// 카카오 로컬 API로 한 지역(기본: 서울 종로구)의 장소를 한 번 수집한다(Gray Area A2). 사용법은 scripts/README.md.
import { existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { dirname, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  DEFAULT_CAPS, DEFAULT_REGION, EXCLUDED_KAKAO_CATEGORY_PARTS, EXCLUDED_PARK_NAME_PARTS, FIX_COLUMNS, FIX_OK_METERS,
  HERITAGE_ANNEX_SUFFIXES, HERITAGE_MARKER_SUFFIXES, NEAR_SEED_METERS, removeNearSeed, seedRowToPlace,
  FIX_SEARCH_RADIUS_M, FRANCHISE_BASES, FRANCHISE_POLICIES, QUERIES, REGIONS, SELECT_BASE_DEG, SELECT_PAGE_SIZE,
  addDecisionIds, applyFixToSeed, buildFixResult, buildGrid, buildSelectPlan, collectPlaces, collectSelected,
  defaultFileNames, estimateSelectCalls, fixDecisionList, fixHeaderLines, fixSearchParams, fixSummary, getRegion,
  newSelectState, outsideKeysByOutline, parseCaps, parseSeedInserts, rectParam, removeOverlaps, replaceFixHeader,
  resolveFixDecisions, sampleTargets, seedPlaceKeys, selectDefaults, selectPerCell, splitCell, summarizeSelection, toSql,
} from './lib/collect-lib.mjs';
import { SEOUL_OUTLINE } from './lib/seoul-outline.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const OUT_DIR = resolve(here, 'out');
const SERVER_ROOT = resolve(here, '..');
const SEED_DIR = resolve(here, '..', 'src', 'main', 'resources', 'db', 'seed-local');
const V900_PATH = resolve(SEED_DIR, 'V900__seed_places.sql');
const V902_PATH = resolve(SEED_DIR, 'V902__seed_places_dongjak.sql');
const FIX_PATH = resolve(OUT_DIR, 'jongno-fix.json');
/** 종로 보정 결정 파일(커밋한다). --apply-fix가 V900에 반영하고, 서울 --sql이 채택한 id를 겹침 빼기에 쓴다. */
const DECISIONS_PATH = resolve(here, 'jongno-fix-decisions.json');
/** 종로 보정에서 서울 수집 후보를 쓰는 결정(source places-seoul)이 찾는 파일. */
const SEOUL_JSON_PATH = resolve(OUT_DIR, 'places-seoul.json');

/** --dry-run에서 "지역 밖 칸"을 추정할 때 쓰는 대략적인 경계 다각형. 없는 지역은 추정하지 않는다. */
const REGION_OUTLINES = { seoul: SEOUL_OUTLINE };

const API = 'https://dapi.kakao.com/v2/local/search';
const PAGE_SIZE = 15;      // 카카오 최대
const MAX_PAGES = 3;       // 15 x 3 = 45
const CAP = 45;            // 질의당 최대 노출 개수
const CELL_DEG = 0.01;     // 초기 셀(약 1km)
const MIN_CELL_DEG = 0.0005; // 이보다 작게는 더 쪼개지 않는다
const DELAY_MS = 150;
const MAX_RETRY = 5;

function usage() {
  const regions = Object.entries(REGIONS)
    .map(([name, r]) => `${name}(${r.label}${name === DEFAULT_REGION ? ', 기본' : ''}${r.select ? ', 고르기 모드 기본' : ''})`)
    .join(', ');
  return [
    '사용법: node scripts/collect-places.mjs [--region <지역>] [--select | --no-select] [--dry-run] [--out <json>]',
    '        node scripts/collect-places.mjs [--region <지역>] --sql [--in <json>] [--sql-out <sql>]',
    '            [--franchise <keep|cap1|exclude>] [--franchise-basis <list|category>] [--caps CAFE=3,PARK=2] [--report <json>]',
    '        node scripts/collect-places.mjs --fix-sample [--dry-run] [--out <json>]',
    '        node scripts/collect-places.mjs --apply-fix [--dry-run] [--decisions <json>] [--in <jongno-fix.json>]',
    `  --region <지역>  수집 지역: ${regions}`,
    '  --dry-run        네트워크 호출 없이 계획(고르기 모드는 호출 수와 예상 시간)만 출력',
    '  --select         고르기 모드: 칸·질의마다 첫 쪽(15개)만 받고, --sql에서 1km 칸마다 분류별 상한으로 고른다',
    '  --no-select      고르기 모드를 끈다(셀을 쪼개 가며 끝까지 받는 기존 방식)',
    '  --sql            수집한 JSON을 검토용 SQL로 변환(네트워크 호출 없음). 고르기 모드면 고르기와 겹침 빼기도 한다',
    '  --franchise      (고르기 --sql) 프랜차이즈 카페: keep 그대로, cap1 1km 칸마다 1곳(기본), exclude 모두 뺌(서울 기본)',
    '  --franchise-basis (고르기 --sql) 프랜차이즈 기준: list 브랜드 목록만(기본), category 카카오 분류 끝 마디의 브랜드 후보 포함(서울 기본)',
    `  --caps           (고르기 --sql) 1km 칸 상한 덮어쓰기. 기본 ${capsText(DEFAULT_CAPS)}`,
    '  --report <json>  (고르기 --sql) 분포 보고 파일(기본 scripts/out/places-<지역>-report.json)',
    '  --fix-sample     종로 보정: V900 샘플 장소마다 카카오 키워드 검색 1회, 결과를 scripts/out/jongno-fix.json에 남긴다(V900은 고치지 않음)',
    '  --apply-fix      종로 보정 반영(네트워크 호출 없음): scripts/jongno-fix-decisions.json대로 V900 행의 ' + FIX_COLUMNS.join(', ') + '만 바꾼다',
    '                   값은 scripts/out/jongno-fix.json(--in)과, 서울 후보를 쓰는 결정이 있으면 scripts/out/places-seoul.json에서 찾는다',
    '  --decisions <json> (--apply-fix, 고르기 --sql) 종로 보정 결정 파일(기본 scripts/jongno-fix-decisions.json). --sql은 채택한 id를 겹침 빼기에 쓴다',
    '기본 파일: scripts/out/places-<지역>.json, scripts/out/places-<지역>.sql (--out, --in, --sql-out으로 바꿀 수 있음)',
  ].join('\n');
}

function capsText(caps) {
  return Object.entries(caps).map(([k, v]) => `${k} ${v}`).join(', ');
}

/** 잘못된 명령줄 인자: 안내를 출력하고 종료 코드 2로 끝낸다. */
function usageError(message) {
  console.error(message);
  process.exit(2);
}

/** 안내 문구에 넣는 실행 명령. 기본 지역이면 --region을 생략한다. */
function commandFor(regionName, rest = '') {
  const region = regionName === DEFAULT_REGION ? '' : ` --region ${regionName}`;
  return `node scripts/collect-places.mjs${region}${rest}`;
}

function parseArgs(argv) {
  const a = {
    dryRun: false, sqlOnly: false, fixSample: false, applyFix: false, select: null, region: DEFAULT_REGION, in: null, out: null,
    sqlOut: null, report: null, decisions: DECISIONS_PATH, franchise: null, franchiseBasis: null, caps: { ...DEFAULT_CAPS },
  };
  // 값을 받는 옵션의 값을 읽는다. 값이 없으면 사용법 오류.
  const valueAt = (i, option) => {
    if (i >= argv.length) usageError(`${option} 옵션에는 값이 필요합니다.`);
    return argv[i];
  };
  let outGiven = false;
  let inGiven = false;
  let sqlOutGiven = false;
  for (let i = 0; i < argv.length; i++) {
    const v = argv[i];
    if (v === '--dry-run') a.dryRun = true;
    else if (v === '--sql') a.sqlOnly = true;
    else if (v === '--fix-sample') a.fixSample = true;
    else if (v === '--apply-fix') a.applyFix = true;
    else if (v === '--decisions') a.decisions = resolve(valueAt(++i, v));
    else if (v === '--select') a.select = true;
    else if (v === '--no-select') a.select = false;
    else if (v === '--region') a.region = valueAt(++i, v);
    else if (v === '--in') {
      a.in = resolve(valueAt(++i, v));
      inGiven = true;
    }
    else if (v === '--out') {
      a.out = resolve(valueAt(++i, v));
      outGiven = true;
    } else if (v === '--sql-out') {
      a.sqlOut = resolve(valueAt(++i, v));
      sqlOutGiven = true;
    }
    else if (v === '--report') a.report = resolve(valueAt(++i, v));
    else if (v === '--franchise') {
      a.franchise = valueAt(++i, v);
      if (!FRANCHISE_POLICIES.includes(a.franchise)) usageError(`--franchise 값은 ${FRANCHISE_POLICIES.join(', ')} 중 하나입니다: ${a.franchise}`);
    } else if (v === '--franchise-basis') {
      a.franchiseBasis = valueAt(++i, v);
      if (!FRANCHISE_BASES.includes(a.franchiseBasis)) usageError(`--franchise-basis 값은 ${FRANCHISE_BASES.join(', ')} 중 하나입니다: ${a.franchiseBasis}`);
    } else if (v === '--caps') {
      try {
        a.caps = parseCaps(valueAt(++i, v));
      } catch (e) {
        usageError(e.message);
      }
    } else if (v === '-h' || v === '--help') {
      console.log(usage());
      process.exit(0);
    } else {
      usageError(`알 수 없는 옵션: ${v}`);
    }
  }
  if ([a.fixSample, a.applyFix, a.sqlOnly].filter(Boolean).length > 1) usageError('--fix-sample, --apply-fix, --sql은 함께 쓸 수 없습니다.');
  // 경로를 직접 주지 않은 옵션은 지역별 기본 파일을 쓴다. --region이 어디에 오든 같도록 인자를 모두 읽은 뒤에 정한다.
  let names;
  try {
    names = defaultFileNames(a.region);
  } catch (e) {
    usageError(e.message); // 모르는 지역
  }
  a.selectGiven = a.select !== null; // --sql은 이것이 없으면 입력 JSON이 고르기 모드로 수집됐는지로 정한다
  a.select ??= getRegion(a.region).select === true;
  // 프랜차이즈 방침과 기준은 지역 기본값(서울: exclude, category)을 쓰고, 옵션을 주면 그것을 쓴다
  a.selectDefaults = selectDefaults(a.region);
  a.franchise ??= a.selectDefaults.franchise;
  a.franchiseBasis ??= a.selectDefaults.franchiseBasis;
  a.sqlOutGiven = sqlOutGiven;
  if (a.applyFix && !inGiven) a.in = FIX_PATH;
  a.in ??= resolve(OUT_DIR, names.json);
  if (a.fixSample && !outGiven) a.out = FIX_PATH;
  a.out ??= resolve(OUT_DIR, names.json);
  a.sqlOut ??= resolve(OUT_DIR, names.sql);
  a.report ??= resolve(OUT_DIR, `places-${a.region}-report.json`);
  return a;
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function kakaoGet(key, path, params) {
  const url = `${API}/${path}?${new URLSearchParams(params)}`;
  for (let attempt = 0; ; attempt++) {
    await sleep(DELAY_MS);
    let res;
    try {
      res = await fetch(url, { headers: { Authorization: `KakaoAK ${key}` } });
    } catch (e) {
      if (attempt >= MAX_RETRY) throw e;
      await sleep(500 * 2 ** attempt);
      continue;
    }
    if (res.ok) return res.json();
    if ((res.status === 429 || res.status >= 500) && attempt < MAX_RETRY) {
      await sleep(1000 * 2 ** attempt);
      continue;
    }
    // 키 값은 출력하지 않는다.
    throw new Error(`카카오 API 오류 HTTP ${res.status} (${path})`);
  }
}

function searchPath(query) {
  return query.type === 'category' ? 'category.json' : 'keyword.json';
}

function baseParams(query, cell) {
  const p = { rect: rectParam(cell), size: String(PAGE_SIZE) };
  if (query.type === 'category') p.category_group_code = query.code;
  else p.query = query.query;
  return p;
}

/** 한 셀을 질의한다. 결과가 45개 상한에 걸리면 4등분해 재귀한다. [{doc, query}]를 돌려준다. */
async function searchCell(key, query, cell, stats) {
  const path = searchPath(query);
  const first = await kakaoGet(key, path, { ...baseParams(query, cell), page: '1' });
  stats.calls++;
  const total = first.meta?.total_count ?? 0;
  const size = cell.maxX - cell.minX;
  if (total > CAP && size / 2 >= MIN_CELL_DEG) {
    stats.splits++;
    const out = [];
    for (const sub of splitCell(cell)) out.push(...(await searchCell(key, query, sub, stats)));
    return out;
  }
  if (total > CAP) stats.capped++; // 더 쪼갤 수 없는 셀: 일부 누락 가능
  const docs = [...(first.documents ?? [])];
  let end = first.meta?.is_end ?? true;
  for (let page = 2; !end && page <= MAX_PAGES; page++) {
    const r = await kakaoGet(key, path, { ...baseParams(query, cell), page: String(page) });
    stats.calls++;
    docs.push(...(r.documents ?? []));
    end = r.meta?.is_end ?? true;
  }
  return docs.map((doc) => ({ doc, query }));
}

async function collect(key, regionName) {
  const region = getRegion(regionName);
  const cells = buildGrid(region.bounds, CELL_DEG);
  console.log(`수집 시작: ${regionName} (${region.label}), 초기 셀 ${cells.length}개 x 질의 ${QUERIES.length}개`);
  const stats = { calls: 0, splits: 0, capped: 0 };
  const pairs = [];
  for (const query of QUERIES) {
    const label = query.type === 'category' ? query.code : query.query;
    for (const cell of cells) pairs.push(...(await searchCell(key, query, cell, stats)));
    console.log(`질의 완료: ${label} (누적 원본 ${pairs.length}건, API 호출 ${stats.calls}회)`);
  }
  return { places: collectPlaces(pairs, regionName), stats };
}

/** 고르기 모드 진행 파일: 출력 JSON 옆에 둔다(places-seoul.json -> places-seoul.progress.json). */
function progressPath(outPath) {
  return outPath.replace(/\.json$/i, '') + '.progress.json';
}

/** 파일을 임시 파일에 먼저 쓰고 이름을 바꿔, 쓰는 도중에 끊겨도 이전 내용이 남게 한다. */
function writeAtomic(path, text) {
  mkdirSync(dirname(path), { recursive: true });
  const tmp = `${path}.tmp`;
  writeFileSync(tmp, text, 'utf8');
  renameSync(tmp, path);
}

/** 진행 파일을 읽는다. 없으면 새 상태. 다른 지역이나 다른 사각형으로 만든 파일이면 섞이지 않게 멈춘다. */
function loadProgress(path, regionName, bounds) {
  if (!existsSync(path)) return newSelectState(regionName, bounds);
  const state = JSON.parse(readFileSync(path, 'utf8'));
  if (state.region !== regionName || JSON.stringify(state.bounds) !== JSON.stringify(bounds)) {
    throw new Error(`진행 파일 ${path}은(는) 다른 지역이나 다른 사각형으로 만든 것입니다. 처음부터 다시 받으려면 그 파일을 지우세요.`);
  }
  return state;
}

/** 고르기 모드 수집: 첫 쪽만, 받는 즉시 거르기, 지역 밖 칸 건너뛰기, 중간 저장과 이어 받기. */
async function collectSelectMode(key, regionName, outPath) {
  const region = getRegion(regionName);
  const path = progressPath(outPath);
  const state = loadProgress(path, regionName, region.bounds);
  const plan = buildSelectPlan(region.bounds);
  const est = estimateSelectCalls(plan);
  if (state.done.length > 0) {
    console.log(`이어 받기: ${path} (끝난 질의·칸 ${state.done.length}개, 지금까지 호출 ${state.stats.calls}회, 후보 ${state.places.length}건)`);
  }
  console.log(`수집 시작(고르기 모드): ${regionName} (${region.label}), 질의·칸 최대 ${est.maxCalls}개, 첫 쪽(${SELECT_PAGE_SIZE}개)만`);
  const search = (query, rect) =>
    kakaoGet(key, searchPath(query), { ...baseParams(query, rect), size: String(SELECT_PAGE_SIZE), page: '1' });
  return collectSelected({
    regionName,
    search,
    state,
    checkpoint: (s) => writeAtomic(path, JSON.stringify(s)),
    log: (line) => console.log(line),
  });
}

function writeJson(path, district, places, stats) {
  mkdirSync(dirname(path), { recursive: true });
  const body = { collectedAt: new Date().toISOString(), district, stats, places };
  writeFileSync(path, JSON.stringify(body, null, 2) + '\n', 'utf8');
}

/** --sql의 입력 JSON을 읽는다. 파일이 없으면 지역별 파일 이름 때문인 경우가 많아 원인을 풀어서 알린다. */
function readCollected(path, regionName) {
  let text;
  try {
    text = readFileSync(path, 'utf8');
  } catch (e) {
    if (e.code !== 'ENOENT') throw e;
    throw new Error(
      `입력 파일이 없습니다: ${path}\n` +
        `먼저 수집을 실행하거나(${commandFor(regionName)}) --in으로 파일을 지정하세요. 다른 지역을 수집했다면 --region으로 그 지역을 지정하세요.`,
    );
  }
  return JSON.parse(text);
}

function readSeedRows(path) {
  return parseSeedInserts(readFileSync(path, 'utf8'));
}

/** 오늘 날짜(Asia/Seoul, YYYY-MM-DD). */
function seoulDate() {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(new Date());
}

function minutes(calls) {
  return ((calls * DELAY_MS) / 60000).toFixed(1);
}

function queryText(q) {
  return q.type === 'category' ? `카테고리 ${q.code}` : `키워드 "${q.query}"`;
}

function printTop(title, counts, limit = 15) {
  const entries = Object.entries(counts);
  const shown = entries.slice(0, limit).map(([k, v]) => `${k} ${v}`).join(', ');
  console.log(`${title}: ${shown || '(없음)'}${entries.length > limit ? ` 외 ${entries.length - limit}종` : ''}`);
}

/** 서버 폴더 기준 상대 경로(슬래시). 생성 명령을 주석에 적을 때 쓴다. */
function serverRelative(path) {
  return relative(SERVER_ROOT, path).split(sep).join('/');
}

/** ISO 시각 -> 한국 시간 "YYYY-MM-DD HH:mm". 없거나 틀리면 '알 수 없음'. */
function seoulDateTime(iso) {
  const d = new Date(iso ?? '');
  if (Number.isNaN(d.getTime())) return '알 수 없음';
  return new Intl.DateTimeFormat('sv-SE', {
    timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  }).format(d);
}

/** 결정 파일을 읽는다. 없으면 null(서울 --sql은 V900만으로 겹침을 뺀다). */
function readDecisions(path) {
  if (!existsSync(path)) return null;
  return JSON.parse(readFileSync(path, 'utf8'));
}

/** 고르기 모드 --sql: 겹침 빼기 -> 칸별 상한 고르기 -> SQL과 보고 파일. */
function sqlSelectMode(args, region, data) {
  const seedRows = [...readSeedRows(V900_PATH), ...readSeedRows(V902_PATH)];
  const keys = seedPlaceKeys(seedRows);
  const decisions = readDecisions(args.decisions);
  if (decisions) addDecisionIds(keys, decisions);
  const overlap = removeOverlaps(data.places, keys);
  // 같은 장소의 별칭이나 건물 안 시설(경복공원, 국립민속박물관 어린이박물관 등)도 뺀다. V900은 보정 뒤 좌표이고 SAMPLE 시드는 기준에서 빠진다
  const near = removeNearSeed(overlap.places, seedRows.map(seedRowToPlace));
  const sel = selectPerCell(near.places, args.caps, {
    bounds: region.bounds, franchise: args.franchise, franchiseBasis: args.franchiseBasis,
    // 유적 이름 규칙 1번의 비교 대상: 기존 시드 이름과, 겹침 빼기 전 모든 유적 후보 이름(빼진 후보 이름도 궁 이름이면 쓴다)
    heritageBaseNames: [...keys.names, ...data.places.filter((p) => p.category === 'HERITAGE').map((p) => p.name)],
  });
  const defaults = args.selectDefaults;
  const command = [
    commandFor(args.region, ' --sql'),
    args.franchise !== defaults.franchise ? ` --franchise ${args.franchise}` : '',
    args.franchiseBasis !== defaults.franchiseBasis ? ` --franchise-basis ${args.franchiseBasis}` : '',
    capsText(args.caps) !== capsText(DEFAULT_CAPS) ? ` --caps ${Object.entries(args.caps).map(([k, v]) => `${k}=${v}`).join(',')}` : '',
    args.sqlOutGiven ? ` --sql-out ${serverRelative(args.sqlOut)}` : '',
  ].join('');
  const calls = data.stats?.calls;
  const header = [
    `생성: ${command} (${seoulDate()})`,
    `입력: 카카오 로컬 API 수집 ${seoulDateTime(data.collectedAt)}(한국 시간)${Number.isFinite(calls) ? `, 호출 ${calls}회` : ''}, 후보 ${data.places.length}곳`,
    'local 프로파일 전용 시드(db/seed-local)다. test 프로파일과 운영 DB에는 Flyway로 들어가지 않는다.',
    `지역: ${region.label}${region.exclude?.length ? `(${region.exclude.join(', ')} 제외)` : ''}, 1km 칸(${SELECT_BASE_DEG}도) 상한: ${capsText(args.caps)}`,
    `프랜차이즈 카페: ${args.franchise} (기준 ${args.franchiseBasis}), 카카오 분류 제외: ${EXCLUDED_KAKAO_CATEGORY_PARTS.join(', ')}(마디에 들어 있으면), 공원 이름 제외: ${EXCLUDED_PARK_NAME_PARTS.join(', ')}`,
    `유적 이름 제외: 기존 시드나 다른 유적 이름 + 공백으로 시작(궁 안 건물), ${HERITAGE_ANNEX_SUFFIXES.join('·')}로 끝남(부속 건물), ${HERITAGE_MARKER_SUFFIXES.join('·')}로 끝남(표지석, '유적지'로 끝나면 남김)`,
    `기존 시드와 겹침 빼기: V900, V902의 kakao_place_id와 이름${decisions ? `, ${serverRelative(args.decisions)}의 채택 id` : ''}, 그 장소들과 도로명 주소가 같거나 ${NEAR_SEED_METERS}m 이내인 장소(SAMPLE id인 대략 좌표 시드는 위치 기준에서 뺌)`,
    '이 파일은 생성 결과다. 손으로 고치지 말고 옵션을 바꿔 다시 만든다.',
  ];
  mkdirSync(dirname(args.sqlOut), { recursive: true });
  writeFileSync(args.sqlOut, toSql(sel.places, { header }), 'utf8');

  const summary = summarizeSelection({ candidates: data.places, selected: sel.places });
  const report = {
    generatedAt: new Date().toISOString(),
    command,
    input: args.in,
    collectedAt: data.collectedAt ?? null,
    caps: args.caps,
    franchise: args.franchise,
    franchiseBasis: args.franchiseBasis,
    excludedCategoryParts: EXCLUDED_KAKAO_CATEGORY_PARTS,
    decisionsUsed: decisions !== null,
    dropped: { overlapId: overlap.dropped.id, overlapName: overlap.dropped.name, nearSeed: near.dropped, ...sel.dropped },
    droppedByCategoryPart: sel.droppedByCategoryPart,
    heritageDropped: sel.heritageDropped,
    overlapRemoved: overlap.removed,
    nearSeedRemoved: near.removed,
    ...summary,
  };
  writeAtomic(args.report, JSON.stringify(report, null, 2) + '\n');

  console.log(`SQL 시드 ${sel.places.length}건을 ${args.sqlOut}에 썼습니다(후보 ${data.places.length}건). 검토 후 사용하세요.`);
  console.log(`상한: ${capsText(args.caps)} / 프랜차이즈 카페: ${args.franchise}(기준 ${args.franchiseBasis})`);
  console.log(
    `빠진 개수: 겹침 id ${overlap.dropped.id}, 겹침 이름 ${overlap.dropped.name}, 기존 시드 위치(도로명 같음·${NEAR_SEED_METERS}m 이내) ${near.dropped}, 카카오 분류 ${sel.dropped.category}, 유적 이름 ${sel.dropped.heritageName}, ` +
      `공원 이름 ${sel.dropped.parkName}, 프랜차이즈 ${sel.dropped.franchise}, 상한 ${sel.dropped.cap}` +
      (decisions ? '' : ` (결정 파일 ${args.decisions} 없음: V900에 반영되지 않은 보정 id는 빼지 않음)`),
  );
  printTop('카카오 분류로 뺀 것', sel.droppedByCategoryPart);
  const heritageByRule = {};
  for (const h of sel.heritageDropped) heritageByRule[h.rule] = (heritageByRule[h.rule] ?? 0) + 1;
  printTop('유적 이름으로 뺀 것(prefix 다른 이름으로 시작, annex 부속 건물, marker 표지석)', heritageByRule);
  printTop('분류별', summary.byCategory, 20);
  printTop('구별', summary.byDistrict, 30);
  printTop('프랜차이즈(목록) 카페 후보', summary.franchise.listBrands);
  printTop('브랜드 후보(카카오 분류 끝 마디)', summary.franchise.categoryCandidates);
  printTop('카페 분류 끝 마디', summary.cafeCategorySegments);
  console.log(`분포 보고: ${args.report}`);
}

/** 종로 보정 반영(--apply-fix): 결정 파일대로 V900의 FIX_COLUMNS만 바꾼다. --dry-run이면 쓰지 않고 바뀔 내용만 출력한다. */
function applyFix(args) {
  const decisionFile = JSON.parse(readFileSync(args.decisions, 'utf8'));
  const list = fixDecisionList(decisionFile);
  if (!existsSync(args.in)) {
    throw new Error(`종로 보정 결과가 없습니다: ${args.in}. 먼저 node scripts/collect-places.mjs --fix-sample을 실행하거나 --in으로 지정하세요.`);
  }
  const fixResults = JSON.parse(readFileSync(args.in, 'utf8'));
  const needSeoul = list.some((d) => d.action === 'replace' && d.source === 'places-seoul');
  const seoulPlaces = needSeoul ? readCollected(SEOUL_JSON_PATH, 'seoul').places : null;
  const resolved = resolveFixDecisions(decisionFile, fixResults, seoulPlaces);
  const before = readFileSync(V900_PATH, 'utf8');
  const applied = applyFixToSeed(before, resolved);
  const command = `node scripts/collect-places.mjs --apply-fix${args.decisions !== DECISIONS_PATH ? ` --decisions ${serverRelative(args.decisions)}` : ''}`;
  const lines = fixHeaderLines({
    collectedDate: decisionFile.collectedDate ?? '날짜 모름',
    command,
    decisionsPath: serverRelative(args.decisions),
    changed: applied.changed,
    kept: applied.kept,
  });
  const after = replaceFixHeader(applied.sql, lines);

  console.log(`${args.dryRun ? '[dry-run] ' : ''}종로 보정 반영: 결정 ${list.length}개(바꿈 ${applied.changed.length}, 그대로 ${applied.kept.length}), 바꾸는 열 ${FIX_COLUMNS.join(', ')}`);
  console.log('SAMPLE id | V900 이름 | 값 출처 | 카카오 id | 옮겨진 거리(m) | 주소');
  for (const c of applied.changed) {
    const note = c.alreadyApplied ? ' (이미 반영됨)' : '';
    console.log(`${c.sampleId} | ${c.name} | ${c.source} | ${c.before.kakao_place_id} -> ${c.after.kakao_place_id}${note} | ${c.movedM} | ${c.after.address}`);
  }
  for (const k of applied.kept) console.log(`${k.sampleId} | ${k.name} | 그대로(SAMPLE) | - | - | -`);
  if (applied.undecided.length > 0) {
    console.log(`결정 파일에 없는 샘플 행(그대로 둠): ${applied.undecided.map((u) => `${u.sampleId} ${u.name}`).join(', ')}`);
  }
  if (args.dryRun) {
    console.log(`[dry-run] ${V900_PATH}은(는) 고치지 않았습니다.`);
    return;
  }
  if (after === before) {
    console.log(`바뀐 것이 없습니다(이미 반영됨): ${V900_PATH}`);
    return;
  }
  writeFileSync(V900_PATH, after, 'utf8');
  console.log(`썼습니다: ${V900_PATH}. git diff로 확인하세요(바꾼 열 밖의 값과 행 순서는 그대로인지 스크립트가 확인했다).`);
}

function printSelectDryRun(args, region) {
  const plan = buildSelectPlan(region.bounds);
  const outline = REGION_OUTLINES[args.region];
  const outside = outline ? outsideKeysByOutline(plan, outline) : new Set();
  const est = estimateSelectCalls(plan, (k) => outside.has(k));
  const sizes = [...new Set(plan.map((t) => t.cellDeg))].sort((a, b) => a - b);
  const exclude = region.exclude?.length ? `, "${region.exclude.join('", "')}"로 시작하면 뺍니다` : '';
  console.log('[dry-run] 네트워크 호출 없음');
  console.log(`지역: ${args.region} (${region.label}), 주소가 "${region.prefix}"로 시작하는 장소만 남깁니다${exclude}`);
  console.log(`사각형: 경도 ${region.bounds.minX}~${region.bounds.maxX}, 위도 ${region.bounds.minY}~${region.bounds.maxY}`);
  console.log(`방식: 고르기 모드(칸·질의마다 첫 쪽 ${SELECT_PAGE_SIZE}개만, 칸 쪼개기와 2~3쪽 없음)`);
  for (const deg of sizes) {
    const n = plan.find((t) => t.cellDeg === deg).cells.length;
    console.log(`  ${deg}도 칸(약 ${Math.round(deg * 100)}km): ${n}개`);
  }
  console.log('질의별 칸 크기와 호출 수(최대 / 지역 밖 건너뛰기 후 예상):');
  plan.forEach((t, i) => {
    const q = est.perQuery[i];
    console.log(` - ${queryText(t.query)} -> ${t.query.category}: ${t.cellDeg}도 칸 ${q.cells}개, 최대 ${q.maxCalls}회 / 예상 ${q.expectedCalls}회${t.probe ? ' (지역 밖 판정용, 모든 칸)' : ''}`);
  });
  if (outline) {
    const coarse = plan.find((t) => t.cellDeg !== SELECT_BASE_DEG);
    const coarseOutside = coarse ? coarse.cells.filter((c) => c.baseKeys.every((k) => outside.has(k))).length : 0;
    console.log(
      `경계 다각형(대략값, scripts/lib/seoul-outline.mjs)으로 추정: 1km 칸 ${est.baseCells}개 중 중심이 지역 밖 ${est.outsideBaseCells}개` +
        (coarse ? `, ${coarse.cellDeg}도 칸 ${coarse.cells.length}개 중 전부 지역 밖 ${coarseOutside}개` : ''),
    );
  } else {
    console.log('이 지역은 경계 다각형이 없어 지역 밖 건너뛰기를 추정하지 않습니다(예상 = 최대).');
  }
  console.log(`최대 호출 수(건너뛰기 전): ${est.maxCalls}회, 약 ${minutes(est.maxCalls)}분(${DELAY_MS}ms 간격)`);
  console.log(`예상 호출 수(지역 밖 건너뛰기 후): ${est.expectedCalls}회, 약 ${minutes(est.expectedCalls)}분(${DELAY_MS}ms 간격)`);
  console.log('(시간은 호출 사이 대기만 계산했다. 실제로는 응답 시간만큼 더 걸린다)');
  console.log('(실제 건너뛰기는 칸마다 카페 첫 쪽 결과의 주소로 판정한다. 카페가 하나도 없는 지역 밖 칸(산 등)은 건너뛰지 않으므로 실제 호출은 예상보다 늘 수 있다)');
  console.log(`종로 보정(--fix-sample)은 따로 ${sampleTargets(readSeedRows(V900_PATH)).length}회다. 중간 저장(이어 받기): ${progressPath(args.out)}`);
  console.log(`출력: ${args.out}`);
}

function printFixTargets(targets) {
  console.log('번호 | 샘플 ID | 이름 | 검색어 | 위도, 경도');
  for (const t of targets) console.log(`${String(t.no).padStart(2)} | ${t.sampleId} | ${t.name} | ${t.query} | ${t.old.lat}, ${t.old.lng}`);
}

function printFixResults(results) {
  console.log('번호 | 샘플 ID | 이름 | 고른 카카오 장소 (id) | 거리(m) | 상태');
  for (const r of results) {
    const picked = r.picked ? `${r.picked.name} (${r.picked.kakaoPlaceId})` : '-';
    const status = [r.status, ...r.flags].join(', ');
    console.log(`${String(r.no).padStart(2)} | ${r.sampleId} | ${r.name} | ${picked} | ${r.distanceM ?? '-'} | ${status}`);
  }
  const c = fixSummary(results);
  console.log(`ok ${c.ok}, far ${c.far}, none ${c.none} (이름 다름 ${c.nameMismatch}, 종로구 밖 ${c.notJongno})`);
}

async function fixSample(args) {
  const targets = sampleTargets(readSeedRows(V900_PATH));
  if (args.dryRun) {
    console.log('[dry-run] 네트워크 호출 없음');
    console.log(`종로 보정: ${V900_PATH}의 샘플 ${targets.length}곳마다 카카오 키워드 검색 1회(호출 ${targets.length}회, 약 ${((targets.length * DELAY_MS) / 1000).toFixed(1)}초)`);
    console.log(`검색: query=이름(괄호 부분 뺌), x·y=지금 좌표, radius=${FIX_SEARCH_RADIUS_M}m, 정확도순 첫 결과를 고름`);
    console.log(`판정: ${FIX_OK_METERS}m 이내 ok, 넘으면 far, 결과 없으면 none. V900 파일은 고치지 않는다`);
    printFixTargets(targets);
    console.log(`출력: ${args.out}`);
    return;
  }
  if (existsSync(args.out)) {
    // 보정 결과는 --apply-fix가 다시 읽는 원본이다(V900 반영 뒤 다시 돌리면 남은 샘플만 찾아 반영한 장소의 값이 사라진다)
    throw new Error(`보정 결과 파일이 이미 있습니다: ${args.out}. 덮어쓰지 않습니다. 다시 받으려면 그 파일을 옮기거나 --out으로 다른 파일을 지정하세요.`);
  }
  const key = requireKey('node scripts/collect-places.mjs --fix-sample');
  console.log(`종로 보정 시작: 샘플 ${targets.length}곳, 호출 ${targets.length}회`);
  const results = [];
  for (const t of targets) {
    const res = await kakaoGet(key, 'keyword.json', fixSearchParams(t));
    results.push(buildFixResult(t, res.documents ?? []));
  }
  mkdirSync(dirname(args.out), { recursive: true });
  writeFileSync(args.out, JSON.stringify(results, null, 2) + '\n', 'utf8');
  printFixResults(results);
  console.log(`결과: ${args.out} (V900 반영은 결과를 검토하고 승인한 뒤에 한다)`);
}

/** 환경변수의 카카오 키. 없으면 셸별 안내(종로 보정 포함)를 출력하고 종료 코드 1로 끝낸다. 키 값은 출력하지 않는다. */
function requireKey(command) {
  const key = process.env.KAKAO_REST_API_KEY;
  if (key) return key;
  console.error('환경변수 KAKAO_REST_API_KEY가 없습니다. 카카오 디벨로퍼스의 REST API 키를 환경변수로 설정한 뒤 다시 실행하세요.');
  console.error('네이티브 앱 키나 JavaScript 키가 아니라 REST API 키입니다. 키를 파일이나 코드에 적지 마세요.');
  console.error(`bash, Git Bash: KAKAO_REST_API_KEY=... ${command}`);
  console.error(`PowerShell: $env:KAKAO_REST_API_KEY = "..."; ${command}`);
  console.error(`cmd(명령 프롬프트): set "KAKAO_REST_API_KEY=..." && ${command}`);
  if (!command.includes('--fix-sample')) {
    console.error('종로 샘플 보정(V900 33곳, 호출 33회)도 같은 방법으로 실행합니다: PowerShell: $env:KAKAO_REST_API_KEY = "..."; node scripts/collect-places.mjs --fix-sample');
  }
  process.exit(1);
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const region = getRegion(args.region);

  if (args.fixSample) {
    await fixSample(args);
    return;
  }

  if (args.applyFix) {
    applyFix(args);
    return;
  }

  if (args.sqlOnly) {
    const data = readCollected(args.in, args.region);
    const select = args.selectGiven ? args.select : args.select || data.stats?.mode === 'select';
    if (select) {
      sqlSelectMode(args, region, data);
      return;
    }
    mkdirSync(dirname(args.sqlOut), { recursive: true });
    writeFileSync(args.sqlOut, toSql(data.places), 'utf8');
    console.log(`SQL 시드 ${data.places.length}건을 ${args.sqlOut}에 썼습니다. 검토 후 사용하세요.`);
    return;
  }

  if (args.dryRun) {
    if (args.select) {
      printSelectDryRun(args, region);
      return;
    }
    const { bounds } = region;
    const cells = buildGrid(bounds, CELL_DEG);
    console.log('[dry-run] 네트워크 호출 없음');
    console.log(`지역: ${args.region} (${region.label}), 주소가 "${region.prefix}"로 시작하는 장소만 남깁니다`);
    console.log(`사각형: 경도 ${bounds.minX}~${bounds.maxX}, 위도 ${bounds.minY}~${bounds.maxY}`);
    console.log(`초기 셀 ${cells.length}개 x 질의 ${QUERIES.length}개 = 최소 ${cells.length * QUERIES.length}회 첫 페이지 호출`);
    console.log(`(45개 상한에 걸린 셀은 4등분되어 호출이 늘어납니다, 최소 셀 ${MIN_CELL_DEG}도)`);
    QUERIES.forEach((q) => console.log(` - ${queryText(q)} -> ${q.category}`));
    console.log(`출력: ${args.out}`);
    return;
  }

  const key = requireKey(commandFor(args.region, args.select === (region.select === true) ? '' : args.select ? ' --select' : ' --no-select'));

  if (args.select) {
    const { places, stats } = await collectSelectMode(key, args.region, args.out);
    writeJson(args.out, region.label, places, stats);
    console.log(`수집 완료(고르기 모드): ${region.label} 후보 ${places.length}건 -> ${args.out}`);
    console.log(`호출 ${stats.calls}회, 지역 밖 1km 칸 ${stats.outsideBaseCells}개, 건너뛴 질의·칸 ${stats.skippedQueryCells}개`);
    console.log(`진행 파일 ${progressPath(args.out)}은 남겨 둔다(다시 실행하면 호출 없이 같은 결과를 쓴다. 처음부터 다시 받으려면 지운다).`);
    console.log(`고르기와 SQL 시드: ${commandFor(args.region, ' --sql')}`);
    return;
  }

  const { places, stats } = await collect(key, args.region);
  writeJson(args.out, region.label, places, stats);
  console.log(`수집 완료: ${region.label} 장소 ${places.length}건 -> ${args.out}`);
  if (stats.capped > 0) console.warn(`경고: 45개 상한을 못 벗어난 셀 ${stats.capped}개(일부 누락 가능)`);
  console.log(`SQL 시드가 필요하면: ${commandFor(args.region, ' --sql')}`);
}

main().catch((e) => {
  console.error(`실패: ${e.message}`);
  process.exit(1);
});
