// 공공데이터(서울 열린데이터광장, 국가유산청) 받기용 순수 함수 모음(네트워크 없음). fetch-pubdata.mjs와 테스트가 함께 쓴다.
// 열린데이터광장 인증키는 주소를 만들 때만 쓰고, 안내 문구와 오류 문구에는 넣지 않는다(maskKey).

/**
 * 열린데이터광장 정식 API에서 한 번에 받는 줄 수.
 * 정식 API의 최대는 1,000줄이지만 화면용 주소에서 1,000줄 쪽이 잘린 적이 있어(12-09 확인) 200줄씩 받는다.
 */
export const PAGE_ROWS = 200;

/** 국가유산청 목록 API에서 한 번에 받는 줄 수(12-09에 500줄씩 5쪽으로 서울 2,331건을 받았다). */
export const HERITAGE_PAGE_UNIT = 500;

/** 열린데이터광장 정식 API 주소의 앞부분. 뒤에 /{KEY}/json/{서비스}/{시작}/{끝}/ 이 붙는다. */
export const SEOUL_OPEN_API_BASE = 'http://openapi.seoul.go.kr:8088';

/** 국가유산청 국가유산 검색 목록 API(XML, 인증키 없음). 해제된 것도 들어 있어 ccbaCncl로 거른다. */
export const HERITAGE_LIST_URL = 'https://www.khs.go.kr/cha/SearchKindOpenapiList.do';

/** 국가유산청 시도 코드: 서울. */
export const HERITAGE_SEOUL_CODE = '11';

/** 좌표가 한국 범위 안인가(위도 33~39, 경도 124~132). 0이나 빈 값(좌표 없음)을 거른다. */
function inKorea(lat, lng) {
  return lat >= 33 && lat <= 39 && lng >= 124 && lng <= 132;
}

/**
 * 두 값을 위도·경도로 읽는다. 값이 없거나 한국 범위 밖이면 null.
 * 도서관 데이터는 XCNTS가 위도, YDNTS가 경도라서(이름과 반대) 순서가 뒤집혀 들어와도 바로잡는다.
 * @returns {{ lat: number, lng: number } | null}
 */
export function toLatLng(a, b) {
  const x = Number.parseFloat(a);
  const y = Number.parseFloat(b);
  if (!Number.isFinite(x) || !Number.isFinite(y)) return null;
  if (inKorea(x, y)) return { lat: x, lng: y };
  if (inKorea(y, x)) return { lat: y, lng: x };
  return null;
}

/** 빈 값과 화면용 주소의 글자 "null"을 null로 바꾼다. 그 밖에는 앞뒤 공백을 뺀 글자. */
export function cleanText(v) {
  if (v == null) return null;
  const s = String(v).trim();
  return s === '' || s === 'null' ? null : s;
}

function normalizeLibrary(row) {
  const at = toLatLng(row.XCNTS, row.YDNTS);
  return {
    id: cleanText(row.LBRRY_SEQ_NO),
    name: cleanText(row.LBRRY_NAME),
    type: cleanText(row.LBRRY_SE_NAME),
    gu: cleanText(row.CODE_VALUE),
    address: cleanText(row.ADRES),
    lat: at?.lat ?? null,
    lng: at?.lng ?? null,
  };
}

function normalizePark(row) {
  // YCRD가 위도, XCRD가 경도다. YCRD_G·XCRD_G는 TM 좌표라 쓰지 않는다.
  const at = toLatLng(row.YCRD, row.XCRD);
  return {
    id: cleanText(row.SN),
    name: cleanText(row.PARK_NM),
    gu: cleanText(row.RGN),
    address: cleanText(row.PARK_ADDR),
    lat: at?.lat ?? null,
    lng: at?.lng ?? null,
  };
}

/**
 * 받을 데이터 표.
 *  - services: 정식 API 서비스 이름(2026-12-09 샘플 키로 서비스 이름과 필드 이름을 확인했다). 여러 개면 모두 받아 합친다
 *  - normalize: 원본 한 줄 -> 판정에 쓰는 값만 남긴 한 줄. id가 중복 제거 키다(도서관 LBRRY_SEQ_NO, 공원 SN)
 * 도서관: 화면용 주소(OA-15481)는 작은도서관·공공·전문·국립·장애인 도서관이 한 표(1,536곳)로 오지만,
 *         정식 API는 작은도서관(SeoulSmallLibraryInfo)과 공공도서관(SeoulPublicLibraryInfo)으로 나뉘어 있어 둘을 받아 합친다.
 */
export const DATASETS = Object.freeze({
  library: {
    label: '서울시 도서관 현황(작은도서관 포함)',
    source: '서울 열린데이터광장 OA-15481',
    services: ['SeoulSmallLibraryInfo', 'SeoulPublicLibraryInfo'],
    normalize: normalizeLibrary,
  },
  parks: {
    label: '서울시 주요 공원 현황',
    source: '서울 열린데이터광장 OA-394',
    services: ['SearchParkInfoService'],
    normalize: normalizePark,
  },
  heritage: {
    label: '국가유산 목록(서울)',
    source: '국가유산청 오픈API SearchKindOpenapiList.do',
    services: [],
    normalize: (row) => row, // parseHeritageXml이 이미 정리한 줄을 돌려준다
  },
});

/** 데이터 이름으로 표의 항목을 찾는다. 모르는 이름이면 지원 목록을 담은 오류를 던진다. */
export function getDataset(name) {
  if (!Object.hasOwn(DATASETS, name)) {
    throw new Error(`알 수 없는 데이터: ${name} (지원: ${Object.keys(DATASETS).join(', ')})`);
  }
  return DATASETS[name];
}

/**
 * 화면용 주소(dataView.do)의 응답 글자를 읽는다. 올바른 JSON이면 그대로 읽고, 아니면 아래를 고쳐서 읽는다(eval은 쓰지 않는다).
 *  - 키에 따옴표가 없다: {list:[{PARK_NM:"남산공원"}]} -> 문자열 밖에서 ':' 앞에 오는 이름에 따옴표를 붙인다
 *  - 배열·객체 끝에 쉼표가 남는다: [1,2,] -> 닫는 괄호 앞의 쉼표를 뺀다
 *  - 문자열 안에 제어문자(줄바꿈, 탭 등)가 그대로 있다 -> 공백으로 바꾼다
 */
export function parseLooseJson(text) {
  const t = String(text).replace(/^﻿/, '').trim();
  try {
    return JSON.parse(t);
  } catch {
    // 아래에서 느슨하게 읽는다
  }
  const parts = [];
  let pendingComma = -1; // 마지막으로 쓴 쉼표의 위치. 그 뒤에 공백만 오다가 닫는 괄호가 오면 지운다
  let inStr = false;
  for (let i = 0; i < t.length; i++) {
    const c = t[i];
    if (inStr) {
      if (c === '\\') {
        const next = t[i + 1] ?? '';
        parts.push(next === "'" ? "'" : c + next); // \' 는 JSON에 없는 이스케이프라 '로 바꾼다
        i++;
      } else {
        if (c === '"') inStr = false;
        parts.push(c.charCodeAt(0) < 0x20 ? ' ' : c);
      }
      continue;
    }
    if (c === '"') {
      inStr = true;
      pendingComma = -1;
      parts.push(c);
    } else if (/[A-Za-z_$]/.test(c)) {
      let j = i;
      while (j < t.length && /[\w$]/.test(t[j])) j++;
      const word = t.slice(i, j);
      let k = j;
      while (k < t.length && /\s/.test(t[k])) k++;
      parts.push(t[k] === ':' ? `"${word}"` : word); // ':' 앞이면 키, 아니면 true·false·null 같은 값
      pendingComma = -1;
      i = j - 1;
    } else if (c === ',') {
      pendingComma = parts.length;
      parts.push(c);
    } else if (c === ']' || c === '}') {
      if (pendingComma >= 0) parts[pendingComma] = '';
      pendingComma = -1;
      parts.push(c);
    } else {
      if (!/\s/.test(c)) pendingComma = -1;
      parts.push(c);
    }
  }
  try {
    return JSON.parse(parts.join(''));
  } catch (e) {
    throw new Error(`응답을 읽지 못했습니다(JSON도, 화면용 주소의 JS 글자도 아님): ${String(e.message).slice(0, 160)}`);
  }
}

function isPlainObject(v) {
  return v !== null && typeof v === 'object' && !Array.isArray(v);
}

/**
 * 읽은 문서에서 줄 목록을 꺼낸다. 아래 모양을 모두 받는다.
 *  - 줄 배열: [{...}, {...}] (12-09 임시 스크립트가 저장한 모양)
 *  - 화면용 주소 한 쪽: { list: [...], page: {...} }
 *  - 정식 API 한 쪽: { 서비스이름: { list_total_count, RESULT, row: [...] } }
 *  - 이 스크립트가 쓴 결과 파일: { rows: [...] }
 *  - 위 문서 여러 개를 담은 배열(쪽마다 저장한 것을 이어 붙인 경우)
 */
export function extractRows(doc) {
  if (Array.isArray(doc)) {
    return doc.flatMap((item) => (isPageDoc(item) ? extractRows(item) : [item]));
  }
  if (isPlainObject(doc)) {
    for (const key of ['list', 'row', 'rows']) {
      if (Array.isArray(doc[key])) return doc[key];
    }
    const inner = Object.values(doc).filter((v) => isPlainObject(v) && Array.isArray(v.row));
    if (inner.length === 1) return inner[0].row;
  }
  throw new Error('줄 목록을 찾지 못했습니다(줄 배열, { list }, { 서비스: { row } }, { rows } 중 하나여야 합니다)');
}

/** 줄이 아니라 한 쪽 문서인가(안에 줄 목록이 들어 있다). */
function isPageDoc(v) {
  if (Array.isArray(v)) return true;
  if (!isPlainObject(v)) return false;
  if (['list', 'row', 'rows'].some((k) => Array.isArray(v[k]))) return true;
  return Object.values(v).some((x) => isPlainObject(x) && Array.isArray(x.row));
}

/**
 * 키가 같은 줄은 처음 것만 남긴다(쪽이 겹쳐 같은 줄이 여러 번 온다). 키가 없는 줄(null, 빈 글자)은 빼지 않고 남긴다.
 * @returns {{ rows: object[], duplicates: number }}
 */
export function dedupeBy(rows, keyOf) {
  const seen = new Set();
  const out = [];
  let duplicates = 0;
  for (const row of rows) {
    const key = keyOf(row);
    if (key != null && key !== '') {
      if (seen.has(key)) {
        duplicates++;
        continue;
      }
      seen.add(key);
    }
    out.push(row);
  }
  return { rows: out, duplicates };
}

/** 원본 줄들을 정리하고 id로 중복을 뺀다. 이름이 없는 줄은 뺀다. */
export function normalizeRows(datasetName, rawRows) {
  const dataset = getDataset(datasetName);
  const normalized = rawRows.map((row) => dataset.normalize(row)).filter((row) => row.name);
  const { rows, duplicates } = dedupeBy(normalized, (row) => row.id);
  return { rows, duplicates, rawCount: rawRows.length, noCoords: rows.filter((row) => row.lat == null).length };
}

/** 정식 API 주소. 인증키가 들어가므로 화면이나 파일에 쓰지 않는다(안내에는 maskedOpenApiUrl을 쓴다). */
export function openApiUrl(key, service, start, end) {
  return `${SEOUL_OPEN_API_BASE}/${encodeURIComponent(key)}/json/${service}/${start}/${end}/`;
}

/** 안내 문구용 정식 API 주소(인증키 자리에 {KEY}). */
export function maskedOpenApiUrl(service, start, end) {
  return `${SEOUL_OPEN_API_BASE}/{KEY}/json/${service}/${start}/${end}/`;
}

/** 글자에 인증키가 들어 있으면 {KEY}로 바꾼다(오류 문구에 주소가 섞여 나와도 키가 보이지 않게). */
export function maskKey(text, key) {
  const s = String(text ?? '');
  if (!key) return s;
  return s.split(key).join('{KEY}').split(encodeURIComponent(key)).join('{KEY}');
}

/** total줄을 size줄씩 나눈 [시작, 끝] 목록(1부터). 예: 450줄, 200줄씩 -> [1,200], [201,400], [401,450]. */
export function pageRanges(total, size = PAGE_ROWS) {
  const ranges = [];
  for (let start = 1; start <= total; start += size) ranges.push([start, Math.min(start + size - 1, total)]);
  return ranges;
}

/**
 * 정식 API 한 쪽 응답을 읽는다. { total, rows }.
 * 오류는 JSON({ RESULT: { CODE, MESSAGE } })으로도, XML(<RESULT><CODE>…)로도 온다. INFO-000만 정상이고,
 * INFO-200(데이터 없음)은 빈 결과로 본다. 그 밖에는 코드와 안내 문구를 담은 오류를 던진다.
 */
export function parseOpenApiPage(text, service) {
  const body = String(text).trim();
  if (body.startsWith('<')) {
    const code = /<CODE>([^<]*)<\/CODE>/.exec(body)?.[1] ?? '알 수 없음';
    const message = /<MESSAGE>(?:<!\[CDATA\[)?([\s\S]*?)(?:\]\]>)?<\/MESSAGE>/.exec(body)?.[1] ?? '';
    throw new Error(`${service}: ${code} ${message.replace(/\s+/g, ' ').trim()}`);
  }
  const doc = JSON.parse(body);
  const inner = doc[service] ?? doc;
  const result = inner.RESULT ?? doc.RESULT ?? {};
  if (result.CODE === 'INFO-200') return { total: 0, rows: [] };
  if (result.CODE !== 'INFO-000') {
    throw new Error(`${service}: ${result.CODE ?? '알 수 없음'} ${String(result.MESSAGE ?? '').replace(/\s+/g, ' ').trim()}`);
  }
  return { total: Number(inner.list_total_count ?? 0), rows: Array.isArray(inner.row) ? inner.row : [] };
}

/** 국가유산청 목록 API 주소(서울, 한 쪽). 해제된 국가유산도 오므로 읽은 뒤 cancelled로 거른다. */
export function heritageListUrl(pageIndex, pageUnit = HERITAGE_PAGE_UNIT, cityCode = HERITAGE_SEOUL_CODE) {
  return `${HERITAGE_LIST_URL}?pageUnit=${pageUnit}&pageIndex=${pageIndex}&ccbaCtcd=${cityCode}`;
}

function decodeXmlText(s) {
  return s
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'")
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n)))
    .replace(/&amp;/g, '&');
}

/** XML 조각에서 <tag>값</tag>의 값을 읽는다(CDATA 포함). 없으면 null. */
function xmlTag(block, tag) {
  const m = new RegExp(`<${tag}>\\s*(?:<!\\[CDATA\\[([\\s\\S]*?)\\]\\]>|([^<]*))\\s*</${tag}>`).exec(block);
  if (!m) return null;
  return cleanText(m[1] !== undefined ? m[1] : decodeXmlText(m[2]));
}

/**
 * 국가유산청 목록 API의 XML 한 쪽을 읽는다.
 *  - id: 종목 코드-관리번호-시도 코드(ccbaKdcd-ccbaAsno-ccbaCtcd). 상세 API가 쓰는 세 값이고 중복 제거 키다
 *  - kind: 종목 이름(ccmaName: 국보, 보물, 사적, 시도유형문화유산 등), name: 이름(ccbaMnm1), gu: 구(ccsiName)
 *  - 좌표가 없으면 0으로 오므로 null로 바꾼다. cancelled: 지정 해제(ccbaCncl=Y)
 * @returns {{ totalCnt: number|null, pageUnit: number|null, pageIndex: number|null, items: object[] }}
 */
export function parseHeritageXml(xml) {
  const text = String(xml);
  const num = (tag) => {
    const v = xmlTag(text, tag);
    return v == null ? null : Number(v);
  };
  const items = [];
  const re = /<item>([\s\S]*?)<\/item>/g;
  let m;
  while ((m = re.exec(text)) !== null) {
    const block = m[1];
    const at = toLatLng(xmlTag(block, 'latitude'), xmlTag(block, 'longitude'));
    const parts = [xmlTag(block, 'ccbaKdcd'), xmlTag(block, 'ccbaAsno'), xmlTag(block, 'ccbaCtcd')];
    items.push({
      id: parts.every((p) => p != null) ? parts.join('-') : null,
      kind: xmlTag(block, 'ccmaName'),
      name: xmlTag(block, 'ccbaMnm1'),
      gu: xmlTag(block, 'ccsiName'),
      lat: at?.lat ?? null,
      lng: at?.lng ?? null,
      cancelled: xmlTag(block, 'ccbaCncl') === 'Y',
    });
  }
  return { totalCnt: num('totalCnt'), pageUnit: num('pageUnit'), pageIndex: num('pageIndex'), items };
}

/** 값별 개수(많은 것부터, 같으면 이름순). */
export function countBy(items, keyOf) {
  const counts = {};
  for (const item of items) {
    const k = keyOf(item) ?? '(없음)';
    counts[k] = (counts[k] ?? 0) + 1;
  }
  return Object.fromEntries(Object.entries(counts).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])));
}
