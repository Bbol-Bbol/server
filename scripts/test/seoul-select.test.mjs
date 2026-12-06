// 12단계 서울 수집(고르기 모드, 종로 보정, 겹침 빼기) 단위 테스트. 네트워크 없음.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import {
  DEFAULT_CAPS, EXCLUDED_KAKAO_CATEGORY_PARTS, FRANCHISE_BRANDS, GENERIC_CAFE_SEGMENTS, GENERIC_CAFE_SUFFIXES, HERITAGE_ANNEX_SUFFIXES, HERITAGE_MARKER_SUFFIXES, QUERIES, REGIONS,
  NEAR_SEED_METERS, addDecisionIds, baseCellKey, buildFixResult, heritageExcludeReason, removeNearSeed,
  buildSelectPlan, collectSelected, districtOf, estimateSelectCalls, excludedCategoryPart, fixSearchParams, fixSummary,
  franchiseBrand, franchiseInfo, haversineMeters, isInRegion, lastCategorySegment, namesSimilar, normalizeDoc,
  outsideKeysByOutline, parseCaps, parseSeedInserts, pointInPolygon, queryLabel, removeOverlaps, sampleSearchQuery,
  sampleTargets, seedPlaceKeys, seedRowToPlace, selectDefaults, selectPerCell, summarizeSelection, toSql,
} from '../lib/collect-lib.mjs';
import { SEOUL_OUTLINE } from '../lib/seoul-outline.mjs';

const seedDir = new URL('../../src/main/resources/db/seed-local/', import.meta.url);
const V900 = readFileSync(new URL('V900__seed_places.sql', seedDir), 'utf8');
const V902 = readFileSync(new URL('V902__seed_places_dongjak.sql', seedDir), 'utf8');

/** 종로 보정 전 V900의 첫 행(경복궁)과 샘플 행 둘. V900은 12단계에서 보정돼 샘플이 4곳만 남았다. */
const PRE_FIX_V900 = [
  "INSERT INTO places (category_id, name, address, road_address, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, kakao_place_url, hot_type, active) VALUES ((SELECT id FROM place_categories WHERE code = 'HERITAGE'), '경복궁', '서울 종로구 세종로 1-1', '서울 종로구 사직로 161', 37.5796, 126.977, 300, 400, NULL, 'SAMPLE-001', 'https://example.com/sample-place/1', 'CURATED', TRUE);",
  "INSERT INTO places (category_id, name, address, road_address, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, kakao_place_url, hot_type, active) VALUES ((SELECT id FROM place_categories WHERE code = 'PARK'), '청계천 광화문 구간(청계광장)', '서울 종로구 서린동', '서울 종로구 청계천로 1', 37.5691, 126.9784, 300, 400, NULL, 'SAMPLE-012', 'https://example.com/sample-place/12', 'CURATED', TRUE);",
  "INSERT INTO places (category_id, name, address, road_address, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, kakao_place_url, hot_type, active) VALUES ((SELECT id FROM place_categories WHERE code = 'CAFE'), '어니언 안국(한옥 카페)', '서울 종로구 계동 140-26', '서울 종로구 계동길 5', 37.5764, 126.9856, 100, 200, 150, 'SAMPLE-030', 'https://example.com/sample-place/30', 'CURATED', TRUE);",
].join('\n');

/** 카카오 문서 하나(필요한 필드만). */
function doc(id, name, address, { road = '', x = '127.005', y = '37.515', cat = '음식점 > 카페', phone = '', url } = {}) {
  return {
    id: String(id), place_name: name, category_name: cat, phone, address_name: address, road_address_name: road, x, y,
    place_url: url ?? `http://place.map.kakao.com/${id}`,
  };
}

/** 고르기용 후보 하나(normalizeDoc 결과 + 수집 정보). */
function cand(id, category, rank, { name = `장소${id}`, lat = 37.515, lng = 127.005, query, kakaoCategory = null } = {}) {
  const def = QUERIES.find((qq) => qq.category === category);
  const q = query ?? (def ? queryLabel(def) : category);
  return { kakaoPlaceId: String(id), name, category, address: '서울 종로구 어딘가 1', roadAddress: null, phone: null, lat, lng, kakaoPlaceUrl: `https://place.map.kakao.com/${id}`, kakaoCategory, query: q, rank };
}

// ----- 지역 표 -----

test('서울 지역: 표 맨 끝에 있고 접두어, 동작구 제외, 고르기 모드 기본', () => {
  assert.deepEqual(Object.keys(REGIONS), ['jongno', 'dongjak', 'seoul']);
  const { seoul } = REGIONS;
  assert.equal(seoul.label, '서울특별시');
  assert.equal(seoul.prefix, '서울 ');
  assert.deepEqual(seoul.exclude, ['서울 동작구']);
  assert.equal(seoul.select, true);
  // 다른 지역은 exclude와 select가 없다(기존 동작 그대로)
  assert.equal(REGIONS.jongno.exclude, undefined);
  assert.equal(REGIONS.dongjak.exclude, undefined);
  assert.equal(REGIONS.jongno.select, undefined);
});

test('selectDefaults: 모든 지역이 프랜차이즈 카페를 카카오 분류 기준으로 모두 뺀다(대형 프랜차이즈 카페 제외 결정)', () => {
  assert.deepEqual(selectDefaults('seoul'), { franchise: 'exclude', franchiseBasis: 'category' });
  assert.deepEqual(selectDefaults('jongno'), { franchise: 'exclude', franchiseBasis: 'category' });
  assert.deepEqual(selectDefaults('dongjak'), { franchise: 'exclude', franchiseBasis: 'category' });
  assert.throws(() => selectDefaults('busan'), /알 수 없는 지역/);
});

test('서울 사각형은 OpenStreetMap 서울 행정경계 범위에 네 방향 400m 이상 여유가 있다', () => {
  const { minX, minY, maxX, maxY } = REGIONS.seoul.bounds;
  const mPerLat = 111320;
  const mPerLng = 111320 * Math.cos((37.5 * Math.PI) / 180);
  assert.ok((126.7644 - minX) * mPerLng >= 400, '서쪽');
  assert.ok((maxX - 127.1838) * mPerLng >= 400, '동쪽');
  assert.ok((37.4285 - minY) * mPerLat >= 400, '남쪽');
  assert.ok((maxY - 37.7015) * mPerLat >= 400, '북쪽');
});

test('isInRegion(seoul): 서울 주소만 통과하고 경기 주소는 빠진다', () => {
  assert.equal(isInRegion({ address_name: '서울 강남구 역삼동 1', road_address_name: '서울 강남구 테헤란로 1' }, 'seoul'), true);
  assert.equal(isInRegion({ address_name: '서울 종로구 사직동 1' }, 'seoul'), true); // 종로구는 넣는다
  assert.equal(isInRegion({ address_name: '경기 고양시 덕양구 1', road_address_name: '경기 고양시 덕양구 통일로 1' }, 'seoul'), false);
  assert.equal(isInRegion({ address_name: '경기 부천시 1' }, 'seoul'), false);
  // 지번·도로명 중 하나만 서울이어도 통과
  assert.equal(isInRegion({ address_name: '', road_address_name: '서울 마포구 양화로 1' }, 'seoul'), true);
  assert.equal(isInRegion({ address_name: '서울 마포구 서교동 1', road_address_name: '' }, 'seoul'), true);
  assert.equal(isInRegion({}, 'seoul'), false);
});

test('isInRegion(seoul): 지번이나 도로명 중 하나라도 동작구면 뺀다', () => {
  assert.equal(isInRegion({ address_name: '서울 동작구 흑석동 1', road_address_name: '서울 동작구 흑석로 1' }, 'seoul'), false);
  // 지번만 동작구
  assert.equal(isInRegion({ address_name: '서울 동작구 상도동 1', road_address_name: '서울 관악구 어딘가 1' }, 'seoul'), false);
  // 도로명만 동작구
  assert.equal(isInRegion({ address_name: '서울 관악구 봉천동 3', road_address_name: '서울 동작구 상도로 3' }, 'seoul'), false);
  // 동작구 지역 자체는 exclude가 없어 그대로 통과(기존 동작)
  assert.equal(isInRegion({ address_name: '서울 관악구 봉천동 3', road_address_name: '서울 동작구 상도로 3' }, 'dongjak'), true);
});

// ----- normalizeDoc 보강 -----

test('normalizeDoc: 이름이 비었거나 100자를 넘으면 뺀다', () => {
  assert.equal(normalizeDoc(doc(1, '', '서울 종로구 1'), 'CAFE'), null);
  assert.equal(normalizeDoc(doc(1, '   ', '서울 종로구 1'), 'CAFE'), null);
  assert.equal(normalizeDoc({ ...doc(1, 'x', '서울 종로구 1'), place_name: undefined }, 'CAFE'), null);
  assert.equal(normalizeDoc(doc(1, '가'.repeat(101), '서울 종로구 1'), 'CAFE'), null);
  assert.equal(normalizeDoc(doc(1, '가'.repeat(100), '서울 종로구 1'), 'CAFE').name.length, 100);
  assert.equal(normalizeDoc(doc(1, '  앞뒤 공백  ', '서울 종로구 1'), 'CAFE').name, '앞뒤 공백');
});

test('normalizeDoc: 전화번호가 30자를 넘으면 phone만 null', () => {
  assert.equal(normalizeDoc(doc(1, '카페', '서울 종로구 1', { phone: '0'.repeat(31) }), 'CAFE').phone, null);
  assert.equal(normalizeDoc(doc(1, '카페', '서울 종로구 1', { phone: '0'.repeat(30) }), 'CAFE').phone, '0'.repeat(30));
  assert.equal(normalizeDoc(doc(1, '카페', '서울 종로구 1', { phone: '02-000-0000' }), 'CAFE').phone, '02-000-0000');
});

test('normalizeDoc: 지번 주소가 비면 도로명으로 채우고 둘 다 없거나 너무 길면 뺀다', () => {
  const p = normalizeDoc(doc(1, '카페', '', { road: '서울 종로구 사직로 1' }), 'CAFE');
  assert.equal(p.address, '서울 종로구 사직로 1');
  assert.equal(p.roadAddress, '서울 종로구 사직로 1');
  assert.equal(normalizeDoc(doc(1, '카페', '', { road: '' }), 'CAFE'), null);
  assert.equal(normalizeDoc(doc(1, '카페', '서울 '.repeat(90)), 'CAFE'), null); // 270자 > 255
  const longRoad = normalizeDoc(doc(1, '카페', '서울 종로구 1', { road: '서울 '.repeat(90) }), 'CAFE');
  assert.equal(longRoad.roadAddress, null);
  assert.equal(longRoad.address, '서울 종로구 1');
});

test('normalizeDoc: 카카오 category_name을 kakaoCategory로 남기고 SQL에는 넣지 않는다', () => {
  const p = normalizeDoc(doc(7, '스타벅스 광화문점', '서울 종로구 1', { cat: '음식점 > 카페 > 커피전문점 > 스타벅스' }), 'CAFE');
  assert.equal(p.kakaoCategory, '음식점 > 카페 > 커피전문점 > 스타벅스');
  assert.equal(normalizeDoc({ ...doc(8, '카페', '서울 종로구 1'), category_name: undefined }, 'CAFE').kakaoCategory, null);
  assert.doesNotMatch(toSql([p]), /커피전문점/);
});

// ----- 질의 정의 -----

test('QUERIES: 촘촘한 분류는 1km, 드문 분류는 3km 칸이고 카테고리 그룹으로 묶지 않는다', () => {
  const byLabel = Object.fromEntries(QUERIES.map((q) => [queryLabel(q), q.cellDeg]));
  assert.deepEqual(byLabel, {
    CE7: 0.01, 스터디카페: 0.01, 공원: 0.01,
    도서관: 0.03, 영화관: 0.03, 박물관: 0.03, 고궁: 0.03, 유적지: 0.03, 백화점: 0.03, 쇼핑센터: 0.03,
  });
  assert.equal(queryLabel(QUERIES[0]), 'CE7'); // 첫 질의(카페)가 지역 밖 판정용
  assert.ok(QUERIES.slice(1).every((q) => q.type === 'keyword'));
  assert.ok(!QUERIES.some((q) => q.code === 'CT1' || q.code === 'AT4'));
});

// ----- 칸별 고르기 -----

const B = { minX: 127.0, minY: 37.5, maxX: 127.03, maxY: 37.53 };

test('baseCellKey: bounds 남서쪽 꼭짓점 기준 0.01도 칸(열,행)', () => {
  assert.equal(baseCellKey(37.5001, 127.0001, B), '0,0');
  assert.equal(baseCellKey(37.5099, 127.0199, B), '1,0');
  assert.equal(baseCellKey(37.52, 127.01, B), '1,2'); // 경계 위는 다음 칸(부동소수 오차 보정)
  assert.equal(baseCellKey(37.5295, 127.0295, B), '2,2');
});

test('selectPerCell: (1km 칸, 분류)마다 상한까지 정확도 순위가 앞선 것부터 고르고 id 순으로 돌려준다', () => {
  const candidates = [
    cand(50, 'CAFE', 4), cand(40, 'CAFE', 1), cand(30, 'CAFE', 3), cand(20, 'CAFE', 2), // 같은 칸 카페 4곳
    cand(60, 'CAFE', 5, { lat: 37.525, lng: 127.025 }), // 다른 칸 카페는 따로 센다
    cand(70, 'STUDY_CAFE', 2), cand(71, 'STUDY_CAFE', 1), // 스터디카페 상한 1
  ];
  const { places, dropped } = selectPerCell(candidates, DEFAULT_CAPS, { bounds: B });
  assert.deepEqual(places.map((p) => p.kakaoPlaceId), ['20', '30', '40', '60', '71']);
  assert.deepEqual(dropped, { category: 0, heritageName: 0, parkName: 0, franchise: 0, cap: 2 });
});

test('selectPerCell: 순위가 같으면 먼저 선언된 질의, 그다음 id. rank가 없으면 맨 뒤', () => {
  const candidates = [
    cand(9, 'HERITAGE', 1, { query: '유적지' }),
    cand(8, 'HERITAGE', 1, { query: '고궁' }),
    cand(7, 'HERITAGE', undefined, { query: '고궁' }),
  ];
  const { places } = selectPerCell(candidates, { HERITAGE: 1 }, { bounds: B });
  assert.deepEqual(places.map((p) => p.kakaoPlaceId), ['8']);
  const two = selectPerCell(candidates, { HERITAGE: 2 }, { bounds: B });
  assert.deepEqual(two.places.map((p) => p.kakaoPlaceId), ['8', '9']);
});

test('selectPerCell: 어린이공원·소공원은 이름으로 빼고 상한을 차지하지 않는다', () => {
  const candidates = [
    cand(1, 'PARK', 1, { name: '사직어린이공원' }),
    cand(2, 'PARK', 2, { name: '종로소공원' }),
    cand(3, 'PARK', 3, { name: '낙산공원' }),
    cand(4, 'PARK', 4, { name: '삼청공원' }),
    cand(5, 'PARK', 5, { name: '와룡공원' }),
  ];
  const { places, dropped } = selectPerCell(candidates, DEFAULT_CAPS, { bounds: B });
  assert.deepEqual(places.map((p) => p.name), ['낙산공원', '삼청공원']);
  assert.deepEqual(dropped, { category: 0, heritageName: 0, parkName: 2, franchise: 0, cap: 1 });
  // 공원이 아닌 분류는 이름에 '어린이공원'이 있어도 빼지 않는다
  assert.equal(selectPerCell([cand(6, 'LIBRARY', 1, { name: '어린이공원 옆 도서관' })], DEFAULT_CAPS, { bounds: B }).places.length, 1);
});

test('excludedCategoryPart: 카카오 분류 마디에 키즈카페(서울형키즈카페 포함)·무인카페가 들어 있으면 그 말', () => {
  assert.deepEqual(EXCLUDED_KAKAO_CATEGORY_PARTS, ['키즈카페', '무인카페']);
  assert.equal(excludedCategoryPart({ kakaoCategory: '음식점 > 카페 > 테마카페 > 키즈카페' }), '키즈카페');
  assert.equal(excludedCategoryPart({ kakaoCategory: '음식점 > 카페 > 테마카페 > 키즈카페 > 서울형키즈카페' }), '키즈카페');
  assert.equal(excludedCategoryPart({ kakaoCategory: '음식점 > 카페 > 무인카페' }), '무인카페');
  // 작은도서관, 공원시설물, 공원관리운영은 빼지 않는다(12-03 사용자 결정)
  assert.equal(excludedCategoryPart({ kakaoCategory: '문화,예술 > 도서관 > 작은도서관' }), null);
  assert.equal(excludedCategoryPart({ kakaoCategory: '여행 > 공원 > 공원시설물' }), null);
  assert.equal(excludedCategoryPart({ kakaoCategory: '사회,공공기관 > 공원관리운영' }), null);
  assert.equal(excludedCategoryPart({ kakaoCategory: '음식점 > 카페 > 커피전문점' }), null);
  assert.equal(excludedCategoryPart({ kakaoCategory: null }), null);
  assert.equal(excludedCategoryPart({ name: '키즈카페 이름만' }), null); // 이름은 보지 않는다
  assert.equal(excludedCategoryPart({ kakaoCategory: '여행 > 공원 > 공원시설물' }, ['공원시설물']), '공원시설물');
});

test('selectPerCell: 카카오 분류로 뺀 것은 상한을 차지하지 않고 말마다 따로 센다', () => {
  const candidates = [
    cand(1, 'CAFE', 1, { kakaoCategory: '음식점 > 카페 > 테마카페 > 키즈카페' }),
    cand(2, 'CAFE', 2, { kakaoCategory: '음식점 > 카페 > 테마카페 > 키즈카페 > 서울형키즈카페' }),
    cand(3, 'CAFE', 3, { kakaoCategory: '음식점 > 카페 > 무인카페' }),
    cand(4, 'CAFE', 4), cand(5, 'CAFE', 5), cand(6, 'CAFE', 6), cand(7, 'CAFE', 7), // 상한 3
    cand(8, 'LIBRARY', 1, { kakaoCategory: '문화,예술 > 도서관 > 작은도서관' }), // 작은도서관은 남긴다
    cand(9, 'PARK', 1, { name: '낙산공원 화장실', kakaoCategory: '여행 > 공원 > 공원시설물' }), // 공원시설물도 남긴다
  ];
  const r = selectPerCell(candidates, DEFAULT_CAPS, { bounds: B });
  assert.deepEqual(r.places.map((p) => p.kakaoPlaceId), ['4', '5', '6', '8', '9']);
  assert.deepEqual(r.dropped, { category: 3, heritageName: 0, parkName: 0, franchise: 0, cap: 1 });
  assert.deepEqual(r.droppedByCategoryPart, { 키즈카페: 2, 무인카페: 1 });
  // 빈 목록을 주면 분류로 빼지 않는다
  const none = selectPerCell(candidates, DEFAULT_CAPS, { bounds: B, excludedCategoryParts: [] });
  assert.deepEqual(none.places.map((p) => p.kakaoPlaceId), ['1', '2', '3', '8', '9']);
  assert.equal(none.dropped.category, 0);
});

test('heritageExcludeReason: 다른 장소 이름 + 공백으로 시작, 부속 건물 끝말, 표지석 끝말(유적지는 남김)', () => {
  const bases = new Set(['경복궁', '덕수궁', '청계천 광화문 구간', '봉은사']);
  assert.deepEqual(heritageExcludeReason('경복궁 연생전', bases), { rule: 'prefix', match: '경복궁' });
  assert.deepEqual(heritageExcludeReason('덕수궁 즉조당', bases), { rule: 'prefix', match: '덕수궁' });
  assert.deepEqual(heritageExcludeReason('경복궁 서십자각터', bases), { rule: 'prefix', match: '경복궁' }); // 1번이 먼저
  assert.deepEqual(heritageExcludeReason('청계천 광화문 구간 표석', bases), { rule: 'prefix', match: '청계천 광화문 구간' });
  assert.equal(heritageExcludeReason('경복궁', bases), null); // 자기 이름과 같은 것은 남긴다
  assert.equal(heritageExcludeReason('경복궁역사관', bases), null); // 공백 없이 이어지면 다른 장소로 본다
  assert.deepEqual(HERITAGE_ANNEX_SUFFIXES, ['정자각', '비각', '범종각', '영각', '홍살문', '재실']);
  for (const [name, match] of [
    ['정자각', '정자각'], ['헌인릉 정자각', '정자각'], ['태릉 비각', '비각'], ['하마비와 탕평비각', '비각'],
    ['봉은사 영각', '영각'], ['봉은사 범종각', '범종각'], ['선릉 홍살문', '홍살문'], ['태릉 재실', '재실'],
  ]) {
    assert.deepEqual(heritageExcludeReason(name, new Set()), { rule: 'annex', match }, name);
  }
  assert.deepEqual(HERITAGE_MARKER_SUFFIXES, ['터', '현장', '장소']);
  for (const [name, match] of [
    ['목멱산봉수대터', '터'], ['돈의문터', '터'], ['창의궁 터', '터'], ['이한열피격현장', '현장'], ['불교계 법난 현장', '현장'],
    ['강경대 열사 산화장소', '장소'],
  ]) {
    assert.deepEqual(heritageExcludeReason(name, new Set()), { rule: 'marker', match }, name);
  }
  for (const name of ['삼일독립선언유적지', '오간수문지', '양천고성지', '강희맹 살던 곳', '풍납토성', '덕수궁', '황학정']) {
    assert.equal(heritageExcludeReason(name, new Set()), null, name);
  }
});

test('selectPerCell: 유적만 이름 규칙으로 빼고 상한을 차지하지 않아 같은 칸의 다음 후보가 들어온다', () => {
  const candidates = [
    cand(1, 'HERITAGE', 1, { name: '덕수궁' }),
    cand(2, 'HERITAGE', 2, { name: '덕수궁 즉조당' }), // 다른 유적 후보 이름 + 공백
    cand(3, 'HERITAGE', 3, { name: '경복궁 흥복전' }), // 기존 시드 이름 + 공백
    cand(4, 'HERITAGE', 4, { name: '태릉 비각' }),
    cand(5, 'HERITAGE', 5, { name: '돈의문터' }),
    cand(6, 'HERITAGE', 6, { name: '삼일독립선언유적지' }),
    cand(7, 'HERITAGE', 7, { name: '풍납토성' }),
    cand(8, 'HERITAGE', 8, { name: '황학정' }), // 상한 3
    cand(9, 'HERITAGE', 9, { name: '청계천 광화문 구간 표석' }), // 괄호 붙은 기존 이름은 괄호 앞으로 비교
    cand(10, 'MUSEUM', 1, { name: '경복궁 안 박물관' }), // 유적이 아니면 규칙을 적용하지 않는다
    cand(11, 'CAFE', 1, { name: '돈의문터' }),
  ];
  const r = selectPerCell(candidates, DEFAULT_CAPS, { bounds: B, heritageBaseNames: new Set(['경복궁', '청계천 광화문 구간(청계광장)']) });
  assert.deepEqual(r.places.map((p) => p.kakaoPlaceId), ['1', '6', '7', '10', '11']);
  assert.deepEqual(r.dropped, { category: 0, heritageName: 5, parkName: 0, franchise: 0, cap: 1 });
  assert.deepEqual(r.heritageDropped.map((h) => [h.kakaoPlaceId, h.rule, h.match]), [
    ['2', 'prefix', '덕수궁'], ['3', 'prefix', '경복궁'], ['4', 'annex', '비각'], ['5', 'marker', '터'], ['9', 'prefix', '청계천 광화문 구간'],
  ]);
  // 기존 시드 이름을 주지 않으면 그 이름으로는 빼지 않는다(다른 유적 후보 이름과 끝말 규칙만)
  const noSeed = selectPerCell(candidates, { HERITAGE: 10 }, { bounds: B });
  assert.deepEqual(noSeed.heritageDropped.map((h) => h.kakaoPlaceId), ['2', '4', '5']);
});

test('selectPerCell: 같은 id는 한 번만, 상한 표에 없는 분류는 제한 없음, bounds와 방침 검사', () => {
  const { places } = selectPerCell([cand(1, 'CAFE', 1), cand(1, 'CAFE', 2), cand(2, 'ETC', 1), cand(3, 'ETC', 2)], { CAFE: 3 }, { bounds: B });
  assert.deepEqual(places.map((p) => p.kakaoPlaceId), ['1', '2', '3']);
  assert.throws(() => selectPerCell([], DEFAULT_CAPS, {}), /bounds가 필요/);
  assert.throws(() => selectPerCell([], DEFAULT_CAPS, { bounds: B, franchise: 'none' }), /알 수 없는 프랜차이즈 방침/);
  assert.throws(() => selectPerCell([], DEFAULT_CAPS, { bounds: B, franchiseBasis: 'x' }), /알 수 없는 프랜차이즈 기준/);
});

test('parseCaps: 기본 상한에 덮어쓰고 형식이 틀리면 오류', () => {
  assert.deepEqual(parseCaps('CAFE=2, PARK=1'), { ...DEFAULT_CAPS, CAFE: 2, PARK: 1 });
  assert.deepEqual(parseCaps(''), { ...DEFAULT_CAPS });
  assert.throws(() => parseCaps('CAFE:2'), /상한 형식/);
  assert.throws(() => parseCaps('cafe=2'), /상한 형식/);
});

// ----- 프랜차이즈 -----

test('프랜차이즈 카페 기준은 서버와 함께 쓰는 src/main/resources/franchise-cafes.json을 읽는다', () => {
  const shared = JSON.parse(readFileSync(new URL('../../src/main/resources/franchise-cafes.json', import.meta.url), 'utf8'));
  assert.deepEqual(FRANCHISE_BRANDS, shared.brands);
  assert.deepEqual(GENERIC_CAFE_SEGMENTS, shared.genericCafeSegments);
  assert.deepEqual(GENERIC_CAFE_SUFFIXES, shared.genericCafeSuffixes);
  // 목록이 비면 아무것도 거르지 못한다. 브랜드 이름은 겹치지 않고 표기는 하나 이상이다
  assert.ok(FRANCHISE_BRANDS.length >= 30);
  assert.equal(new Set(FRANCHISE_BRANDS.map((b) => b.brand)).size, FRANCHISE_BRANDS.length);
  for (const { brand, aliases } of FRANCHISE_BRANDS) assert.ok(aliases.length >= 1, brand);
});

test('franchiseBrand: 이름 앞부분의 브랜드(표기 변형 포함)', () => {
  assert.equal(franchiseBrand({ name: '스타벅스 광화문점' }), '스타벅스');
  assert.equal(franchiseBrand({ name: '이디야 종로3가점' }), '이디야커피');
  assert.equal(franchiseBrand({ name: '이디야커피 종각점' }), '이디야커피');
  assert.equal(franchiseBrand({ name: '메가커피 안국점' }), '메가MGC커피');
  assert.equal(franchiseBrand({ name: '메가MGC커피 종로점' }), '메가MGC커피');
  assert.equal(franchiseBrand({ name: '폴 바셋 광화문점' }), '폴바셋'); // 공백 무시
  assert.equal(franchiseBrand({ name: '어니언 안국' }), null);
  assert.equal(franchiseBrand({ name: '동네카페 스타벅스아님' }), null); // 앞부분만 본다
});

test('franchiseBrand: 카카오 분류 끝 마디(목록 브랜드, 목록 밖 브랜드 후보)와 일반 하위 분류', () => {
  assert.equal(franchiseBrand({ name: '광화문점', kakaoCategory: '음식점 > 카페 > 커피전문점 > 투썸플레이스' }), '투썸플레이스');
  assert.deepEqual(franchiseInfo({ name: '광화문점', kakaoCategory: '음식점 > 카페 > 커피전문점 > 투썸플레이스' }), { brand: '투썸플레이스', source: 'list' });
  // 목록에 없는 끝 마디는 브랜드 후보(category). basis=list면 null
  const unknown = { name: '블루샥 종로점', kakaoCategory: '음식점 > 카페 > 커피전문점 > 블루샥' };
  assert.equal(franchiseBrand(unknown), '블루샥');
  assert.deepEqual(franchiseInfo(unknown), { brand: '블루샥', source: 'category' });
  assert.equal(franchiseBrand(unknown, 'list'), null);
  // 일반 하위 분류는 브랜드가 아니다
  for (const cat of ['음식점 > 카페', '음식점 > 카페 > 커피전문점', '음식점 > 카페 > 테마카페 > 보드카페', '음식점 > 카페 > 디저트카페',
    '음식점 > 카페 > 전통찻집', '음식점 > 카페 > 생과일전문점', '음식점 > 간식 > 제과,베이커리', '음식점 > 카페 > 테마카페 > 고양이카페']) {
    assert.equal(franchiseBrand({ name: '동네 가게', kakaoCategory: cat }), null, cat);
  }
  assert.equal(franchiseBrand({ name: '동네 가게', kakaoCategory: null }), null);
  assert.equal(lastCategorySegment('음식점 > 카페 > 커피전문점 > 스타벅스'), '스타벅스');
  assert.equal(lastCategorySegment(null), '');
});

test('--franchise 세 방침: keep, cap1(칸마다 1곳, 카페 상한 안), exclude', () => {
  const cafes = [
    cand(1, 'CAFE', 1, { name: '스타벅스 종로점' }),
    cand(2, 'CAFE', 2, { name: '이디야 종로점' }),
    cand(3, 'CAFE', 3, { name: '동네카페 A' }),
    cand(4, 'CAFE', 4, { name: '메가커피 종로점' }),
    cand(5, 'CAFE', 5, { name: '동네카페 B' }),
    cand(6, 'CAFE', 6, { name: '스타벅스 다른칸점', lat: 37.525, lng: 127.025 }), // 다른 칸은 따로 1곳
    cand(7, 'STUDY_CAFE', 1, { name: '스타벅스 스터디' }), // 카페 외 분류는 건드리지 않는다
  ];
  const ids = (r) => r.places.map((p) => p.kakaoPlaceId);
  const keep = selectPerCell(cafes, DEFAULT_CAPS, { bounds: B, franchise: 'keep' });
  assert.deepEqual(ids(keep), ['1', '2', '3', '6', '7']);
  assert.deepEqual(keep.dropped, { category: 0, heritageName: 0, parkName: 0, franchise: 0, cap: 2 });
  const cap1 = selectPerCell(cafes, DEFAULT_CAPS, { bounds: B, franchise: 'cap1' });
  assert.deepEqual(ids(cap1), ['1', '3', '5', '6', '7']);
  assert.deepEqual(cap1.dropped, { category: 0, heritageName: 0, parkName: 0, franchise: 2, cap: 0 });
  const exclude = selectPerCell(cafes, DEFAULT_CAPS, { bounds: B, franchise: 'exclude' });
  assert.deepEqual(ids(exclude), ['3', '5', '7']);
  assert.deepEqual(exclude.dropped, { category: 0, heritageName: 0, parkName: 0, franchise: 4, cap: 0 });
  // 기준: list(기본)는 목록 밖 브랜드 후보를 거르지 않고, category는 거른다
  const withCandidate = [
    cand(11, 'CAFE', 1, { name: '블루샥 종로점', kakaoCategory: '음식점 > 카페 > 커피전문점 > 블루샥' }),
    cand(12, 'CAFE', 2, { name: '동네카페 C' }),
  ];
  assert.deepEqual(ids(selectPerCell(withCandidate, DEFAULT_CAPS, { bounds: B, franchise: 'exclude' })), ['11', '12']);
  assert.deepEqual(ids(selectPerCell(withCandidate, DEFAULT_CAPS, { bounds: B, franchise: 'exclude', franchiseBasis: 'category' })), ['12']);
});

// ----- 기존 시드와 겹침 빼기 -----

test('parseSeedInserts: 따옴표 이스케이프, 문자열 안 쉼표·괄호·--, 주석 속 INSERT, 여러 줄', () => {
  const sql = [
    "-- 주석 INSERT INTO places (name) VALUES ('주석 안');",
    "INSERT INTO places (category_id, name, address, lat, lng, kakao_place_id, active) VALUES ((SELECT id FROM place_categories WHERE code = 'CAFE'), '작은 ''카페'', 2층 (본점)', '서울 종로구 -- 1', 37.5, 127.0, '123', TRUE); -- 끝 주석",
    'INSERT INTO places (category_id, name, address, lat, lng, kakao_place_id, active)',
    "  VALUES ((SELECT id FROM place_categories WHERE code = 'PARK'), '공원; 이름', '서울 중구', -37.1, 1e2, 'SAMPLE-9', FALSE);",
  ].join('\n');
  const rows = parseSeedInserts(sql);
  assert.equal(rows.length, 2);
  assert.equal(rows[0].name, "작은 '카페', 2층 (본점)");
  assert.equal(rows[0].address, '서울 종로구 -- 1');
  assert.equal(rows[0].lat, 37.5);
  assert.equal(rows[0].kakao_place_id, '123');
  assert.equal(rows[0].active, true);
  assert.equal(seedRowToPlace(rows[0]).category, 'CAFE');
  assert.equal(rows[1].name, '공원; 이름');
  assert.equal(rows[1].lng, 100);
  assert.equal(rows[1].active, false);
  assert.throws(() => parseSeedInserts("INSERT INTO places (a, b) VALUES ('x');"), /열 2개와 값 1개/);
  assert.throws(() => parseSeedInserts("INSERT INTO places (a) VALUES ('x'"), /닫히지 않았습니다/);
});

test('parseSeedInserts: toSql 출력을 다시 읽으면 같은 값이 나온다', () => {
  const places = [
    normalizeDoc(doc(101, "작은 '박물관'", '서울 종로구 인사동 5', { road: '서울 종로구 인사동길 5', phone: '02-000-0005' }), 'MUSEUM'),
    normalizeDoc(doc(102, '공원, (괄호)', '서울 종로구 1'), 'PARK'),
  ];
  const rows = parseSeedInserts(toSql(places));
  assert.deepEqual(rows.map((r) => r.name), ["작은 '박물관'", '공원, (괄호)']);
  assert.deepEqual(rows.map((r) => seedRowToPlace(r).category), ['MUSEUM', 'PARK']);
  assert.equal(rows[0].phone, '02-000-0005');
  assert.equal(rows[1].road_address, null);
  assert.equal(rows[1].hot_type, null);
});

test('parseSeedInserts: 실제 V900(33곳, phone 열 없음, 종로 보정 뒤)과 V902(24곳, phone 열 있음)를 읽는다', () => {
  const v900 = parseSeedInserts(V900);
  const v902 = parseSeedInserts(V902);
  assert.equal(v900.length, 33);
  assert.equal(v902.length, 24);
  assert.deepEqual(seedRowToPlace(v900[0]), {
    kakaoPlaceId: '18619553', name: '경복궁', category: 'HERITAGE', address: '서울 종로구 세종로 1-1', roadAddress: '서울 종로구 사직로 161',
    lat: 37.577613288258206, lng: 126.97689786832184,
  });
  assert.equal(v900.filter((r) => String(r.kakao_place_id).startsWith('SAMPLE-')).length, 4);
  assert.ok(v902.every((r) => /^\d+$/.test(r.kakao_place_id)));
  assert.ok(v902.every((r) => r.address.startsWith('서울 동작구')));
  const keys = seedPlaceKeys([...v900, ...v902]);
  assert.equal(keys.ids.size, 57);
  assert.ok(keys.ids.has('SAMPLE-033'));
  assert.ok(keys.ids.has('18619553'));
  assert.ok(keys.ids.has('10797399'));
  assert.ok(keys.names.has('경복궁'));
  assert.ok(keys.names.has('중앙대학교 서울캠퍼스 중앙도서관'));
});

test('removeOverlaps: 기존 시드와 id나 이름이 같은 것만 빼고 새 데이터 안의 같은 이름은 남긴다', () => {
  const keys = seedPlaceKeys([...parseSeedInserts(V900), ...parseSeedInserts(V902)]);
  addDecisionIds(keys, {
    decisions: {
      'SAMPLE-001': { name: '경복궁', action: 'replace', source: 'picked', kakaoPlaceId: '555', kakaoName: '경복궁' },
      'SAMPLE-009': { name: '청와대', action: 'keep' }, // 채택하지 않은 첫 결과 id는 더하지 않는다
    },
  });
  assert.ok(keys.ids.has('555'));
  const places = [
    cand(10797399, 'LIBRARY', 1, { name: '이름이 바뀐 도서관' }), // V902 id
    cand(900001, 'HERITAGE', 1, { name: '경복궁' }), // V900 이름
    cand(555, 'HERITAGE', 1, { name: '경복궁 실제' }), // 종로 보정 id
    cand(900002, 'CAFE', 1, { name: '스타벅스 광화문점' }),
    cand(900003, 'CAFE', 1, { name: '스타벅스 광화문점' }), // 새 데이터 안의 같은 이름은 그대로
  ];
  const r = removeOverlaps(places, keys);
  assert.deepEqual(r.places.map((p) => p.kakaoPlaceId), ['900002', '900003']);
  assert.deepEqual(r.dropped, { id: 2, name: 1 });
  assert.deepEqual(r.removed.map((x) => [x.kakaoPlaceId, x.reason]), [['10797399', 'id'], ['900001', 'name'], ['555', 'id']]);
});

test('removeNearSeed: 기존 시드와 도로명 주소가 같거나 25m 안인 후보를 모든 분류에서 뺀다', () => {
  assert.equal(NEAR_SEED_METERS, 25);
  const seeds = [
    { name: '경복궁', roadAddress: '서울 종로구 사직로 161', lat: 37.5776, lng: 126.9769 },
    { name: '광화문광장', roadAddress: null, lat: 37.5726, lng: 126.9769 }, // 도로명이 없으면 거리만 본다
    // SAMPLE id 시드는 대략 좌표라 위치 기준에서 뺀다(거리·도로명 모두)
    { kakaoPlaceId: 'SAMPLE-031', name: '광화문 동네 카페(샘플)', roadAddress: '서울 종로구 세종대로 1', lat: 37.5700, lng: 126.9900 },
  ];
  const at = (id, category, lat, lng, roadAddress = null) => ({ ...cand(id, category, 1, { lat, lng }), roadAddress });
  const places = [
    at(1, 'PARK', 37.57764, 126.97694, '서울 종로구 사직로 161'), // 경복공원(같은 도로명, 약 5m)
    at(2, 'MUSEUM', 37.5800, 126.9769, '서울 종로구 사직로 161'), // 같은 도로명이면 멀어도(약 270m) 뺀다
    at(3, 'CAFE', 37.5778, 126.9769, '서울 종로구 삼청로 1'), // 경복궁에서 약 22m
    at(4, 'HERITAGE', 37.5728, 126.9769), // 광화문광장에서 약 22m(도로명 없음)
    at(5, 'CAFE', 37.5779, 126.9769, '서울 종로구 세종대로 1'), // 경복궁에서 약 33m: 남긴다(도로명은 SAMPLE 시드와만 같다)
    at(6, 'LIBRARY', 37.5700, 126.9900, null), // SAMPLE 시드와 같은 좌표: 남긴다
  ];
  const r = removeNearSeed(places, seeds);
  assert.deepEqual(r.places.map((p) => p.kakaoPlaceId), ['5', '6']);
  assert.equal(r.dropped, 4);
  assert.deepEqual(r.removed.map((x) => [x.kakaoPlaceId, x.reason, x.seedName]), [
    ['1', 'road', '경복궁'], ['2', 'road', '경복궁'], ['3', 'near', '경복궁'], ['4', 'near', '광화문광장'],
  ]);
  assert.ok(r.removed[0].distanceM <= 10);
  // 거리를 바꿀 수 있고, 좌표가 없는 시드는 무시한다
  assert.deepEqual(removeNearSeed(places, seeds, 100).places.map((p) => p.kakaoPlaceId), ['6']);
  assert.equal(removeNearSeed(places, [{ name: '빈 좌표', roadAddress: null, lat: null, lng: null }]).dropped, 0);
});

test('removeNearSeed: 실제 V900(보정 뒤 좌표)과 V902를 기준으로 쓸 수 있다', () => {
  const seeds = [...parseSeedInserts(V900), ...parseSeedInserts(V902)].map(seedRowToPlace);
  assert.equal(seeds.length, 57);
  const gyeongbok = seeds.find((s) => s.name === '경복궁');
  const alias = { ...cand(17578412, 'PARK', 1, { name: '경복공원', lat: gyeongbok.lat + 0.00003, lng: gyeongbok.lng }), roadAddress: gyeongbok.roadAddress };
  assert.deepEqual(removeNearSeed([alias], seeds).removed.map((x) => [x.name, x.reason, x.seedName]), [['경복공원', 'road', '경복궁']]);
  // 보정하지 않은 SAMPLE 4곳(대략 좌표) 바로 위의 후보는 빼지 않는다(세종로공원, 스타벅스 종로R점, 풍류가 이 때문에 빠졌었다)
  const samples = seeds.filter((s) => s.kakaoPlaceId.startsWith('SAMPLE-'));
  assert.equal(samples.length, 4);
  const onSamples = samples.map((s, i) => ({ ...cand(900 + i, 'CAFE', 1, { name: `${s.name} 옆`, lat: s.lat, lng: s.lng }), roadAddress: s.roadAddress }));
  assert.equal(removeNearSeed(onSamples, seeds).dropped, 0);
});

test('summarizeSelection: 분류별, 구별, 프랜차이즈 분포, 카페 분류 끝 마디', () => {
  const candidates = [
    { ...cand(1, 'CAFE', 1, { name: '스타벅스 A', kakaoCategory: '음식점 > 카페 > 커피전문점 > 스타벅스' }), address: '서울 종로구 a' },
    { ...cand(2, 'CAFE', 2, { name: '블루샥 B', kakaoCategory: '음식점 > 카페 > 커피전문점 > 블루샥' }), address: '서울 중구 b' },
    { ...cand(3, 'CAFE', 3, { name: '동네', kakaoCategory: '음식점 > 카페' }), address: '서울 중구 c' },
    { ...cand(4, 'PARK', 1), address: '서울 중구 d' },
  ];
  const s = summarizeSelection({ candidates, selected: [candidates[0], candidates[2], candidates[3]] });
  assert.equal(s.candidates, 4);
  assert.equal(s.selected, 3);
  assert.deepEqual(s.byCategory, { CAFE: 2, PARK: 1 });
  assert.deepEqual(s.byDistrict, { 중구: 2, 종로구: 1 });
  assert.deepEqual(s.franchise.listBrands, { 스타벅스: 1 });
  assert.deepEqual(s.franchise.categoryCandidates, { 블루샥: 1 });
  assert.deepEqual(s.franchise.selectedBrands, { 스타벅스: 1 });
  assert.deepEqual(s.cafeCategorySegments, { 블루샥: 1, 스타벅스: 1, 카페: 1 });
  assert.equal(districtOf('서울 강남구 역삼동 1'), '강남구');
  assert.equal(districtOf(''), '(없음)');
});

test('toSql: header를 주면 맨 위에 주석을 더하고, 주지 않으면 예전 형식 그대로', () => {
  const plain = toSql([]);
  assert.ok(plain.startsWith('-- 카카오 로컬 API 수집 결과(검토용).'));
  const withHeader = toSql([], { header: ['생성: node scripts/collect-places.mjs --region seoul --sql (2026-12-03)'] });
  assert.ok(withHeader.startsWith('-- 생성: node scripts/collect-places.mjs --region seoul --sql (2026-12-03)\n-- 카카오 로컬 API 수집 결과'));
  assert.equal(withHeader.split('\n').length, plain.split('\n').length + 1);
});

// ----- 수집 계획과 호출 수 -----

const Q3 = [QUERIES[0], QUERIES[1], QUERIES[3]]; // CE7(1km), 스터디카페(1km), 도서관(3km)

test('buildSelectPlan: 3km 칸은 같은 원점의 1km 칸을 덮고 끝 칸은 남은 만큼만 덮는다', () => {
  const plan = buildSelectPlan({ minX: 0, minY: 0, maxX: 0.04, maxY: 0.03 }, Q3);
  assert.deepEqual(plan.map((t) => [t.label, t.cells.length, t.probe]), [['CE7', 12, true], ['스터디카페', 12, false], ['도서관', 2, false]]);
  assert.deepEqual(plan[0].cells[5], { key: '1,1', rect: { minX: 0.01, minY: 0.01, maxX: 0.02, maxY: 0.02 }, baseKeys: ['1,1'] });
  assert.deepEqual(plan[2].cells[0].baseKeys, ['0,0', '1,0', '2,0', '0,1', '1,1', '2,1', '0,2', '1,2', '2,2']);
  assert.deepEqual(plan[2].cells[1].baseKeys, ['3,0', '3,1', '3,2']);
  assert.deepEqual(plan[2].cells[1].rect, { minX: 0.03, minY: 0, maxX: 0.04, maxY: 0.03 });
  assert.throws(() => buildSelectPlan({ minX: 0, minY: 0, maxX: 0.04, maxY: 0.03 }, [QUERIES[3]]), /첫 질의/);
  assert.throws(() => buildSelectPlan({ minX: 0, minY: 0, maxX: 0.04, maxY: 0.03 }, [QUERIES[0], { ...QUERIES[3], cellDeg: 0.025 }]), /정수배/);
});

test('estimateSelectCalls: 손으로 센 호출 수(최대와 지역 밖 건너뛰기 후)', () => {
  // 1km 칸 6 x 3 = 18, 3km 칸 2 x 1 = 2. 동쪽 절반(열 3~5, 9칸)이 지역 밖.
  const plan = buildSelectPlan({ minX: 0, minY: 0, maxX: 0.06, maxY: 0.03 }, Q3);
  const outside = (k) => Number(k.split(',')[0]) >= 3;
  const est = estimateSelectCalls(plan, outside);
  // 카페 18(모든 칸) + 스터디카페 9(서쪽만) + 도서관 1(동쪽 3km 칸은 전부 밖)
  assert.equal(est.maxCalls, 18 + 18 + 2);
  assert.equal(est.expectedCalls, 18 + 9 + 1);
  assert.deepEqual(est.perQuery.map((q) => q.expectedCalls), [18, 9, 1]);
  assert.equal(est.baseCells, 18);
  assert.equal(est.outsideBaseCells, 9);
  // 지역 밖이 없으면 예상 = 최대
  assert.equal(estimateSelectCalls(plan).expectedCalls, 38);
});

test('pointInPolygon과 outsideKeysByOutline: 칸 중심이 다각형 밖인 칸을 센다', () => {
  const square = [[0, 0], [1, 0], [1, 1], [0, 1]];
  assert.equal(pointInPolygon([0.5, 0.5], square), true);
  assert.equal(pointInPolygon([1.5, 0.5], square), false);
  const plan = buildSelectPlan({ minX: 0, minY: 0, maxX: 0.06, maxY: 0.03 }, Q3);
  const west = [[-1, -1], [0.03, -1], [0.03, 1], [-1, 1]]; // 경도 0.03 서쪽만
  const out = outsideKeysByOutline(plan, west);
  assert.equal(out.size, 9);
  assert.ok(out.has('3,0') && out.has('5,2') && !out.has('2,2'));
});

test('서울 경계 다각형(대략값): 서울 안과 밖의 알려진 지점, 서울 dry-run 예상 호출 수는 목표 범위', () => {
  const inside = [[126.978, 37.5665], [127.0276, 37.4979], [127.0613, 37.6551], [126.9245, 37.5572], [127.1001, 37.5133]]; // 시청, 강남역, 노원역, 홍대입구역, 잠실역
  const outside = [[126.766, 37.5035], [127.129, 37.4321], [126.832, 37.658], [126.9876, 37.4292]]; // 부천시청, 성남 모란, 고양 일산, 과천
  assert.ok(inside.every((p) => pointInPolygon(p, SEOUL_OUTLINE)));
  assert.ok(outside.every((p) => !pointInPolygon(p, SEOUL_OUTLINE)));
  const plan = buildSelectPlan(REGIONS.seoul.bounds);
  assert.equal(plan[0].cells.length, 43 * 29);
  assert.equal(plan[3].cells.length, 15 * 10);
  const outsideKeys = outsideKeysByOutline(plan, SEOUL_OUTLINE);
  const est = estimateSelectCalls(plan, (k) => outsideKeys.has(k));
  assert.ok(est.expectedCalls >= 3000 && est.expectedCalls <= 3500, `예상 ${est.expectedCalls}회`);
});

// ----- 수집 루프(가짜 카카오 검색) -----

const SMALL = { minX: 127.0, minY: 37.5, maxX: 127.02, maxY: 37.52 }; // 1km 칸 2 x 2, 3km 칸 1개

/** (질의 이름@칸 남서 꼭짓점) -> 응답. 표에 없으면 빈 결과. 호출 기록을 남긴다. */
function fakeSearch(table, { failAt } = {}) {
  const calls = [];
  const fn = async (query, rect) => {
    const key = `${queryLabel(query)}@${rect.minX},${rect.minY}`;
    if (failAt !== undefined && calls.length === failAt) throw new Error('가짜 네트워크 오류');
    calls.push(key);
    return table[key] ?? { documents: [], meta: { total_count: 0, is_end: true } };
  };
  return { fn, calls };
}

const MORE = { total_count: 999, is_end: false }; // 더 있다고 해도 첫 쪽만 부른다
const TABLE = {
  // 칸 0,0: 카페가 있는데 모두 경기 -> 지역 밖
  'CE7@127,37.5': { documents: [doc(1, '경기카페1', '경기 부천시 1'), doc(2, '경기카페2', '경기 부천시 2')], meta: MORE },
  // 칸 1,0: 결과 0개(산) -> 건너뛰지 않음
  // 칸 0,1: 서울 카페와 경기 카페 -> 지역 안
  'CE7@127,37.51': { documents: [doc(10, '서울카페', '서울 강서구 1', { y: '37.515', x: '127.005' }), doc(11, '경기카페', '경기 김포시 1')], meta: MORE },
  // 칸 1,1: 동작구 주소만 -> exclude 뒤 0개라 지역 밖
  'CE7@127.01,37.51': { documents: [doc(12, '동작카페', '서울 동작구 흑석동 1', { road: '서울 동작구 흑석로 1' })], meta: MORE },
  '스터디카페@127,37.51': {
    documents: [
      doc(10, '서울카페', '서울 강서구 1', { cat: '교육,학문 > 독서실,스터디카페 > 스터디카페' }), // 카페 질의가 먼저라 CAFE로 남는다
      doc(20, '서울스터디', '서울 강서구 2', { cat: '교육,학문 > 독서실,스터디카페 > 스터디카페' }),
      doc(21, '스터디 옆 학원', '서울 강서구 3', { cat: '교육,학문 > 학원' }), // accept에 걸려 빠진다
    ],
    meta: MORE,
  },
  '도서관@127,37.5': { documents: [doc(30, '서울도서관', '서울 강서구 4', { cat: '교육,학문 > 도서관 > 공공도서관' })], meta: MORE },
};

test('collectSelected: 첫 쪽만 부르고, 지역 밖 칸(카페는 있는데 서울 주소 없음, 동작구만)의 나머지 질의를 건너뛴다', async () => {
  const { fn, calls } = fakeSearch(TABLE);
  let checkpoints = 0;
  const r = await collectSelected({ regionName: 'seoul', bounds: SMALL, queries: Q3, search: fn, checkpoint: () => checkpoints++ });
  assert.deepEqual(calls, [
    'CE7@127,37.5', 'CE7@127.01,37.5', 'CE7@127,37.51', 'CE7@127.01,37.51', // 카페는 모든 칸
    '스터디카페@127.01,37.5', '스터디카페@127,37.51', // 결과 0개 칸과 서울 칸만
    '도서관@127,37.5', // 3km 칸은 덮는 1km 칸 중 지역 안이 있어 부른다
  ]);
  assert.equal(checkpoints, 3); // 질의가 끝날 때마다
  assert.deepEqual(r.places.map((p) => [p.kakaoPlaceId, p.category, p.query, p.rank]), [
    ['10', 'CAFE', 'CE7', 1], ['20', 'STUDY_CAFE', '스터디카페', 2], ['30', 'LIBRARY', '도서관', 1],
  ]);
  assert.equal(r.places[0].cell, '127,37.51,127.01,37.52');
  assert.equal(r.places[0].kakaoCategory, '음식점 > 카페');
  assert.deepEqual(r.stats, {
    mode: 'select', calls: 7, callsByQuery: { CE7: 4, 스터디카페: 2, 도서관: 1 }, baseCells: 4, outsideBaseCells: 2, skippedQueryCells: 2, candidates: 3,
  });
  assert.deepEqual(r.state.outside.sort(), ['0,0', '1,1']);
  assert.equal(r.state.done.length, 7);
});

test('collectSelected: 1km 칸이 모두 지역 밖이면 3km 칸 질의도 건너뛴다', async () => {
  const table = {
    'CE7@127,37.5': { documents: [doc(1, 'a', '경기 부천시 1')] },
    'CE7@127.01,37.5': { documents: [doc(2, 'b', '경기 부천시 2')] },
    'CE7@127,37.51': { documents: [doc(3, 'c', '경기 김포시 1')] },
    'CE7@127.01,37.51': { documents: [doc(4, 'd', '서울 동작구 상도동 1')] },
  };
  const { fn, calls } = fakeSearch(table);
  const r = await collectSelected({ regionName: 'seoul', bounds: SMALL, queries: Q3, search: fn });
  assert.equal(calls.length, 4);
  assert.equal(r.places.length, 0);
  assert.equal(r.stats.skippedQueryCells, 4 + 1);
});

test('collectSelected: 끊긴 뒤 저장된 상태로 이어 받으면 끝난 질의·칸은 다시 부르지 않는다', async () => {
  let saved = null;
  const checkpoint = (s) => { saved = JSON.parse(JSON.stringify(s)); };
  const first = fakeSearch(TABLE, { failAt: 2 });
  await assert.rejects(
    collectSelected({ regionName: 'seoul', bounds: SMALL, queries: Q3, search: first.fn, checkpoint, checkpointEvery: 1 }),
    /가짜 네트워크 오류/,
  );
  assert.deepEqual(saved.done, ['CE7|0,0', 'CE7|1,0']);
  assert.deepEqual(saved.outside, ['0,0']);
  assert.equal(saved.stats.calls, 2);
  const second = fakeSearch(TABLE);
  const r = await collectSelected({ regionName: 'seoul', bounds: SMALL, queries: Q3, search: second.fn, state: saved, checkpoint });
  assert.deepEqual(second.calls, ['CE7@127,37.51', 'CE7@127.01,37.51', '스터디카페@127.01,37.5', '스터디카페@127,37.51', '도서관@127,37.5']);
  assert.equal(r.stats.calls, 7);
  assert.deepEqual(r.places.map((p) => p.kakaoPlaceId), ['10', '20', '30']);
  // 모두 끝난 상태로 다시 돌리면 호출 없음
  const third = fakeSearch(TABLE);
  const again = await collectSelected({ regionName: 'seoul', bounds: SMALL, queries: Q3, search: third.fn, state: saved });
  assert.equal(third.calls.length, 0);
  assert.equal(again.places.length, 3);
});

test('collectSelected: 같은 장소가 여러 질의에 걸리면 이어 받기 순서와 상관없이 먼저 선언된 질의가 이긴다', async () => {
  // 스터디카페 질의가 먼저 저장된 상태(카페 칸 0,1이 남아 있음)에서 이어 받는다
  const state = {
    version: 1, region: 'seoul', bounds: SMALL, stats: { calls: 0, callsByQuery: {} }, outside: [],
    done: ['CE7|0,0', 'CE7|1,0', 'CE7|1,1', '스터디카페|0,0', '스터디카페|1,0', '스터디카페|1,1'],
    places: [cand(10, 'STUDY_CAFE', 3)],
  };
  const { fn } = fakeSearch({ 'CE7@127,37.51': { documents: [doc(10, '서울카페', '서울 강서구 1')] } });
  const r = await collectSelected({ regionName: 'seoul', bounds: SMALL, queries: Q3, search: fn, state });
  assert.deepEqual(r.places.map((p) => [p.kakaoPlaceId, p.category, p.rank]), [['10', 'CAFE', 1]]);
});

// ----- 종로 보정 -----

test('haversineMeters: 위도 1도와 짧은 거리', () => {
  assert.ok(Math.abs(haversineMeters(37, 127, 38, 127) - 111195) < 1);
  assert.equal(haversineMeters(37.5796, 126.977, 37.5796, 126.977), 0);
  const d = haversineMeters(37.5796, 126.977, 37.5796, 126.978); // 경도 0.001도
  assert.ok(Math.abs(d - 88.1) < 0.5, String(d));
});

test('sampleTargets: 샘플 행만 대상이고 검색어는 이름에서 괄호 부분을 뺀다', () => {
  const targets = sampleTargets(parseSeedInserts(PRE_FIX_V900));
  assert.equal(targets.length, 3);
  assert.deepEqual(targets[0], {
    no: 1, sampleId: 'SAMPLE-001', name: '경복궁', category: 'HERITAGE', query: '경복궁',
    old: { address: '서울 종로구 세종로 1-1', roadAddress: '서울 종로구 사직로 161', lat: 37.5796, lng: 126.977 },
  });
  assert.equal(targets[1].query, '청계천 광화문 구간');
  assert.equal(targets[2].query, '어니언 안국');
  assert.deepEqual(fixSearchParams(targets[0]), { query: '경복궁', x: '126.977', y: '37.5796', radius: '500' });
  // 보정 뒤 실제 V900에는 그대로 둔 샘플 4곳만 남는다
  const left = sampleTargets(parseSeedInserts(V900));
  assert.deepEqual(left.map((t) => [t.no, t.sampleId, t.query]), [
    [1, 'SAMPLE-009', '청와대'], [2, 'SAMPLE-027', '윤동주문학관'], [3, 'SAMPLE-032', '스타벅스 종로 일대 매장'], [4, 'SAMPLE-033', '광화문 동네 카페'],
  ]);
  assert.equal(sampleSearchQuery('(샘플)'), '(샘플)');
  // 샘플이 아닌 행(이미 실제 id)은 대상이 아니다
  assert.equal(sampleTargets(parseSeedInserts(V902)).length, 0);
});

test('buildFixResult: ok, far, none과 이름 다름, 종로구 밖 표시', () => {
  const t = sampleTargets(parseSeedInserts(PRE_FIX_V900))[0]; // 경복궁 37.5796, 126.977(보정 전 좌표)
  const near = doc(18619541, '경복궁', '서울 종로구 세종로 1-91', { road: '서울 종로구 사직로 161', x: '126.977', y: '37.5786' });
  const ok = buildFixResult(t, [near, doc(2, '경복궁 주차장', '서울 종로구 세종로 1', { x: '126.976', y: '37.578' })]);
  assert.equal(ok.status, 'ok');
  assert.deepEqual(ok.flags, []);
  assert.equal(ok.picked.kakaoPlaceId, '18619541');
  assert.equal(ok.picked.kakaoPlaceUrl, 'https://place.map.kakao.com/18619541');
  assert.equal(ok.distanceM, 111);
  assert.equal(ok.alternatives.length, 1);
  assert.equal(ok.sampleId, 'SAMPLE-001');
  assert.equal(ok.old.lat, 37.5796);

  const far = buildFixResult(t, [doc(3, '경복궁역', '서울 종로구 적선동 1', { x: '126.977', y: '37.5756' })]); // 약 445m
  assert.equal(far.status, 'far');
  assert.deepEqual(far.flags, []); // '경복궁역'은 '경복궁'을 품어 이름이 비슷하다고 본다

  const other = buildFixResult(t, [doc(4, '서울역사박물관', '서울 중구 정동 1', { x: '126.977', y: '37.5797' })]);
  assert.equal(other.status, 'ok');
  assert.deepEqual(other.flags, ['name-mismatch', 'not-jongno']);

  const none = buildFixResult(t, []);
  assert.equal(none.status, 'none');
  assert.equal(none.picked, null);
  assert.equal(none.distanceM, null);

  assert.deepEqual(fixSummary([ok, far, other, none]), { ok: 2, far: 1, none: 1, nameMismatch: 1, notJongno: 1 });
  assert.equal(namesSimilar('마로니에공원(대학로)', '마로니에 공원'), true);
  assert.equal(namesSimilar('어니언 안국(한옥 카페)', '어니언 안국'), true);
  assert.equal(namesSimilar('청와대', '경복궁'), false);
});
