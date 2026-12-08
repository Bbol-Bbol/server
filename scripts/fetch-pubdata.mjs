#!/usr/bin/env node
// 공공데이터 받기(17단계 A-1): 서울 열린데이터광장(도서관, 주요 공원)과 국가유산청(국가유산 목록). 사용법은 scripts/README.md.
// 열린데이터광장 인증키는 환경변수 SEOUL_OPEN_API_KEY로만 받는다. 화면, 로그, 결과 파일 어디에도 쓰지 않는다.
import { mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  DATASETS, HERITAGE_PAGE_UNIT, PAGE_ROWS, countBy, dedupeBy, extractRows, getDataset, heritageListUrl, maskKey,
  maskedOpenApiUrl, normalizeRows, openApiUrl, pageRanges, parseHeritageXml, parseLooseJson, parseOpenApiPage,
} from './lib/pubdata-lib.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const OUT_DIR = resolve(here, 'out');
const KEY_ENV = 'SEOUL_OPEN_API_KEY';
const DELAY_MS = 150;
const MAX_RETRY = 4;

function usage() {
  return [
    '사용법: node scripts/fetch-pubdata.mjs --dataset <library|parks|heritage|all> [--in <파일...>] [--out <json>] [--dry-run]',
    `  --dataset <이름>  받을 데이터: ${Object.entries(DATASETS).map(([name, d]) => `${name}(${d.label})`).join(', ')}, all(모두)`,
    `  --in <파일...>    미리 받아 둔 파일을 읽는다(네트워크 호출 없음). 여러 개를 줄 수 있고 파일 이름에 *를 쓸 수 있다. all과는 같이 쓸 수 없다`,
    '                    library, parks: 화면용 주소(dataView.do) 응답이나 줄 배열 JSON. heritage: 국가유산청 목록 API의 XML',
    '  --out <json>      결과 파일(기본 scripts/out/pubdata-<이름>.json). all과는 같이 쓸 수 없다',
    '  --dry-run         네트워크 호출과 파일 쓰기 없이 계획만 출력',
    `library와 parks는 환경변수 ${KEY_ENV}(열린데이터광장 인증키)가 있으면 정식 API를 ${PAGE_ROWS}줄씩 부르고, 없으면 --in이 필요하다.`,
    'heritage는 인증키가 없는 API라 --in이 없으면 바로 받는다.',
  ].join('\n');
}

/** 잘못된 명령줄 인자: 안내를 출력하고 종료 코드 2로 끝낸다. */
function usageError(message) {
  console.error(message);
  console.error(usage());
  process.exit(2);
}

function parseArgs(argv) {
  const a = { dataset: null, in: [], out: null, dryRun: false };
  for (let i = 0; i < argv.length; i++) {
    const v = argv[i];
    if (v === '--dry-run') a.dryRun = true;
    else if (v === '--dataset') {
      if (i + 1 >= argv.length) usageError('--dataset 옵션에는 값이 필요합니다.');
      a.dataset = argv[++i];
    } else if (v === '--out') {
      if (i + 1 >= argv.length) usageError('--out 옵션에는 값이 필요합니다.');
      a.out = resolve(argv[++i]);
    } else if (v === '--in') {
      const before = a.in.length;
      while (i + 1 < argv.length && !argv[i + 1].startsWith('--')) a.in.push(argv[++i]);
      if (a.in.length === before) usageError('--in 옵션에는 파일이 하나 이상 필요합니다.');
    } else if (v === '-h' || v === '--help') {
      console.log(usage());
      process.exit(0);
    } else {
      usageError(`알 수 없는 옵션: ${v}`);
    }
  }
  if (!a.dataset) usageError('--dataset 옵션이 필요합니다.');
  if (a.dataset !== 'all' && !Object.hasOwn(DATASETS, a.dataset)) {
    usageError(`알 수 없는 데이터: ${a.dataset} (지원: ${Object.keys(DATASETS).join(', ')}, all)`);
  }
  if (a.dataset === 'all' && (a.in.length || a.out)) usageError('--dataset all은 --in, --out과 같이 쓸 수 없습니다. 데이터마다 따로 실행하세요.');
  return a;
}

/** --in 값의 파일 이름에 *가 있으면 그 폴더에서 맞는 파일을 찾는다(PowerShell은 *를 풀어 주지 않는다). */
function expandInputs(patterns) {
  const out = [];
  for (const pattern of patterns) {
    const full = resolve(pattern);
    const base = basename(full);
    if (!base.includes('*')) {
      out.push(full);
      continue;
    }
    const dir = dirname(full);
    const escaped = base.split('*').map((part) => part.replace(/[.+?^${}()|[\]\\]/g, '\\$&'));
    const re = new RegExp('^' + escaped.join('.*') + '$');
    const found = readdirSync(dir)
      .filter((name) => re.test(name))
      .sort((x, y) => x.localeCompare(y, 'en', { numeric: true }));
    if (!found.length) throw new Error(`--in에 맞는 파일이 없습니다: ${pattern}`);
    out.push(...found.map((name) => join(dir, name)));
  }
  return out;
}

function readText(path) {
  try {
    return readFileSync(path, 'utf8');
  } catch (e) {
    if (e.code !== 'ENOENT') throw e;
    throw new Error(`입력 파일이 없습니다: ${path}`);
  }
}

function sleep(ms) {
  return new Promise((ok) => setTimeout(ok, ms));
}

/** 글자를 받아 온다. 실패하면 잠시 쉬고 다시 부른다. 오류 문구에는 주소를 넣지 않는다(인증키가 주소에 들어 있다). */
async function fetchText(url, what, key = null) {
  for (let attempt = 1; ; attempt++) {
    try {
      const res = await fetch(url);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return await res.text();
    } catch (e) {
      const message = maskKey(`${e.message}${e.cause?.code ? ` (${e.cause.code})` : ''}`, key);
      if (attempt >= MAX_RETRY) throw new Error(`${what}: ${message}`);
      console.log(`  다시 시도 ${attempt}/${MAX_RETRY - 1}: ${what}: ${message}`);
      await sleep(1000 * 2 ** (attempt - 1));
    }
  }
}

/** 열린데이터광장 정식 API로 한 서비스의 모든 줄을 PAGE_ROWS줄씩 받는다. */
async function fetchOpenApiService(key, service) {
  const rows = [];
  const what = (start, end) => `${service} ${start}~${end}`;
  let first;
  try {
    first = parseOpenApiPage(await fetchText(openApiUrl(key, service, 1, PAGE_ROWS), what(1, PAGE_ROWS), key), service);
  } catch (e) {
    throw new Error(maskKey(e.message, key));
  }
  rows.push(...first.rows);
  for (const [start, end] of pageRanges(first.total).slice(1)) {
    await sleep(DELAY_MS);
    try {
      rows.push(...parseOpenApiPage(await fetchText(openApiUrl(key, service, start, end), what(start, end), key), service).rows);
    } catch (e) {
      throw new Error(maskKey(e.message, key));
    }
  }
  console.log(`  ${service}: 전체 ${first.total}줄, 받은 줄 ${rows.length}`);
  return rows;
}

/** 국가유산청 목록 API로 서울의 모든 줄을 HERITAGE_PAGE_UNIT줄씩 받는다. */
async function fetchHeritage() {
  const items = [];
  let total = null;
  for (let page = 1; ; page++) {
    const parsed = parseHeritageXml(await fetchText(heritageListUrl(page), `국가유산 목록 ${page}쪽`));
    total = parsed.totalCnt ?? total;
    items.push(...parsed.items);
    if (!parsed.items.length || (total !== null && page * HERITAGE_PAGE_UNIT >= total)) break;
    await sleep(DELAY_MS);
  }
  console.log(`  국가유산 목록: 전체 ${total ?? '알 수 없음'}줄, 받은 줄 ${items.length}`);
  return { items, total };
}

/** 파일에서 읽기: library, parks는 줄 목록(느슨한 JSON 포함), heritage는 XML(이 스크립트가 쓴 JSON도 받는다). */
function readFromFiles(name, files) {
  if (name !== 'heritage') {
    return { raw: files.flatMap((path) => extractRows(parseLooseJson(readText(path)))), total: null };
  }
  const items = [];
  let total = null;
  for (const path of files) {
    const text = readText(path);
    if (text.trimStart().startsWith('<')) {
      const parsed = parseHeritageXml(text);
      total = parsed.totalCnt ?? total;
      items.push(...parsed.items);
    } else {
      items.push(...extractRows(parseLooseJson(text)));
    }
  }
  return { raw: items, total };
}

function printPlan(name, args, key) {
  const dataset = getDataset(name);
  console.log(`[${name}] ${dataset.label} (${dataset.source})`);
  if (args.in.length) {
    console.log(`  파일에서 읽기: ${expandInputs(args.in).map((p) => basename(p)).join(', ')}`);
  } else if (name === 'heritage') {
    console.log(`  API(인증키 없음): ${heritageListUrl('<쪽>')} 를 ${HERITAGE_PAGE_UNIT}줄씩`);
  } else if (key) {
    for (const service of dataset.services) console.log(`  정식 API: ${maskedOpenApiUrl(service, '<시작>', '<끝>')} 를 ${PAGE_ROWS}줄씩`);
  } else {
    console.log(`  받을 수 없음: 환경변수 ${KEY_ENV}가 없고 --in도 없습니다.`);
  }
  console.log(`  결과: ${args.out ?? resolve(OUT_DIR, `pubdata-${name}.json`)}`);
}

async function run(name, args, key) {
  const dataset = getDataset(name);
  const outPath = args.out ?? resolve(OUT_DIR, `pubdata-${name}.json`);
  let mode;
  let inputs = [];
  let raw;
  let total = null;
  if (args.in.length) {
    const files = expandInputs(args.in);
    mode = 'file';
    inputs = files.map((p) => basename(p));
    ({ raw, total } = readFromFiles(name, files));
  } else if (name === 'heritage') {
    mode = 'api';
    ({ items: raw, total } = await fetchHeritage());
  } else {
    if (!key) {
      console.error(
        `[${name}] 환경변수 ${KEY_ENV}(열린데이터광장 인증키)가 없습니다.\n` +
          `인증키를 넣고 다시 실행하거나, 미리 받아 둔 파일을 --in으로 주세요. 예: node scripts/fetch-pubdata.mjs --dataset ${name} --in scripts/out/pubdata/<파일>`,
      );
      process.exit(1);
    }
    mode = 'api';
    raw = [];
    for (const service of dataset.services) raw.push(...(await fetchOpenApiService(key, service)));
  }

  let result;
  if (name === 'heritage') {
    const named = raw.filter((row) => row.name);
    const deduped = dedupeBy(named, (row) => row.id);
    result = { ...deduped, rawCount: raw.length, noCoords: deduped.rows.filter((row) => row.lat == null).length };
  } else {
    result = normalizeRows(name, raw);
  }
  const body = {
    dataset: name,
    label: dataset.label,
    source: dataset.source,
    mode,
    inputs,
    fetchedAt: new Date().toISOString(),
    rawCount: result.rawCount,
    duplicates: result.duplicates,
    noCoords: result.noCoords,
    count: result.rows.length,
    rows: result.rows,
  };
  mkdirSync(dirname(outPath), { recursive: true });
  writeFileSync(outPath, JSON.stringify(body, null, 1) + '\n', 'utf8');

  console.log(`[${name}] ${dataset.label}: 원본 ${result.rawCount}줄 -> 고유 ${result.rows.length}건(중복 ${result.duplicates}줄 뺌, 좌표 없음 ${result.noCoords}건)`);
  if (total !== null && total !== result.rows.length) {
    console.log(`  주의: 응답이 알려 준 전체 ${total}줄과 고유 ${result.rows.length}건이 다릅니다(쪽이 빠졌거나 겹쳤는지 확인하세요).`);
  }
  if (name === 'library') console.log(`  종류별: ${countText(countBy(result.rows, (r) => r.type))}`);
  if (name === 'heritage') {
    console.log(`  지정 해제 ${result.rows.filter((r) => r.cancelled).length}건`);
    console.log(`  종목별(해제 제외, 좌표 있는 것): ${countText(countBy(result.rows.filter((r) => !r.cancelled && r.lat != null), (r) => r.kind))}`);
  }
  console.log(`  결과: ${outPath}`);
}

function countText(counts) {
  return Object.entries(counts).map(([k, v]) => `${k} ${v}`).join(', ') || '(없음)';
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const key = process.env[KEY_ENV] || null;
  const names = args.dataset === 'all' ? Object.keys(DATASETS) : [args.dataset];
  if (args.dryRun) {
    for (const name of names) printPlan(name, args, key);
    return;
  }
  for (const name of names) await run(name, args, key);
}

main().catch((e) => {
  console.error(maskKey(e.message, process.env[KEY_ENV] || null));
  process.exit(1);
});
