// 기간 한정 행사 장소 고르기(17단계 B-1)용 순수 함수 모음(네트워크 없음). collect-events.mjs와 테스트가 함께 쓴다.
// 입력은 서울시 문화행사 정보(서울 열린데이터광장 OA-15486)의 줄이다. 화면용 주소로 받은 파일과 정식 API(culturalEventInfo)의 줄 모양이 같다.
import { MAX_ADDRESS_LENGTH, MAX_NAME_LENGTH, MAX_PHONE_LENGTH, haversineMeters, sqlLiteral, toHttps } from './collect-lib.mjs';
import { cleanText, dedupeBy, toLatLng } from './pubdata-lib.mjs';

/** 출처. service는 정식 API 서비스 이름이다(인증키로 전체를 받는 것은 미검증). */
export const EVENT_SOURCE = Object.freeze({
  label: '서울시 문화행사 정보',
  source: '서울 열린데이터광장 OA-15486',
  service: 'culturalEventInfo',
});

/** 행사 장소의 카테고리 코드(V705가 넣는다). */
export const EVENT_CATEGORY = 'EVENT';

/** places.kakao_place_id에 넣는 값의 앞부분. 뒤에 문화포털 행사 번호(cultcode)가 붙는다(V900의 SAMPLE- 선례). */
export const EVENT_ID_PREFIX = 'SEOUL-EVENT-';

/** 분류(CODENAME)가 이 말로 시작하면 축제다(축제-문화/예술, 축제-시민화합 등). 기간과 유료 여부를 가리지 않는다. */
export const FESTIVAL_PREFIX = '축제-';

/** 전시 분류(CODENAME). 무료이고 기간이 MAX_EXHIBITION_DAYS일 이하인 것만 고른다. */
export const EXHIBITION_CODENAME = '전시/미술';

/** 무료 행사의 IS_FREE 값. */
export const FREE_TEXT = '무료';

/** 전시 기간 상한(일). 시작일과 종료일을 모두 센다(12-01~12-31은 31일). */
export const MAX_EXHIBITION_DAYS = 31;

/** 행사 좌표가 이 사각형 안에 있어야 한다(서울 범위). */
export const EVENT_BOUNDS = Object.freeze({ minLat: 37.4, maxLat: 37.72, minLng: 126.7, maxLng: 127.2 });

/** places.kakao_place_url VARCHAR(255). 행사 상세 주소(HMPG_ADDR)가 이보다 길면 그 행사를 뺀다. */
export const MAX_PAGE_URL_LENGTH = 255;

/** places.image_url VARCHAR(500)(V705). 대표 이미지 주소(MAIN_IMG)가 이보다 길면 그 행사를 뺀다. */
export const MAX_IMAGE_URL_LENGTH = 500;

/** places.kakao_place_id VARCHAR(30). */
export const MAX_PLACE_ID_LENGTH = 30;

/**
 * 같은 자리로 보는 거리(m). 좌표가 이 안에 있는 행사끼리는 하나만 남긴다
 * (같은 건물에서 이어 열리는 행사는 좌표가 똑같아 지도에서 핀이 겹치고, 한 자리에서 500점짜리 인증을 여러 번 하게 된다).
 */
export const SAME_SPOT_METERS = 10;

/** 기존 장소와 가깝다고 보는 거리(m). 행사를 빼지는 않고 리포트에 적어 사람이 본다(제야의 종 타종행사와 보신각처럼 원래 겹치는 곳이 있다). */
export const NEAR_PLACE_METERS = 50;

/** 종류별 인증 반경과 알림 반경(m). 축제는 넓은 야외라 크게 잡고, 전시는 장소 기본값이다. */
export const EVENT_RADIUS = Object.freeze({
  festival: Object.freeze({ radiusM: 300, notifyRadiusM: 500 }),
  exhibition: Object.freeze({ radiusM: 100, notifyRadiusM: 200 }),
});

/** 종류의 표시 이름. */
export const KIND_LABELS = Object.freeze({ festival: '축제', exhibition: '무료 전시' });

/** 빼는 사유의 표시 문구. 앞의 셋은 종류로 거른 것(수만 적는다), 나머지는 고를 종류인데 뺀 것(이름까지 적는다). */
export const EXCLUDE_REASONS = Object.freeze({
  otherKind: '축제·전시가 아님(공연, 교육/체험 등)',
  paidExhibition: '전시인데 무료가 아님',
  longExhibition: `전시 기간이 ${MAX_EXHIBITION_DAYS}일을 넘음`,
  noCoords: '좌표가 없음',
  outOfSeoul: '좌표가 서울 범위 밖',
  noTitle: '이름이 없음',
  noPageUrl: '행사 상세 주소가 https 주소가 아님',
  longPageUrl: `행사 상세 주소가 ${MAX_PAGE_URL_LENGTH}자를 넘음`,
  longImageUrl: `이미지 주소가 ${MAX_IMAGE_URL_LENGTH}자를 넘음`,
  longPlaceId: `행사 번호가 길어 장소 id가 ${MAX_PLACE_ID_LENGTH}자를 넘음`,
  sameNameAsPlace: '이름이 기존 장소와 같음',
  sameNameAsEvent: '이름이 먼저 고른 행사와 같음',
  sameSpotAsEvent: `같은 자리(${SAME_SPOT_METERS}m 안)의 다른 행사를 남김`,
});

/** 종류로 거른 사유(리포트에 이름을 적지 않고 수만 적는다). */
export const KIND_REASONS = Object.freeze(['otherKind', 'paidExhibition', 'longExhibition']);

/** 행사 상세 주소에서 문화포털 행사 번호(cultcode)를 읽는다. 없으면 null. */
export function cultcodeOf(url) {
  return /[?&]cultcode=(\d+)/.exec(String(url ?? ''))?.[1] ?? null;
}

/**
 * 날짜 글자("2026-12-27 00:00:00", "2026-12-27 00:00:00.0", "2026-12-27")에서 날짜만 읽는다("2026-12-27").
 * 모양이 다르거나 없는 날짜(2026-02-30)면 null.
 */
export function dateOf(text) {
  const m = /^(\d{4})-(\d{2})-(\d{2})(?:$|[ T])/.exec(String(text ?? '').trim());
  if (!m) return null;
  const [y, mo, d] = [Number(m[1]), Number(m[2]), Number(m[3])];
  const t = new Date(Date.UTC(y, mo - 1, d));
  if (t.getUTCFullYear() !== y || t.getUTCMonth() !== mo - 1 || t.getUTCDate() !== d) return null;
  return `${m[1]}-${m[2]}-${m[3]}`;
}

/** 시작일과 종료일을 모두 센 날 수(같은 날이면 1). */
export function daysBetween(from, until) {
  return Math.round((Date.parse(`${until}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / 86_400_000) + 1;
}

/** 글자 맨 앞의 숫자만 읽는다("37.5718961547884~2" -> 37.5718961547884). 뒤에 군더더기가 있었으면 dirty가 true. */
function leadingNumber(v) {
  const s = String(v ?? '').trim();
  const m = /^-?\d+(?:\.\d+)?/.exec(s);
  if (!m) return { value: null, dirty: false };
  return { value: m[0], dirty: m[0] !== s };
}

/** 글자를 n자(UTF-16 단위) 이하로 자른다. 서로게이트 쌍의 중간에서 끊지 않고 끝의 공백을 뺀다. */
export function cutText(text, n) {
  if (text.length <= n) return text;
  let cut = text.slice(0, n);
  const last = cut.charCodeAt(cut.length - 1);
  if (last >= 0xd800 && last <= 0xdbff) cut = cut.slice(0, -1);
  return cut.trimEnd();
}

/**
 * 행사 이름 -> 장소 이름(name VARCHAR(100)). 공백을 하나로 줄이고,
 * 100자를 넘으면 맨 앞의 [주최] 꼬리표를 빼고, 그래도 넘으면 100자로 자른다.
 */
export function eventName(title) {
  let name = String(title ?? '').replace(/\s+/g, ' ').trim();
  if (name.length > MAX_NAME_LENGTH) name = name.replace(/^\[[^\]]*\]\s*/, '');
  return cutText(name, MAX_NAME_LENGTH);
}

/**
 * 행사 장소 글자(PLACE)와 자치구(GUNAME) -> 주소(address VARCHAR(255), NOT NULL). 원본에는 주소 칸이 따로 없다.
 *  - 장소 글자에 주소가 들어 있으면("… 종로구 인사동길 11-1", "서울시 강남구 가로수길 70-3 …") 그대로 쓴다
 *  - "서울 보신각 일대"처럼 "서울"로 시작하지만 자치구가 없으면 "서울 <자치구> 보신각 일대"로 바꾼다
 *  - 그 밖에는 앞에 "서울 <자치구>"를 붙인다("광화문광장 북측" -> "서울 종로구 광화문광장 북측"). "동작구청"은 주소가 아니라 건물 이름이다
 */
export function eventAddress(venue, gu) {
  const v = String(venue ?? '').replace(/\s+/g, ' ').trim();
  const head = gu ? `서울 ${gu}` : '서울';
  if (!v) return head;
  if (gu && v.includes(`${gu} `)) return cutText(v, MAX_ADDRESS_LENGTH);
  const seoul = /^서울(특별시|시)?\s+/.exec(v);
  if (seoul) {
    const rest = v.slice(seoul[0].length);
    // 다른 자치구 이름으로 이어지면(원본의 자치구 칸과 다르다) 장소 글자를 믿는다
    if (!gu || /^\S+구\s/.test(rest)) return cutText(v, MAX_ADDRESS_LENGTH);
    return cutText(`${head} ${rest}`, MAX_ADDRESS_LENGTH);
  }
  return cutText(`${head} ${v}`, MAX_ADDRESS_LENGTH);
}

/** 문의 전화(INQUIRY)가 전화번호 하나일 때만 쓴다(02-1234-5678 모양, phone VARCHAR(30)). 설명이 섞였으면 null. */
export function eventPhone(inquiry) {
  const s = cleanText(inquiry);
  return s && s.length <= MAX_PHONE_LENGTH && /^0\d{1,2}-\d{3,4}-\d{4}$/.test(s) ? s : null;
}

/**
 * 원본 한 줄 -> 판정에 쓰는 값.
 * 좌표는 LAT이 위도, LOT이 경도인데 뒤집혀 와도 바로잡는다(toLatLng). 값 뒤에 군더더기가 붙었으면 앞의 숫자만 읽고 coordFixed를 true로 둔다.
 * @returns {{ cultcode, title, codename, venue, gu, lat, lng, coordFixed, from, until, free, imageUrl, pageUrl, phone }}
 */
export function normalizeEvent(row) {
  const pageUrl = toHttps(cleanText(row.HMPG_ADDR));
  const a = leadingNumber(row.LAT);
  const b = leadingNumber(row.LOT);
  const at = toLatLng(a.value, b.value);
  return {
    cultcode: cultcodeOf(pageUrl),
    title: cleanText(row.TITLE),
    codename: cleanText(row.CODENAME),
    venue: cleanText(row.PLACE),
    gu: cleanText(row.GUNAME),
    lat: at?.lat ?? null,
    lng: at?.lng ?? null,
    coordFixed: at != null && (a.dirty || b.dirty),
    from: dateOf(row.STRTDATE),
    until: dateOf(row.END_DATE),
    free: cleanText(row.IS_FREE),
    imageUrl: toHttps(cleanText(row.MAIN_IMG)),
    pageUrl,
    phone: eventPhone(row.INQUIRY),
  };
}

/**
 * 고를 종류인지 본다. { kind } 또는 { reason }.
 *  - 축제(CODENAME이 "축제-"로 시작): 기간과 유료 여부를 가리지 않는다
 *  - 전시/미술: 무료이고 기간이 MAX_EXHIBITION_DAYS일 이하
 *  - 그 밖(공연, 교육/체험 등): 표나 예약이 필요해 도착 인증과 맞지 않아 뺀다
 */
export function kindOf(event) {
  const codename = event.codename ?? '';
  if (codename.startsWith(FESTIVAL_PREFIX)) return { kind: 'festival' };
  if (codename !== EXHIBITION_CODENAME) return { reason: 'otherKind' };
  if (event.free !== FREE_TEXT) return { reason: 'paidExhibition' };
  if (daysBetween(event.from, event.until) > MAX_EXHIBITION_DAYS) return { reason: 'longExhibition' };
  return { kind: 'exhibition' };
}

function inBounds(lat, lng, b = EVENT_BOUNDS) {
  return lat >= b.minLat && lat <= b.maxLat && lng >= b.minLng && lng <= b.maxLng;
}

/** 고른 행사 -> 장소 행 값. */
function placeOf(event, kind, name) {
  const radius = EVENT_RADIUS[kind];
  return {
    kakaoPlaceId: `${EVENT_ID_PREFIX}${event.cultcode}`,
    name,
    address: eventAddress(event.venue, event.gu),
    phone: event.phone,
    lat: event.lat,
    lng: event.lng,
    radiusM: radius.radiusM,
    notifyRadiusM: radius.notifyRadiusM,
    kakaoPlaceUrl: event.pageUrl,
    imageUrl: event.imageUrl,
    availableFrom: event.from,
    availableUntil: event.until,
  };
}

/**
 * 같은 자리(meters 안)에 있는 행사끼리는 하나만 남긴다. 종료일이 늦은 것이 남고, 종료일이 같으면 행사 번호가 작은 것이 남는다.
 * 남는 순서대로 하나씩 정하고, 이미 남긴 행사와 meters 안이면 뺀다. 남긴 것의 순서는 받은 순서 그대로다.
 * @param items [{ event, place }] selectEvents가 고른 것
 * @returns {{ kept: [item], dropped: [{ item, keptBy }] }} keptBy는 그 자리에 남긴 행사
 */
export function dropSameSpot(items, meters = SAME_SPOT_METERS) {
  const byPriority = [...items].sort(
    (x, y) => y.event.until.localeCompare(x.event.until) || Number(x.event.cultcode) - Number(y.event.cultcode),
  );
  const winners = [];
  const keptBy = new Map();
  for (const item of byPriority) {
    const winner = winners.find((w) => haversineMeters(w.place.lat, w.place.lng, item.place.lat, item.place.lng) <= meters);
    if (winner) keptBy.set(item, winner);
    else winners.push(item);
  }
  return {
    kept: items.filter((item) => !keptBy.has(item)),
    dropped: items.filter((item) => keptBy.has(item)).map((item) => ({ item, keptBy: keptBy.get(item) })),
  };
}

/**
 * 고른 행사마다 meters 안에 있는 기존 장소를 찾는다(가까운 순). 행사를 빼지 않는다: 리포트에 적어 사람이 본다.
 * @param selected selectEvents가 고른 것
 * @param places [{ name, lat, lng, hidden? }] 기존 장소. hidden은 지금 지도에 나오지 않는 곳(비활성이거나 장소 거르기로 숨긴 곳)
 * @returns [{ item, near: [{ name, meters, hidden }] }] 가까운 장소가 있는 행사만. meters는 반올림한 거리
 */
export function nearExistingPlaces(selected, places, meters = NEAR_PLACE_METERS) {
  const out = [];
  for (const item of selected) {
    const near = places
      .map((p) => ({ name: p.name, distance: haversineMeters(item.place.lat, item.place.lng, p.lat, p.lng), hidden: p.hidden === true }))
      .filter((p) => p.distance <= meters)
      .sort((x, y) => x.distance - y.distance || x.name.localeCompare(y.name))
      .map((p) => ({ name: p.name, meters: Math.round(p.distance), hidden: p.hidden }));
    if (near.length) out.push({ item, near });
  }
  return out;
}

/**
 * 원본 줄에서 행사 장소를 고른다.
 * 순서: 행사 번호(cultcode)가 없는 줄을 빼고 번호로 중복을 뺀다 -> 날짜가 없거나 뒤집힌 줄을 뺀다 -> 창(today~windowEnd)과 겹치는 행사만 남긴다
 *       -> 종류(kindOf) -> 좌표 -> 주소 길이 -> 이름(기존 장소, 먼저 고른 행사와 같으면 뺀다)
 *       -> 같은 자리(SAME_SPOT_METERS 안)의 행사는 하나만(dropSameSpot: 종료일이 늦은 것, 같으면 행사 번호가 작은 것).
 * 결과는 축제 먼저, 그 안에서 시작일 -> 행사 번호 순이다(같은 입력이면 같은 결과).
 * @param rawRows 원본 줄
 * @param today "YYYY-MM-DD" 실행일(이날 끝나는 행사는 넣고, 전날 끝난 행사는 뺀다)
 * @param windowEnd "YYYY-MM-DD" 이날까지 시작하는 행사를 본다
 * @param existingNames 기존 장소 이름(시드 V900, V902, V903). 데모 시드가 장소를 이름으로 찾으므로 같은 이름은 넣지 않는다
 * @returns {{ selected: [{ kind, event, place, nameChanged }], excluded: [{ event, reason, name?, keptName? }], counts }}
 *          keptName은 같은 자리라 뺀 행사(sameSpotAsEvent)에만 있고, 그 자리에 남긴 행사의 이름이다
 */
export function selectEvents(rawRows, { today, windowEnd, existingNames = [] }) {
  if (!dateOf(today) || !dateOf(windowEnd)) throw new Error(`날짜는 YYYY-MM-DD 모양이어야 합니다: ${today}, ${windowEnd}`);
  if (windowEnd < today) throw new Error(`창의 끝(${windowEnd})이 실행일(${today})보다 앞입니다.`);
  const normalized = rawRows.map(normalizeEvent);
  const withCode = normalized.filter((e) => e.cultcode);
  const { rows: unique, duplicates } = dedupeBy(withCode, (e) => e.cultcode);
  const dated = unique.filter((e) => e.from && e.until && e.from <= e.until);
  const inWindow = dated.filter((e) => e.from <= windowEnd && e.until >= today);

  const candidates = [];
  const excluded = [];
  for (const event of inWindow) {
    const k = kindOf(event);
    if (k.reason) excluded.push({ event, reason: k.reason });
    else candidates.push({ event, kind: k.kind });
  }
  const kindOrder = Object.keys(EVENT_RADIUS);
  candidates.sort(
    (x, y) =>
      kindOrder.indexOf(x.kind) - kindOrder.indexOf(y.kind) ||
      x.event.from.localeCompare(y.event.from) ||
      Number(x.event.cultcode) - Number(y.event.cultcode),
  );

  const taken = new Set(existingNames);
  const eventNames = new Set();
  const passed = [];
  for (const { event, kind } of candidates) {
    const name = eventName(event.title);
    const reason = (() => {
      if (event.lat == null) return 'noCoords';
      if (!inBounds(event.lat, event.lng)) return 'outOfSeoul';
      if (!name) return 'noTitle';
      if (!/^https:\/\//.test(event.pageUrl ?? '')) return 'noPageUrl';
      if (event.pageUrl.length > MAX_PAGE_URL_LENGTH) return 'longPageUrl';
      if (event.imageUrl && event.imageUrl.length > MAX_IMAGE_URL_LENGTH) return 'longImageUrl';
      if (`${EVENT_ID_PREFIX}${event.cultcode}`.length > MAX_PLACE_ID_LENGTH) return 'longPlaceId';
      if (taken.has(name)) return 'sameNameAsPlace';
      if (eventNames.has(name)) return 'sameNameAsEvent';
      return null;
    })();
    if (reason) {
      excluded.push({ event, reason, kind, name });
      continue;
    }
    eventNames.add(name);
    // https가 아닌 이미지 주소는 앱이 받지 못하므로 이미지 없이 넣는다
    const usable = { ...event, imageUrl: /^https:\/\//.test(event.imageUrl ?? '') ? event.imageUrl : null };
    passed.push({ kind, event, place: placeOf(usable, kind, name), nameChanged: name !== String(event.title).trim() });
  }

  const spot = dropSameSpot(passed);
  for (const { item, keptBy } of spot.dropped) {
    excluded.push({ event: item.event, reason: 'sameSpotAsEvent', kind: item.kind, name: item.place.name, keptName: keptBy.place.name });
  }
  const selected = spot.kept;

  return {
    selected,
    excluded,
    counts: {
      raw: rawRows.length,
      noCode: normalized.length - withCode.length,
      duplicates,
      unique: unique.length,
      badDates: unique.length - dated.length,
      inWindow: inWindow.length,
      candidates: candidates.length,
      sameSpot: spot.dropped.length,
      selected: selected.length,
    },
  };
}

const INSERT_COLUMNS =
  'category_id, name, address, road_address, phone, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, ' +
  'kakao_place_url, hot_type, active, available_from, available_until, image_url';

/** 장소 행의 값 목록. typedNulls가 true면 NULL에 형을 적는다(INSERT … SELECT에서 PostgreSQL이 형을 헷갈리지 않게). */
function valuesOf(p, typedNulls) {
  const text = (v) => (v == null && typedNulls ? 'CAST(NULL AS VARCHAR)' : sqlLiteral(v));
  return [
    `(SELECT id FROM place_categories WHERE code = ${sqlLiteral(EVENT_CATEGORY)})`,
    sqlLiteral(p.name),
    sqlLiteral(p.address),
    text(null),
    text(p.phone),
    sqlLiteral(p.lat),
    sqlLiteral(p.lng),
    sqlLiteral(p.radiusM),
    sqlLiteral(p.notifyRadiusM),
    typedNulls ? 'CAST(NULL AS INTEGER)' : 'NULL',
    sqlLiteral(p.kakaoPlaceId),
    sqlLiteral(p.kakaoPlaceUrl),
    sqlLiteral('CURATED'),
    'TRUE',
    `DATE ${sqlLiteral(p.availableFrom)}`,
    `DATE ${sqlLiteral(p.availableUntil)}`,
    text(p.imageUrl),
  ].join(', ');
}

/** SQL 줄 끝 주석에 쓸 글자(줄바꿈을 뺀다). */
function commentOf(item) {
  return `${item.event.codename} ${item.place.availableFrom}~${item.place.availableUntil}`.replace(/[\r\n]+/g, ' ');
}

/** 실서버용 SQL의 첫 문장(PostgreSQL). */
export const DEPLOY_TIME_ZONE_SQL = "SET TIME ZONE 'Asia/Seoul';";

function headerLines(header) {
  return header.map((h) => `-- ${h}`);
}

/**
 * local 시드(V905)용 INSERT. 점수는 NULL(카테고리 EVENT의 기본 점수), 뽈뽈 추천(CURATED), 기간과 이미지 주소를 넣는다.
 * @returns {{ sql: string, statements: number }}
 */
export function toSeedSql(selected, { header = [] } = {}) {
  const lines = headerLines(header);
  for (const item of selected) {
    lines.push(`INSERT INTO places (${INSERT_COLUMNS}) VALUES (${valuesOf(item.place, false)}); -- ${commentOf(item)}`);
  }
  return { sql: lines.join('\n') + '\n', statements: selected.length };
}

/**
 * 실서버용 INSERT. 같은 kakao_place_id가 이미 있으면 넣지 않아 두 번 돌려도 같다(이미 넣은 행사의 날짜나 이름은 고치지 않는다).
 * 다른 실서버 시드(01~03)처럼 세션 시간대를 한국으로 맞춘다(created_at, updated_at의 기본값이 한국 시각으로 들어간다).
 * @returns {{ sql: string, statements: number }}
 */
export function toDeploySql(selected, { header = [] } = {}) {
  const lines = headerLines(header);
  lines.push(DEPLOY_TIME_ZONE_SQL);
  for (const item of selected) {
    lines.push(
      `INSERT INTO places (${INSERT_COLUMNS}) SELECT ${valuesOf(item.place, true)} ` +
        `WHERE NOT EXISTS (SELECT 1 FROM places WHERE kakao_place_id = ${sqlLiteral(item.place.kakaoPlaceId)}); -- ${commentOf(item)}`,
    );
  }
  return { sql: lines.join('\n') + '\n', statements: selected.length };
}

function countByKey(items, keyOf) {
  const out = {};
  for (const item of items) {
    const k = keyOf(item);
    out[k] = (out[k] ?? 0) + 1;
  }
  return out;
}

/**
 * 리포트에 쓸 숫자: 종류별·분류별 고른 수, 사유별 뺀 수, 종류로 거른 것의 분류별 수, 기존 장소와 가까운 행사.
 * @param existingPlaces [{ name, lat, lng, hidden? }] 기존 장소(주지 않으면 가까운 장소를 찾지 않는다)
 */
export function summarizeEvents(result, { existingPlaces = [] } = {}) {
  const byKind = Object.fromEntries(Object.keys(EVENT_RADIUS).map((kind) => [kind, result.selected.filter((s) => s.kind === kind).length]));
  return {
    byKind,
    byCodename: countByKey(result.selected, (s) => s.event.codename),
    excludedByReason: countByKey(result.excluded, (x) => x.reason),
    otherKindByCodename: countByKey(result.excluded.filter((x) => x.reason === 'otherKind'), (x) => x.event.codename ?? '(분류 없음)'),
    listed: result.excluded.filter((x) => !KIND_REASONS.includes(x.reason)),
    coordFixed: result.selected.filter((s) => s.event.coordFixed),
    nameChanged: result.selected.filter((s) => s.nameChanged),
    noImage: result.selected.filter((s) => !s.place.imageUrl),
    nearPlaces: nearExistingPlaces(result.selected, existingPlaces),
  };
}

function cell(text) {
  return String(text ?? '').replace(/\|/g, '\\|').replace(/[\r\n]+/g, ' ');
}

function countText(counts) {
  return Object.entries(counts).map(([k, v]) => `${k} ${v}`).join(', ') || '(없음)';
}

/**
 * 사람이 읽는 리포트(Markdown).
 * @param meta { generatedAt, command, input, today, windowEnd, sqlPath, deploySqlPath, notes }
 */
export function toReportMarkdown(meta, result, summary) {
  const c = result.counts;
  const lines = [
    '# 기간 한정 행사 장소 리포트(17단계 B-1)',
    '',
    `- 만든 때: ${meta.generatedAt}`,
    `- 명령: \`${meta.command}\``,
    `- 입력: ${meta.input}`,
    `- 창: ${meta.today}(실행일) ~ ${meta.windowEnd}. 이 사이에 하루라도 열리는 행사를 본다`,
    `- local 시드: ${meta.sqlPath}${meta.deploySqlPath ? `, 실서버용: ${meta.deploySqlPath}` : ''}`,
    ...(meta.notes ?? []).map((n) => `- ${n}`),
    '',
    '## 1. 숫자',
    '',
    `- 원본 ${c.raw}줄 -> 행사 번호로 중복을 빼고 ${c.unique}건(중복 ${c.duplicates}줄, 행사 번호 없는 줄 ${c.noCode}줄)`,
    `- 날짜가 없거나 뒤집힌 것 ${c.badDates}건, 창과 겹치는 행사 ${c.inWindow}건`,
    `- 축제이거나 무료·${MAX_EXHIBITION_DAYS}일 이하 전시인 것 ${c.candidates}건 -> **고른 것 ${c.selected}건**(${Object.entries(summary.byKind).map(([k, v]) => `${KIND_LABELS[k]} ${v}`).join(', ')})`,
    `- 같은 자리(${SAME_SPOT_METERS}m 안)에 행사가 여럿이라 하나만 남기고 뺀 것 ${c.sameSpot}건(종료일이 늦은 것을 남기고, 같으면 행사 번호가 작은 것). 기존 장소와 ${NEAR_PLACE_METERS}m 안에 있는 행사 ${summary.nearPlaces.length}건(빼지 않음, 4절)`,
    `- 분류별: ${countText(summary.byCodename)}`,
    '',
    '## 2. 고른 행사',
    '',
    '| 종류 | 분류 | 이름 | 기간 | 주소 | 인증 반경 |',
    '|---|---|---|---|---|---|',
    ...result.selected.map(
      (s) =>
        `| ${KIND_LABELS[s.kind]} | ${cell(s.event.codename)} | ${cell(s.place.name)} | ${s.place.availableFrom} ~ ${s.place.availableUntil} | ${cell(s.place.address)} | ${s.place.radiusM}m |`,
    ),
    '',
    '## 3. 뺀 것과 이유',
    '',
    '종류로 거른 것(창과 겹치는 행사 가운데):',
    '',
    ...KIND_REASONS.map((r) => `- ${EXCLUDE_REASONS[r]}: ${summary.excludedByReason[r] ?? 0}건${r === 'otherKind' ? `(${countText(summary.otherKindByCodename)})` : ''}`),
    '',
    `고를 종류인데 뺀 것: ${summary.listed.length}건`,
    '',
    ...(summary.listed.length
      ? [
          '| 이유 | 분류 | 이름 | 기간 |',
          '|---|---|---|---|',
          ...summary.listed.map(
            (x) =>
              `| ${EXCLUDE_REASONS[x.reason]}${x.keptName ? `(남긴 행사: ${cell(x.keptName)})` : ''} | ${cell(x.event.codename)} | ${cell(x.name || x.event.title)} | ${x.event.from} ~ ${x.event.until} |`,
          ),
        ]
      : ['(없음)']),
    '',
    `## 4. 기존 장소와 ${NEAR_PLACE_METERS}m 안에 있는 행사(빼지 않는다)`,
    '',
    `행사 좌표에서 ${NEAR_PLACE_METERS}m 안에 기존 장소(V900, V902, V903)가 있는 것이다. 지도에서 핀이 붙어 보이고 한 자리에서 둘 다 인증할 수 있다. 행사는 그대로 넣는다.`,
    '',
    ...(summary.nearPlaces.length
      ? [
          '| 행사 | 기간 | 기존 장소(거리) |',
          '|---|---|---|',
          ...summary.nearPlaces.map(
            ({ item, near }) =>
              `| ${cell(item.place.name)} | ${item.place.availableFrom} ~ ${item.place.availableUntil} | ${near.map((n) => `${cell(n.name)}(${n.meters}m${n.hidden ? ', 숨긴 곳' : ''})`).join(', ')} |`,
          ),
        ]
      : ['(없음)']),
    '',
    '## 5. 참고',
    '',
    `- 좌표 값 뒤에 군더더기가 있어 앞의 숫자만 읽은 것: ${summary.coordFixed.map((s) => s.place.name).join(', ') || '(없음)'}`,
    `- 이름을 줄이거나 공백을 고친 것: ${summary.nameChanged.map((s) => s.place.name).join(', ') || '(없음)'}`,
    `- 이미지가 없는 것: ${summary.noImage.map((s) => s.place.name).join(', ') || '(없음)'}`,
  ];
  return lines.join('\n');
}
