// 카카오 로컬 API 수집용 순수 함수 모음(네트워크 없음). collect-places.mjs와 테스트가 함께 쓴다.
// 카카오 호출이 필요한 수집 루프(collectSelected)는 검색 함수를 인자로 받아 테스트에서 가짜 함수를 넣을 수 있게 했다.

/**
 * 수집 지역 표. 지역을 더하려면 여기에 한 줄을 더한다.
 * 이름(키)은 --region 값과 출력 파일 이름(places-<이름>.json)에 쓰이므로 영문 소문자로 짓는다.
 *  - label: 출력 JSON의 district와 안내 문구에 쓰는 이름
 *  - prefix: 지번 주소나 도로명 주소가 이 글자로 시작하는 장소만 그 지역 장소로 본다
 *  - exclude(선택): 지번 주소나 도로명 주소 중 하나라도 이 글자로 시작하면 뺀다
 *  - select(선택): true면 고르기 모드(칸·질의마다 첫 쪽만 받고 --sql에서 칸별 상한으로 고른다)가 기본이다
 *  - franchise, franchiseBasis(선택): 고르기 --sql의 프랜차이즈 카페 방침과 기준 기본값(없으면 DEFAULT_SELECT_OPTIONS: exclude, category). 옵션으로 바꿀 수 있다
 *  - bounds: 지역을 넉넉히 덮는 사각형(경도 x, 위도 y). 이웃 구도 걸리므로 실제 지역 여부는 주소로 다시 거른다
 */
export const REGIONS = {
  // 서비스 지역(기본). OpenStreetMap 행정경계 범위(경도 126.9489~127.0234, 위도 37.5658~37.6324)에 네 방향 400m 이상 여유를 뒀다.
  jongno: { label: '서울 종로구', prefix: '서울 종로구', bounds: { minX: 126.944, minY: 37.56, maxX: 127.03, maxY: 37.64 } },
  // 리허설용 테스트 지역(서비스 지역 아님). 동작구 전체(노량진동, 상도동, 흑석동, 사당동, 대방동, 신대방동 등).
  dongjak: { label: '서울 동작구', prefix: '서울 동작구', bounds: { minX: 126.895, minY: 37.47, maxX: 126.99, maxY: 37.525 } },
  // 서울 전체(12단계). OpenStreetMap 서울특별시 행정경계(relation 2297418, Nominatim 2026-12-03 조회) 범위
  // (경도 126.7644~127.1838, 위도 37.4285~37.7015)에 네 방향 400m 이상 여유를 뒀다.
  // 동작구는 실제 수집한 24곳(seed-local V902)이 이미 있어 뺀다. 종로구는 넣는다(V900과 겹치는 것은 --sql에서 뺀다).
  // 프랜차이즈 카페는 모든 지역 기본값(DEFAULT_SELECT_OPTIONS)대로 모두 뺀다.
  seoul: {
    label: '서울특별시',
    prefix: '서울 ',
    exclude: ['서울 동작구'],
    select: true,
    bounds: { minX: 126.759, minY: 37.424, maxX: 127.189, maxY: 37.706 },
  },
};

/** --region을 주지 않았을 때 쓰는 지역. */
export const DEFAULT_REGION = 'jongno';

/**
 * 지역 표에 값이 없을 때 쓰는 고르기 --sql 기본값. 대형 프랜차이즈 카페는 모든 지역에서 뺀다(서울 12-03 승인, 종로·동작까지 넓힘).
 * 기준이 category인 것은 카카오 분류 끝 마디에 브랜드가 붙는 것을 실제 수집에서 확인했기 때문이다(목록에 없는 체인도 걸린다).
 */
export const DEFAULT_SELECT_OPTIONS = Object.freeze({ franchise: 'exclude', franchiseBasis: 'category' });

/** 지역의 고르기 --sql 기본값(프랜차이즈 방침과 기준). 지역 표에 없으면 DEFAULT_SELECT_OPTIONS. */
export function selectDefaults(regionName) {
  const region = getRegion(regionName);
  return {
    franchise: region.franchise ?? DEFAULT_SELECT_OPTIONS.franchise,
    franchiseBasis: region.franchiseBasis ?? DEFAULT_SELECT_OPTIONS.franchiseBasis,
  };
}

/** 지역 이름으로 지역 표의 항목을 찾는다. 모르는 이름이면 지원 지역 목록을 담은 오류를 던진다. */
export function getRegion(name) {
  if (!Object.hasOwn(REGIONS, name)) {
    throw new Error(`알 수 없는 지역: ${name} (지원 지역: ${Object.keys(REGIONS).join(', ')})`);
  }
  return REGIONS[name];
}

/** 지역별 기본 출력 파일 이름(scripts/out 아래). 지역마다 파일을 나눠 서로 덮어쓰지 않게 한다. */
export function defaultFileNames(regionName) {
  getRegion(regionName);
  return { json: `places-${regionName}.json`, sql: `places-${regionName}.sql` };
}

/**
 * 수집 질의 정의. type=category는 카카오 카테고리 그룹 코드, type=keyword는 키워드 검색.
 * accept: 결과의 category_name에 이 중 하나가 들어 있어야 채택한다(키워드 검색의 잡음 제거). 비면 모두 채택.
 * cellDeg: 고르기 모드에서 이 질의를 부르는 칸 크기(도). 촘촘한 분류는 0.01(약 1km), 드문 분류는 0.03(약 3km).
 *          기존 모드(jongno, dongjak)는 cellDeg와 상관없이 0.01도 칸을 쪼개 가며 끝까지 받는다.
 * 같은 장소가 여러 질의에 걸리면 먼저 선언된(앞선) 질의의 카테고리가 이긴다.
 * 고르기 모드에서는 첫 질의(카페)가 칸이 지역 밖인지 판정하므로 맨 앞에 두고 cellDeg를 기본 칸(0.01)으로 둔다.
 */
export const QUERIES = [
  { type: 'category', code: 'CE7', category: 'CAFE', accept: [], cellDeg: 0.01 },
  { type: 'keyword', query: '스터디카페', category: 'STUDY_CAFE', accept: ['스터디카페'], cellDeg: 0.01 },
  { type: 'keyword', query: '공원', category: 'PARK', accept: ['공원'], cellDeg: 0.01 },
  { type: 'keyword', query: '도서관', category: 'LIBRARY', accept: ['도서관'], cellDeg: 0.03 },
  { type: 'keyword', query: '영화관', category: 'MOVIE', accept: ['영화관'], cellDeg: 0.03 },
  { type: 'keyword', query: '박물관', category: 'MUSEUM', accept: ['박물관', '미술관'], cellDeg: 0.03 },
  { type: 'keyword', query: '고궁', category: 'HERITAGE', accept: ['문화유적', '고궁', '사적', '유적'], cellDeg: 0.03 },
  { type: 'keyword', query: '유적지', category: 'HERITAGE', accept: ['문화유적', '고궁', '사적', '유적'], cellDeg: 0.03 },
  { type: 'keyword', query: '백화점', category: 'SHOPPING', accept: ['백화점', '쇼핑', '대형마트'], cellDeg: 0.03 },
  { type: 'keyword', query: '쇼핑센터', category: 'SHOPPING', accept: ['백화점', '쇼핑', '대형마트'], cellDeg: 0.03 },
];

/** 질의의 짧은 이름(카테고리 코드나 키워드). 진행 파일의 키와 후보의 query 필드에 쓴다. */
export function queryLabel(query) {
  return query.type === 'category' ? query.code : query.query;
}

/** 한 변을 cellDeg 크기로 나눈 칸 수(끝 칸은 짧을 수 있다). buildGrid와 고르기 계획이 같은 계산을 쓴다. */
function gridCount(span, cellDeg) {
  return Math.ceil(span / cellDeg - 1e-9);
}

/** bounds를 cellDeg 크기 사각형들로 나눈다. 각 셀은 {minX,minY,maxX,maxY}. 순서는 아래 줄부터, 줄 안에서는 서쪽부터. */
export function buildGrid(bounds, cellDeg) {
  const cells = [];
  const cols = gridCount(bounds.maxX - bounds.minX, cellDeg);
  const rows = gridCount(bounds.maxY - bounds.minY, cellDeg);
  for (let r = 0; r < rows; r++) {
    for (let c = 0; c < cols; c++) {
      cells.push({
        minX: round6(bounds.minX + c * cellDeg),
        minY: round6(bounds.minY + r * cellDeg),
        maxX: round6(Math.min(bounds.maxX, bounds.minX + (c + 1) * cellDeg)),
        maxY: round6(Math.min(bounds.maxY, bounds.minY + (r + 1) * cellDeg)),
      });
    }
  }
  return cells;
}

/** 셀을 4등분한다(결과가 45개 상한에 걸릴 때 재귀 분할용). */
export function splitCell(cell) {
  const mx = round6((cell.minX + cell.maxX) / 2);
  const my = round6((cell.minY + cell.maxY) / 2);
  return [
    { minX: cell.minX, minY: cell.minY, maxX: mx, maxY: my },
    { minX: mx, minY: cell.minY, maxX: cell.maxX, maxY: my },
    { minX: cell.minX, minY: my, maxX: mx, maxY: cell.maxY },
    { minX: mx, minY: my, maxX: cell.maxX, maxY: cell.maxY },
  ];
}

/** 카카오 rect 파라미터: "minX,minY,maxX,maxY" (경도,위도 순). */
export function rectParam(cell) {
  return `${cell.minX},${cell.minY},${cell.maxX},${cell.maxY}`;
}

export function toHttps(url) {
  return typeof url === 'string' ? url.replace(/^http:\/\//i, 'https://') : url;
}

/**
 * 문서가 그 지역 장소인가. 지번 주소나 도로명 주소 중 하나만 지역 접두어로 시작해도 통과한다.
 * 지역에 exclude가 있으면 지번·도로명 중 하나라도 그 접두어로 시작할 때 뺀다. regionName은 지역 이름(REGIONS의 키).
 */
export function isInRegion(doc, regionName) {
  const { prefix, exclude = [] } = getRegion(regionName);
  const addr = doc.address_name || '';
  const road = doc.road_address_name || '';
  if (exclude.some((ex) => addr.startsWith(ex) || road.startsWith(ex))) return false;
  return addr.startsWith(prefix) || road.startsWith(prefix);
}

/** 이 질의에서 이 문서를 채택하는가. */
export function accepts(query, doc) {
  if (!query.accept || query.accept.length === 0) return true;
  const cat = doc.category_name || '';
  return query.accept.some((h) => cat.includes(h));
}

/** places 테이블 열 길이(V100). 넘는 값은 INSERT가 실패하므로 수집 단계에서 거른다. */
export const MAX_NAME_LENGTH = 100;
export const MAX_PHONE_LENGTH = 30;
export const MAX_ADDRESS_LENGTH = 255;

/**
 * 카카오 문서 -> 우리 장소 레코드. 아래 경우는 null(뺀다).
 *  - id가 없거나 좌표가 숫자가 아님
 *  - 이름이 비었거나 100자 초과(name VARCHAR(100))
 *  - 지번 주소와 도로명 주소가 모두 없음(address NOT NULL). 지번 주소가 비면 도로명 주소로 채운다
 *  - 주소가 255자 초과(address VARCHAR(255))
 * 전화번호가 30자를 넘으면 phone만 null로 둔다. 도로명 주소가 255자를 넘으면 roadAddress만 null로 둔다.
 * kakaoCategory는 카카오 category_name 원문이다(수집 JSON과 고르기 보고 전용, SQL에는 넣지 않는다).
 */
export function normalizeDoc(doc, category) {
  const lat = Number(doc.y);
  const lng = Number(doc.x);
  if (!doc.id || !Number.isFinite(lat) || !Number.isFinite(lng)) return null;
  const name = typeof doc.place_name === 'string' ? doc.place_name.trim() : '';
  if (!name || name.length > MAX_NAME_LENGTH) return null;
  let roadAddress = doc.road_address_name || null;
  if (roadAddress && roadAddress.length > MAX_ADDRESS_LENGTH) roadAddress = null;
  const address = doc.address_name || roadAddress;
  if (!address || address.length > MAX_ADDRESS_LENGTH) return null;
  const phone = doc.phone && doc.phone.length <= MAX_PHONE_LENGTH ? doc.phone : null;
  return {
    kakaoPlaceId: String(doc.id),
    name,
    category,
    address,
    roadAddress,
    phone,
    lat,
    lng,
    kakaoPlaceUrl: toHttps(doc.place_url) || `https://place.map.kakao.com/${doc.id}`,
    kakaoCategory: doc.category_name || null,
  };
}

/**
 * (문서, 질의) 쌍들에서 그 지역 장소만 골라 카카오 id로 중복 제거한다. 먼저 나온 항목이 이긴다.
 * @param pairs [{doc, query}]
 * @param regionName 지역 이름(REGIONS의 키). 모르는 이름이면 오류를 던진다.
 */
export function collectPlaces(pairs, regionName) {
  getRegion(regionName); // 쌍이 하나도 없어도 모르는 지역은 바로 알린다
  const byId = new Map();
  for (const { doc, query } of pairs) {
    if (!isInRegion(doc, regionName) || !accepts(query, doc)) continue;
    const place = normalizeDoc(doc, query.category);
    if (place && !byId.has(place.kakaoPlaceId)) byId.set(place.kakaoPlaceId, place);
  }
  return sortById([...byId.values()]);
}

function sqlStr(v) {
  return v == null ? 'NULL' : `'${String(v).replace(/'/g, "''")}'`;
}

/**
 * 수집 결과 -> 검토용 SQL 시드(INSERT). 반경, 점수, 추천 여부는 기본값(검토 때 사람이 고친다).
 * options.header: 맨 위에 더할 주석 줄(각 줄 앞에 '-- '를 붙인다). 주지 않으면 출력은 예전과 같다.
 */
export function toSql(places, options = {}) {
  const lines = [
    ...(options.header ?? []).map((h) => `-- ${h}`),
    '-- 카카오 로컬 API 수집 결과(검토용). 폐업 제거, 장소별 radius/notify_radius/reward_point, 뽈뽈 추천(hot_type)은 검토하며 수정한다.',
    '-- 기본값: radius_m=100, notify_radius_m=200, reward_point=NULL(카테고리 점수), hot_type=NULL',
  ];
  for (const p of places) {
    lines.push(
      'INSERT INTO places (category_id, name, address, road_address, phone, lat, lng, radius_m, notify_radius_m, ' +
        'reward_point, kakao_place_id, kakao_place_url, hot_type, active) VALUES (' +
        `(SELECT id FROM place_categories WHERE code = ${sqlStr(p.category)}), ${sqlStr(p.name)}, ${sqlStr(p.address)}, ` +
        `${sqlStr(p.roadAddress)}, ${sqlStr(p.phone)}, ${p.lat}, ${p.lng}, 100, 200, NULL, ` +
        `${sqlStr(p.kakaoPlaceId)}, ${sqlStr(p.kakaoPlaceUrl)}, NULL, TRUE);`,
    );
  }
  return lines.join('\n') + '\n';
}

function round6(n) {
  return Math.round(n * 1e6) / 1e6;
}

function sortById(places) {
  return places.sort((a, b) => Number(a.kakaoPlaceId) - Number(b.kakaoPlaceId));
}

// ---------------------------------------------------------------------------------------------
// 고르기 모드(--select, 서울 기본): 수집 계획, 수집 루프, 호출 수 추정
// ---------------------------------------------------------------------------------------------

/** 고르기의 기본 칸(약 1km). 상한은 이 칸 기준이고, 지역 밖 판정도 이 칸 단위다. */
export const SELECT_BASE_DEG = 0.01;

/** 고르기 모드에서 칸·질의마다 받는 첫 쪽 크기(카카오 최대 15). */
export const SELECT_PAGE_SIZE = 15;

/**
 * 고르기 모드의 수집 계획. 질의마다 자기 칸 크기(cellDeg)의 격자를 만들고, 칸마다 그 칸이 덮는 기본 칸(1km) 키를 붙인다.
 * 격자는 모두 bounds의 남서쪽 꼭짓점을 원점으로 정렬되므로 3km 칸은 1km 칸 3 x 3(끝 칸은 더 적게)을 정확히 덮는다.
 * 기본 칸 키는 "열,행"(서쪽·남쪽부터 0). 첫 질의(probe)가 지역 밖 판정에 쓰인다.
 * @returns [{ query, queryIndex, label, cellDeg, probe, cells: [{ key, rect, baseKeys }] }]
 */
export function buildSelectPlan(bounds, queries = QUERIES, baseDeg = SELECT_BASE_DEG) {
  if (queries.length === 0) throw new Error('질의가 없습니다');
  const baseCols = gridCount(bounds.maxX - bounds.minX, baseDeg);
  const baseRows = gridCount(bounds.maxY - bounds.minY, baseDeg);
  return queries.map((query, queryIndex) => {
    const cellDeg = query.cellDeg ?? baseDeg;
    const factor = Math.round(cellDeg / baseDeg);
    if (factor < 1 || Math.abs(factor * baseDeg - cellDeg) > 1e-9) {
      throw new Error(`칸 크기 ${cellDeg}도는 기본 칸 ${baseDeg}도의 정수배여야 합니다 (${queryLabel(query)})`);
    }
    if (queryIndex === 0 && factor !== 1) {
      throw new Error(`첫 질의(${queryLabel(query)})는 지역 밖 판정에 쓰이므로 기본 칸 크기(${baseDeg}도)여야 합니다`);
    }
    const cols = gridCount(bounds.maxX - bounds.minX, cellDeg);
    const cells = buildGrid(bounds, cellDeg).map((rect, i) => {
      const c = i % cols;
      const r = Math.floor(i / cols);
      const baseKeys = [];
      for (let br = r * factor; br < Math.min((r + 1) * factor, baseRows); br++) {
        for (let bc = c * factor; bc < Math.min((c + 1) * factor, baseCols); bc++) baseKeys.push(`${bc},${br}`);
      }
      return { key: `${c},${r}`, rect, baseKeys };
    });
    return { query, queryIndex, label: queryLabel(query), cellDeg, probe: queryIndex === 0, cells };
  });
}

/** 좌표가 속한 기본 칸(1km)의 키 "열,행". 원점은 bounds의 남서쪽 꼭짓점이다. */
export function baseCellKey(lat, lng, bounds, baseDeg = SELECT_BASE_DEG) {
  const c = Math.floor((lng - bounds.minX) / baseDeg + 1e-9);
  const r = Math.floor((lat - bounds.minY) / baseDeg + 1e-9);
  return `${c},${r}`;
}

/** 이 질의·칸을 지역 밖이라 건너뛰는가: 첫 질의(probe)가 아니고, 덮는 기본 칸이 모두 지역 밖으로 판정된 경우. */
export function isSkippedCell(task, cell, isBaseOutside) {
  return !task.probe && cell.baseKeys.every((k) => isBaseOutside(k));
}

/**
 * 고르기 모드의 호출 수. isBaseOutside(기본 칸 키)가 true인 칸은 첫 질의만 부르고 나머지는 건너뛴다고 본다.
 * @returns { perQuery: [{ label, category, cellDeg, cells, maxCalls, expectedCalls }], maxCalls, expectedCalls, baseCells, outsideBaseCells }
 */
export function estimateSelectCalls(plan, isBaseOutside = () => false) {
  const perQuery = plan.map((task) => ({
    label: task.label,
    category: task.query.category,
    cellDeg: task.cellDeg,
    cells: task.cells.length,
    maxCalls: task.cells.length,
    expectedCalls: task.cells.filter((cell) => !isSkippedCell(task, cell, isBaseOutside)).length,
  }));
  const probeCells = plan[0].cells;
  return {
    perQuery,
    maxCalls: sum(perQuery.map((q) => q.maxCalls)),
    expectedCalls: sum(perQuery.map((q) => q.expectedCalls)),
    baseCells: probeCells.length,
    outsideBaseCells: probeCells.filter((cell) => isBaseOutside(cell.key)).length,
  };
}

/** 점([경도, 위도])이 다각형([[경도, 위도], ...], 닫는 점 생략 가능) 안에 있는가(반직선 교차). */
export function pointInPolygon([x, y], polygon) {
  let inside = false;
  for (let i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
    const [xi, yi] = polygon[i];
    const [xj, yj] = polygon[j];
    if (yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

/** 기본 칸 중심이 경계 다각형 밖인 칸의 키 집합(--dry-run 추정용). */
export function outsideKeysByOutline(plan, outline) {
  const out = new Set();
  for (const cell of plan[0].cells) {
    const { minX, minY, maxX, maxY } = cell.rect;
    if (!pointInPolygon([(minX + maxX) / 2, (minY + maxY) / 2], outline)) out.add(cell.key);
  }
  return out;
}

/** 고르기 모드 수집 상태(진행 파일에 그대로 저장한다). */
export function newSelectState(regionName, bounds) {
  return { version: 1, region: regionName, bounds, stats: { calls: 0, callsByQuery: {} }, done: [], outside: [], places: [] };
}

/** 같은 카카오 id가 다시 나오면 먼저 선언된 질의의 후보를 남긴다. */
function mergeCandidate(byId, candidate, order) {
  const prev = byId.get(candidate.kakaoPlaceId);
  if (!prev || order(candidate.query) < order(prev.query)) byId.set(candidate.kakaoPlaceId, candidate);
}

function queryOrder(queries) {
  const index = new Map(queries.map((q, i) => [queryLabel(q), i]));
  return (label) => index.get(label) ?? queries.length;
}

/**
 * 고르기 모드 수집 루프. 칸·질의마다 첫 쪽만 부르고(쪼개기, 2~3쪽 없음) 받는 즉시 거른다.
 *  - 거르기: accepts, isInRegion(exclude 포함), normalizeDoc. 원본 문서는 쌓지 않는다.
 *  - 후보에는 query(질의 이름), rank(그 질의·칸 결과 안 순번, 1부터), cell(수집 칸 rect)을 붙인다.
 *  - 첫 질의(카페) 결과가 1개 이상인데 지역 주소(exclude 적용 뒤)가 하나도 없으면 그 기본 칸을 지역 밖으로 표시한다.
 *    결과가 0개인 칸(산, 강)은 지역 밖으로 보지 않는다. 다른 질의는 덮는 기본 칸이 모두 지역 밖이면 건너뛴다.
 *  - 끝난 (질의, 칸) 키를 state.done에 남기고, checkpointEvery 호출마다와 질의가 끝날 때 checkpoint(state)를 부른다.
 *    state를 다시 넣으면 끝난 키는 다시 부르지 않는다(이어 받기). 오류로 멈출 때도 checkpoint를 부른 뒤 오류를 다시 던진다.
 * @param search async (query, rect) => 카카오 응답 { documents, meta } (첫 쪽, size 15)
 * @param bounds 수집 사각형(기본: 지역 표의 bounds. 테스트에서 작은 사각형을 넣는다)
 * @returns { places(카카오 id 순), stats, state }
 */
export async function collectSelected({
  regionName,
  search,
  bounds = getRegion(regionName).bounds,
  queries = QUERIES,
  baseDeg = SELECT_BASE_DEG,
  state,
  checkpoint = () => {},
  checkpointEvery = 50,
  log = () => {},
}) {
  getRegion(regionName);
  const plan = buildSelectPlan(bounds, queries, baseDeg);
  const st = state ?? newSelectState(regionName, bounds);
  const order = queryOrder(queries);
  const done = new Set(st.done);
  const outside = new Set(st.outside);
  const byId = new Map();
  for (const p of st.places) mergeCandidate(byId, p, order);
  let sinceSave = 0;
  const save = () => {
    st.done = [...done];
    st.outside = [...outside];
    st.places = [...byId.values()];
    checkpoint(st);
    sinceSave = 0;
  };
  try {
    for (const task of plan) {
      for (const cell of task.cells) {
        const key = `${task.label}|${cell.key}`;
        if (done.has(key) || isSkippedCell(task, cell, (k) => outside.has(k))) continue;
        const res = await search(task.query, cell.rect);
        st.stats.calls++;
        st.stats.callsByQuery[task.label] = (st.stats.callsByQuery[task.label] ?? 0) + 1;
        const docs = res?.documents ?? [];
        let inRegion = 0;
        docs.forEach((doc, i) => {
          if (!isInRegion(doc, regionName)) return;
          inRegion++;
          if (!accepts(task.query, doc)) return;
          const place = normalizeDoc(doc, task.query.category);
          if (place) mergeCandidate(byId, { ...place, query: task.label, rank: i + 1, cell: rectParam(cell.rect) }, order);
        });
        if (task.probe && docs.length > 0 && inRegion === 0) outside.add(cell.key);
        done.add(key);
        if (++sinceSave >= checkpointEvery) {
          save();
          log(`  호출 ${st.stats.calls}회, 후보 ${byId.size}건 (중간 저장)`);
        }
      }
      save();
      log(`질의 완료: ${task.label} (누적 호출 ${st.stats.calls}회, 후보 ${byId.size}건, 지역 밖 1km 칸 ${outside.size}개)`);
    }
  } catch (e) {
    save();
    throw e;
  }
  const est = estimateSelectCalls(plan, (k) => outside.has(k));
  const stats = {
    mode: 'select',
    calls: st.stats.calls,
    callsByQuery: { ...st.stats.callsByQuery },
    baseCells: est.baseCells,
    outsideBaseCells: outside.size,
    skippedQueryCells: est.maxCalls - est.expectedCalls,
    candidates: byId.size,
  };
  return { places: sortById([...byId.values()]), stats, state: st };
}

// ---------------------------------------------------------------------------------------------
// 고르기(--sql, 고르기 모드): 칸별 상한, 공원 이름, 프랜차이즈 카페, 기존 시드와 겹침 빼기
// ---------------------------------------------------------------------------------------------

/** 1km 칸(기본 칸)마다 분류별로 남기는 최대 개수(12단계 계획 권장안). */
export const DEFAULT_CAPS = Object.freeze({
  CAFE: 3, STUDY_CAFE: 1, PARK: 2, LIBRARY: 2, MOVIE: 3, MUSEUM: 3, HERITAGE: 3, SHOPPING: 3,
});

/** 이름에 들어 있으면 공원 후보에서 빼는 말(도착 인증 대상으로 너무 작다). */
export const EXCLUDED_PARK_NAME_PARTS = ['어린이공원', '소공원'];

/**
 * 카카오 분류(category_name)의 어느 마디에든 들어 있으면 고르기에서 빼는 말(12-03 사용자 승인).
 * 키즈카페(서울형키즈카페 포함)와 무인카페는 퀘스트로 찾아갈 카페가 아니다. 분류와 상관없이 적용하고 상한을 차지하지 않는다.
 */
export const EXCLUDED_KAKAO_CATEGORY_PARTS = ['키즈카페', '무인카페'];

/** 유적(HERITAGE) 이름이 이 말로 끝나면 궁·왕릉·절의 부속 건물로 보고 뺀다(12-03 사용자 승인). */
export const HERITAGE_ANNEX_SUFFIXES = Object.freeze(['정자각', '비각', '범종각', '영각', '홍살문', '재실']);

/** 유적 이름이 이 말로 끝나면 건물이 없는 표지석(옛 터, 사건 현장)으로 보고 뺀다. 이름이 '유적지'로 끝나면 남긴다. */
export const HERITAGE_MARKER_SUFFIXES = Object.freeze(['터', '현장', '장소']);

/**
 * 유적 후보를 이름으로 빼는 이유. { rule, match } 또는 null(남긴다).
 *  - prefix: 이름이 다른 장소 이름(baseNames) 뒤에 공백이 붙은 것으로 시작한다(경복궁 연생전, 덕수궁 즉조당 등 궁 안 건물). match는 그 장소 이름
 *  - annex: 이름이 HERITAGE_ANNEX_SUFFIXES로 끝난다(헌인릉 정자각, 봉은사 범종각, 하마비와 탕평비각 등). match는 그 끝말
 *  - marker: 이름이 HERITAGE_MARKER_SUFFIXES로 끝난다(돈의문터, 이한열피격현장 등). '유적지'로 끝나면 적용하지 않는다
 * @param baseNames 비교할 장소 이름(괄호 부분은 미리 뺀 것). 기존 시드(V900, V902)와 다른 유적 후보의 이름이다
 */
export function heritageExcludeReason(name, baseNames) {
  const n = String(name ?? '').trim();
  for (const base of baseNames) {
    if (base && n.startsWith(`${base} `)) return { rule: 'prefix', match: base };
  }
  const annex = HERITAGE_ANNEX_SUFFIXES.find((s) => n.endsWith(s));
  if (annex) return { rule: 'annex', match: annex };
  if (!n.endsWith('유적지')) {
    const marker = HERITAGE_MARKER_SUFFIXES.find((s) => n.endsWith(s));
    if (marker) return { rule: 'marker', match: marker };
  }
  return null;
}

/** 카카오 분류 마디 중 parts의 말이 들어 있는 것이 있으면 그 말(parts 순서로 첫 번째), 없으면 null. */
export function excludedCategoryPart(place, parts = EXCLUDED_KAKAO_CATEGORY_PARTS) {
  if (!place.kakaoCategory) return null;
  const segments = String(place.kakaoCategory).split('>').map((s) => s.trim());
  return parts.find((part) => segments.some((seg) => seg.includes(part))) ?? null;
}

/** --franchise 방침. keep: 거르지 않음, cap1: 1km 칸마다 프랜차이즈 카페 최대 1곳(카페 상한 안), exclude: 모두 뺌. */
export const FRANCHISE_POLICIES = ['keep', 'cap1', 'exclude'];

/** --franchise-basis. list: 브랜드 목록에 걸린 것만 프랜차이즈로 본다. category: 카카오 분류 끝 마디의 브랜드 후보도 포함. */
export const FRANCHISE_BASES = ['list', 'category'];

/**
 * 흔한 체인 카페 브랜드. aliases는 이름(공백 무시) 앞부분이나 카카오 분류 끝 마디와 맞춰 본다(표기 변형 포함).
 * 3차례 분포표를 보고 더하거나 뺀다.
 */
export const FRANCHISE_BRANDS = [
  { brand: '스타벅스', aliases: ['스타벅스'] },
  { brand: '이디야커피', aliases: ['이디야커피', '이디야'] },
  { brand: '메가MGC커피', aliases: ['메가MGC커피', '메가엠지씨커피', '메가커피'] },
  { brand: '투썸플레이스', aliases: ['투썸플레이스', '투썸'] },
  { brand: '빽다방', aliases: ['빽다방'] },
  { brand: '컴포즈커피', aliases: ['컴포즈커피'] },
  { brand: '할리스', aliases: ['할리스'] },
  { brand: '폴바셋', aliases: ['폴바셋'] },
  { brand: '커피빈', aliases: ['커피빈'] },
  { brand: '파스쿠찌', aliases: ['파스쿠찌'] },
  { brand: '엔제리너스', aliases: ['엔제리너스'] },
  { brand: '탐앤탐스', aliases: ['탐앤탐스'] },
  { brand: '더벤티', aliases: ['더벤티'] },
  { brand: '매머드커피', aliases: ['매머드커피', '매머드익스프레스'] },
  { brand: '공차', aliases: ['공차'] },
  { brand: '블루보틀', aliases: ['블루보틀'] },
  { brand: '커피에반하다', aliases: ['커피에반하다'] },
  { brand: '감성커피', aliases: ['감성커피'] },
  { brand: '하삼동커피', aliases: ['하삼동커피'] },
  { brand: '텐퍼센트커피', aliases: ['텐퍼센트커피', '텐퍼센트스페셜티커피'] },
  { brand: '바나프레소', aliases: ['바나프레소'] },
  { brand: '더착한커피', aliases: ['더착한커피'] },
  { brand: '드롭탑', aliases: ['드롭탑'] },
  { brand: '요거프레소', aliases: ['요거프레소'] },
  { brand: '셀렉토커피', aliases: ['셀렉토커피'] },
  { brand: '커피나무', aliases: ['커피나무'] },
  { brand: '카페게이트', aliases: ['카페게이트'] },
  { brand: '우지커피', aliases: ['우지커피'] },
  { brand: '카페베네', aliases: ['카페베네'] },
  { brand: '커피베이', aliases: ['커피베이'] },
  { brand: '더리터', aliases: ['더리터'] },
  { brand: '달콤커피', aliases: ['달콤커피'] },
  { brand: '토프레소', aliases: ['토프레소'] },
  { brand: '커피스미스', aliases: ['커피스미스'] },
  { brand: '만랩커피', aliases: ['만랩커피'] },
  { brand: '카페봄봄', aliases: ['카페봄봄'] },
  { brand: '스무디킹', aliases: ['스무디킹'] },
  { brand: '쥬씨', aliases: ['쥬씨'] },
];

/** 카카오 카페 분류의 브랜드가 아닌 하위 분류(끝 마디가 이것이면 브랜드 후보가 아니다). */
export const GENERIC_CAFE_SEGMENTS = [
  '음식점', '카페', '커피전문점', '테마카페', '디저트카페', '북카페', '갤러리카페', '애견카페', '고양이카페', '보드카페',
  '만화카페', '키즈카페', '라이브카페', '룸카페', '사주카페', '스터디카페', '다방', '전통찻집', '찻집', '차', '생과일전문점',
  '제과,베이커리', '아이스크림', '간식', '떡,한과', '도넛', '와플', '토스트',
];

function compact(s) {
  return String(s ?? '').replace(/\s+/g, '').toLowerCase();
}

/** 카카오 category_name의 끝 마디("음식점 > 카페 > 커피전문점 > 스타벅스" -> "스타벅스"). 없으면 ''. */
export function lastCategorySegment(kakaoCategory) {
  if (!kakaoCategory) return '';
  return String(kakaoCategory).split('>').at(-1).trim();
}

function isGenericCafeSegment(segment) {
  return GENERIC_CAFE_SEGMENTS.includes(segment) || /(카페|전문점|찻집)$/.test(segment);
}

/**
 * 프랜차이즈 판정 상세. { brand, source } 또는 null.
 *  - source 'list': 브랜드 목록의 표기가 이름(공백 무시) 앞부분이나 카카오 분류 끝 마디 앞부분과 맞음
 *  - source 'category': 목록에는 없지만 카카오 분류가 3마디 이상이고 끝 마디가 일반 하위 분류가 아님(브랜드 후보)
 */
export function franchiseInfo(place) {
  const name = compact(place.name);
  const segment = lastCategorySegment(place.kakaoCategory);
  const seg = compact(segment);
  for (const { brand, aliases } of FRANCHISE_BRANDS) {
    for (const alias of aliases) {
      const a = compact(alias);
      if (name.startsWith(a) || (seg && seg.startsWith(a))) return { brand, source: 'list' };
    }
  }
  const depth = place.kakaoCategory ? String(place.kakaoCategory).split('>').length : 0;
  if (depth >= 3 && segment && !isGenericCafeSegment(segment)) return { brand: segment, source: 'category' };
  return null;
}

/**
 * 프랜차이즈 카페면 브랜드 이름, 아니면 null.
 * basis 'category'(기본): 목록 브랜드와 카카오 분류 끝 마디의 브랜드 후보를 모두 돌려준다.
 * basis 'list': 목록 브랜드만 돌려준다(분류 끝 마디가 목록 브랜드인 경우는 포함).
 */
export function franchiseBrand(place, basis = 'category') {
  const info = franchiseInfo(place);
  if (!info) return null;
  if (basis === 'list' && info.source !== 'list') return null;
  return info.brand;
}

/**
 * 칸별·분류별 상한으로 고른다(순수 함수).
 *  - 후보마다 장소 좌표로 1km 칸(bounds 원점 기준 0.01도 격자)을 정하고 (칸, 분류)마다 caps[분류]개까지 남긴다(caps에 없는 분류는 제한 없음).
 *  - 순서: rank(정확도 순번)가 앞선 것부터, 같으면 먼저 선언된 질의, 그다음 카카오 id. rank가 없으면 맨 뒤.
 *  - 카카오 분류 마디에 excludedCategoryParts(기본 EXCLUDED_KAKAO_CATEGORY_PARTS)가 들어가면 뺀다(상한을 차지하지 않는다).
 *  - 유적은 heritageExcludeReason에 걸리면 뺀다(상한을 차지하지 않는다). 이름 비교 대상은 heritageBaseNames(기존 시드 이름)와
 *    후보 중 유적의 이름이고, 괄호 부분은 빼고 비교한다.
 *  - 공원은 이름에 EXCLUDED_PARK_NAME_PARTS가 들어가면 뺀다(상한을 차지하지 않는다).
 *  - 카페만 franchise 방침을 적용한다. cap1은 칸마다 프랜차이즈 1곳까지(카페 상한 안), exclude는 모두 뺀다.
 * @param options { bounds(필수), baseDeg, franchise: keep|cap1|exclude, franchiseBasis: list|category, queries, excludedCategoryParts, heritageBaseNames }
 * @returns { places(카카오 id 순), dropped: { category, heritageName, parkName, franchise, cap }, droppedByCategoryPart: { 말: 개수 },
 *            heritageDropped: [{ kakaoPlaceId, name, rule, match }] }
 */
export function selectPerCell(candidates, caps = DEFAULT_CAPS, options = {}) {
  const {
    bounds, baseDeg = SELECT_BASE_DEG, franchise = 'keep', franchiseBasis = 'list', queries = QUERIES,
    excludedCategoryParts = EXCLUDED_KAKAO_CATEGORY_PARTS, heritageBaseNames = [],
  } = options;
  const heritageBases = new Set(
    [...heritageBaseNames, ...candidates.filter((p) => p.category === 'HERITAGE').map((p) => p.name)]
      .map((n) => sampleSearchQuery(n ?? '')) // 괄호 부분을 뺀다("청계천 광화문 구간(청계광장)" -> "청계천 광화문 구간")
      .filter(Boolean),
  );
  if (!bounds) throw new Error('selectPerCell: bounds가 필요합니다');
  if (!FRANCHISE_POLICIES.includes(franchise)) throw new Error(`알 수 없는 프랜차이즈 방침: ${franchise}`);
  if (!FRANCHISE_BASES.includes(franchiseBasis)) throw new Error(`알 수 없는 프랜차이즈 기준: ${franchiseBasis}`);
  const order = queryOrder(queries);
  const rankOf = (p) => (Number.isFinite(p.rank) ? p.rank : Infinity);
  const sorted = [...candidates].sort(
    (a, b) => rankOf(a) - rankOf(b) || order(a.query) - order(b.query) || Number(a.kakaoPlaceId) - Number(b.kakaoPlaceId),
  );
  const taken = new Map();
  const franchiseTaken = new Map();
  const seen = new Set();
  const dropped = { category: 0, heritageName: 0, parkName: 0, franchise: 0, cap: 0 };
  const droppedByCategoryPart = {};
  const heritageDropped = [];
  const places = [];
  for (const p of sorted) {
    if (seen.has(p.kakaoPlaceId)) continue;
    seen.add(p.kakaoPlaceId);
    const part = excludedCategoryPart(p, excludedCategoryParts);
    if (part !== null) {
      dropped.category++;
      droppedByCategoryPart[part] = (droppedByCategoryPart[part] ?? 0) + 1;
      continue;
    }
    if (p.category === 'HERITAGE') {
      const why = heritageExcludeReason(p.name, heritageBases);
      if (why) {
        dropped.heritageName++;
        heritageDropped.push({ kakaoPlaceId: p.kakaoPlaceId, name: p.name, ...why });
        continue;
      }
    }
    if (p.category === 'PARK' && EXCLUDED_PARK_NAME_PARTS.some((w) => (p.name ?? '').includes(w))) {
      dropped.parkName++;
      continue;
    }
    const cell = baseCellKey(p.lat, p.lng, bounds, baseDeg);
    const capKey = `${cell}|${p.category}`;
    if ((taken.get(capKey) ?? 0) >= (caps[p.category] ?? Infinity)) {
      dropped.cap++;
      continue;
    }
    if (p.category === 'CAFE' && franchise !== 'keep' && franchiseBrand(p, franchiseBasis) !== null) {
      if (franchise === 'exclude' || (franchiseTaken.get(cell) ?? 0) >= 1) {
        dropped.franchise++;
        continue;
      }
      franchiseTaken.set(cell, (franchiseTaken.get(cell) ?? 0) + 1);
    }
    taken.set(capKey, (taken.get(capKey) ?? 0) + 1);
    places.push(p);
  }
  heritageDropped.sort((a, b) => Number(a.kakaoPlaceId) - Number(b.kakaoPlaceId));
  return { places: sortById(places), dropped, droppedByCategoryPart, heritageDropped };
}

/** "CAFE=2,PARK=1" -> 기본 상한에 덮어쓴 상한 표. 형식이 틀리면 오류. */
export function parseCaps(text, base = DEFAULT_CAPS) {
  const caps = { ...base };
  for (const part of String(text).split(',').map((s) => s.trim()).filter(Boolean)) {
    const m = /^([A-Z_]+)=(\d+)$/.exec(part);
    if (!m) throw new Error(`상한 형식이 틀렸습니다: ${part} (예: CAFE=2,PARK=1)`);
    caps[m[1]] = Number(m[2]);
  }
  return caps;
}

/** SQL 텍스트에서 문자열 밖의 -- 주석을 공백으로 바꾼다(위치는 그대로). */
function blankSqlComments(sql) {
  const out = sql.split('');
  for (let i = 0; i < sql.length; i++) {
    if (sql[i] === "'") {
      for (i++; i < sql.length; i++) {
        if (sql[i] === "'") {
          if (sql[i + 1] === "'") i++;
          else break;
        }
      }
    } else if (sql[i] === '-' && sql[i + 1] === '-') {
      for (; i < sql.length && sql[i] !== '\n'; i++) out[i] = ' ';
    }
  }
  return out.join('');
}

function sqlValue(raw) {
  const s = raw.trim();
  if (s.length >= 2 && s.startsWith("'") && s.endsWith("'")) return s.slice(1, -1).replace(/''/g, "'");
  if (/^NULL$/i.test(s)) return null;
  if (/^TRUE$/i.test(s)) return true;
  if (/^FALSE$/i.test(s)) return false;
  if (/^-?\d+(\.\d+)?(e[-+]?\d+)?$/i.test(s)) return Number(s);
  return s; // 서브쿼리 등은 원문 그대로
}

/** text[from, to)에서 앞뒤 공백을 뺀 구간 [시작, 끝). */
function trimmedSpan(text, from, to) {
  let s = from;
  let e = to;
  while (s < e && /\s/.test(text[s])) s++;
  while (e > s && /\s/.test(text[e - 1])) e--;
  return [s, e];
}

/**
 * VALUES ( 바로 뒤(start)부터 닫는 괄호까지 값을 읽는다. 문자열 안의 쉼표·괄호와 '' 이스케이프, 중첩 괄호를 처리한다.
 * spans는 값마다 원문에서의 구간 [시작, 끝)(앞뒤 공백 제외)이다.
 */
function parseValueList(text, start) {
  const values = [];
  const spans = [];
  const push = (from, to) => {
    values.push(sqlValue(text.slice(from, to)));
    spans.push(trimmedSpan(text, from, to));
  };
  let depth = 0;
  let tokenStart = start;
  for (let i = start; i < text.length; i++) {
    const ch = text[i];
    if (ch === "'") {
      for (i++; i < text.length; i++) {
        if (text[i] === "'") {
          if (text[i + 1] === "'") i++;
          else break;
        }
      }
    } else if (ch === '(') {
      depth++;
    } else if (ch === ')') {
      if (depth === 0) {
        push(tokenStart, i);
        return { values, spans, end: i + 1 };
      }
      depth--;
    } else if (ch === ',' && depth === 0) {
      push(tokenStart, i);
      tokenStart = i + 1;
    }
  }
  throw new Error('INSERT 값 목록이 닫히지 않았습니다');
}

/**
 * parseSeedInserts와 같지만 행마다 값의 원문 구간도 돌려준다: [{ row: {열: 값}, spans: {열: [시작, 끝)} }].
 * 구간은 원래 sql 기준이다(주석을 지울 때 위치를 그대로 둔다). 시드 파일의 값 몇 개만 바꿔 쓸 때 쓴다.
 */
export function parseSeedInsertsWithSpans(sql) {
  const text = blankSqlComments(sql);
  const out = [];
  const re = /INSERT\s+INTO\s+places\s*\(([^)]*)\)\s*VALUES\s*\(/gi;
  let m;
  while ((m = re.exec(text)) !== null) {
    const cols = m[1].split(',').map((s) => s.trim());
    const { values, spans, end } = parseValueList(text, re.lastIndex);
    if (values.length !== cols.length) {
      throw new Error(`INSERT의 열 ${cols.length}개와 값 ${values.length}개가 맞지 않습니다 (위치 ${m.index})`);
    }
    out.push({
      row: Object.fromEntries(cols.map((c, i) => [c, values[i]])),
      spans: Object.fromEntries(cols.map((c, i) => [c, spans[i]])),
    });
    re.lastIndex = end;
  }
  return out;
}

/**
 * 시드 SQL(V900, V902 형식)의 INSERT INTO places 문을 읽어 열 이름 -> 값 객체로 돌려준다.
 * 문자열은 '' 이스케이프를 푼 값, NULL은 null, 숫자는 number, 서브쿼리는 원문 문자열이다. 주석 안의 INSERT는 무시한다.
 */
export function parseSeedInserts(sql) {
  return parseSeedInsertsWithSpans(sql).map((r) => r.row);
}

/** 시드 행 -> 장소 요약(카테고리 코드는 서브쿼리에서 꺼낸다). */
export function seedRowToPlace(row) {
  const code = /code\s*=\s*'([^']*)'/.exec(String(row.category_id ?? ''))?.[1] ?? null;
  return {
    kakaoPlaceId: row.kakao_place_id == null ? null : String(row.kakao_place_id),
    name: row.name ?? null,
    category: code,
    address: row.address ?? null,
    roadAddress: row.road_address ?? null,
    lat: row.lat,
    lng: row.lng,
  };
}

/** 시드 행들의 카카오 id 집합과 이름 집합(새 데이터에서 겹치는 것을 뺄 때 쓴다). */
export function seedPlaceKeys(rows) {
  const ids = new Set();
  const names = new Set();
  for (const row of rows) {
    if (row.kakao_place_id != null) ids.add(String(row.kakao_place_id));
    if (row.name != null) names.add(String(row.name));
  }
  return { ids, names };
}

/**
 * 종로 보정 결정 파일(scripts/jongno-fix-decisions.json)에서 V900에 반영하기로 한(replace) 카카오 id를 겹침 키에 더한다.
 * V900에 이미 반영됐으면 V900의 id와 같지만, 반영 전에 --sql을 돌려도 서울 데이터와 id가 겹치지 않게 한다.
 * 채택하지 않은 첫 결과(예: 청와대 사랑채, 해온)는 더하지 않는다(서울 데이터에 남아도 된다).
 */
export function addDecisionIds(keys, decisionFile) {
  for (const d of fixDecisionList(decisionFile)) {
    if (d.action === 'replace') keys.ids.add(String(d.kakaoPlaceId));
  }
  return keys;
}

/**
 * 기존 시드(V900, V902, 종로 보정)와 카카오 id나 이름이 같은 후보를 뺀다.
 * 같은 이름이 새 데이터 안에서 여러 번 나오는 것(체인 지점 등)은 빼지 않는다. 기존 시드 이름과 같은 것만 뺀다.
 * @returns { places, dropped: { id, name }, removed: [{ kakaoPlaceId, name, reason }] }
 */
export function removeOverlaps(places, keys) {
  const dropped = { id: 0, name: 0 };
  const removed = [];
  const kept = places.filter((p) => {
    const reason = keys.ids.has(String(p.kakaoPlaceId)) ? 'id' : keys.names.has(p.name) ? 'name' : null;
    if (!reason) return true;
    dropped[reason]++;
    removed.push({ kakaoPlaceId: p.kakaoPlaceId, name: p.name, category: p.category, reason });
    return false;
  });
  return { places: kept, dropped, removed };
}

/** 기존 시드 장소와 이 거리(m) 안이면 같은 장소(별칭, 건물 안 시설)로 보고 뺀다(12-03 메인 결정: 60m에서 25m로 좁힘). */
export const NEAR_SEED_METERS = 25;

/**
 * 기존 시드(V900, V902) 장소와 위치가 겹치는 후보를 뺀다(모든 분류). 겹침 빼기(removeOverlaps)의 연장이다.
 *  - road: 도로명 주소가 기존 시드 장소의 도로명 주소와 같다(둘 다 있을 때만. 경복공원 = 경복궁 사직로 161)
 *  - near: 기존 시드 장소에서 meters(기본 25m) 안이다(기존 시드의 도로명 주소가 NULL이어도 거리는 본다)
 *  - kakao_place_id가 SAMPLE-로 시작하는 시드(V900의 대략 좌표 가짜 장소)는 기준에서 뺀다(거리·도로명 모두). 근처의 실제 장소가 빠지지 않게 한다
 * @param seedPlaces [{ name, roadAddress, lat, lng }](seedRowToPlace 결과. V900은 보정 뒤 좌표)
 * @returns { places, dropped(개수), removed: [{ kakaoPlaceId, name, category, reason, seedName, distanceM }] }
 */
export function removeNearSeed(places, seedPlaces, meters = NEAR_SEED_METERS) {
  const seeds = seedPlaces.filter(
    (s) => Number.isFinite(s.lat) && Number.isFinite(s.lng) && !String(s.kakaoPlaceId ?? '').startsWith('SAMPLE-'),
  );
  const removed = [];
  const kept = places.filter((p) => {
    let hit = null;
    for (const s of seeds) {
      const distanceM = haversineMeters(p.lat, p.lng, s.lat, s.lng);
      const sameRoad = Boolean(p.roadAddress && s.roadAddress && p.roadAddress.trim() === s.roadAddress.trim());
      if (sameRoad || distanceM <= meters) {
        const candidate = { reason: sameRoad ? 'road' : 'near', seedName: s.name, distanceM: Math.round(distanceM) };
        if (!hit || candidate.distanceM < hit.distanceM) hit = candidate; // 가장 가까운 기존 장소를 근거로 남긴다
      }
    }
    if (!hit) return true;
    removed.push({ kakaoPlaceId: p.kakaoPlaceId, name: p.name, category: p.category, ...hit });
    return false;
  });
  return { places: kept, dropped: removed.length, removed };
}

/** 주소의 두 번째 마디(서울 주소면 구 이름). */
export function districtOf(address) {
  return String(address ?? '').trim().split(/\s+/)[1] ?? '(없음)';
}

function countBy(items, keyOf) {
  const counts = {};
  for (const item of items) {
    const k = keyOf(item);
    counts[k] = (counts[k] ?? 0) + 1;
  }
  return Object.fromEntries(Object.entries(counts).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])));
}

/**
 * 고르기 결과 요약(화면 출력과 보고 JSON용).
 * candidates는 겹침 빼기 전 전체 후보, selected는 고른 장소다. 프랜차이즈 분포는 카페 후보 전체 기준이다.
 */
export function summarizeSelection({ candidates, selected }) {
  const cafes = candidates.filter((p) => p.category === 'CAFE');
  const infos = cafes.map((p) => franchiseInfo(p)).filter(Boolean);
  return {
    candidates: candidates.length,
    selected: selected.length,
    byCategory: countBy(selected, (p) => p.category),
    byDistrict: countBy(selected, (p) => districtOf(p.address)),
    franchise: {
      cafeCandidates: cafes.length,
      listBrands: countBy(infos.filter((i) => i.source === 'list'), (i) => i.brand),
      categoryCandidates: countBy(infos.filter((i) => i.source === 'category'), (i) => i.brand),
      selectedBrands: countBy(selected.filter((p) => p.category === 'CAFE').map(franchiseInfo).filter(Boolean), (i) => i.brand),
    },
    cafeCategorySegments: countBy(cafes, (p) => lastCategorySegment(p.kakaoCategory) || '(없음)'),
  };
}

// ---------------------------------------------------------------------------------------------
// 종로 보정(--fix-sample): V900 샘플 장소를 카카오 키워드 검색 첫 결과로 맞춰 본다
// ---------------------------------------------------------------------------------------------

/** 보정 검색 반경(m)과 ok 판정 거리(m). */
export const FIX_SEARCH_RADIUS_M = 500;
export const FIX_OK_METERS = 300;

/** 두 좌표 사이 거리(m, 하버사인, 지구 평균 반지름 6,371,008.8m). */
export function haversineMeters(lat1, lng1, lat2, lng2) {
  const R = 6371008.8;
  const rad = (d) => (d * Math.PI) / 180;
  const dLat = rad(lat2 - lat1);
  const dLng = rad(lng2 - lng1);
  const a = Math.sin(dLat / 2) ** 2 + Math.cos(rad(lat1)) * Math.cos(rad(lat2)) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.asin(Math.min(1, Math.sqrt(a)));
}

/** 보정 검색어: 이름에서 괄호 부분을 뺀다("어니언 안국(한옥 카페)" -> "어니언 안국"). 남는 것이 없으면 이름 그대로. */
export function sampleSearchQuery(name) {
  const q = String(name).replace(/\([^)]*\)/g, ' ').replace(/\s+/g, ' ').trim();
  return q || String(name);
}

/** 이름이 비슷한가: 괄호 부분과 공백을 빼고 한쪽이 다른 쪽을 품으면 비슷하다고 본다. */
export function namesSimilar(a, b) {
  const ca = compact(sampleSearchQuery(a ?? ''));
  const cb = compact(sampleSearchQuery(b ?? ''));
  return ca.length > 0 && cb.length > 0 && (ca.includes(cb) || cb.includes(ca));
}

/** V900 시드 행 중 샘플(kakao_place_id가 SAMPLE-로 시작)만 보정 대상으로 만든다. no는 1부터. */
export function sampleTargets(rows) {
  return rows
    .map(seedRowToPlace)
    .filter((p) => p.kakaoPlaceId?.startsWith('SAMPLE-'))
    .map((p, i) => ({
      no: i + 1,
      sampleId: p.kakaoPlaceId,
      name: p.name,
      category: p.category,
      query: sampleSearchQuery(p.name),
      old: { address: p.address, roadAddress: p.roadAddress, lat: p.lat, lng: p.lng },
    }));
}

/** 보정 검색 파라미터(키워드 검색, 지금 좌표 반경 500m, 정렬은 카카오 기본인 정확도순). */
export function fixSearchParams(target) {
  return { query: target.query, x: String(target.old.lng), y: String(target.old.lat), radius: String(FIX_SEARCH_RADIUS_M) };
}

function docSummary(doc, target) {
  const lat = Number(doc.y);
  const lng = Number(doc.x);
  const ok = Number.isFinite(lat) && Number.isFinite(lng);
  return {
    name: doc.place_name ?? null,
    kakaoPlaceId: doc.id == null ? null : String(doc.id),
    kakaoPlaceUrl: toHttps(doc.place_url) || (doc.id ? `https://place.map.kakao.com/${doc.id}` : null),
    address: doc.address_name || null,
    roadAddress: doc.road_address_name || null,
    phone: doc.phone || null,
    kakaoCategory: doc.category_name || null,
    lat: ok ? lat : null,
    lng: ok ? lng : null,
    distanceM: ok ? Math.round(haversineMeters(target.old.lat, target.old.lng, lat, lng)) : null,
  };
}

/**
 * 보정 대상 하나와 검색 결과 문서들 -> 결과 레코드. 첫 결과를 고른다.
 * status: ok(결과 있고 300m 이내), far(300m 초과), none(결과 없음 또는 좌표 없음).
 * flags: name-mismatch(이름이 크게 다름), not-jongno(고른 장소 주소가 종로구가 아님). 2~5번째 결과는 alternatives로 남긴다.
 */
export function buildFixResult(target, docs) {
  const base = { no: target.no, sampleId: target.sampleId, name: target.name, category: target.category, query: target.query, old: target.old };
  const list = docs ?? [];
  const picked = list[0] ? docSummary(list[0], target) : null;
  if (!picked || picked.distanceM == null) {
    return { ...base, picked: null, distanceM: null, status: 'none', flags: [], alternatives: list.slice(0, 5).map((d) => docSummary(d, target)) };
  }
  const flags = [];
  if (!namesSimilar(target.name, picked.name)) flags.push('name-mismatch');
  const inJongno = [picked.address, picked.roadAddress].some((a) => (a ?? '').startsWith('서울 종로구'));
  if (!inJongno) flags.push('not-jongno');
  return {
    ...base,
    picked,
    distanceM: picked.distanceM,
    status: picked.distanceM <= FIX_OK_METERS ? 'ok' : 'far',
    flags,
    alternatives: list.slice(1, 5).map((d) => docSummary(d, target)),
  };
}

/** 보정 결과의 상태별 개수. */
export function fixSummary(results) {
  const counts = { ok: 0, far: 0, none: 0, nameMismatch: 0, notJongno: 0 };
  for (const r of results) {
    counts[r.status]++;
    if (r.flags.includes('name-mismatch')) counts.nameMismatch++;
    if (r.flags.includes('not-jongno')) counts.notJongno++;
  }
  return counts;
}

// ---------------------------------------------------------------------------------------------
// 종로 보정 반영(--apply-fix): 결정 파일대로 V900 행의 주소·좌표·카카오 id·URL만 바꾼다
// ---------------------------------------------------------------------------------------------

/** 종로 보정이 바꾸는 V900 열. 이 밖의 열(이름, 카테고리, 반경, 포인트, hot_type, active)과 행 순서는 절대 바꾸지 않는다. */
export const FIX_COLUMNS = Object.freeze(['address', 'road_address', 'lat', 'lng', 'kakao_place_id', 'kakao_place_url']);

/** 결정: replace(카카오 값으로 바꿈), keep(SAMPLE 대략값 그대로). */
export const FIX_ACTIONS = Object.freeze(['replace', 'keep']);

/** replace 값을 찾는 곳: 보정 첫 결과(picked), 보정 2~5번째 결과(alternatives), 서울 수집 후보(places-seoul). */
export const FIX_SOURCES = Object.freeze(['picked', 'alternatives', 'places-seoul']);

const MAX_KAKAO_ID_LENGTH = 30;

function sampleNumber(sampleId) {
  return Number(/^SAMPLE-(\d+)$/.exec(sampleId)?.[1] ?? NaN);
}

/**
 * 결정 파일 -> 결정 목록 [{ sampleId, name, action, source?, kakaoPlaceId?, kakaoName?, note }](SAMPLE 번호 순).
 * 결정 파일 형식: { decisions: { "SAMPLE-001": { name: V900 이름, action, source, kakaoPlaceId, kakaoName, note } } }.
 * 형식이 틀리거나 V900 이름·카카오 id가 겹치면 오류.
 */
export function fixDecisionList(decisionFile) {
  const map = decisionFile?.decisions;
  if (!map || typeof map !== 'object' || Array.isArray(map)) throw new Error('결정 파일에 decisions 객체가 없습니다');
  const list = Object.entries(map).map(([sampleId, d]) => ({ ...d, sampleId }));
  const names = new Set();
  const ids = new Set();
  for (const d of list) {
    const label = `결정 ${d.sampleId}`;
    if (!Number.isFinite(sampleNumber(d.sampleId))) throw new Error(`${label}: 키는 SAMPLE-NNN 형식이어야 합니다`);
    if (typeof d.name !== 'string' || !d.name) throw new Error(`${label}: name(V900 장소 이름)이 없습니다`);
    if (names.has(d.name)) throw new Error(`${label}: V900 이름이 겹칩니다(${d.name})`);
    names.add(d.name);
    if (!FIX_ACTIONS.includes(d.action)) throw new Error(`${label}: action은 ${FIX_ACTIONS.join(', ')} 중 하나입니다: ${d.action}`);
    if (d.action !== 'replace') continue;
    if (!FIX_SOURCES.includes(d.source)) throw new Error(`${label}: source는 ${FIX_SOURCES.join(', ')} 중 하나입니다: ${d.source}`);
    if (!d.kakaoPlaceId || !d.kakaoName) throw new Error(`${label}: replace에는 kakaoPlaceId와 kakaoName이 필요합니다`);
    const id = String(d.kakaoPlaceId);
    if (ids.has(id)) throw new Error(`${label}: 카카오 id가 다른 결정과 겹칩니다(${id})`);
    ids.add(id);
  }
  return list.sort((a, b) => sampleNumber(a.sampleId) - sampleNumber(b.sampleId));
}

/** 결정 하나의 값을 찾을 장소 기록(docSummary 또는 수집 후보 형식). 없거나 이름이 결정과 다르면 오류. */
function findFixRecord(d, fixBySample, seoulPlaces) {
  const id = String(d.kakaoPlaceId);
  let record;
  if (d.source === 'places-seoul') {
    if (!seoulPlaces) throw new Error(`결정 ${d.sampleId}: 서울 수집 결과(places-seoul.json)가 필요합니다`);
    record = seoulPlaces.find((p) => String(p.kakaoPlaceId) === id);
  } else {
    const result = fixBySample.get(d.sampleId);
    if (!result) throw new Error(`결정 ${d.sampleId}: 보정 결과(jongno-fix.json)에 이 샘플이 없습니다`);
    record = d.source === 'picked'
      ? (String(result.picked?.kakaoPlaceId) === id ? result.picked : null)
      : (result.alternatives ?? []).find((a) => String(a.kakaoPlaceId) === id);
  }
  if (!record) throw new Error(`결정 ${d.sampleId} ${d.name}: ${d.source}에서 카카오 id ${id}를 찾지 못했습니다`);
  if (record.name !== d.kakaoName) {
    throw new Error(`결정 ${d.sampleId} ${d.name}: 결정 파일의 카카오 이름(${d.kakaoName})과 찾은 장소 이름(${record.name})이 다릅니다`);
  }
  return record;
}

/** 장소 기록 -> V900에 쓸 값(FIX_COLUMNS). 지번 주소가 비면 도로명 주소로 채우고(normalizeDoc과 같다), 길이 제한을 넘으면 오류. */
export function fixValues(record) {
  const id = String(record.kakaoPlaceId ?? '');
  const lat = Number(record.lat);
  const lng = Number(record.lng);
  let roadAddress = record.roadAddress || null;
  if (roadAddress && roadAddress.length > MAX_ADDRESS_LENGTH) roadAddress = null;
  const address = record.address || roadAddress;
  const url = toHttps(record.kakaoPlaceUrl) || `https://place.map.kakao.com/${id}`;
  if (!id || id.length > MAX_KAKAO_ID_LENGTH) throw new Error(`카카오 id가 비었거나 ${MAX_KAKAO_ID_LENGTH}자를 넘습니다: ${id}`);
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) throw new Error(`좌표가 숫자가 아닙니다: ${id}`);
  if (!address || address.length > MAX_ADDRESS_LENGTH) throw new Error(`주소가 없거나 ${MAX_ADDRESS_LENGTH}자를 넘습니다: ${id}`);
  if (url.length > MAX_ADDRESS_LENGTH) throw new Error(`URL이 ${MAX_ADDRESS_LENGTH}자를 넘습니다: ${id}`);
  return { address, road_address: roadAddress, lat, lng, kakao_place_id: id, kakao_place_url: url };
}

/**
 * 결정 목록에 값을 붙인다. replace는 source에서 카카오 id로 기록을 찾아 values(FIX_COLUMNS)를 만들고, keep은 values가 null이다.
 * @param fixResults jongno-fix.json(배열)
 * @param seoulPlaces places-seoul.json의 places(source가 places-seoul인 결정이 있을 때만 필요)
 */
export function resolveFixDecisions(decisionFile, fixResults, seoulPlaces = null) {
  const fixBySample = new Map((fixResults ?? []).map((r) => [r.sampleId, r]));
  return fixDecisionList(decisionFile).map((d) =>
    d.action === 'replace' ? { ...d, values: fixValues(findFixRecord(d, fixBySample, seoulPlaces)) } : { ...d, values: null },
  );
}

/** SQL 리터럴: null은 NULL, 숫자는 그대로, 문자열은 작은따옴표('' 이스케이프). */
export function sqlLiteral(v) {
  if (v == null) return 'NULL';
  if (typeof v === 'number') {
    if (!Number.isFinite(v)) throw new Error(`숫자가 아닙니다: ${v}`);
    return String(v);
  }
  return sqlStr(v);
}

/** 두 시드 행 목록을 같은 순번끼리 비교해 행마다 바뀐 열을 돌려준다([{ name, columns }]). 행 수가 다르면 오류. */
export function changedSeedColumns(beforeRows, afterRows) {
  if (beforeRows.length !== afterRows.length) {
    throw new Error(`행 수가 다릅니다: 전 ${beforeRows.length}, 뒤 ${afterRows.length}`);
  }
  return beforeRows.map((b, i) => {
    const a = afterRows[i];
    const cols = [...new Set([...Object.keys(b), ...Object.keys(a)])];
    return { name: b.name, columns: cols.filter((c) => b[c] !== a[c]) };
  });
}

/**
 * 결정(resolveFixDecisions 결과)대로 시드 SQL의 행 값을 바꾼다(순수 함수). 행은 V900 이름으로 찾는다(이름은 바꾸지 않으므로 다시 돌려도 같다).
 *  - replace: 그 행의 FIX_COLUMNS 값만 바꾼다. 행의 kakao_place_id가 SAMPLE id나 이미 반영된 카카오 id가 아니면 오류.
 *  - keep: 행의 kakao_place_id가 그 SAMPLE id인지만 확인한다.
 *  - 바꾼 뒤 다시 읽어 행 수·순서가 같고 FIX_COLUMNS 밖의 열이 그대로인지, kakao_place_id가 모두 다른지 확인한다(아니면 오류).
 * @returns { sql, changed: [{ sampleId, name, source, before, after, movedM, alreadyApplied }], kept: [{ sampleId, name }], undecided: [{ sampleId, name }] }
 */
export function applyFixToSeed(sql, resolved) {
  const parsed = parseSeedInsertsWithSpans(sql);
  const edits = [];
  const changed = [];
  const kept = [];
  for (const d of resolved) {
    const matches = parsed.filter((p) => p.row.name === d.name);
    if (matches.length !== 1) throw new Error(`결정 ${d.sampleId}: 시드에 이름이 '${d.name}'인 행이 ${matches.length}개입니다(1개여야 한다)`);
    const { row, spans } = matches[0];
    const current = String(row.kakao_place_id);
    if (d.action === 'keep') {
      if (current !== d.sampleId) throw new Error(`결정 ${d.sampleId} ${d.name}: 그대로 두기로 했는데 시드의 kakao_place_id가 ${current}입니다`);
      kept.push({ sampleId: d.sampleId, name: d.name });
      continue;
    }
    if (current !== d.sampleId && current !== d.values.kakao_place_id) {
      throw new Error(`결정 ${d.sampleId} ${d.name}: 시드의 kakao_place_id(${current})가 ${d.sampleId}도 ${d.values.kakao_place_id}도 아닙니다`);
    }
    for (const col of FIX_COLUMNS) {
      if (!spans[col]) throw new Error(`결정 ${d.sampleId} ${d.name}: 시드 행에 ${col} 열이 없습니다`);
      edits.push({ span: spans[col], text: sqlLiteral(d.values[col]) });
    }
    changed.push({
      sampleId: d.sampleId,
      name: d.name,
      source: d.source,
      before: Object.fromEntries(FIX_COLUMNS.map((c) => [c, row[c]])),
      after: d.values,
      movedM: Math.round(haversineMeters(row.lat, row.lng, d.values.lat, d.values.lng)),
      alreadyApplied: current === d.values.kakao_place_id,
    });
  }
  let out = sql;
  for (const e of edits.sort((a, b) => b.span[0] - a.span[0])) out = out.slice(0, e.span[0]) + e.text + out.slice(e.span[1]);

  const afterRows = parseSeedInserts(out);
  for (const { name, columns } of changedSeedColumns(parsed.map((p) => p.row), afterRows)) {
    const outside = columns.filter((c) => !FIX_COLUMNS.includes(c));
    if (outside.length > 0) throw new Error(`'${name}' 행에서 바꾸면 안 되는 열이 바뀌었습니다: ${outside.join(', ')}`);
  }
  const ids = afterRows.map((r) => String(r.kakao_place_id));
  const dup = ids.find((id, i) => ids.indexOf(id) !== i);
  if (dup) throw new Error(`반영 뒤 kakao_place_id가 겹칩니다: ${dup}`);
  const decided = new Set(resolved.map((d) => d.name));
  const undecided = afterRows
    .filter((r) => String(r.kakao_place_id).startsWith('SAMPLE-') && !decided.has(r.name))
    .map((r) => ({ sampleId: String(r.kakao_place_id), name: r.name }));
  return { sql: out, changed, kept, undecided };
}

/** 보정이 관리하는 V900 머리 주석 줄의 접두어. replaceFixHeader가 이 줄들을 지우고 새로 쓴다. */
export const FIX_HEADER_PREFIX = '-- 종로 보정';

/** 보정 전 V900 머리 주석 중 보정이 대신하는 줄(대략값, SAMPLE·example.com 설명). */
const PRE_FIX_HEADER_PREFIXES = ['-- 주의(A2):', '-- 샘플 표시:'];

/**
 * V900 머리 주석에 넣을 보정 설명(모든 줄이 FIX_HEADER_PREFIX로 시작한다).
 * @param info { collectedDate, command, decisionsPath, changed: [...], kept: [{ name }] }
 */
export function fixHeaderLines({ collectedDate, command, decisionsPath, changed, kept }) {
  const total = changed.length + kept.length;
  return [
    `${FIX_HEADER_PREFIX}(12단계): ${total}곳 중 ${changed.length}곳은 ${collectedDate} 카카오 로컬 API 값으로 주소, 도로명 주소, 좌표(lat, lng), kakao_place_id, kakao_place_url만 바꿨다. 카카오에 도로명 주소가 없으면 NULL이다.`,
    `${FIX_HEADER_PREFIX} 생성: ${command} (장소별 결정과 근거: ${decisionsPath}). 손으로 고치지 않는다.`,
    `${FIX_HEADER_PREFIX}에서 바꾸지 않은 것: 이름, 카테고리, 반경, 포인트, 뽈뽈 추천(hot_type), active, 행 순서. 다른 시드(V920~V940)가 장소 이름으로 조인한다.`,
    `${FIX_HEADER_PREFIX} 안 함(${kept.length}곳): ${kept.map((k) => k.name).join(', ')}. 공개 지식 기반 대략값(수십 m 오차 가능)이고 kakao_place_id는 'SAMPLE-NNN', kakao_place_url은 example.com 가짜 값이다. 팀이 카카오 지도로 확인하기 전에는 인증 반경 판정에 쓰지 않는다.`,
  ];
}

/**
 * 시드 SQL의 머리 주석(첫 INSERT 앞)에서 보정 줄(FIX_HEADER_PREFIX)과 보정 전 설명 줄을 지우고 lines를 첫 줄 다음에 넣는다.
 * 줄바꿈(CRLF/LF)은 원문을 따른다. 다시 돌려도 결과가 같다.
 */
export function replaceFixHeader(sql, lines) {
  const eol = sql.includes('\r\n') ? '\r\n' : '\n';
  const all = sql.split(/\r?\n/);
  const firstInsert = all.findIndex((l) => /^\s*INSERT\b/i.test(l));
  const headEnd = firstInsert < 0 ? all.length : firstInsert;
  const owned = (l) => l.startsWith(FIX_HEADER_PREFIX) || PRE_FIX_HEADER_PREFIXES.some((p) => l.startsWith(p));
  const head = all.slice(0, headEnd).filter((l) => !owned(l));
  head.splice(Math.min(1, head.length), 0, ...lines);
  return [...head, ...all.slice(headEnd)].join(eol);
}

function sum(numbers) {
  return numbers.reduce((a, b) => a + b, 0);
}
