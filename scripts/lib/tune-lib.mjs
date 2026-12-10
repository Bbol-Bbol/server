// 장소 거르기·보상 차등(17단계 A-2) 판정용 순수 함수 모음(네트워크·파일 없음). tune-places.mjs와 테스트가 함께 쓴다.
// 판정 결과는 UPDATE 문으로만 나간다(실서버 장소 ID를 바꾸지 않으려고 DELETE·INSERT를 쓰지 않는다).

import { haversineMeters, parseSeedInserts, seedRowToPlace, selectPerCell, sqlLiteral } from './collect-lib.mjs';

/** 공공데이터와 시드 장소를 같은 곳으로 보는 거리(m). 도서관은 건물, 공원과 국가유산은 넓은 터라 기준이 다르다. */
export const MATCH_METERS = Object.freeze({ library: 80, park: 500, heritage: 1000 });

/** 이름에 이 말이 들어 있으면(공백 무시) 작은도서관으로 본다. */
export const SMALL_LIBRARY_WORD = '작은도서관';

/** 공공데이터(도서관 현황)의 종류가 이 값이면 작은도서관으로 본다. */
export const SMALL_LIBRARY_TYPE = '작은도서관';

/**
 * V903 안에서 다시 줄이는 상한: 분류마다 cellDeg(도) 칸에 cap곳만 남긴다.
 * 카페는 1km 칸(0.01도)에 1곳, 스터디카페는 3km 칸(0.03도)에 1곳. 남길 곳은 selectPerCell 순서(정확도 순번)다.
 */
export const TUNE_CAPS = Object.freeze({
  CAFE: Object.freeze({ cap: 1, cellDeg: 0.01 }),
  STUDY_CAFE: Object.freeze({ cap: 1, cellDeg: 0.03 }),
});

/** 상한을 다시 줄이는 시드 파일. V900(손으로 고른 종로)과 V902(동작구 리허설)는 수집 순번이 없어 상한에서 뺀다. */
export const CAP_FILE = 'V903';

/** 점수(reward_point). 그 밖의 장소는 NULL(카테고리 기본값)로 둔다. */
export const POINTS = Object.freeze({ heritageTop: 500, heritage: 400, park: 200, studyCafe: 100 });

/** 500점과 뽈뽈 추천(CURATED)을 주는 국가유산 종목. */
export const HERITAGE_TOP_KINDS = Object.freeze(['국보', '사적', '사적및명승']);

/** 400점을 주는 국가유산 종목: 보물과 시도 지정(이름이 '시도'로 시작하는 종목: 시도유형문화유산, 시도기념물, 시도민속문화유산 등). */
export const HERITAGE_KIND_BOMUL = '보물';
export const HERITAGE_SIDO_PREFIX = '시도';

/**
 * 국가유산 점수를 매기는 시드 카테고리와 주요 공원 점수를 매기는 시드 카테고리.
 * 국가유산을 모든 분류에 맞추면 근처 가게가 붙는다(12-09 확인: "더로스팅 정릉점"·"덕수궁 리에제와플" 카페가 사적 정릉·덕수궁에 붙음).
 * 그래서 유적(HERITAGE) 분류에만 맞춘다. 다른 분류인데 이름이 정확히 같은 곳(탑골공원, 효창공원)은 리포트에 남기고,
 * 점수를 주려면 tunePlaces의 heritageExactCategories(tune-places.mjs --heritage-exact)에 그 분류를 넣는다.
 */
export const HERITAGE_CATEGORIES = Object.freeze(['HERITAGE']);
export const PARK_CATEGORIES = Object.freeze(['PARK']);

/**
 * 주요 공원 이름을 견줄 때 더 빼는 말(2026-12-09 사용자 결정으로 기본 규칙).
 * 공공데이터는 "여의도근린공원"·"인왕산도시자연공원", 카카오는 "여의도공원"·"인왕산공원"으로 적어 계획의 정규화만으로는 붙지 않는다.
 * 끄면(tune-places.mjs --park-ignore-words none) 이 말을 빼야 붙는 곳을 리포트에 참고로 남긴다.
 */
export const PARK_LOOSE_WORDS = Object.freeze(['근린', '도시자연']);

/**
 * 아직 문을 열지 않은 곳의 이름에 붙는 말. 카카오는 "온수근린공원 (2026년 12월 예정)"처럼 괄호 안에 적는다.
 * 이런 장소는 숨긴다(2026-12-09 사용자 결정. 처음에는 점수와 뽈뽈 추천만 주지 않았고 같은 날 숨기기로 바꿨다).
 * 숨김 예외 목록에 있어 남긴 곳에도 점수와 뽈뽈 추천은 주지 않는다.
 */
export const NOT_OPEN_WORD = '예정';

/** 국가유산 이름이 정확히 같아도 점수 후보로 보지 않는 분류(가게 이름이 유적 이름과 같을 수 있다). */
export const HERITAGE_NEVER_CATEGORIES = Object.freeze(['CAFE', 'STUDY_CAFE']);

export const CURATED = 'CURATED';

/** 숨김 사유 코드와 리포트에 쓰는 이름. */
export const HIDE_REASONS = Object.freeze({
  'small-library-name': '작은도서관(이름)',
  'small-library-pubdata': '작은도서관(공공데이터 종류)',
  'cafe-cap': '카페 1km 칸 상한',
  'study-cafe-cap': '스터디카페 3km 칸 상한',
  'not-open': '아직 열지 않은 곳',
});

/** 점수 규칙 코드와 리포트에 쓰는 이름. */
export const SCORE_RULES = Object.freeze({
  'heritage-top': '국보·사적·사적및명승',
  heritage: '보물·시도 지정',
  park: '주요 공원',
  'study-cafe': '스터디카페',
});

/**
 * 이름 정규화: 괄호와 그 안의 말, "서울특별시"·"서울", 공백, 가운뎃점을 빼고 소문자로 바꾼다.
 * 예: "서울 숭례문" -> "숭례문", "마로니에공원(대학로)" -> "마로니에공원", "선릉·정릉" -> "선릉정릉"
 * @param ignoreWords 더 뺄 말(기본 없음). 주요 공원을 맞출 때 '근린'·'도시자연'을 빼는 선택 규칙에 쓴다
 */
export function normalizeName(name, ignoreWords = []) {
  let s = String(name ?? '')
    .replace(/\[[^\]]*\]|\([^)]*\)|（[^）]*）/g, '')
    .replace(/서울특별시|서울/g, '')
    .replace(/[\s·ㆍ・‧]/g, '')
    .toLowerCase();
  for (const word of ignoreWords) {
    if (word) s = s.split(String(word).toLowerCase()).join('');
  }
  return s;
}

/**
 * 두 이름의 관계(정규화한 뒤 비교). 'exact' 정확히 같음, 'contains' 한쪽이 다른 쪽을 포함, null 다름.
 * 정규화하면 빈 글자가 되는 이름(예: "서울")은 어느 것과도 맞지 않는다.
 */
export function nameRelation(a, b, ignoreWords = []) {
  const x = normalizeName(a, ignoreWords);
  const y = normalizeName(b, ignoreWords);
  if (!x || !y) return null;
  if (x === y) return 'exact';
  return x.includes(y) || y.includes(x) ? 'contains' : null;
}

function hasCoords(p) {
  return Number.isFinite(p?.lat) && Number.isFinite(p?.lng);
}

/**
 * 장소와 같은 곳으로 볼 수 있는 공공데이터 항목들: 이름이 같거나 서로 포함하고 거리가 meters 안이다.
 * 순서: 이름이 정확히 같은 것 먼저, 그다음 가까운 것. 좌표가 없는 항목은 맞추지 않는다.
 * @param options { ignoreWords } 이름을 견줄 때 더 뺄 말
 * @returns [{ item, relation: 'exact'|'contains', distanceM, nameGap }] nameGap은 정규화한 두 이름의 길이 차이(정확히 같으면 0)
 */
export function findMatches(place, items, meters, { ignoreWords = [] } = {}) {
  if (!hasCoords(place)) return [];
  const placeName = normalizeName(place.name, ignoreWords);
  const out = [];
  for (const item of items) {
    if (!hasCoords(item)) continue;
    const relation = nameRelation(place.name, item.name, ignoreWords);
    if (!relation) continue;
    const distance = haversineMeters(place.lat, place.lng, item.lat, item.lng);
    if (distance > meters) continue;
    const nameGap = Math.abs(placeName.length - normalizeName(item.name, ignoreWords).length);
    out.push({ item, relation, distanceM: Math.round(distance), nameGap, distance });
  }
  out.sort((a, b) => compareMatch(a, b));
  return out.map(({ distance, ...rest }) => rest);
}

/** 정확히 같은 이름이 먼저, 그다음 가까운 것. */
function compareMatch(a, b) {
  if (a.relation !== b.relation) return a.relation === 'exact' ? -1 : 1;
  return (a.distance ?? a.distanceM) - (b.distance ?? b.distanceM);
}

/**
 * 가장 잘 맞는 공공데이터 항목 하나. 후보가 여럿이면 이름이 정확히 같은 것을 먼저 고른다
 * (이 규칙이 없으면 "경복궁"이 가장 가까운 궁 안의 보물 건물에 붙는다). 없으면 null.
 * @returns {{ item, relation, distanceM, candidates: number } | null}
 */
export function bestMatch(place, items, meters, options = {}) {
  const all = findMatches(place, items, meters, options);
  return all.length ? { ...all[0], candidates: all.length } : null;
}

/** 아직 열지 않은 곳의 이름인가: 괄호 안에 "예정"이 있다("온수근린공원 (2026년 12월 예정)", "신세계백화점 수서역점(2029년예정)"). */
export function isNotOpenName(name) {
  // 괄호 안에 있을 때만 본다("합격예정 스터디카페" 같은 가게 이름은 걸리지 않게)
  const inParens = String(name ?? '').match(/[(（[][^)）\]]*[)）\]]/g) ?? [];
  return inParens.some((part) => part.includes(NOT_OPEN_WORD));
}

/** 이름에 "작은도서관"이 들어 있는가(공백은 무시한다: "사랑나눔 작은 도서관"도 걸린다). */
export function isSmallLibraryName(name) {
  return String(name ?? '').replace(/\s+/g, '').includes(SMALL_LIBRARY_WORD);
}

/** 국가유산 종목의 점수 규칙. 500점 종목이면 'heritage-top', 400점 종목이면 'heritage', 그 밖(명승, 천연기념물, 국가등록문화유산 등)은 null. */
export function heritageRule(kind) {
  const k = String(kind ?? '').replace(/\s+/g, '');
  if (HERITAGE_TOP_KINDS.includes(k)) return 'heritage-top';
  if (k === HERITAGE_KIND_BOMUL || k.startsWith(HERITAGE_SIDO_PREFIX)) return 'heritage';
  return null;
}

/** 점수 규칙 -> 바꿀 값. */
export function scoreOf(rule) {
  switch (rule) {
    case 'heritage-top': return { rewardPoint: POINTS.heritageTop, curated: true };
    case 'heritage': return { rewardPoint: POINTS.heritage, curated: false };
    case 'park': return { rewardPoint: POINTS.park, curated: true };
    case 'study-cafe': return { rewardPoint: POINTS.studyCafe, curated: false };
    default: throw new Error(`알 수 없는 점수 규칙: ${rule}`);
  }
}

/**
 * 시드 SQL(V900, V902, V903)의 장소 행을 판정용 값으로 읽는다.
 * @param file 파일 표시(V900, V902, V903). 상한을 어느 파일에 적용할지와 리포트에 쓴다
 * @returns [{ file, kakaoPlaceId, name, category, address, lat, lng, active, rewardPoint, hotType }]
 */
export function seedPlacesFromSql(file, sql) {
  return parseSeedInserts(sql).map((row) => {
    const p = seedRowToPlace(row);
    return {
      file,
      kakaoPlaceId: p.kakaoPlaceId,
      name: p.name,
      category: p.category,
      address: p.address,
      lat: p.lat,
      lng: p.lng,
      active: row.active !== false,
      rewardPoint: row.reward_point ?? null,
      hotType: row.hot_type ?? null,
    };
  });
}

/**
 * 숨김 예외 목록 파일을 읽어 이름 목록으로 바꾼다. 모양: { keep: [{ name, reason }] }.
 * 이름은 시드의 장소 이름 그대로다(데모 시드가 p.name = '…'으로 찾는 값).
 */
export function keepNamesOf(keepFile) {
  const list = keepFile?.keep;
  if (!Array.isArray(list)) throw new Error('숨김 예외 목록의 모양이 틀렸습니다({ "keep": [{ "name": "...", "reason": "..." }] })');
  return list.map((entry, i) => {
    const name = typeof entry === 'string' ? entry : entry?.name;
    if (typeof name !== 'string' || !name.trim()) throw new Error(`숨김 예외 목록 ${i + 1}번째에 name이 없습니다`);
    return name;
  });
}

/**
 * 한 분류를 칸마다 cap곳만 남길 때 남는 장소의 카카오 id 집합.
 * 순서는 selectPerCell 그대로다(정확도 순번 rank, 같으면 먼저 선언된 질의, 그다음 카카오 id). 순번은 수집 원본(places-seoul.json)에서 찾고,
 * 원본에 없는 장소는 순번이 없어 맨 뒤로 간다(missingRank에 남긴다).
 * @param places 한 분류의 시드 장소(이미 활성인 것만)
 * @param candidatesById Map(kakaoPlaceId -> 수집 원본 후보 { rank, query, kakaoCategory })
 * @returns {{ keepIds: Set<string>, missingRank: string[] }}
 */
export function capKeepIds(places, candidatesById, { cap, cellDeg, bounds }) {
  const missingRank = [];
  const candidates = places.map((p) => {
    const c = candidatesById.get(p.kakaoPlaceId);
    if (!c || !Number.isFinite(c.rank)) missingRank.push(p.name);
    return { kakaoPlaceId: p.kakaoPlaceId, name: p.name, category: p.category, lat: p.lat, lng: p.lng, rank: c?.rank, query: c?.query };
  });
  const caps = Object.fromEntries([...new Set(places.map((p) => p.category))].map((category) => [category, cap]));
  // 프랜차이즈·분류 제외는 V903을 만들 때 이미 끝났다. 여기서는 칸 상한만 다시 줄인다
  const sel = selectPerCell(candidates, caps, { bounds, baseDeg: cellDeg, franchise: 'keep', excludedCategoryParts: [] });
  return { keepIds: new Set(sel.places.map((p) => p.kakaoPlaceId)), missingRank };
}

/**
 * 공공데이터 한 항목이 시드 여러 곳에 붙었으면 한 곳만 남긴다.
 * 순서: 정확히 같은 이름 먼저, 그다음 이름 길이 차이가 작은 곳("서대문독립공원"이 "서대문독립공원 사형장"보다 먼저), 그다음 가까운 곳, 그다음 카카오 id.
 * 공원 안의 시설("서서울호수공원 족구장")이 공원과 같이 뽈뽈 추천이 되지 않게 한다.
 * @param hits [{ place, match: { item, relation, distanceM } }]
 * @returns {{ winners: hits[], losers: hits[] }} losers에는 이긴 장소 이름(wonBy)을 붙인다
 */
export function oneSeedPerItem(hits) {
  const byItem = new Map();
  for (const hit of hits) {
    const key = hit.match.item.id ?? hit.match.item.name;
    if (!byItem.has(key)) byItem.set(key, []);
    byItem.get(key).push(hit);
  }
  const winners = [];
  const losers = [];
  for (const group of byItem.values()) {
    group.sort((a, b) => compareForItem(a.match, b.match) || String(a.place.kakaoPlaceId).localeCompare(String(b.place.kakaoPlaceId)));
    winners.push(group[0]);
    for (const hit of group.slice(1)) losers.push({ ...hit, wonBy: group[0].place.name });
  }
  return { winners, losers };
}

/** 한 항목에 붙은 시드 장소들의 순서: 정확히 같은 이름, 이름 길이 차이, 거리. */
function compareForItem(a, b) {
  if (a.relation !== b.relation) return a.relation === 'exact' ? -1 : 1;
  return (a.nameGap ?? 0) - (b.nameGap ?? 0) || a.distanceM - b.distanceM;
}

/**
 * 판정(순수 함수). 시드 장소마다 숨길지(hide), 점수와 뽈뽈 추천을 바꿀지(score)를 정한다.
 *
 * 숨김(active=false)
 *  - 아직 열지 않은 곳: 이름의 괄호 안에 "예정"이 있는 곳(모든 파일, 모든 분류). 다른 숨김 규칙보다 먼저 보고, 칸 상한 계산에 넣지 않는다
 *    (그 칸의 한 곳 자리를 차지하지 않는다)
 *  - 작은도서관: 도서관(LIBRARY) 중 이름에 "작은도서관"이 있거나, 가장 잘 맞는 공공데이터 도서관의 종류가 작은도서관인 곳(모든 파일)
 *  - 카페·스터디카페 상한: V903 안에서만 TUNE_CAPS대로 다시 줄인다
 *  - 숨김 예외(keepNames)의 장소는 어느 규칙으로도 숨기지 않는다. 상한 계산은 그대로라서 그 칸에는 한 곳이 더 남는다
 *  - 시드에서 이미 비활성인 장소(프랜차이즈 카페)는 판정 대상이 아니다(상한에 넣지 않고 점수도 주지 않는다).
 *    갱신 SQL에는 active = FALSE로 다시 적는다("원래 비활성 재확인"). 시드를 비활성으로 바꾸기 전 상태로 넣은 DB(실서버)를 맞추려는 것이고
 *    local 시드에서는 바뀌는 것이 없다
 * 점수(남는 장소만)
 *  - 유적(HERITAGE)이 국가유산과 맞으면 종목에 따라 500점+CURATED(국보·사적·사적및명승) 또는 400점(보물·시도 지정)
 *  - heritageExactCategories의 분류는 국가유산과 이름이 정확히 같을 때만 같은 점수를 준다(기본은 없음)
 *  - 공원(PARK)이 주요 공원 목록과 맞으면 200점+CURATED. 주요 공원 하나는 시드 한 곳에만 붙인다(oneSeedPerItem)
 *  - 주요 공원 이름을 견줄 때는 parkIgnoreWords(기본 PARK_LOOSE_WORDS)도 뺀다. 공공데이터는 "여의도근린공원", 카카오는 "여의도공원"처럼 적는다
 *  - 스터디카페는 100점
 *  - 아직 열지 않은 곳은 숨김 예외 목록 덕분에 남더라도 어느 점수 규칙도 적용하지 않는다(주요 공원 자리도 차지하지 않는다)
 *  - hot_type은 CURATED로 올리기만 하고 내리지 않는다(V900·V902의 기존 CURATED는 그대로다)
 *
 * @param input {
 *   places: seedPlacesFromSql 결과(V900, V902, V903),
 *   candidates: 수집 원본 후보(places-seoul.json의 places),
 *   library, parks, heritage: fetch-pubdata.mjs가 정리한 줄,
 *   keepNames: 숨김 예외 이름, bounds: 서울 수집 사각형(REGIONS.seoul.bounds),
 *   heritageExactCategories: 유적이 아닌데 국가유산과 이름이 정확히 같으면 점수를 줄 분류(예: ['PARK']),
 *   parkIgnoreWords: 주요 공원 이름을 견줄 때 더 뺄 말(기본 PARK_LOOSE_WORDS. 끄려면 [])
 * }
 * @returns {
 *   decisions, libraryMatches, parkMatches, parkLosers, heritageMatches,
 *   parkLooseExtra: parkIgnoreWords가 비었을 때, PARK_LOOSE_WORDS를 빼면 붙는 주요 공원(점수를 주지 않은 것. 리포트 참고용),
 *   otherCategoryHeritage: 유적이 아닌 분류의 국가유산 일치(점수를 주지 않은 것. relation으로 정확·포함을 나눈다),
 *   notOpen: 아직 열지 않은 곳 [{ place, wouldMatch, kept }](wouldMatch는 열려 있었다면 붙었을 국가유산·주요 공원 이름, 없으면 null.
 *            kept는 숨김 예외 목록에 있어 숨기지 않은 곳),
 *   missingRank, keepUnknown
 * }
 */
export function tunePlaces({
  places, candidates, library, parks, heritage, keepNames = [], bounds, heritageExactCategories = [], parkIgnoreWords = PARK_LOOSE_WORDS,
}) {
  if (!bounds) throw new Error('tunePlaces: bounds가 필요합니다');
  const badExact = heritageExactCategories.filter((c) => HERITAGE_NEVER_CATEGORIES.includes(c) || HERITAGE_CATEGORIES.includes(c));
  if (badExact.length) throw new Error(`heritageExactCategories에 넣을 수 없는 분류: ${badExact.join(', ')}`);
  const keep = new Set(keepNames);
  const seedNames = new Set(places.map((p) => p.name));
  const keepUnknown = keepNames.filter((name) => !seedNames.has(name));
  const candidatesById = new Map(candidates.map((c) => [String(c.kakaoPlaceId), c]));
  const liveHeritage = heritage.filter((h) => !h.cancelled);

  const hideOf = new Map(); // kakaoPlaceId -> { reason, match? }
  // 아직 열지 않은 곳("예정"): 파일과 분류를 가리지 않고 먼저 숨긴다
  for (const p of places) {
    if (p.active && isNotOpenName(p.name)) hideOf.set(p.kakaoPlaceId, { reason: 'not-open' });
  }

  const libraryMatches = [];
  for (const p of places) {
    if (p.category !== 'LIBRARY' || !p.active) continue;
    const match = bestMatch(p, library, MATCH_METERS.library);
    if (match) libraryMatches.push({ place: p, match });
    if (hideOf.has(p.kakaoPlaceId)) continue; // 아직 열지 않은 곳으로 이미 숨겼다
    if (isSmallLibraryName(p.name)) hideOf.set(p.kakaoPlaceId, { reason: 'small-library-name', match });
    else if (match?.item.type === SMALL_LIBRARY_TYPE) hideOf.set(p.kakaoPlaceId, { reason: 'small-library-pubdata', match });
  }

  const missingRank = [];
  for (const [category, rule] of Object.entries(TUNE_CAPS)) {
    // 아직 열지 않은 곳은 칸의 자리를 차지하지 않게 상한 계산에서 뺀다
    const pool = places.filter((p) => p.file === CAP_FILE && p.category === category && p.active && !isNotOpenName(p.name));
    const { keepIds, missingRank: missing } = capKeepIds(pool, candidatesById, { ...rule, bounds });
    missingRank.push(...missing);
    const reason = category === 'CAFE' ? 'cafe-cap' : 'study-cafe-cap';
    for (const p of pool) {
      if (!keepIds.has(p.kakaoPlaceId) && !hideOf.has(p.kakaoPlaceId)) hideOf.set(p.kakaoPlaceId, { reason });
    }
  }

  const remains = (p) => p.active && (!hideOf.has(p.kakaoPlaceId) || keep.has(p.name));
  // 점수 규칙의 대상: 남는 곳 가운데 아직 열지 않은 곳("예정")을 뺀 것(숨김 예외로 남긴 "예정" 장소에도 점수를 주지 않는다)
  const scorable = (p) => remains(p) && !isNotOpenName(p.name);
  const scoreOfPlace = new Map(); // kakaoPlaceId -> [{ rule, match? }]
  const addScore = (p, entry) => {
    if (!scoreOfPlace.has(p.kakaoPlaceId)) scoreOfPlace.set(p.kakaoPlaceId, []);
    scoreOfPlace.get(p.kakaoPlaceId).push(entry);
  };

  const heritageMatches = [];
  const otherCategoryHeritage = [];
  for (const p of places) {
    if (!scorable(p)) continue;
    const match = bestMatch(p, liveHeritage, MATCH_METERS.heritage);
    if (!match) continue;
    const rule = heritageRule(match.item.kind);
    const exactScope = heritageExactCategories.includes(p.category) && match.relation === 'exact';
    if (HERITAGE_CATEGORIES.includes(p.category) || (exactScope && rule)) {
      heritageMatches.push({ place: p, match, rule });
      if (rule) addScore(p, { rule, match });
    } else if (rule && !HERITAGE_NEVER_CATEGORIES.includes(p.category)) {
      // 유적이 아닌 분류의 국가유산 일치(탑골공원, 선농단역사공원 등). 점수는 주지 않고 리포트에만 남긴다
      otherCategoryHeritage.push({ place: p, match, rule });
    }
  }

  const parkHitsWith = (ignoreWords) => {
    const hits = [];
    for (const p of places) {
      if (!scorable(p) || !PARK_CATEGORIES.includes(p.category)) continue;
      const match = bestMatch(p, parks, MATCH_METERS.park, { ignoreWords });
      if (match) hits.push({ place: p, match });
    }
    return hits;
  };
  const { winners: parkMatches, losers: parkLosers } = oneSeedPerItem(parkHitsWith(parkIgnoreWords));
  for (const hit of parkMatches) addScore(hit.place, { rule: 'park', match: hit.match });
  // 참고: 이름의 '근린'·'도시자연'만 달라서 못 붙인 주요 공원(parkIgnoreWords를 주면 붙는다)
  const itemKey = (hit) => hit.match.item.id ?? hit.match.item.name;
  const matchedParks = new Set(parkMatches.map(itemKey));
  const parkLooseExtra = parkIgnoreWords.length
    ? []
    : oneSeedPerItem(parkHitsWith(PARK_LOOSE_WORDS)).winners.filter((hit) => !matchedParks.has(itemKey(hit)));

  for (const p of places) {
    if (scorable(p) && p.category === 'STUDY_CAFE') addScore(p, { rule: 'study-cafe' });
  }

  // 아직 열지 않은 곳과, 열려 있었다면 붙었을 공공데이터 이름(리포트용)
  const notOpen = places.filter((p) => hideOf.get(p.kakaoPlaceId)?.reason === 'not-open').map((p) => {
    const match = HERITAGE_CATEGORIES.includes(p.category)
      ? bestMatch(p, liveHeritage, MATCH_METERS.heritage)
      : PARK_CATEGORIES.includes(p.category)
        ? bestMatch(p, parks, MATCH_METERS.park, { ignoreWords: parkIgnoreWords })
        : null;
    return { place: p, wouldMatch: match ? match.item.name : null, kept: keep.has(p.name) };
  });

  const decisions = places.map((p) => {
    const hidden = hideOf.get(p.kakaoPlaceId) ?? null;
    const kept = hidden !== null && keep.has(p.name);
    const scores = (scoreOfPlace.get(p.kakaoPlaceId) ?? [])
      .map((entry) => ({ ...entry, ...scoreOf(entry.rule) }))
      .sort((a, b) => b.rewardPoint - a.rewardPoint);
    const top = scores[0] ?? null;
    return {
      ...p,
      hide: hidden !== null && !kept ? hidden : null,
      keptBy: kept ? hidden : null, // 예외 목록이 아니었으면 숨겼을 사유
      score: top && { rule: top.rule, rewardPoint: top.rewardPoint, curated: scores.some((s) => s.curated), match: top.match ?? null },
    };
  });

  return { decisions, libraryMatches, parkMatches, parkLosers, parkLooseExtra, heritageMatches, otherCategoryHeritage, notOpen, missingRank, keepUnknown };
}

/** 판정 뒤의 값(활성, 점수, 뽈뽈 추천). 리포트의 집계와 테스트가 쓴다. */
export function finalState(d) {
  return {
    active: d.active && d.hide === null,
    rewardPoint: d.score ? d.score.rewardPoint : d.rewardPoint,
    hotType: d.score?.curated ? CURATED : d.hotType,
  };
}

/** SQL 주석에 넣을 글자(줄바꿈을 공백으로). */
function commentText(s) {
  return String(s ?? '').replace(/\s+/g, ' ').trim();
}

/** 판정 한 건 -> UPDATE 문. 바꿀 것이 없으면 null. H2와 PostgreSQL에서 똑같이 도는 문법만 쓴다. */
export function updateStatement(d) {
  const sets = [];
  // 시드에서 이미 비활성인 곳도 다시 적는다(원래 비활성 재확인). 그런 곳에는 hide도 score도 없다
  if (!d.active || d.hide) sets.push('active = FALSE');
  else if (d.score) {
    sets.push(`reward_point = ${d.score.rewardPoint}`);
    if (d.score.curated) sets.push(`hot_type = ${sqlLiteral(CURATED)}`);
  }
  if (!sets.length) return null;
  return `UPDATE places SET ${sets.join(', ')} WHERE kakao_place_id = ${sqlLiteral(d.kakaoPlaceId)}; -- ${commentText(d.name)}`;
}

/** 갱신 SQL에서 "원래 비활성 재확인" 묶음의 제목. */
export const RECONFIRM_TITLE = '원래 비활성 재확인(시드에서 이미 active=FALSE인 대형 프랜차이즈 카페. 시드를 그 전 상태로 넣은 DB에서도 숨긴다)';

/** SQL에서 묶음을 나누는 순서와 제목. */
const SQL_SECTIONS = [
  { title: RECONFIRM_TITLE, pick: (d) => !d.active },
  { title: '작은도서관 숨김(이름에 "작은도서관")', pick: (d) => d.hide?.reason === 'small-library-name' },
  { title: '작은도서관 숨김(공공데이터 종류가 작은도서관)', pick: (d) => d.hide?.reason === 'small-library-pubdata' },
  { title: '카페 숨김(V903, 1km 칸마다 1곳만 남김)', pick: (d) => d.hide?.reason === 'cafe-cap' },
  { title: '스터디카페 숨김(V903, 3km 칸마다 1곳만 남김)', pick: (d) => d.hide?.reason === 'study-cafe-cap' },
  { title: `아직 열지 않은 곳 숨김(이름의 괄호 안에 "${NOT_OPEN_WORD}")`, pick: (d) => d.hide?.reason === 'not-open' },
  { title: `국보·사적·사적및명승: ${POINTS.heritageTop}점, 뽈뽈 추천`, pick: (d) => !d.hide && d.score?.rule === 'heritage-top' },
  { title: `보물·시도 지정: ${POINTS.heritage}점`, pick: (d) => !d.hide && d.score?.rule === 'heritage' },
  { title: `주요 공원: ${POINTS.park}점, 뽈뽈 추천`, pick: (d) => !d.hide && d.score?.rule === 'park' },
  { title: `스터디카페(남은 곳): ${POINTS.studyCafe}점`, pick: (d) => !d.hide && d.score?.rule === 'study-cafe' },
];

/** 카카오 id 순(숫자가 아닌 SAMPLE id는 뒤로, 글자순). 다시 만들어도 줄 순서가 같게 한다. */
function byKakaoId(a, b) {
  const x = Number(a.kakaoPlaceId);
  const y = Number(b.kakaoPlaceId);
  if (Number.isFinite(x) && Number.isFinite(y)) return x - y;
  if (Number.isFinite(x) !== Number.isFinite(y)) return Number.isFinite(x) ? -1 : 1;
  return String(a.kakaoPlaceId).localeCompare(String(b.kakaoPlaceId));
}

/**
 * 판정 -> 갱신 SQL. kakao_place_id 기준 UPDATE만 쓰고, 두 번 돌려도 결과가 같다.
 * 시드에만 있는 SAMPLE 행은 실서버에서 0행이 바뀔 뿐 오류가 아니다.
 * @param header 맨 위 주석 줄들("-- " 없이)
 */
export function toUpdateSql(decisions, { header = [] } = {}) {
  const lines = header.map((line) => `-- ${line}`);
  let total = 0;
  for (const section of SQL_SECTIONS) {
    const rows = decisions.filter(section.pick).sort(byKakaoId);
    if (!rows.length) continue;
    lines.push('', `-- ${section.title}: ${rows.length}곳`);
    for (const d of rows) lines.push(updateStatement(d));
    total += rows.length;
  }
  return { sql: lines.join('\n') + '\n', statements: total };
}

/**
 * 갱신 SQL(toUpdateSql이 쓴 V904, 04)에서 숨긴 장소의 kakao_place_id를 읽는다(updateStatement가 쓴 "active = FALSE" 줄, 쓰인 순서).
 * 다른 스크립트(collect-events.mjs)가 지금 지도에 나오지 않는 장소를 알 때 쓴다.
 */
export function hiddenIdsOfUpdateSql(sql) {
  const found = String(sql ?? '').matchAll(/^UPDATE places SET active = FALSE WHERE kakao_place_id = '((?:[^']|'')*)';/gm);
  return [...found].map((m) => m[1].replace(/''/g, "'"));
}

/**
 * SQL 글자에서 문자열 값('…')을 모두 꺼낸다('' 이스케이프를 푼다). -- 주석 안의 것은 빼고, 값마다 줄 번호를 붙인다.
 * 데모 시드가 장소를 이름으로 쓰는 곳(p.name = '…', VALUES의 place_name)을 찾을 때 쓴다.
 * @returns [{ value, line }]
 */
export function sqlStringLiterals(sql) {
  const out = [];
  let line = 1;
  for (let i = 0; i < sql.length; i++) {
    const c = sql[i];
    if (c === '\n') line++;
    else if (c === '-' && sql[i + 1] === '-') {
      while (i < sql.length && sql[i] !== '\n') i++;
      line++;
    } else if (c === "'") {
      const startLine = line;
      let value = '';
      for (i++; i < sql.length; i++) {
        if (sql[i] === "'") {
          if (sql[i + 1] === "'") {
            value += "'";
            i++;
          } else break;
        } else {
          if (sql[i] === '\n') line++;
          value += sql[i];
        }
      }
      out.push({ value, line: startLine });
    }
  }
  return out;
}

/**
 * 데모 시드가 이름으로 쓰는 장소와 판정을 견준다.
 * @param decisions tunePlaces의 decisions
 * @param demoFiles [{ file(표시 이름), sql }]
 * @returns {
 *   used: [{ name, files, places: 판정들 }]  시드 장소 이름과 같은 문자열 값이 데모 시드에 있는 것,
 *   hidden: used 중 이번 판정으로 숨는 장소가 있는 것(경고: 숨김 예외 목록에 넣어야 한다),
 *   kept: used 중 숨김 예외 덕분에 남은 것,
 *   inactive: used 중 시드에서 이미 비활성인 것(이번 판정과 상관없음),
 *   duplicated: used 중 같은 이름의 시드 장소가 여러 곳인 것(이름 조인이 여러 줄을 만든다),
 *   rescored: used 중 점수가 바뀌는 것(local에서는 갱신 SQL이 데모 시드보다 먼저 돌아 데모 인증 점수가 달라진다)
 * }
 */
export function demoSeedCheck(decisions, demoFiles) {
  const byName = new Map();
  for (const d of decisions) {
    if (!byName.has(d.name)) byName.set(d.name, []);
    byName.get(d.name).push(d);
  }
  const usedBy = new Map(); // 이름 -> 파일 집합
  for (const { file, sql } of demoFiles) {
    for (const { value } of sqlStringLiterals(sql)) {
      if (!byName.has(value)) continue;
      if (!usedBy.has(value)) usedBy.set(value, new Set());
      usedBy.get(value).add(file);
    }
  }
  const used = [...usedBy.entries()]
    .map(([name, files]) => ({ name, files: [...files].sort(), places: byName.get(name) }))
    .sort((a, b) => a.name.localeCompare(b.name));
  return {
    used,
    hidden: used.filter((u) => u.places.some((d) => d.hide !== null)),
    kept: used.filter((u) => u.places.some((d) => d.keptBy !== null)),
    inactive: used.filter((u) => u.places.some((d) => !d.active)),
    duplicated: used.filter((u) => u.places.length > 1),
    rescored: used.filter((u) => u.places.some((d) => d.hide === null && d.score !== null)),
  };
}

function countInto(target, key) {
  target[key] = (target[key] ?? 0) + 1;
}

/**
 * 리포트용 집계(순수 함수).
 * @param result tunePlaces 결과
 * @param pubdata { library, parks, heritage }(매칭 못 한 공공데이터 수를 세려고 받는다)
 * @param demo demoSeedCheck 결과(없으면 null)
 */
export function summarize(result, pubdata, demo = null) {
  const { decisions } = result;
  const byCategory = {};
  const hideReasons = Object.fromEntries(Object.keys(HIDE_REASONS).map((k) => [k, 0]));
  const points = {};
  for (const d of decisions) {
    const row = (byCategory[d.category] ??= { total: 0, inactiveBefore: 0, hidden: 0, remaining: 0 });
    row.total++;
    if (!d.active) row.inactiveBefore++;
    else if (d.hide) {
      row.hidden++;
      hideReasons[d.hide.reason]++;
    } else {
      row.remaining++;
      const { rewardPoint } = finalState(d);
      countInto(points, rewardPoint === null ? 'default' : String(rewardPoint));
    }
  }
  const totals = { total: 0, inactiveBefore: 0, hidden: 0, remaining: 0 };
  for (const row of Object.values(byCategory)) {
    for (const k of Object.keys(totals)) totals[k] += row[k];
  }

  const live = decisions.filter((d) => finalState(d).active);
  const curated = live.filter((d) => finalState(d).hotType === CURATED);
  const curatedGroups = {
    existing: curated.filter((d) => d.hotType === CURATED),
    heritage: curated.filter((d) => d.hotType !== CURATED && d.score?.rule === 'heritage-top'),
    park: curated.filter((d) => d.hotType !== CURATED && d.score?.rule === 'park'),
  };
  // 숨는 장소가 뽈뽈 추천이었으면 추천에서도 빠진다
  const curatedHidden = decisions.filter((d) => d.hide !== null && d.hotType === CURATED);

  const matchedIds = (hits) => new Set(hits.map((h) => h.match.item.id ?? h.match.item.name));
  const libMatched = matchedIds(result.libraryMatches);
  const parkMatched = matchedIds(result.parkMatches);
  const herMatched = matchedIds(result.heritageMatches);
  const liveHeritage = pubdata.heritage.filter((h) => !h.cancelled);
  const withCoords = (rows) => rows.filter((r) => Number.isFinite(r.lat) && Number.isFinite(r.lng));
  const idOf = (r) => r.id ?? r.name;
  const unmatchedByKind = {};
  const heritageByKind = {};
  for (const h of withCoords(liveHeritage)) {
    countInto(heritageByKind, h.kind ?? '(없음)');
    if (!herMatched.has(idOf(h))) countInto(unmatchedByKind, h.kind ?? '(없음)');
  }
  const unmatchedLibraryByType = {};
  for (const l of withCoords(pubdata.library)) {
    if (!libMatched.has(idOf(l))) countInto(unmatchedLibraryByType, l.type ?? '(없음)');
  }
  const unmatched = {
    library: {
      total: pubdata.library.length,
      noCoords: pubdata.library.length - withCoords(pubdata.library).length,
      unmatched: withCoords(pubdata.library).filter((l) => !libMatched.has(idOf(l))).length,
      unmatchedByType: unmatchedLibraryByType,
    },
    parks: {
      total: pubdata.parks.length,
      noCoords: pubdata.parks.filter((p) => !Number.isFinite(p.lat)).map((p) => p.name),
      unmatched: withCoords(pubdata.parks).filter((p) => !parkMatched.has(idOf(p))).map((p) => p.name),
      farExact: farExactMatches(
        withCoords(pubdata.parks).filter((p) => !parkMatched.has(idOf(p))),
        live.filter((d) => PARK_CATEGORIES.includes(d.category)),
        MATCH_METERS.park,
      ),
    },
    heritage: {
      total: pubdata.heritage.length,
      cancelled: pubdata.heritage.length - liveHeritage.length,
      noCoords: liveHeritage.length - withCoords(liveHeritage).length,
      byKind: heritageByKind,
      unmatchedByKind,
      unmatchedTop: withCoords(liveHeritage)
        .filter((h) => ['사적', '사적및명승'].includes(h.kind) && !herMatched.has(idOf(h)))
        .map((h) => h.name),
    },
  };

  return {
    byCategory,
    totals,
    hideReasons,
    points,
    curated: curatedGroups,
    curatedTotal: curated.length,
    curatedHidden,
    // 시드에서 이미 비활성인 곳: 갱신 SQL에 active = FALSE로 다시 적는다
    inactiveReconfirmed: decisions.filter((d) => !d.active),
    kept: decisions.filter((d) => d.keptBy !== null),
    unmatched,
    demo,
  };
}

/**
 * 못 붙인 공공데이터 항목 가운데, 이름이 정확히 같은 시드 장소가 거리 기준 밖에 있는 것(가장 가까운 한 곳).
 * 넓은 공원은 공공데이터 좌표와 카카오 좌표가 멀 수 있다. 기준을 넓힐지 볼 때 쓴다.
 * @returns [{ name, seedName, distanceM }]
 */
export function farExactMatches(items, places, meters) {
  const out = [];
  for (const item of items) {
    if (!hasCoords(item)) continue;
    let best = null;
    for (const p of places) {
      if (!hasCoords(p) || nameRelation(p.name, item.name) !== 'exact') continue;
      const distance = haversineMeters(p.lat, p.lng, item.lat, item.lng);
      if (distance <= meters) continue;
      if (!best || distance < best.distance) best = { place: p, distance };
    }
    if (best) out.push({ name: item.name, seedName: best.place.name, distanceM: Math.round(best.distance) });
  }
  return out;
}

const CATEGORY_ORDER = ['CAFE', 'STUDY_CAFE', 'LIBRARY', 'PARK', 'HERITAGE', 'MUSEUM', 'MOVIE', 'SHOPPING'];
const CATEGORY_LABELS = {
  CAFE: '카페', STUDY_CAFE: '스터디카페', LIBRARY: '도서관', PARK: '공원', HERITAGE: '유적지', MUSEUM: '박물관', MOVIE: '영화관', SHOPPING: '쇼핑센터',
};

function categoryLabel(code) {
  return CATEGORY_LABELS[code] ? `${CATEGORY_LABELS[code]}(${code})` : String(code);
}

function num(n) {
  return Number(n).toLocaleString('en-US');
}

function percent(part, whole) {
  return whole ? `${((part / whole) * 100).toFixed(1)}%` : '0%';
}

function cell(v) {
  return String(v ?? '').replace(/\|/g, '\\|').replace(/\s+/g, ' ').trim();
}

function mdTable(headers, rows) {
  return [
    `| ${headers.join(' | ')} |`,
    `| ${headers.map(() => '---').join(' | ')} |`,
    ...rows.map((row) => `| ${row.map(cell).join(' | ')} |`),
  ];
}

function nameList(names) {
  return names.length ? names.join(', ') : '(없음)';
}

function relationLabel(relation) {
  return relation === 'exact' ? '정확히 같음' : '포함';
}

function seedTag(d) {
  return d.file === CAP_FILE ? '' : `(${d.file})`;
}

function byName(a, b) {
  return String(a.name).localeCompare(String(b.name), 'ko');
}

/**
 * 사람이 읽는 리포트(Markdown). 차례 2에서 사용자가 숫자와 목록을 확인하는 문서다.
 * @param meta { generatedAt, command, inputs: [글자], notes: [글자], sqlPath, statements, heritageExactCategories }
 * @param result tunePlaces 결과
 * @param summary summarize 결과(unmatched.parks.farExact가 있으면 같이 적는다)
 */
export function toReportMarkdown(meta, result, summary) {
  const L = [];
  const { decisions } = result;
  const s = summary;
  L.push('# 장소 거르기·보상 차등 판정 리포트(17단계 A-2)', '');
  L.push(`- 생성: ${meta.generatedAt}, 명령: \`${meta.command}\``);
  for (const line of meta.inputs ?? []) L.push(`- 입력: ${line}`);
  L.push(`- 갱신 SQL 초안: \`${meta.sqlPath}\` (UPDATE ${num(meta.statements)}문, kakao_place_id 기준, 장소 행을 지우거나 더하지 않음)`);
  L.push('- 이 파일은 생성 결과다. 규칙이나 숨김 예외 목록을 바꾼 뒤 다시 만든다.', '');

  // 1. 카테고리별
  L.push('## 1. 카테고리별 남김·숨김', '');
  const cats = [...CATEGORY_ORDER.filter((c) => s.byCategory[c]), ...Object.keys(s.byCategory).filter((c) => !CATEGORY_ORDER.includes(c))];
  L.push(...mdTable(
    ['카테고리', '시드 전체', '원래 비활성', '이번에 숨김', '남음'],
    [
      ...cats.map((c) => [categoryLabel(c), num(s.byCategory[c].total), num(s.byCategory[c].inactiveBefore), num(s.byCategory[c].hidden), num(s.byCategory[c].remaining)]),
      ['합계', num(s.totals.total), num(s.totals.inactiveBefore), num(s.totals.hidden), num(s.totals.remaining)],
    ],
  ));
  const cafe = s.byCategory.CAFE;
  if (cafe) {
    const activeBefore = s.totals.total - s.totals.inactiveBefore;
    L.push('', `- 카페 비율(활성 장소 기준): 이전 ${num(cafe.total - cafe.inactiveBefore)}/${num(activeBefore)}(${percent(cafe.total - cafe.inactiveBefore, activeBefore)}) -> 이후 ${num(cafe.remaining)}/${num(s.totals.remaining)}(${percent(cafe.remaining, s.totals.remaining)})`);
  }
  L.push(`- 숨김 사유: ${Object.entries(s.hideReasons).map(([k, v]) => `${HIDE_REASONS[k]} ${num(v)}`).join(', ')}`);
  const notOpen = result.notOpen ?? [];
  if (notOpen.length) {
    const label = (n) => `${n.place.name}(${n.place.category}${n.place.file === CAP_FILE ? '' : ` ${n.place.file}`}${n.wouldMatch ? `, 열려 있었다면 ${n.wouldMatch}에 붙음` : ''})`;
    const hiddenNotOpen = notOpen.filter((n) => !n.kept);
    const keptNotOpen = notOpen.filter((n) => n.kept);
    L.push(`- 아직 열지 않은 곳(이름의 괄호 안에 "${NOT_OPEN_WORD}") ${num(hiddenNotOpen.length)}곳을 숨겼다: ${nameList(hiddenNotOpen.map(label))}`);
    if (keptNotOpen.length) {
      L.push(`- 아직 열지 않았지만 숨김 예외 목록에 있어 남긴 곳 ${num(keptNotOpen.length)}곳(점수와 뽈뽈 추천은 주지 않는다): ${nameList(keptNotOpen.map(label))}`);
    }
  }
  const reconfirmed = s.inactiveReconfirmed ?? [];
  L.push(
    '- "원래 비활성"은 시드에서 이미 active=FALSE인 프랜차이즈 카페다. 상한과 점수 판정에서는 빼고, 갱신 SQL에는 active = FALSE로 다시 적는다' +
      '(시드를 그 전 상태로 넣은 DB, 곧 실서버를 맞추려는 것. local 시드에서는 바뀌는 것이 없다).',
  );
  L.push(`- 원래 비활성 재확인 ${num(reconfirmed.length)}곳: ${nameList([...reconfirmed].sort(byName).map((d) => `${d.name}${seedTag(d)}`))}`, '');

  // 2. 점수별
  L.push('## 2. 점수별 수(남는 장소)', '');
  const ruleByPoint = { [POINTS.heritageTop]: '국보·사적·사적및명승(뽈뽈 추천)', [POINTS.heritage]: '보물·시도 지정', [POINTS.park]: '주요 공원(뽈뽈 추천)', [POINTS.studyCafe]: '스터디카페(남은 곳)' };
  const pointKeys = Object.keys(s.points).filter((k) => k !== 'default').map(Number).sort((a, b) => b - a);
  L.push(...mdTable(
    ['reward_point', '수', '규칙'],
    [
      ...pointKeys.map((p) => [String(p), num(s.points[String(p)]), ruleByPoint[p] ?? '시드의 기존 값 그대로']),
      ['기본(NULL)', num(s.points.default ?? 0), '카테고리 기본값(카페·공원·쇼핑 100, 그 밖 300)'],
    ],
  ));
  L.push('');

  // 3. CURATED
  L.push(`## 3. 뽈뽈 추천(CURATED) 목록: ${num(s.curatedTotal)}곳`, '');
  const tagged = (list) => nameList([...list].sort(byName).map((d) => `${d.name}${seedTag(d)}`));
  L.push(`- 기존 그대로 ${num(s.curated.existing.length)}곳: ${tagged(s.curated.existing)}`);
  L.push(`- 새로 넣음(국보·사적·사적및명승) ${num(s.curated.heritage.length)}곳: ${tagged(s.curated.heritage)}`);
  L.push(`- 새로 넣음(주요 공원) ${num(s.curated.park.length)}곳: ${tagged(s.curated.park)}`);
  if (s.curatedHidden.length) L.push(`- 주의: 기존 뽈뽈 추천인데 이번에 숨는 곳 ${num(s.curatedHidden.length)}곳: ${tagged(s.curatedHidden)}`);
  L.push('');

  // 4. 국가유산
  L.push('## 4. 국가유산 매칭', '');
  const exactNote = meta.heritageExactCategories?.length ? `, 이름이 정확히 같은 ${meta.heritageExactCategories.join('·')} 분류` : '';
  L.push(`- 대상: 유적지(HERITAGE) 분류${exactNote}. 이름이 같거나 서로 포함하고 ${num(MATCH_METERS.heritage)}m 안, 후보가 여럿이면 정확히 같은 이름 먼저.`, '');
  const ruleOrder = { 'heritage-top': 0, heritage: 1 };
  const herRows = [...result.heritageMatches].sort((a, b) => (ruleOrder[a.rule] ?? 2) - (ruleOrder[b.rule] ?? 2) || byName(a.place, b.place));
  const verdict = (rule) => (rule === 'heritage-top' ? `${POINTS.heritageTop}점, 추천` : rule === 'heritage' ? `${POINTS.heritage}점` : '점수 없음(종목이 규칙 밖)');
  L.push(...mdTable(
    ['장소', '분류·시드', '종목', '국가유산 이름', '이름', '거리', '후보 수', '판정'],
    herRows.map((h) => [h.place.name, `${h.place.category} ${h.place.file}`, h.match.item.kind, h.match.item.name, relationLabel(h.match.relation), `${num(h.match.distanceM)}m`, h.match.candidates, verdict(h.rule)]),
  ));
  const matchedPlaces = new Set(result.heritageMatches.map((h) => h.place.kakaoPlaceId));
  const noMatch = decisions.filter((d) => HERITAGE_CATEGORIES.includes(d.category) && finalState(d).active && !matchedPlaces.has(d.kakaoPlaceId));
  L.push('', `- 유적지 분류인데 국가유산과 못 맞춘 곳 ${num(noMatch.length)}곳(점수 그대로): ${nameList(noMatch.map((d) => d.name))}`);
  const others = (relation) => result.otherCategoryHeritage
    .filter((h) => h.match.relation === relation)
    .sort((a, b) => byName(a.place, b.place))
    .map((h) => `${h.place.name}(${h.place.category}${h.place.file === CAP_FILE ? '' : ` ${h.place.file}`}) = [${h.match.item.kind}] ${h.match.item.name} ${num(h.match.distanceM)}m`);
  L.push(`- 참고(점수 주지 않음): 유적지가 아닌 분류인데 국가유산과 이름이 정확히 같은 곳 ${num(others('exact').length)}곳(넣으려면 \`--heritage-exact <분류>\`): ${nameList(others('exact'))}`);
  L.push(`- 참고(점수 주지 않음): 유적지가 아닌 분류이고 이름이 포함 관계인 곳 ${num(others('contains').length)}곳(카페·스터디카페 제외): ${nameList(others('contains'))}`);
  L.push('');

  // 5. 주요 공원
  L.push('## 5. 주요 공원 매칭', '');
  L.push(`- 대상: 공원(PARK) 분류. 이름이 같거나 서로 포함하고 ${num(MATCH_METERS.park)}m 안. 주요 공원 하나는 시드 한 곳에만 붙인다(정확히 같은 이름 먼저, 그다음 가까운 곳).`, '');
  const parkRows = [...result.parkMatches].sort((a, b) => byName(a.place, b.place));
  L.push(...mdTable(
    ['장소', '시드', '주요 공원 이름', '이름', '거리'],
    parkRows.map((h) => [h.place.name, h.place.file, h.match.item.name, relationLabel(h.match.relation), `${num(h.match.distanceM)}m`]),
  ));
  const containsParks = parkRows.filter((h) => h.match.relation !== 'exact').map((h) => `${h.place.name} = ${h.match.item.name}`);
  L.push('', `- 이름이 포함 관계로 붙은 곳 ${num(containsParks.length)}곳(확인 필요): ${nameList(containsParks)}`);
  L.push(`- 같은 주요 공원에 붙었지만 밀려서 점수를 주지 않은 곳 ${num(result.parkLosers.length)}곳: ${nameList(result.parkLosers.map((h) => `${h.place.name}(${h.match.item.name}은 ${h.wonBy}에)`))}`);
  if (meta.parkIgnoreWords?.length) {
    L.push(`- 이름을 견줄 때 ${meta.parkIgnoreWords.map((w) => `"${w}"`).join(', ')}도 뺐다(공공데이터는 "여의도근린공원", 카카오는 "여의도공원"으로 적는다. 끄려면 \`--park-ignore-words none\`).`);
    const looseOnly = parkRows.filter((h) => nameRelation(h.place.name, h.match.item.name) === null);
    L.push(`- 그 말을 빼서 붙은 곳 ${num(looseOnly.length)}곳: ${nameList(looseOnly.map((h) => `${h.place.name}${seedTag(h.place)} = ${h.match.item.name} ${num(h.match.distanceM)}m${h.match.relation === 'exact' ? '' : '(포함)'}`))}`);
  } else {
    const extra = [...(result.parkLooseExtra ?? [])].sort((a, b) => byName(a.place, b.place));
    L.push(`- 참고(점수 주지 않음): 이름에서 ${PARK_LOOSE_WORDS.map((w) => `"${w}"`).join('·')}을 빼면 붙는 주요 공원 ${num(extra.length)}곳(공공데이터는 "여의도근린공원", 카카오는 "여의도공원"으로 적는다). 넣으려면 \`--park-ignore-words ${PARK_LOOSE_WORDS.join(',')}\`: ${nameList(extra.map((h) => `${h.place.name}${seedTag(h.place)} = ${h.match.item.name} ${num(h.match.distanceM)}m${h.match.relation === 'exact' ? '' : '(포함)'}`))}`);
  }
  L.push('');

  // 6. 작은도서관
  L.push('## 6. 작은도서관', '');
  const byReason = (reason) => decisions.filter((d) => d.hide?.reason === reason).sort(byName);
  const smallName = byReason('small-library-name');
  const smallPub = byReason('small-library-pubdata');
  L.push(`- 이름에 "작은도서관"이 있는 곳 ${num(smallName.length)}곳, 이름에는 없지만 공공데이터 종류가 작은도서관인 곳 ${num(smallPub.length)}곳(이름 같거나 포함, ${MATCH_METERS.library}m 안).`);
  L.push(`- 공공데이터로만 판정한 곳: ${nameList(smallPub.map((d) => `${d.name}${seedTag(d)}${d.hide.match.relation === 'exact' ? '' : ` = ${d.hide.match.item.name}(포함)`}`))}`);
  const conflict = smallName.filter((d) => d.hide.match && d.hide.match.item.type !== SMALL_LIBRARY_TYPE);
  L.push(`- 이름에는 "작은도서관"이 있지만 공공데이터 종류는 다른 곳 ${num(conflict.length)}곳(이름 규칙대로 숨김): ${nameList(conflict.map((d) => `${d.name}(${d.hide.match.item.type})`))}`);
  L.push('');

  // 7. 데모 시드
  L.push('## 7. 데모 시드 확인', '');
  if (!s.demo) {
    L.push('- 데모 시드 파일을 주지 않아 확인하지 않았다.');
  } else {
    const d = s.demo;
    L.push(`- 확인한 파일: ${nameList(d.files ?? [])}`);
    if (d.missingFiles?.length) L.push(`- 찾지 못해 확인하지 못한 파일: ${nameList(d.missingFiles)}`);
    L.push(`- 데모 시드가 이름으로 쓰는 장소: ${num(d.used.length)}곳`);
    if (d.hidden.length) {
      L.push(`- **경고: 데모 시드가 쓰는데 이번에 숨는 장소 ${num(d.hidden.length)}곳.** 숨김 예외 목록에 넣거나 데모 시드를 바꿔야 한다.`);
      for (const u of d.hidden) {
        L.push(`  - ${u.name}: ${u.places.filter((p) => p.hide).map((p) => HIDE_REASONS[p.hide.reason]).join(', ')} (${u.files.join(', ')})`);
      }
    } else {
      L.push('- 경고 없음: 데모 시드가 쓰는 장소 가운데 이번에 숨는 곳은 없다.');
    }
    L.push(`- 데모 시드가 쓰는 장소 중 점수가 바뀌는 곳 ${num(d.rescored.length)}곳(local은 이 갱신이 데모 시드보다 먼저 돌아 데모 인증 점수가 달라진다): ${nameList(d.rescored.map((u) => `${u.name}(${u.places.filter((p) => p.score).map((p) => `${p.rewardPoint ?? '기본'}→${p.score.rewardPoint}`).join(', ')})`))}`);
    L.push(`- 시드에서 이미 비활성인 곳(판정 대상이 아니고 갱신 SQL에 비활성으로 다시 적힌다): ${nameList(d.inactive.map((u) => u.name))}`);
    L.push(`- 같은 이름의 시드 장소가 여러 곳인 것: ${nameList(d.duplicated.map((u) => `${u.name}(${u.places.length}곳)`))}`);
  }
  const keptNames = new Set(s.kept.map((d) => d.name));
  const idle = (meta.keepNames ?? []).filter((name) => !keptNames.has(name));
  L.push(`- 숨김 예외 목록 ${num((meta.keepNames ?? []).length)}곳 중 이번 규칙에 실제로 걸린 곳: ${nameList(s.kept.map((d) => `${d.name}(${HIDE_REASONS[d.keptBy.reason]})`))}`);
  L.push(`- 숨김 예외 목록에 있지만 어느 규칙에도 걸리지 않은 곳(목록에 두어도 영향 없음): ${nameList(idle)}`);
  L.push('');

  // 8. 매칭 못 한 공공데이터
  L.push('## 8. 매칭 못 한 공공데이터', '');
  const u = s.unmatched;
  L.push(`- 도서관: ${num(u.library.total)}곳 중 시드 도서관과 못 맞춘 곳 ${num(u.library.unmatched)}곳(좌표 없음 ${num(u.library.noCoords)}곳 별도). 종류별: ${Object.entries(u.library.unmatchedByType).sort((a, b) => b[1] - a[1]).map(([k, v]) => `${k} ${num(v)}`).join(', ') || '(없음)'}`);
  L.push(`- 주요 공원: ${num(u.parks.total)}곳 중 시드 공원과 못 맞춘 곳 ${num(u.parks.unmatched.length)}곳, 좌표 없음 ${num(u.parks.noCoords.length)}곳(${nameList(u.parks.noCoords)})`);
  L.push(`  - 못 맞춘 곳: ${nameList(u.parks.unmatched)}`);
  if (u.parks.farExact) {
    L.push(`  - 그중 이름이 정확히 같은 시드 공원이 ${num(MATCH_METERS.park)}m 밖에 있는 곳 ${num(u.parks.farExact.length)}곳: ${nameList(u.parks.farExact.map((f) => `${f.name}(${num(f.distanceM)}m)`))}`);
  }
  L.push(`- 국가유산: ${num(u.heritage.total)}건 중 지정 해제 ${num(u.heritage.cancelled)}건, 좌표 없음 ${num(u.heritage.noCoords)}건을 빼고 견줬다. 종목별(좌표 있는 수 / 유적지 시드와 못 맞춘 수):`);
  L.push(`  - ${Object.entries(u.heritage.byKind).sort((a, b) => b[1] - a[1]).map(([k, v]) => `${k} ${num(v)}/${num(u.heritage.unmatchedByKind[k] ?? 0)}`).join(', ')}`);
  L.push(`  - 시드에 없는 사적·사적및명승 ${num(u.heritage.unmatchedTop.length)}건: ${nameList(u.heritage.unmatchedTop)}`);
  L.push('  - 국보·보물은 박물관 소장품(움직이는 유산)이 많아 장소와 맞지 않는 것이 대부분이다.');
  if (result.missingRank.length) L.push(`- 수집 원본에 순번이 없는 V903 장소 ${num(result.missingRank.length)}곳(상한에서 맨 뒤로 감): ${nameList(result.missingRank)}`);
  L.push('');

  if (meta.notes?.length) {
    L.push('## 9. 출처와 이용 조건', '');
    for (const note of meta.notes) L.push(`- ${note}`);
    L.push('');
  }
  return L.join('\n');
}
