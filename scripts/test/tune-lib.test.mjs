// 17단계 장소 거르기·보상 차등(tune-places.mjs) 단위 테스트. 네트워크 없음.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { REGIONS } from '../lib/collect-lib.mjs';
import {
  CURATED, MATCH_METERS, PARK_LOOSE_WORDS, POINTS, RECONFIRM_TITLE, TUNE_CAPS, bestMatch, capKeepIds, demoSeedCheck, farExactMatches, finalState,
  findMatches, heritageRule, hiddenIdsOfUpdateSql, isNotOpenName, isSmallLibraryName, keepNamesOf, nameRelation, normalizeName, oneSeedPerItem, seedPlacesFromSql,
  sqlStringLiterals, summarize, toReportMarkdown, toUpdateSql, tunePlaces, updateStatement,
} from '../lib/tune-lib.mjs';

const BOUNDS = REGIONS.seoul.bounds;
const seedDir = new URL('../../src/main/resources/db/seed-local/', import.meta.url);

/** 위도 0.001도는 약 111m다. 기준점에서 북쪽으로 meters만큼 옮긴 위도. */
function north(lat, meters) {
  return lat + meters / 111195;
}

let nextId = 1000;
/** 시드 장소 하나(seedPlacesFromSql 결과 모양). 기본은 V903의 활성 장소다. */
function place(name, category, { file = 'V903', lat = 37.515, lng = 127.005, active = true, rewardPoint = null, hotType = null, id } = {}) {
  return { file, kakaoPlaceId: String(id ?? nextId++), name, category, address: '서울 종로구 어딘가 1', lat, lng, active, rewardPoint, hotType };
}

/** 수집 원본 후보(순번만 쓴다). */
function cand(p, rank, query) {
  return { kakaoPlaceId: p.kakaoPlaceId, rank, query: query ?? (p.category === 'CAFE' ? 'CE7' : '스터디카페') };
}

function tune(input) {
  return tunePlaces({ candidates: [], library: [], parks: [], heritage: [], bounds: BOUNDS, ...input });
}

function decisionOf(result, name) {
  const found = result.decisions.filter((d) => d.name === name);
  assert.equal(found.length, 1, `${name} 판정이 하나여야 한다`);
  return found[0];
}

test('normalizeName: 괄호, 서울특별시·서울, 공백, 가운뎃점을 빼고 소문자로 바꾼다', () => {
  assert.equal(normalizeName('서울 숭례문'), '숭례문');
  assert.equal(normalizeName('서울특별시교육청 동작도서관'), '교육청동작도서관');
  assert.equal(normalizeName('마로니에공원(대학로)'), '마로니에공원');
  assert.equal(normalizeName('문정1동새마을문고(느티나무작은도서관)'), '문정1동새마을문고');
  assert.equal(normalizeName('[구립] 청운 문학 도서관'), '청운문학도서관');
  assert.equal(normalizeName('선릉·정릉'), '선릉정릉');
  assert.equal(normalizeName('선릉ㆍ정릉'), '선릉정릉');
  assert.equal(normalizeName('BIBLIOTECA Cafe'), 'bibliotecacafe');
  assert.equal(normalizeName(null), '');
});

test('normalizeName: 더 뺄 말을 주면 그 말도 뺀다(주요 공원을 견줄 때 쓴다)', () => {
  assert.equal(normalizeName('여의도근린공원', PARK_LOOSE_WORDS), '여의도공원');
  assert.equal(normalizeName('인왕산도시자연공원', PARK_LOOSE_WORDS), '인왕산공원');
  assert.equal(normalizeName('여의도근린공원'), '여의도근린공원');
});

test('nameRelation: 같으면 exact, 한쪽이 다른 쪽을 포함하면 contains, 다르면 null', () => {
  assert.equal(nameRelation('탑골공원', '서울 탑골공원'), 'exact');
  assert.equal(nameRelation('경희궁', '경희궁지'), 'contains');
  assert.equal(nameRelation('서울 문묘와 성균관', '성균관'), 'contains');
  assert.equal(nameRelation('탑골공원', '탑골근린공원'), null);
  assert.equal(nameRelation('탑골공원', '탑골근린공원', PARK_LOOSE_WORDS), 'exact');
  assert.equal(nameRelation('경복궁', '창덕궁'), null);
});

test('nameRelation: 정규화하면 빈 글자가 되는 이름은 어느 것과도 맞지 않는다', () => {
  assert.equal(nameRelation('서울', '서울숲'), null);
  assert.equal(nameRelation('(샘플)', '(샘플)'), null);
});

test('findMatches: 거리 기준 안의 이름이 맞는 항목만, 정확히 같은 이름 먼저 그다음 가까운 순', () => {
  const p = place('경복궁', 'HERITAGE', { lat: 37.5776 });
  const items = [
    { id: 'a', name: '경복궁 근정전', kind: '국보', lat: north(37.5776, 30), lng: 127.005 },
    { id: 'b', name: '경복궁', kind: '사적', lat: north(37.5776, 400), lng: 127.005 },
    { id: 'c', name: '경복궁 자경전', kind: '보물', lat: north(37.5776, 10), lng: 127.005 },
    { id: 'd', name: '경복궁 경회루', kind: '국보', lat: north(37.5776, 1500), lng: 127.005 }, // 기준 밖
    { id: 'e', name: '창덕궁', kind: '사적', lat: north(37.5776, 5), lng: 127.005 }, // 이름 다름
    { id: 'f', name: '경복궁 향원정', kind: '보물', lat: null, lng: null }, // 좌표 없음
  ];
  const found = findMatches(p, items, MATCH_METERS.heritage);
  assert.deepEqual(found.map((m) => m.item.id), ['b', 'c', 'a']);
  assert.deepEqual(found.map((m) => m.relation), ['exact', 'contains', 'contains']);
  assert.ok(Math.abs(found[0].distanceM - 400) <= 1);
  assert.equal(found[0].nameGap, 0);
  assert.equal(found[1].nameGap, 3);
});

test('bestMatch: 후보가 여럿이면 더 멀어도 이름이 정확히 같은 것을 고른다(경복궁이 궁 안의 보물에 붙지 않는다)', () => {
  const p = place('경복궁', 'HERITAGE', { lat: 37.5776 });
  const items = [
    { id: 'c', name: '경복궁 자경전', kind: '보물', lat: north(37.5776, 10), lng: 127.005 },
    { id: 'b', name: '경복궁', kind: '사적', lat: north(37.5776, 400), lng: 127.005 },
  ];
  const best = bestMatch(p, items, MATCH_METERS.heritage);
  assert.equal(best.item.kind, '사적');
  assert.equal(best.relation, 'exact');
  assert.equal(best.candidates, 2);
  assert.equal(bestMatch(p, [], MATCH_METERS.heritage), null);
  // 정확히 같은 이름이 없으면 가까운 것
  assert.equal(bestMatch(p, items.slice(0, 1), MATCH_METERS.heritage).item.id, 'c');
});

test('거리 기준: 도서관 80m, 공원 500m, 국가유산 1000m', () => {
  assert.deepEqual({ ...MATCH_METERS }, { library: 80, park: 500, heritage: 1000 });
  const p = place('세곡도서관', 'LIBRARY');
  const at = (meters) => [{ id: 'x', name: '세곡도서관', type: '작은도서관', lat: north(p.lat, meters), lng: p.lng }];
  assert.ok(bestMatch(p, at(79), MATCH_METERS.library));
  assert.equal(bestMatch(p, at(81), MATCH_METERS.library), null);
  assert.ok(bestMatch(p, at(499), MATCH_METERS.park));
  assert.equal(bestMatch(p, at(501), MATCH_METERS.park), null);
  assert.ok(bestMatch(p, at(999), MATCH_METERS.heritage));
  assert.equal(bestMatch(p, at(1001), MATCH_METERS.heritage), null);
});

test('isSmallLibraryName: 이름에 "작은도서관"이 있으면(공백 무시) 작은도서관', () => {
  assert.equal(isSmallLibraryName('책마당SH작은도서관'), true);
  assert.equal(isSmallLibraryName('사랑나눔 작은 도서관'), true);
  assert.equal(isSmallLibraryName('정독도서관'), false);
  assert.equal(isSmallLibraryName('작은 미술관'), false);
});

test('heritageRule: 국보·사적·사적및명승은 500점 규칙, 보물과 시도 지정은 400점 규칙, 그 밖은 없음', () => {
  for (const kind of ['국보', '사적', '사적및명승', '사적 및 명승']) assert.equal(heritageRule(kind), 'heritage-top', kind);
  for (const kind of ['보물', '시도유형문화유산', '시도기념물', '시도민속문화유산', '시도무형유산']) assert.equal(heritageRule(kind), 'heritage', kind);
  for (const kind of ['명승', '천연기념물', '국가민속문화유산', '국가등록문화유산', '국가무형유산', '문화유산자료', null]) assert.equal(heritageRule(kind), null, String(kind));
  assert.deepEqual({ ...POINTS }, { heritageTop: 500, heritage: 400, park: 200, studyCafe: 100 });
});

test('seedPlacesFromSql: 시드 행에서 판정에 쓰는 값을 읽는다', () => {
  const sql = [
    "INSERT INTO places (category_id, name, address, road_address, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, kakao_place_url, hot_type, active) VALUES ((SELECT id FROM place_categories WHERE code = 'CAFE'), '어니언 안국(한옥 카페)', '서울 종로구 계동 146-1', '서울 종로구 계동길 5', 37.5776, 126.9865, 100, 200, 150, '853028118', 'https://place.map.kakao.com/853028118', 'CURATED', TRUE);",
    "INSERT INTO places (category_id, name, address, road_address, phone, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, kakao_place_url, hot_type, active) VALUES ((SELECT id FROM place_categories WHERE code = 'CAFE'), '스타벅스 중앙대점', '서울 동작구 흑석동 205-5', NULL, NULL, 37.5069, 126.9581, 100, 200, NULL, '1746397370', 'https://place.map.kakao.com/1746397370', NULL, FALSE);",
  ].join('\n');
  assert.deepEqual(seedPlacesFromSql('V900', sql), [
    { file: 'V900', kakaoPlaceId: '853028118', name: '어니언 안국(한옥 카페)', category: 'CAFE', address: '서울 종로구 계동 146-1', lat: 37.5776, lng: 126.9865, active: true, rewardPoint: 150, hotType: 'CURATED' },
    { file: 'V900', kakaoPlaceId: '1746397370', name: '스타벅스 중앙대점', category: 'CAFE', address: '서울 동작구 흑석동 205-5', lat: 37.5069, lng: 126.9581, active: false, rewardPoint: null, hotType: null },
  ]);
});

test('capKeepIds: 1km 칸마다 순번이 가장 앞선 카페 1곳만 남긴다', () => {
  const a = place('가', 'CAFE', { lat: 37.515, lng: 127.005 });
  const b = place('나', 'CAFE', { lat: 37.516, lng: 127.006 }); // 가와 같은 1km 칸
  const c = place('다', 'CAFE', { lat: 37.515, lng: 127.015 }); // 옆 칸
  const byId = new Map([cand(a, 3), cand(b, 1), cand(c, 9)].map((x) => [x.kakaoPlaceId, x]));
  const r = capKeepIds([a, b, c], byId, { ...TUNE_CAPS.CAFE, bounds: BOUNDS });
  assert.deepEqual([...r.keepIds].sort(), [b.kakaoPlaceId, c.kakaoPlaceId].sort());
  assert.deepEqual(r.missingRank, []);
});

test('capKeepIds: 스터디카페는 3km 칸마다 1곳만 남긴다(옆 1km 칸이어도 같은 3km 칸이면 한 곳)', () => {
  assert.deepEqual({ ...TUNE_CAPS.CAFE }, { cap: 1, cellDeg: 0.01 });
  assert.deepEqual({ ...TUNE_CAPS.STUDY_CAFE }, { cap: 1, cellDeg: 0.03 });
  const a = place('가', 'STUDY_CAFE', { lat: 37.515, lng: 127.005 });
  const b = place('나', 'STUDY_CAFE', { lat: 37.515, lng: 127.015 }); // 다른 1km 칸, 같은 3km 칸
  const c = place('다', 'STUDY_CAFE', { lat: 37.515, lng: 127.035 }); // 다른 3km 칸
  const byId = new Map([cand(a, 2), cand(b, 1), cand(c, 5)].map((x) => [x.kakaoPlaceId, x]));
  const r = capKeepIds([a, b, c], byId, { ...TUNE_CAPS.STUDY_CAFE, bounds: BOUNDS });
  assert.deepEqual([...r.keepIds].sort(), [b.kakaoPlaceId, c.kakaoPlaceId].sort());
});

test('capKeepIds: 순번이 같으면 카카오 id가 작은 곳, 수집 원본에 없는 곳은 맨 뒤(selectPerCell 순서)', () => {
  const a = place('가', 'CAFE', { id: 200 });
  const b = place('나', 'CAFE', { id: 100 });
  const tie = capKeepIds([a, b], new Map([cand(a, 1), cand(b, 1)].map((x) => [x.kakaoPlaceId, x])), { ...TUNE_CAPS.CAFE, bounds: BOUNDS });
  assert.deepEqual([...tie.keepIds], ['100']);
  const missing = capKeepIds([a, b], new Map([cand(a, 7)].map((x) => [x.kakaoPlaceId, x])), { ...TUNE_CAPS.CAFE, bounds: BOUNDS });
  assert.deepEqual([...missing.keepIds], ['200']);
  assert.deepEqual(missing.missingRank, ['나']);
});

test('tunePlaces: 작은도서관은 이름이나 공공데이터 종류로 숨기고, 공공도서관은 남긴다', () => {
  const byName = place('책마당SH작은도서관', 'LIBRARY', { lat: 37.50 });
  const byType = place('세곡도서관', 'LIBRARY', { lat: 37.51 });
  const publicLib = place('정독도서관', 'LIBRARY', { file: 'V900', lat: 37.52 });
  const noData = place('풍납도서관', 'LIBRARY', { lat: 37.53 });
  const far = place('무수골도서관', 'LIBRARY', { lat: 37.54 });
  const library = [
    { id: '1', name: '세곡도서관', type: '작은도서관', lat: north(37.51, 2), lng: 127.005 },
    { id: '2', name: '정독도서관', type: '공공도서관', lat: north(37.52, 10), lng: 127.005 },
    { id: '3', name: '무수골도서관', type: '작은도서관', lat: north(37.54, 200), lng: 127.005 }, // 80m 밖
  ];
  const r = tune({ places: [byName, byType, publicLib, noData, far], library });
  assert.equal(decisionOf(r, '책마당SH작은도서관').hide.reason, 'small-library-name');
  assert.equal(decisionOf(r, '세곡도서관').hide.reason, 'small-library-pubdata');
  assert.equal(decisionOf(r, '정독도서관').hide, null);
  assert.equal(decisionOf(r, '풍납도서관').hide, null);
  assert.equal(decisionOf(r, '무수골도서관').hide, null);
});

test('tunePlaces: 도서관 후보가 여럿이면 정확히 같은 이름의 종류를 따른다', () => {
  const p = place('금호도서관', 'LIBRARY');
  const library = [
    { id: '1', name: '금호도서관 숲속작은도서관', type: '작은도서관', lat: north(p.lat, 5), lng: p.lng },
    { id: '2', name: '금호도서관', type: '공공도서관', lat: north(p.lat, 60), lng: p.lng },
  ];
  assert.equal(decisionOf(tune({ places: [p], library }), '금호도서관').hide, null);
  // 정확히 같은 이름이 없으면 가까운 포함 관계를 따른다
  assert.equal(decisionOf(tune({ places: [p], library: library.slice(0, 1) }), '금호도서관').hide.reason, 'small-library-pubdata');
});

test('tunePlaces: 작은도서관 숨김은 V900·V902에도 적용하고, 도서관이 아닌 분류는 이름에 있어도 숨기지 않는다', () => {
  const v902 = place('흑석작은도서관', 'LIBRARY', { file: 'V902' });
  const cafe = place('작은도서관 옆 카페', 'CAFE', { file: 'V900' });
  const r = tune({ places: [v902, cafe] });
  assert.equal(decisionOf(r, '흑석작은도서관').hide.reason, 'small-library-name');
  assert.equal(decisionOf(r, '작은도서관 옆 카페').hide, null);
});

test('tunePlaces: 카페 상한은 V903 안에서만 줄이고 V900·V902는 건드리지 않으며, 이미 비활성인 곳은 판정 없이 비활성으로만 다시 적는다', () => {
  const top = place('순번 1', 'CAFE');
  const second = place('순번 2', 'CAFE', { lat: 37.516 });
  const third = place('순번 3', 'CAFE', { lat: 37.517 });
  const v900 = place('어니언 안국(한옥 카페)', 'CAFE', { file: 'V900', rewardPoint: 150, hotType: CURATED });
  const v902 = place('블루포트 중앙대학교점', 'CAFE', { file: 'V902' });
  const inactive = place('스타벅스 중앙대점', 'CAFE', { file: 'V902', active: false });
  const candidates = [cand(top, 1), cand(second, 2), cand(third, 3)];
  const r = tune({ places: [third, v900, second, v902, top, inactive], candidates });
  assert.equal(decisionOf(r, '순번 1').hide, null);
  assert.equal(decisionOf(r, '순번 2').hide.reason, 'cafe-cap');
  assert.equal(decisionOf(r, '순번 3').hide.reason, 'cafe-cap');
  assert.equal(decisionOf(r, '어니언 안국(한옥 카페)').hide, null);
  assert.equal(decisionOf(r, '블루포트 중앙대학교점').hide, null);
  // 시드에서 이미 비활성인 곳: 숨김 판정도 점수도 없지만 갱신 SQL에는 active = FALSE로 다시 적는다(원래 비활성 재확인)
  const reconfirm = decisionOf(r, '스타벅스 중앙대점');
  assert.equal(reconfirm.hide, null);
  assert.equal(reconfirm.score, null);
  assert.equal(updateStatement(reconfirm), `UPDATE places SET active = FALSE WHERE kakao_place_id = '${inactive.kakaoPlaceId}'; -- 스타벅스 중앙대점`);
  assert.deepEqual(finalState(reconfirm), { active: false, rewardPoint: null, hotType: null });
  // V900의 기존 점수와 뽈뽈 추천은 그대로다
  assert.deepEqual(finalState(decisionOf(r, '어니언 안국(한옥 카페)')), { active: true, rewardPoint: 150, hotType: CURATED });
  assert.equal(r.missingRank.length, 0);
});

test('tunePlaces: 숨김 예외 목록의 장소는 숨기지 않고, 같은 칸의 상한 계산은 그대로다', () => {
  const top = place('순번 1', 'CAFE');
  const demo = place('카페이마', 'CAFE', { lat: 37.516 });
  const other = place('순번 3', 'CAFE', { lat: 37.517 });
  const smallLib = place('데모작은도서관', 'LIBRARY');
  const candidates = [cand(top, 1), cand(demo, 2), cand(other, 3)];
  const r = tune({ places: [top, demo, other, smallLib], candidates, keepNames: ['카페이마', '데모작은도서관'] });
  assert.equal(decisionOf(r, '순번 1').hide, null);
  assert.equal(decisionOf(r, '카페이마').hide, null);
  assert.equal(decisionOf(r, '카페이마').keptBy.reason, 'cafe-cap');
  assert.equal(decisionOf(r, '순번 3').hide.reason, 'cafe-cap');
  assert.equal(decisionOf(r, '데모작은도서관').hide, null);
  assert.equal(decisionOf(r, '데모작은도서관').keptBy.reason, 'small-library-name');
  assert.equal(finalState(decisionOf(r, '카페이마')).active, true);
  assert.equal(updateStatement(decisionOf(r, '카페이마')), null);
  assert.deepEqual(r.keepUnknown, []);
  // 예외 목록이 없으면 숨는다
  assert.equal(decisionOf(tune({ places: [top, demo, other], candidates }), '카페이마').hide.reason, 'cafe-cap');
});

test('tunePlaces: 숨김 예외 목록에 시드에 없는 이름이 있으면 keepUnknown으로 알린다', () => {
  const r = tune({ places: [place('카페이마', 'CAFE')], keepNames: ['카페이마', '어니언 안국'] });
  assert.deepEqual(r.keepUnknown, ['어니언 안국']);
});

test('tunePlaces: 스터디카페는 V903에서 3km 칸마다 1곳만 남기고, 남은 곳(V902 포함)은 100점', () => {
  const keep = place('남는 스터디카페', 'STUDY_CAFE', { lng: 127.005 });
  const drop = place('숨는 스터디카페', 'STUDY_CAFE', { lng: 127.015 });
  const v902 = place('카공족 중앙대정문점', 'STUDY_CAFE', { file: 'V902', lng: 127.006 });
  const r = tune({ places: [keep, drop, v902], candidates: [cand(keep, 1), cand(drop, 2)] });
  assert.equal(decisionOf(r, '숨는 스터디카페').hide.reason, 'study-cafe-cap');
  assert.equal(decisionOf(r, '숨는 스터디카페').score, null);
  for (const name of ['남는 스터디카페', '카공족 중앙대정문점']) {
    const d = decisionOf(r, name);
    assert.equal(d.hide, null);
    assert.deepEqual(finalState(d), { active: true, rewardPoint: 100, hotType: null });
  }
});

test('tunePlaces: 숨김 예외로 남긴 곳도 점수 규칙의 대상이다(상한에 걸렸지만 예외로 남은 스터디카페도 100점)', () => {
  const top = place('남는 스터디카페', 'STUDY_CAFE', { lng: 127.005 });
  const kept = place('데모 스터디카페', 'STUDY_CAFE', { lng: 127.015 });
  const r = tune({ places: [top, kept], candidates: [cand(top, 1), cand(kept, 2)], keepNames: ['데모 스터디카페'] });
  const d = decisionOf(r, '데모 스터디카페');
  assert.equal(d.hide, null);
  assert.equal(d.keptBy.reason, 'study-cafe-cap');
  assert.deepEqual(finalState(d), { active: true, rewardPoint: 100, hotType: null });
  // 예외가 아니면 숨고 점수도 없다
  const without = decisionOf(tune({ places: [top, kept], candidates: [cand(top, 1), cand(kept, 2)] }), '데모 스터디카페');
  assert.equal(without.hide.reason, 'study-cafe-cap');
  assert.equal(without.score, null);
});

test('tunePlaces: 유적지는 국가유산 종목에 따라 500점+추천 또는 400점, 규칙 밖 종목과 지정 해제는 그대로', () => {
  const palace = place('경복궁', 'HERITAGE', { file: 'V900', lat: 37.50, hotType: CURATED });
  const sajeok = place('양천고성지', 'HERITAGE', { lat: 37.52 });
  const sido = place('황학정', 'HERITAGE', { lat: 37.54 });
  const scenic = place('부암동백석동천', 'HERITAGE', { lat: 37.56 });
  const cancelled = place('옛 터', 'HERITAGE', { lat: 37.58 });
  const none = place('북촌한옥마을', 'HERITAGE', { file: 'V900', lat: 37.60, hotType: CURATED });
  const heritage = [
    { id: 'h1', kind: '보물', name: '경복궁 자경전', lat: north(37.50, 10), lng: 127.005, cancelled: false },
    { id: 'h2', kind: '사적', name: '경복궁', lat: north(37.50, 300), lng: 127.005, cancelled: false },
    { id: 'h3', kind: '사적', name: '서울 양천고성지', lat: north(37.52, 50), lng: 127.005, cancelled: false },
    { id: 'h4', kind: '시도유형문화유산', name: '황학정', lat: north(37.54, 44), lng: 127.005, cancelled: false },
    { id: 'h5', kind: '명승', name: '서울 부암동 백석동천', lat: north(37.56, 100), lng: 127.005, cancelled: false },
    { id: 'h6', kind: '사적', name: '옛 터', lat: north(37.58, 1), lng: 127.005, cancelled: true },
  ];
  const r = tune({ places: [palace, sajeok, sido, scenic, cancelled, none], heritage });
  assert.deepEqual(finalState(decisionOf(r, '경복궁')), { active: true, rewardPoint: 500, hotType: CURATED });
  assert.equal(decisionOf(r, '경복궁').score.match.item.kind, '사적');
  assert.deepEqual(finalState(decisionOf(r, '양천고성지')), { active: true, rewardPoint: 500, hotType: CURATED });
  assert.deepEqual(finalState(decisionOf(r, '황학정')), { active: true, rewardPoint: 400, hotType: null });
  assert.equal(decisionOf(r, '부암동백석동천').score, null);
  assert.equal(decisionOf(r, '옛 터').score, null);
  // 국가유산과 못 맞춘 V900 장소의 뽈뽈 추천은 그대로다
  assert.deepEqual(finalState(decisionOf(r, '북촌한옥마을')), { active: true, rewardPoint: null, hotType: CURATED });
  assert.equal(r.heritageMatches.length, 4);
});

test('tunePlaces: 유적지가 아닌 분류는 국가유산과 맞아도 점수를 주지 않고 참고 목록에만 남긴다(카페·스터디카페는 남기지도 않는다)', () => {
  const park = place('탑골공원', 'PARK', { file: 'V900', lat: 37.50 });
  const museum = place('의릉역사문화관', 'MUSEUM', { lat: 37.52 });
  const cafe = place('덕수궁 리에제와플', 'CAFE', { file: 'V902', lat: 37.54 });
  const heritage = [
    { id: 'h1', kind: '사적', name: '서울 탑골공원', lat: north(37.50, 3), lng: 127.005, cancelled: false },
    { id: 'h2', kind: '사적', name: '서울 의릉', lat: north(37.52, 100), lng: 127.005, cancelled: false },
    { id: 'h3', kind: '사적', name: '덕수궁', lat: north(37.54, 20), lng: 127.005, cancelled: false },
  ];
  const r = tune({ places: [park, museum, cafe], heritage });
  for (const name of ['탑골공원', '의릉역사문화관', '덕수궁 리에제와플']) assert.equal(decisionOf(r, name).score, null, name);
  assert.deepEqual(r.otherCategoryHeritage.map((h) => [h.place.name, h.match.relation]), [['탑골공원', 'exact'], ['의릉역사문화관', 'contains']]);
  assert.equal(r.heritageMatches.length, 0);
});

test('tunePlaces: heritageExactCategories의 분류는 국가유산과 이름이 정확히 같을 때만 점수를 준다', () => {
  const exact = place('탑골공원', 'PARK', { file: 'V900', lat: 37.50 });
  const contains = place('선농단역사공원', 'PARK', { lat: 37.52 });
  const heritage = [
    { id: 'h1', kind: '사적', name: '서울 탑골공원', lat: north(37.50, 3), lng: 127.005, cancelled: false },
    { id: 'h2', kind: '사적', name: '서울 선농단', lat: north(37.52, 7), lng: 127.005, cancelled: false },
  ];
  const r = tune({ places: [exact, contains], heritage, heritageExactCategories: ['PARK'] });
  assert.deepEqual(finalState(decisionOf(r, '탑골공원')), { active: true, rewardPoint: 500, hotType: CURATED });
  assert.equal(decisionOf(r, '선농단역사공원').score, null);
  assert.deepEqual(r.otherCategoryHeritage.map((h) => h.place.name), ['선농단역사공원']);
  assert.throws(() => tune({ places: [exact], heritageExactCategories: ['CAFE'] }), /넣을 수 없는 분류: CAFE/);
  assert.throws(() => tune({ places: [exact], heritageExactCategories: ['HERITAGE'] }), /넣을 수 없는 분류: HERITAGE/);
});

test('tunePlaces: 주요 공원은 200점+추천이고, 주요 공원 하나는 시드 한 곳에만 붙인다', () => {
  const main = place('서서울호수공원', 'PARK', { lat: north(37.50, 60) });
  const facility = place('서서울호수공원 족구장', 'PARK', { lat: north(37.50, 5) }); // 더 가깝지만 이름이 포함 관계
  const curated = place('마로니에공원(대학로)', 'PARK', { file: 'V900', lat: 37.52, hotType: CURATED });
  const plain = place('동네공원', 'PARK', { lat: 37.54 });
  const notPark = place('서울숲', 'HERITAGE', { lat: 37.56 });
  const parks = [
    { id: '1', name: '서서울호수공원', lat: 37.50, lng: 127.005 },
    { id: '2', name: '마로니에공원', lat: north(37.52, 7), lng: 127.005 },
    { id: '3', name: '서울숲', lat: 37.56, lng: 127.005 },
  ];
  const r = tune({ places: [facility, main, curated, plain, notPark], parks });
  assert.deepEqual(finalState(decisionOf(r, '서서울호수공원')), { active: true, rewardPoint: 200, hotType: CURATED });
  assert.equal(decisionOf(r, '서서울호수공원 족구장').score, null);
  assert.deepEqual(finalState(decisionOf(r, '마로니에공원(대학로)')), { active: true, rewardPoint: 200, hotType: CURATED });
  assert.equal(decisionOf(r, '동네공원').score, null);
  assert.equal(decisionOf(r, '서울숲').score, null); // 공원 분류가 아니면 주요 공원 점수를 주지 않는다
  assert.deepEqual(r.parkLosers.map((h) => [h.place.name, h.wonBy]), [['서서울호수공원 족구장', '서서울호수공원']]);
});

test('tunePlaces: 이름의 "근린"·"도시자연"만 다른 주요 공원도 기본으로 붙이고, parkIgnoreWords를 비우면 붙이지 않고 참고 목록에 남긴다', () => {
  const p = place('여의도공원', 'PARK');
  const q = place('인왕산공원', 'PARK', { lat: 37.58 });
  const parks = [
    { id: '1', name: '여의도근린공원', lat: north(p.lat, 3), lng: p.lng },
    { id: '2', name: '인왕산도시자연공원', lat: north(q.lat, 305), lng: q.lng },
  ];
  const loose = tune({ places: [p, q], parks });
  assert.deepEqual(finalState(decisionOf(loose, '여의도공원')), { active: true, rewardPoint: 200, hotType: CURATED });
  assert.deepEqual(finalState(decisionOf(loose, '인왕산공원')), { active: true, rewardPoint: 200, hotType: CURATED });
  assert.deepEqual(loose.parkLooseExtra, []);
  const strict = tune({ places: [p, q], parks, parkIgnoreWords: [] });
  assert.equal(decisionOf(strict, '여의도공원').score, null);
  assert.equal(decisionOf(strict, '인왕산공원').score, null);
  assert.deepEqual(strict.parkLooseExtra.map((h) => [h.place.name, h.match.item.name]), [['여의도공원', '여의도근린공원'], ['인왕산공원', '인왕산도시자연공원']]);
});

test('isNotOpenName: 괄호 안에 "예정"이 있으면 아직 열지 않은 곳', () => {
  assert.equal(isNotOpenName('온수근린공원 (2026년 12월 예정)'), true);
  assert.equal(isNotOpenName('신세계백화점 수서역점(2029년예정)'), true);
  assert.equal(isNotOpenName('국립한국문학관 [2027년 4월 예정]'), true);
  assert.equal(isNotOpenName('합격예정 스터디카페'), false);
  assert.equal(isNotOpenName('마로니에공원(대학로)'), false);
  assert.equal(isNotOpenName(null), false);
});

test('tunePlaces: 아직 열지 않은 곳("예정")은 파일과 분류를 가리지 않고 숨기고, 점수와 주요 공원 자리도 주지 않는다', () => {
  const notYet = place('온수근린공원 (2026년 12월 예정)', 'PARK', { lat: north(37.50, 10) });
  const open = place('온수공원 산책로', 'PARK', { lat: north(37.50, 200) });
  const heritageNotYet = place('새 유적전시관 (2027년 예정)', 'HERITAGE', { file: 'V900', lat: 37.56, hotType: CURATED });
  const studyNotYet = place('열공스터디카페 (12월 오픈 예정)', 'STUDY_CAFE', { file: 'V902', lat: 37.58 });
  const mallNotYet = place('신세계백화점 수서역점(2029년예정)', 'SHOPPING', { lat: 37.59 });
  const alreadyOff = place('문 닫은 카페 (재오픈 예정)', 'CAFE', { file: 'V902', active: false });
  const parks = [{ id: '1', name: '온수도시자연공원', lat: 37.50, lng: 127.005 }];
  const heritage = [{ id: 'h1', kind: '사적', name: '새 유적전시관', lat: 37.56, lng: 127.005, cancelled: false }];
  const r = tune({ places: [notYet, open, heritageNotYet, studyNotYet, mallNotYet, alreadyOff], parks, heritage });
  for (const p of [notYet, heritageNotYet, studyNotYet, mallNotYet]) {
    const d = decisionOf(r, p.name);
    assert.equal(d.hide.reason, 'not-open', p.name);
    assert.equal(d.keptBy, null, p.name);
    assert.equal(d.score, null, p.name);
    assert.equal(finalState(d).active, false, p.name);
    assert.equal(updateStatement(d), `UPDATE places SET active = FALSE WHERE kakao_place_id = '${p.kakaoPlaceId}'; -- ${p.name}`);
  }
  // 열지 않은 곳이 빠지면 같은 주요 공원은 다음 후보에 붙는다
  assert.deepEqual(finalState(decisionOf(r, '온수공원 산책로')), { active: true, rewardPoint: 200, hotType: CURATED });
  // 시드에서 이미 비활성인 곳은 판정 대상이 아니다(원래 비활성 재확인으로만 적힌다)
  assert.equal(decisionOf(r, alreadyOff.name).hide, null);
  assert.deepEqual(r.notOpen.map((n) => [n.place.name, n.wouldMatch, n.kept]), [
    [notYet.name, '온수도시자연공원', false], [heritageNotYet.name, '새 유적전시관', false], [studyNotYet.name, null, false], [mallNotYet.name, null, false],
  ]);
  assert.equal(r.heritageMatches.length, 0);
  // 기존 뽈뽈 추천이었던 곳이 숨으면 요약의 "추천인데 숨는 곳"에 나온다
  assert.deepEqual(summarize(r, { library: [], parks, heritage }).curatedHidden.map((d) => d.name), [heritageNotYet.name]);
});

test('tunePlaces: 아직 열지 않은 곳은 다른 숨김 규칙보다 먼저 보고, 칸 상한의 자리를 차지하지 않는다', () => {
  const notYetCafe = place('새 카페 (2027년 예정)', 'CAFE');
  const second = place('순번 2', 'CAFE', { lat: 37.516 });
  const third = place('순번 3', 'CAFE', { lat: 37.517 });
  const notYetLib = place('새작은도서관 (2027년 9월 예정)', 'LIBRARY');
  const candidates = [cand(notYetCafe, 1), cand(second, 2), cand(third, 3)];
  const r = tune({ places: [notYetCafe, second, third, notYetLib], candidates });
  // 순번 1이 아직 열지 않은 곳이면 그 칸에는 순번 2가 남는다
  assert.equal(decisionOf(r, notYetCafe.name).hide.reason, 'not-open');
  assert.equal(decisionOf(r, '순번 2').hide, null);
  assert.equal(decisionOf(r, '순번 3').hide.reason, 'cafe-cap');
  // 이름에 "작은도서관"이 있어도 사유는 "아직 열지 않은 곳"이다
  assert.equal(decisionOf(r, notYetLib.name).hide.reason, 'not-open');
  assert.deepEqual(summarize(r, { library: [], parks: [], heritage: [] }).hideReasons, {
    'small-library-name': 0, 'small-library-pubdata': 0, 'cafe-cap': 1, 'study-cafe-cap': 0, 'not-open': 2,
  });
});

test('tunePlaces: 아직 열지 않은 곳도 숨김 예외 목록에 있으면 남기지만 점수와 추천은 주지 않고, 데모 시드가 쓰는데 숨으면 경고한다', () => {
  const notYet = place('온수근린공원 (2026년 12월 예정)', 'PARK', { lat: north(37.50, 10) });
  const parks = [{ id: '1', name: '온수도시자연공원', lat: 37.50, lng: 127.005 }];
  const demoFiles = [{ file: '03-activity.sql', sql: "VALUES ('demo7@example.com', '온수근린공원 (2026년 12월 예정)');" }];

  const kept = tune({ places: [notYet], parks, keepNames: [notYet.name] });
  const d = decisionOf(kept, notYet.name);
  assert.equal(d.hide, null);
  assert.equal(d.keptBy.reason, 'not-open');
  assert.equal(d.score, null);
  assert.equal(updateStatement(d), null);
  assert.deepEqual(finalState(d), { active: true, rewardPoint: null, hotType: null });
  assert.deepEqual(kept.notOpen.map((n) => [n.place.name, n.wouldMatch, n.kept]), [[notYet.name, '온수도시자연공원', true]]);
  const keptDemo = demoSeedCheck(kept.decisions, demoFiles);
  assert.deepEqual([keptDemo.hidden.length, keptDemo.kept.map((u) => u.name)], [0, [notYet.name]]);

  // 예외 목록이 없으면 숨고, 데모 시드 확인이 경고한다
  const hidden = tune({ places: [notYet], parks });
  assert.equal(decisionOf(hidden, notYet.name).hide.reason, 'not-open');
  assert.deepEqual(demoSeedCheck(hidden.decisions, demoFiles).hidden.map((u) => u.name), [notYet.name]);
});

test('oneSeedPerItem: 정확히 같은 이름, 이름 길이 차이가 작은 곳, 가까운 곳 순으로 한 곳만 남긴다', () => {
  const item = { id: 'p1', name: '독립공원' };
  const hit = (name, relation, nameGap, distanceM) => ({ place: place(name, 'PARK'), match: { item, relation, nameGap, distanceM } });
  const exactFar = hit('독립공원', 'exact', 0, 400);
  const shortNear = hit('서대문독립공원', 'contains', 3, 137);
  const longNearer = hit('서대문독립공원 사형장', 'contains', 6, 85);
  let r = oneSeedPerItem([longNearer, shortNear, exactFar]);
  assert.deepEqual(r.winners.map((h) => h.place.name), ['독립공원']);
  assert.deepEqual(r.losers.map((h) => h.wonBy), ['독립공원', '독립공원']);
  r = oneSeedPerItem([longNearer, shortNear]);
  assert.deepEqual(r.winners.map((h) => h.place.name), ['서대문독립공원']);
  // 다른 항목끼리는 서로 영향이 없다
  const other = { place: place('올림픽공원', 'PARK'), match: { item: { id: 'p2', name: '올림픽공원' }, relation: 'exact', nameGap: 0, distanceM: 190 } };
  assert.equal(oneSeedPerItem([shortNear, other]).winners.length, 2);
});

test('tunePlaces: 한 장소에 규칙이 겹치면 높은 점수를 주고 추천은 하나라도 있으면 넣는다', () => {
  const p = place('효창공원', 'PARK');
  const parks = [{ id: '1', name: '효창공원', lat: north(p.lat, 99), lng: p.lng }];
  const heritage = [{ id: 'h1', kind: '보물', name: '효창공원', lat: north(p.lat, 22), lng: p.lng, cancelled: false }];
  const d = decisionOf(tune({ places: [p], parks, heritage, heritageExactCategories: ['PARK'] }), '효창공원');
  assert.deepEqual(finalState(d), { active: true, rewardPoint: 400, hotType: CURATED });
  assert.equal(d.score.rule, 'heritage');
});

test('updateStatement, toUpdateSql: kakao_place_id 기준 UPDATE만 만들고 다시 만들어도 같다', () => {
  const lib = place("오'말리 작은도서관", 'LIBRARY', { id: 30 });
  const cafeTop = place('순번 1', 'CAFE', { id: 20 });
  const cafeDrop = place('순번 2', 'CAFE', { id: 10, lat: 37.516 });
  const palace = place('경복궁', 'HERITAGE', { file: 'V900', id: 40, lat: 37.60, hotType: CURATED });
  const sido = place('황학정', 'HERITAGE', { id: 50, lat: 37.62 });
  const park = place('남산공원', 'PARK', { id: 60, lat: 37.64 });
  const study = place('사계스터디카페 중앙대점', 'STUDY_CAFE', { file: 'V902', id: 70 });
  const sample = place('청와대', 'HERITAGE', { file: 'V900', id: 'SAMPLE-009', lat: 37.66 });
  // 시드에서 이미 비활성인 프랜차이즈 카페: 스터디카페 이름이어도 점수 없이 비활성으로만 다시 적는다
  const franchise = place('스타벅스 중앙대점', 'CAFE', { file: 'V902', id: 5, active: false });
  const franchiseSample = place('스타벅스 종로 일대 매장(샘플)', 'CAFE', { file: 'V900', id: 'SAMPLE-032', active: false });
  const notYet = place('국립한국문학관 (2027년 4월 예정)', 'MUSEUM', { id: 80, lat: 37.68 });
  const input = {
    places: [lib, cafeTop, cafeDrop, palace, sido, park, study, sample, franchise, franchiseSample, notYet],
    candidates: [cand(cafeTop, 1), cand(cafeDrop, 2)],
    heritage: [
      { id: 'h1', kind: '사적', name: '경복궁', lat: 37.60, lng: 127.005, cancelled: false },
      { id: 'h2', kind: '시도유형문화유산', name: '황학정', lat: 37.62, lng: 127.005, cancelled: false },
    ],
    parks: [{ id: '1', name: '남산공원', lat: 37.64, lng: 127.005 }],
  };
  const r = tune(input);
  assert.equal(updateStatement(decisionOf(r, "오'말리 작은도서관")), "UPDATE places SET active = FALSE WHERE kakao_place_id = '30'; -- 오'말리 작은도서관");
  assert.equal(updateStatement(decisionOf(r, '경복궁')), "UPDATE places SET reward_point = 500, hot_type = 'CURATED' WHERE kakao_place_id = '40'; -- 경복궁");
  assert.equal(updateStatement(decisionOf(r, '황학정')), "UPDATE places SET reward_point = 400 WHERE kakao_place_id = '50'; -- 황학정");
  assert.equal(updateStatement(decisionOf(r, '남산공원')), "UPDATE places SET reward_point = 200, hot_type = 'CURATED' WHERE kakao_place_id = '60'; -- 남산공원");
  assert.equal(updateStatement(decisionOf(r, '사계스터디카페 중앙대점')), "UPDATE places SET reward_point = 100 WHERE kakao_place_id = '70'; -- 사계스터디카페 중앙대점");
  assert.equal(updateStatement(decisionOf(r, '순번 1')), null);
  assert.equal(updateStatement(decisionOf(r, '청와대')), null);
  assert.equal(updateStatement(decisionOf(r, '스타벅스 중앙대점')), "UPDATE places SET active = FALSE WHERE kakao_place_id = '5'; -- 스타벅스 중앙대점");

  const { sql, statements } = toUpdateSql(r.decisions, { header: ['생성: 테스트', '둘째 줄'] });
  assert.equal(statements, 9);
  const lines = sql.trimEnd().split('\n');
  assert.deepEqual(lines.slice(0, 2), ['-- 생성: 테스트', '-- 둘째 줄']);
  const body = lines.filter((line) => line && !line.startsWith('--'));
  assert.equal(body.length, 9);
  for (const line of body) {
    assert.match(line, /^UPDATE places SET (active = FALSE|reward_point = \d+(, hot_type = 'CURATED')?) WHERE kakao_place_id = '[^']+'; -- .+$/);
  }
  assert.ok(!/\b(DELETE|INSERT|DROP|ALTER)\b/i.test(sql));
  // 묶음 순서: 원래 비활성 재확인(숫자 id 먼저, SAMPLE id는 뒤) -> 숨김(작은도서관, 카페, 아직 열지 않은 곳) -> 점수(500, 400, 200, 100)
  assert.deepEqual(body.map((line) => /kakao_place_id = '([^']+)'/.exec(line)[1]), ['5', 'SAMPLE-032', '30', '10', '80', '40', '50', '60', '70']);
  assert.ok(sql.includes(`-- ${RECONFIRM_TITLE}: 2곳`));
  assert.equal(body.filter((line) => line.includes('active = FALSE')).length, 5);
  assert.ok(sql.includes('-- 아직 열지 않은 곳 숨김(이름의 괄호 안에 "예정"): 1곳'));
  assert.ok(sql.includes("UPDATE places SET active = FALSE WHERE kakao_place_id = '80'; -- 국립한국문학관 (2027년 4월 예정)"));
  assert.ok(sql.includes('-- 카페 숨김(V903, 1km 칸마다 1곳만 남김): 1곳'));
  // 입력 순서가 달라도 같은 SQL이 나온다
  const again = toUpdateSql(tune({ ...input, places: [...input.places].reverse() }).decisions, { header: ['생성: 테스트', '둘째 줄'] });
  assert.equal(again.sql, sql);
});

test('hiddenIdsOfUpdateSql: 갱신 SQL에서 숨긴 장소(active = FALSE)의 kakao_place_id만 읽는다', () => {
  const decisions = [
    { kakaoPlaceId: '11', name: '숨긴 카페', active: true, hide: { reason: 'cafe-cap' }, score: null },
    { kakaoPlaceId: "SAMPLE-0'1", name: '원래 비활성', active: false, hide: null, score: null },
    { kakaoPlaceId: '12', name: '점수만 바뀜', active: true, hide: null, score: { rule: 'park', rewardPoint: 200, curated: true } },
  ];
  // 머리말(주석)에 같은 모양의 글자가 있어도 읽지 않는다
  const { sql, statements } = toUpdateSql(decisions, { header: ["UPDATE places SET active = FALSE WHERE kakao_place_id = '99';"] });
  assert.equal(statements, 3);
  assert.deepEqual(hiddenIdsOfUpdateSql(sql), ["SAMPLE-0'1", '11']);
  // 줄 끝이 CRLF여도 같다(Windows에서 받은 파일)
  assert.deepEqual(hiddenIdsOfUpdateSql(sql.replace(/\n/g, '\r\n')), ["SAMPLE-0'1", '11']);
  assert.deepEqual(hiddenIdsOfUpdateSql(''), []);
});

test('sqlStringLiterals: 문자열 값을 꺼내고 주석 안의 것은 뺀다', () => {
  const sql = [
    "-- 주석의 '경복궁'은 세지 않는다",
    "INSERT INTO seed_visit (email, place_name) VALUES ('demo1@example.com', '어니언 안국(한옥 카페)'), -- [바꿈] '청와대'",
    "  ('demo2@example.com', '오''말리');",
    "SELECT 1 FROM places p WHERE p.name = '카페이마';",
  ].join('\n');
  assert.deepEqual(sqlStringLiterals(sql), [
    { value: 'demo1@example.com', line: 2 },
    { value: '어니언 안국(한옥 카페)', line: 2 },
    { value: 'demo2@example.com', line: 3 },
    { value: "오'말리", line: 3 },
    { value: '카페이마', line: 4 },
  ]);
});

test('demoSeedCheck: 데모 시드가 이름으로 쓰는 장소가 숨으면 경고하고, 예외로 남은 곳과 점수가 바뀌는 곳을 알린다', () => {
  const top = place('순번 1', 'CAFE');
  const hidden = place('반쥴', 'CAFE', { lat: 37.516 });
  const kept = place('카페이마', 'CAFE', { lat: 37.517 });
  const inactive = place('스타벅스 종로 일대 매장(샘플)', 'CAFE', { file: 'V900', active: false });
  const palace = place('경복궁', 'HERITAGE', { file: 'V900', lat: 37.60 });
  const unused = place('안 쓰는 작은도서관', 'LIBRARY');
  const r = tune({
    places: [top, hidden, kept, inactive, palace, unused],
    candidates: [cand(top, 1), cand(hidden, 2), cand(kept, 3)],
    heritage: [{ id: 'h1', kind: '사적', name: '경복궁', lat: 37.60, lng: 127.005, cancelled: false }],
    keepNames: ['카페이마'],
  });
  const demo = demoSeedCheck(r.decisions, [
    { file: 'V940__seed_ranking_users.sql', sql: "VALUES ('demo8@example.com', '반쥴'), ('demo8@example.com', '스타벅스 종로 일대 매장(샘플)');" },
    { file: '03-activity.sql', sql: "VALUES ('demo7@example.com', '카페이마'), ('demo7@example.com', '경복궁'), ('demo8@example.com', '반쥴'); -- '안 쓰는 작은도서관'" },
  ]);
  assert.deepEqual(demo.used.map((u) => u.name), ['경복궁', '반쥴', '스타벅스 종로 일대 매장(샘플)', '카페이마']);
  assert.deepEqual(demo.hidden.map((u) => [u.name, u.files]), [['반쥴', ['03-activity.sql', 'V940__seed_ranking_users.sql']]]);
  assert.deepEqual(demo.kept.map((u) => u.name), ['카페이마']);
  assert.deepEqual(demo.inactive.map((u) => u.name), ['스타벅스 종로 일대 매장(샘플)']);
  assert.deepEqual(demo.rescored.map((u) => u.name), ['경복궁']);
  assert.deepEqual(demo.duplicated, []);
});

test('farExactMatches: 이름이 정확히 같은 시드가 거리 기준 밖에 있는 항목만 알린다', () => {
  const far = place('월드컵공원', 'PARK', { lat: north(37.50, 1186) });
  const near = place('남산공원', 'PARK', { lat: north(37.52, 100) });
  const items = [
    { id: '1', name: '월드컵공원', lat: 37.50, lng: 127.005 },
    { id: '2', name: '남산공원', lat: 37.52, lng: 127.005 },
    { id: '3', name: '서울대공원', lat: 37.54, lng: 127.005 },
  ];
  const r = farExactMatches(items, [far, near], MATCH_METERS.park);
  assert.equal(r.length, 1);
  assert.equal(r[0].name, '월드컵공원');
  assert.ok(Math.abs(r[0].distanceM - 1186) <= 1);
});

test('summarize, toReportMarkdown: 카테고리별 남김·숨김, 점수별 수, 뽈뽈 추천 목록을 센다', () => {
  const top = place('순번 1', 'CAFE');
  const drop = place('순번 2', 'CAFE', { lat: 37.516 });
  const inactive = place('스타벅스 중앙대점', 'CAFE', { file: 'V902', active: false });
  const special = place('어니언 안국(한옥 카페)', 'CAFE', { file: 'V900', rewardPoint: 150, hotType: CURATED });
  const small = place('책마당SH작은도서관', 'LIBRARY');
  const lib = place('정독도서관', 'LIBRARY', { file: 'V900' });
  const palace = place('창경궁', 'HERITAGE', { file: 'V900', lat: 37.60 });
  const park = place('남산공원', 'PARK', { lat: 37.64 });
  const study = place('사계스터디카페 중앙대점', 'STUDY_CAFE', { file: 'V902' });
  const notYet = place('증권박물관 (2028년 4월 예정)', 'MUSEUM', { lat: 37.66 });
  const pubdata = {
    library: [{ id: 'l1', name: '다른도서관', type: '공공도서관', lat: 37.7, lng: 127.1 }],
    parks: [{ id: '1', name: '남산공원', lat: 37.64, lng: 127.005 }, { id: '2', name: '서울대공원', lat: 37.43, lng: 127.02 }, { id: '3', name: '서울로7017', lat: null, lng: null }],
    heritage: [
      { id: 'h1', kind: '사적', name: '창경궁', lat: 37.60, lng: 127.005, cancelled: false },
      { id: 'h2', kind: '사적', name: '서울 한양도성', lat: 37.59, lng: 127.0, cancelled: false },
      { id: 'h3', kind: '보물', name: '해제된 것', lat: 37.59, lng: 127.0, cancelled: true },
    ],
  };
  const r = tune({ places: [top, drop, inactive, special, small, lib, palace, park, study, notYet], candidates: [cand(top, 1), cand(drop, 2)], ...pubdata });
  const s = summarize(r, pubdata);
  assert.deepEqual(s.byCategory.CAFE, { total: 4, inactiveBefore: 1, hidden: 1, remaining: 2 });
  assert.deepEqual(s.byCategory.LIBRARY, { total: 2, inactiveBefore: 0, hidden: 1, remaining: 1 });
  assert.deepEqual(s.byCategory.MUSEUM, { total: 1, inactiveBefore: 0, hidden: 1, remaining: 0 });
  assert.deepEqual(s.totals, { total: 10, inactiveBefore: 1, hidden: 3, remaining: 6 });
  assert.deepEqual(s.inactiveReconfirmed.map((d) => d.name), ['스타벅스 중앙대점']);
  assert.deepEqual(s.hideReasons, { 'small-library-name': 1, 'small-library-pubdata': 0, 'cafe-cap': 1, 'study-cafe-cap': 0, 'not-open': 1 });
  assert.deepEqual(s.points, { 500: 1, 200: 1, 150: 1, 100: 1, default: 2 });
  assert.equal(s.curatedTotal, 3);
  assert.deepEqual(s.curated.existing.map((d) => d.name), ['어니언 안국(한옥 카페)']);
  assert.deepEqual(s.curated.heritage.map((d) => d.name), ['창경궁']);
  assert.deepEqual(s.curated.park.map((d) => d.name), ['남산공원']);
  assert.deepEqual(s.unmatched.parks.unmatched, ['서울대공원']);
  assert.deepEqual(s.unmatched.parks.noCoords, ['서울로7017']);
  assert.equal(s.unmatched.heritage.cancelled, 1);
  assert.deepEqual(s.unmatched.heritage.unmatchedTop, ['서울 한양도성']);
  assert.equal(s.unmatched.library.unmatched, 1);

  const md = toReportMarkdown({ generatedAt: '2026-12-09 02:00', command: 'node scripts/tune-places.mjs', inputs: ['시드'], sqlPath: 'scripts/out/tune-places.sql', statements: 6, keepNames: [] }, r, s);
  assert.ok(md.includes('| 카페(CAFE) | 4 | 1 | 1 | 2 |'));
  assert.ok(md.includes('| 합계 | 10 | 1 | 3 | 6 |'));
  assert.ok(md.includes('- 숨김 사유: 작은도서관(이름) 1, 작은도서관(공공데이터 종류) 0, 카페 1km 칸 상한 1, 스터디카페 3km 칸 상한 0, 아직 열지 않은 곳 1'));
  assert.ok(md.includes('- 아직 열지 않은 곳(이름의 괄호 안에 "예정") 1곳을 숨겼다: 증권박물관 (2028년 4월 예정)(MUSEUM)'));
  assert.ok(!md.includes('숨김 예외 목록에 있어 남긴 곳'));
  assert.ok(md.includes('- 원래 비활성 재확인 1곳: 스타벅스 중앙대점(V902)'));
  assert.ok(md.includes('| 500 | 1 | 국보·사적·사적및명승(뽈뽈 추천) |'));
  assert.ok(md.includes('| 150 | 1 | 시드의 기존 값 그대로 |'));
  assert.ok(md.includes('## 3. 뽈뽈 추천(CURATED) 목록: 3곳'));
  assert.ok(md.includes('데모 시드 파일을 주지 않아 확인하지 않았다'));
});

test('keepNamesOf: 숨김 예외 목록의 모양을 확인한다', () => {
  assert.deepEqual(keepNamesOf({ keep: [{ name: '카페이마', reason: '시연' }, '반쥴'] }), ['카페이마', '반쥴']);
  assert.throws(() => keepNamesOf({ names: [] }), /숨김 예외 목록의 모양이 틀렸습니다/);
  assert.throws(() => keepNamesOf({ keep: [{ reason: '이름 없음' }] }), /1번째에 name이 없습니다/);
});

test('scripts/tune-keep.json: 계획의 숨김 예외 7곳이 들어 있고 모두 시드(V900, V902, V903)에 한 곳씩 있다', () => {
  const keepFile = JSON.parse(readFileSync(new URL('../tune-keep.json', import.meta.url), 'utf8'));
  const names = keepNamesOf(keepFile);
  assert.deepEqual(names, [
    '카페이마', '반쥴', '어니언 안국(한옥 카페)', '차마시는뜰(한옥 찻집)', '블루포트 중앙대학교점', '스노우플라워 중앙대본점', '카공족 중앙대정문점',
  ]);
  for (const entry of keepFile.keep) assert.ok(entry.reason, `${entry.name}의 reason이 있어야 한다`);
  const seed = [
    ['V900', 'V900__seed_places.sql'], ['V902', 'V902__seed_places_dongjak.sql'], ['V903', 'V903__seed_places_seoul.sql'],
  ].flatMap(([file, fileName]) => seedPlacesFromSql(file, readFileSync(new URL(fileName, seedDir), 'utf8')));
  for (const name of names) {
    const found = seed.filter((p) => p.name === name);
    assert.equal(found.length, 1, `${name}은 시드에 한 곳이어야 한다`);
    assert.equal(found[0].active, true, `${name}은 활성이어야 한다`);
  }
});
