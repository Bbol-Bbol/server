// 카카오 로컬 API 수집용 순수 함수 모음(네트워크 없음). collect-places.mjs와 테스트가 함께 쓴다.

/**
 * 수집 지역 표. 지역을 더하려면 여기에 한 줄을 더한다.
 * 이름(키)은 --region 값과 출력 파일 이름(places-<이름>.json)에 쓰이므로 영문 소문자로 짓는다.
 *  - label: 출력 JSON의 district와 안내 문구에 쓰는 이름
 *  - prefix: 지번 주소나 도로명 주소가 이 글자로 시작하는 장소만 그 지역 장소로 본다
 *  - bounds: 지역을 넉넉히 덮는 사각형(경도 x, 위도 y). 이웃 구도 걸리므로 실제 지역 여부는 주소로 다시 거른다
 */
export const REGIONS = {
  // 서비스 지역(기본). OpenStreetMap 행정경계 범위(경도 126.9489~127.0234, 위도 37.5658~37.6324)에 네 방향 400m 이상 여유를 뒀다.
  jongno: { label: '서울 종로구', prefix: '서울 종로구', bounds: { minX: 126.944, minY: 37.56, maxX: 127.03, maxY: 37.64 } },
  // 리허설용 테스트 지역(서비스 지역 아님). 동작구 전체(노량진동, 상도동, 흑석동, 사당동, 대방동, 신대방동 등).
  dongjak: { label: '서울 동작구', prefix: '서울 동작구', bounds: { minX: 126.895, minY: 37.47, maxX: 126.99, maxY: 37.525 } },
};

/** --region을 주지 않았을 때 쓰는 지역. */
export const DEFAULT_REGION = 'jongno';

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
 * 같은 장소가 여러 질의에 걸리면 먼저 선언된(앞선) 질의의 카테고리가 이긴다.
 */
export const QUERIES = [
  { type: 'category', code: 'CE7', category: 'CAFE', accept: [] },
  { type: 'keyword', query: '스터디카페', category: 'STUDY_CAFE', accept: ['스터디카페'] },
  { type: 'keyword', query: '공원', category: 'PARK', accept: ['공원'] },
  { type: 'keyword', query: '도서관', category: 'LIBRARY', accept: ['도서관'] },
  { type: 'keyword', query: '영화관', category: 'MOVIE', accept: ['영화관'] },
  { type: 'keyword', query: '박물관', category: 'MUSEUM', accept: ['박물관', '미술관'] },
  { type: 'keyword', query: '고궁', category: 'HERITAGE', accept: ['문화유적', '고궁', '사적', '유적'] },
  { type: 'keyword', query: '유적지', category: 'HERITAGE', accept: ['문화유적', '고궁', '사적', '유적'] },
  { type: 'keyword', query: '백화점', category: 'SHOPPING', accept: ['백화점', '쇼핑', '대형마트'] },
  { type: 'keyword', query: '쇼핑센터', category: 'SHOPPING', accept: ['백화점', '쇼핑', '대형마트'] },
];

/** bounds를 cellDeg 크기 사각형들로 나눈다. 각 셀은 {minX,minY,maxX,maxY}. */
export function buildGrid(bounds, cellDeg) {
  const cells = [];
  const cols = Math.ceil((bounds.maxX - bounds.minX) / cellDeg - 1e-9);
  const rows = Math.ceil((bounds.maxY - bounds.minY) / cellDeg - 1e-9);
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

/** 문서의 지번 주소나 도로명 주소가 그 지역의 주소 접두어로 시작하는가. regionName은 지역 이름(REGIONS의 키). */
export function isInRegion(doc, regionName) {
  const { prefix } = getRegion(regionName);
  const addr = doc.address_name || '';
  const road = doc.road_address_name || '';
  return addr.startsWith(prefix) || road.startsWith(prefix);
}

/** 이 질의에서 이 문서를 채택하는가. */
export function accepts(query, doc) {
  if (!query.accept || query.accept.length === 0) return true;
  const cat = doc.category_name || '';
  return query.accept.some((h) => cat.includes(h));
}

/** 카카오 문서 -> 우리 장소 레코드. 좌표나 id가 비정상이면 null. */
export function normalizeDoc(doc, category) {
  const lat = Number(doc.y);
  const lng = Number(doc.x);
  if (!doc.id || !Number.isFinite(lat) || !Number.isFinite(lng)) return null;
  return {
    kakaoPlaceId: String(doc.id),
    name: doc.place_name,
    category,
    address: doc.address_name,
    roadAddress: doc.road_address_name || null,
    phone: doc.phone || null,
    lat,
    lng,
    kakaoPlaceUrl: toHttps(doc.place_url) || `https://place.map.kakao.com/${doc.id}`,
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
  return [...byId.values()].sort((a, b) => Number(a.kakaoPlaceId) - Number(b.kakaoPlaceId));
}

function sqlStr(v) {
  return v == null ? 'NULL' : `'${String(v).replace(/'/g, "''")}'`;
}

/** 수집 결과 -> 검토용 SQL 시드(INSERT). 반경, 점수, 추천 여부는 기본값(검토 때 사람이 고친다). */
export function toSql(places) {
  const lines = [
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
