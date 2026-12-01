import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import {
  DEFAULT_REGION, REGIONS, accepts, buildGrid, collectPlaces, defaultFileNames, getRegion, isInRegion, normalizeDoc,
  rectParam, splitCell, toHttps, toSql,
} from '../lib/collect-lib.mjs';

const pairs = JSON.parse(readFileSync(new URL('../fixtures/kakao-sample.json', import.meta.url), 'utf8'));

test('buildGrid는 경계를 빈틈없이 덮는다', () => {
  const b = { minX: 0, minY: 0, maxX: 0.025, maxY: 0.01 };
  const cells = buildGrid(b, 0.01);
  assert.equal(cells.length, 3);
  assert.equal(cells[0].minX, 0);
  assert.equal(cells.at(-1).maxX, 0.025);
  assert.ok(cells.every((c) => c.maxY === 0.01));
});

test('지역 표: 기본은 종로구이고 종로구의 접두어와 사각형은 정해 둔 값이다', () => {
  assert.equal(DEFAULT_REGION, 'jongno');
  assert.deepEqual(REGIONS.jongno, {
    label: '서울 종로구',
    prefix: '서울 종로구',
    bounds: { minX: 126.944, minY: 37.56, maxX: 127.03, maxY: 37.64 },
  });
});

test('지역 표의 모든 지역은 이름, 접두어, 사각형 형식이 맞다', () => {
  for (const [name, region] of Object.entries(REGIONS)) {
    assert.match(name, /^[a-z][a-z0-9-]*$/); // 출력 파일 이름에 들어간다
    assert.ok(region.label.length > 0 && region.prefix.length > 0, name);
    const { minX, minY, maxX, maxY } = region.bounds;
    // 경도(x)와 위도(y)를 바꿔 적으면 여기서 걸린다(한국 범위)
    assert.ok(124 < minX && minX < maxX && maxX < 132, `${name} 경도`);
    assert.ok(33 < minY && minY < maxY && maxY < 39, `${name} 위도`);
  }
});

test('지역마다 셀 수는 양수이고 모든 셀이 경계 안에 있다', () => {
  for (const [name, { bounds }] of Object.entries(REGIONS)) {
    const cells = buildGrid(bounds, 0.01);
    assert.ok(cells.length > 10, name);
    assert.ok(cells.every((c) => c.minX >= bounds.minX && c.maxX <= bounds.maxX), name);
    assert.ok(cells.every((c) => c.minY >= bounds.minY && c.maxY <= bounds.maxY), name);
    assert.ok(cells.every((c) => c.minX < c.maxX && c.minY < c.maxY), name);
    // 셀을 모두 합치면 사각형의 네 변에 닿는다
    assert.equal(Math.min(...cells.map((c) => c.minX)), bounds.minX, name);
    assert.equal(Math.max(...cells.map((c) => c.maxX)), bounds.maxX, name);
    assert.equal(Math.min(...cells.map((c) => c.minY)), bounds.minY, name);
    assert.equal(Math.max(...cells.map((c) => c.maxY)), bounds.maxY, name);
  }
  // 초기 셀 수가 질의 하나의 최소 호출 수다(종로구 9 x 8, 동작구 10 x 6).
  assert.equal(buildGrid(REGIONS.jongno.bounds, 0.01).length, 72);
  assert.equal(buildGrid(REGIONS.dongjak.bounds, 0.01).length, 60);
});

test('종로구 사각형은 종로구 전체를 덮는다', () => {
  const { bounds } = REGIONS.jongno;
  const inside = ([lng, lat]) => bounds.minX < lng && lng < bounds.maxX && bounds.minY < lat && lat < bounds.maxY;
  // 종로구 행정경계의 남서쪽 끝과 북동쪽 끝(OpenStreetMap 행정경계, 소수 넷째 자리).
  assert.ok(inside([126.9489, 37.5658]));
  assert.ok(inside([127.0234, 37.6324]));
  // 처음 사각형(경도 126.955~127.02)이 놓쳤던 종로구 서쪽 끝과 동쪽 끝(대략 좌표):
  // 구기동 서쪽(진흥로), 홍지동 상명대 부근, 무악동 서쪽 끝(통일로), 숭인동 동쪽 끝(종로)
  const missed = [[126.9535, 37.6075], [126.953, 37.602], [126.9545, 37.5785], [127.022, 37.575]];
  assert.ok(missed.every(([lng]) => lng < 126.955 || lng > 127.02));
  assert.ok(missed.every(inside));
});

test('동작구 사각형은 동작구 전체를 덮는다', () => {
  const { bounds } = REGIONS.dongjak;
  const inside = ([lng, lat]) => bounds.minX < lng && lng < bounds.maxX && bounds.minY < lat && lat < bounds.maxY;
  // 동작구 행정경계의 남서쪽 끝과 북동쪽 끝(OpenStreetMap 기준, 소수 넷째 자리).
  assert.ok(inside([126.9031, 37.4754]));
  assert.ok(inside([126.9852, 37.5197]));
  // 동마다 한 곳씩(대략 좌표): 노량진역, 상도역, 중앙대 서울캠퍼스(흑석동), 사당역, 대방역, 보라매공원(신대방동)
  const spots = [[126.942, 37.514], [126.948, 37.503], [126.957, 37.505], [126.982, 37.477], [126.926, 37.513], [126.92, 37.493]];
  assert.ok(spots.every(inside));
});

test('getRegion: 모르는 지역은 지원 지역 목록을 담은 오류로 알린다', () => {
  assert.equal(getRegion('jongno'), REGIONS.jongno);
  assert.equal(getRegion('dongjak'), REGIONS.dongjak);
  assert.throws(() => getRegion('nowhere'), {
    message: `알 수 없는 지역: nowhere (지원 지역: ${Object.keys(REGIONS).join(', ')})`,
  });
  assert.throws(() => getRegion('nowhere'), /지원 지역: jongno, dongjak/);
  // 객체의 기본 속성 이름이나 빠뜨린 값도 표에 없는 지역이다
  assert.throws(() => getRegion('toString'), /알 수 없는 지역: toString/);
  assert.throws(() => getRegion(undefined), /알 수 없는 지역/);
});

test('splitCell은 4등분하고 합집합이 원래 셀이다', () => {
  const parts = splitCell({ minX: 0, minY: 0, maxX: 2, maxY: 2 });
  assert.equal(parts.length, 4);
  assert.deepEqual(parts[0], { minX: 0, minY: 0, maxX: 1, maxY: 1 });
  assert.deepEqual(parts[3], { minX: 1, minY: 1, maxX: 2, maxY: 2 });
});

test('rectParam은 경도,위도 순서', () => {
  assert.equal(rectParam({ minX: 126.9, minY: 37.5, maxX: 127, maxY: 37.6 }), '126.9,37.5,127,37.6');
});

test('toHttps와 isInRegion', () => {
  assert.equal(toHttps('http://place.map.kakao.com/1'), 'https://place.map.kakao.com/1');
  assert.equal(toHttps('https://x'), 'https://x');
  assert.equal(isInRegion({ address_name: '서울 종로구 사직동 1' }, 'jongno'), true);
  assert.equal(isInRegion({ address_name: '서울 중구 명동', road_address_name: '서울 종로구 어딘가' }, 'jongno'), true);
  assert.equal(isInRegion({ address_name: '서울 중구 명동' }, 'jongno'), false);
});

test('isInRegion은 고른 지역의 주소 접두어로 거른다', () => {
  const jongnoDoc = { address_name: '서울 종로구 사직동 1', road_address_name: '서울 종로구 사직로 1' };
  const dongjakDoc = { address_name: '서울 동작구 흑석동 1', road_address_name: '서울 동작구 흑석로 1' };
  assert.equal(isInRegion(dongjakDoc, 'dongjak'), true);
  assert.equal(isInRegion(dongjakDoc, 'jongno'), false);
  assert.equal(isInRegion(jongnoDoc, 'dongjak'), false);
  // 지번 주소와 도로명 주소 중 하나만 맞아도 채택한다
  assert.equal(isInRegion({ address_name: '서울 관악구 봉천동 1', road_address_name: '서울 동작구 상도로 1' }, 'dongjak'), true);
  assert.equal(isInRegion({ address_name: '서울 동작구 상도동 1', road_address_name: '서울 관악구 어딘가' }, 'dongjak'), true);
  assert.equal(isInRegion({ address_name: '서울 관악구 봉천동 1' }, 'dongjak'), false);
  assert.equal(isInRegion({}, 'dongjak'), false);
  assert.throws(() => isInRegion(dongjakDoc, 'nowhere'), /알 수 없는 지역: nowhere/);
});

test('accepts는 category_name 힌트로 잡음을 거른다', () => {
  const q = { accept: ['공원'] };
  assert.equal(accepts(q, { category_name: '여행 > 공원' }), true);
  assert.equal(accepts(q, { category_name: '가정,생활 > 편의점' }), false);
  assert.equal(accepts({ accept: [] }, { category_name: '무엇이든' }), true);
});

test('normalizeDoc은 좌표 숫자 변환, https, 빈 값 null', () => {
  const p = normalizeDoc(pairs[1].doc, 'PARK');
  assert.equal(p.kakaoPlaceId, '1002');
  assert.equal(p.lat, 37.57);
  assert.equal(p.lng, 126.98);
  assert.equal(p.phone, null);
  assert.equal(p.roadAddress, null);
  assert.equal(p.kakaoPlaceUrl, 'https://place.map.kakao.com/1002');
  assert.equal(normalizeDoc({ id: '1', x: 'abc', y: '37' }, 'CAFE'), null);
});

test('collectPlaces: 종로구만, 잡음 제외, id 중복 제거(먼저 나온 것 우선)', () => {
  const places = collectPlaces(pairs, 'jongno');
  assert.deepEqual(places.map((p) => p.kakaoPlaceId), ['1001', '1002', '1005']);
  assert.equal(places[0].name, '테스트카페');
  assert.equal(places[0].category, 'CAFE');
});

test('collectPlaces: 동작구를 고르면 동작구만 남고 도로명 주소만 맞아도 채택한다', () => {
  const places = collectPlaces(pairs, 'dongjak');
  assert.deepEqual(places.map((p) => p.kakaoPlaceId), ['2001', '2002', '2003', '2006']);
  assert.deepEqual(places.map((p) => p.category), ['CAFE', 'PARK', 'CAFE', 'LIBRARY']);
  assert.equal(places[0].name, '테스트카페(흑석)');
  assert.equal(places[2].address, '서울 관악구 봉천동 3');
  assert.equal(places[2].roadAddress, '서울 동작구 상도로 3');
});

test('collectPlaces: 지역끼리 결과가 섞이지 않고, 모르는 지역이나 빠뜨린 지역은 오류', () => {
  const jongnoIds = new Set(collectPlaces(pairs, 'jongno').map((p) => p.kakaoPlaceId));
  assert.ok(collectPlaces(pairs, 'dongjak').every((p) => !jongnoIds.has(p.kakaoPlaceId)));
  assert.throws(() => collectPlaces(pairs, 'nowhere'), /알 수 없는 지역: nowhere \(지원 지역: jongno, dongjak/);
  assert.throws(() => collectPlaces([], 'nowhere'), /알 수 없는 지역: nowhere/);
  assert.throws(() => collectPlaces(pairs), /알 수 없는 지역/);
});

test('defaultFileNames: 지역마다 기본 출력 파일 이름이 다르다', () => {
  assert.deepEqual(defaultFileNames('jongno'), { json: 'places-jongno.json', sql: 'places-jongno.sql' });
  assert.deepEqual(defaultFileNames('dongjak'), { json: 'places-dongjak.json', sql: 'places-dongjak.sql' });
  assert.throws(() => defaultFileNames('nowhere'), /알 수 없는 지역: nowhere/);
});

test('toSql: 따옴표 이스케이프, NULL, 카테고리 서브쿼리', () => {
  const sql = toSql(collectPlaces(pairs, 'jongno'));
  assert.match(sql, /작은 ''박물관''/);
  assert.match(sql, /SELECT id FROM place_categories WHERE code = 'MUSEUM'/);
  assert.match(sql, /'1002'.*NULL, TRUE\);/);
  assert.equal(sql.split('\n').filter((l) => l.startsWith('INSERT')).length, 3);
});

test('toSql: 동작구 결과도 같은 형식으로 바꾼다', () => {
  const sql = toSql(collectPlaces(pairs, 'dongjak'));
  assert.equal(sql.split('\n').filter((l) => l.startsWith('INSERT')).length, 4);
  assert.match(sql, /'서울 관악구 봉천동 3', '서울 동작구 상도로 3'/);
  assert.match(sql, /SELECT id FROM place_categories WHERE code = 'LIBRARY'/);
});
