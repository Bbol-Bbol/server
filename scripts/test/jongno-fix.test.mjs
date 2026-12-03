// 12단계 종로 보정 반영(--apply-fix) 단위 테스트. 네트워크 없음.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import {
  FIX_COLUMNS, FIX_HEADER_PREFIX, addDecisionIds, applyFixToSeed, changedSeedColumns, fixDecisionList, fixHeaderLines,
  fixValues, parseSeedInserts, parseSeedInsertsWithSpans, replaceFixHeader, resolveFixDecisions, seedPlaceKeys, sqlLiteral,
} from '../lib/collect-lib.mjs';

const seedDir = new URL('../../src/main/resources/db/seed-local/', import.meta.url);
const V900 = readFileSync(new URL('V900__seed_places.sql', seedDir), 'utf8');
const DECISIONS = JSON.parse(readFileSync(new URL('../jongno-fix-decisions.json', import.meta.url), 'utf8'));

/** V900 형식의 INSERT 한 줄. */
function seedRow({ cat, name, address, road, lat, lng, radius = 100, notify = 200, reward = 'NULL', id, hot = 'NULL' }) {
  const roadSql = road == null ? 'NULL' : `'${road}'`;
  const hotSql = hot === 'NULL' ? 'NULL' : `'${hot}'`;
  return 'INSERT INTO places (category_id, name, address, road_address, lat, lng, radius_m, notify_radius_m, reward_point, ' +
    'kakao_place_id, kakao_place_url, hot_type, active) VALUES (' +
    `(SELECT id FROM place_categories WHERE code = '${cat}'), '${name.replace(/'/g, "''")}', '${address}', ${roadSql}, ${lat}, ${lng}, ` +
    `${radius}, ${notify}, ${reward}, '${id}', 'https://example.com/sample-place/${id.slice(7)}', ${hotSql}, TRUE);`;
}

/** 보정 전 V900을 줄인 시드(CRLF, 머리 주석 포함). */
const MINI = [
  '-- LOCAL 전용 샘플 장소 시드(db/seed-local, V900+).',
  '-- 주의(A2): 좌표와 주소는 공개 지식 기반의 대략값이다.',
  "-- 샘플 표시: kakao_place_id는 'SAMPLE-NNN', kakao_place_url은 example.com 가짜 값이다.",
  '-- 반경: 기본 100/200, 궁과 큰 공원 300/400(A2+).',
  seedRow({ cat: 'HERITAGE', name: '경복궁', address: '서울 종로구 세종로 1-1', road: '서울 종로구 사직로 161', lat: 37.5796, lng: 126.977, radius: 300, notify: 400, id: 'SAMPLE-001', hot: 'CURATED' }),
  seedRow({ cat: 'HERITAGE', name: '청와대', address: '서울 종로구 세종로 1', road: '서울 종로구 효자로', lat: 37.5866, lng: 126.9748, radius: 300, notify: 400, id: 'SAMPLE-009' }),
  seedRow({ cat: 'PARK', name: '청계천 광화문 구간(청계광장)', address: '서울 종로구 서린동', road: '서울 종로구 청계천로 1', lat: 37.5691, lng: 126.9784, radius: 300, notify: 400, id: 'SAMPLE-012', hot: 'CURATED' }),
  seedRow({ cat: 'CAFE', name: "차마시는뜰(한옥 찻집)", address: '서울 종로구 계동', road: '서울 종로구 계동길 인근', lat: 37.5818, lng: 126.9855, reward: 150, id: 'SAMPLE-031' }),
  seedRow({ cat: 'CAFE', name: '광화문 동네 카페(샘플)', address: '서울 종로구 세종로', road: '서울 종로구 세종대로 인근', lat: 37.5733, lng: 126.976, id: 'SAMPLE-033' }),
  '',
].join('\r\n');

const MINI_DECISIONS = {
  collectedDate: '2026-12-03',
  decisions: {
    'SAMPLE-031': { name: '차마시는뜰(한옥 찻집)', action: 'replace', source: 'alternatives', kakaoPlaceId: '2047830907', kakaoName: '차마시는뜰 차뜰', note: 'far, 2번째' },
    'SAMPLE-001': { name: '경복궁', action: 'replace', source: 'picked', kakaoPlaceId: '18619553', kakaoName: '경복궁', note: 'ok' },
    'SAMPLE-009': { name: '청와대', action: 'keep', note: 'far' },
    'SAMPLE-012': { name: '청계천 광화문 구간(청계광장)', action: 'replace', source: 'places-seoul', kakaoPlaceId: '11512319', kakaoName: '청계광장', note: 'none' },
  },
};

/** jongno-fix.json 형식(필요한 필드만). */
const FIX_RESULTS = [
  {
    sampleId: 'SAMPLE-001', name: '경복궁', status: 'ok',
    picked: { name: '경복궁', kakaoPlaceId: '18619553', kakaoPlaceUrl: 'https://place.map.kakao.com/18619553', address: '서울 종로구 세종로 1-1', roadAddress: '서울 종로구 사직로 161', lat: 37.577613288258206, lng: 126.97689786832184 },
    alternatives: [{ name: '경복궁 주차장', kakaoPlaceId: '17577343', address: '서울 종로구 세종로 1-57', roadAddress: null, lat: 37.58, lng: 126.975 }],
  },
  {
    sampleId: 'SAMPLE-009', name: '청와대', status: 'far',
    picked: { name: '청와대 사랑채', kakaoPlaceId: '8167380', address: '서울 종로구 효자동 150', roadAddress: '서울 종로구 효자로13길 45', lat: 37.5827, lng: 126.9732 },
    alternatives: [],
  },
  { sampleId: 'SAMPLE-012', name: '청계천 광화문 구간(청계광장)', status: 'none', picked: null, alternatives: [] },
  {
    sampleId: 'SAMPLE-031', name: '차마시는뜰(한옥 찻집)', status: 'far',
    picked: { name: '해온', kakaoPlaceId: '8082652', address: '서울 종로구 화동 45', roadAddress: '서울 종로구 삼청로4길 6', lat: 37.5819, lng: 126.9818 },
    alternatives: [{ name: '차마시는뜰 차뜰', kakaoPlaceId: '2047830907', kakaoPlaceUrl: 'http://place.map.kakao.com/2047830907', address: '서울 종로구 삼청동 35-169', roadAddress: null, lat: 37.5843, lng: 126.9848 }],
  },
];

const SEOUL_PLACES = [
  { kakaoPlaceId: '11512319', name: '청계광장', address: '서울 중구 태평로1가 1', roadAddress: null, lat: 37.569074693516065, lng: 126.97759212096156, kakaoPlaceUrl: 'https://place.map.kakao.com/11512319' },
];

test('parseSeedInsertsWithSpans: 값마다 원문 구간(앞뒤 공백 제외)을 돌려주고 주석이 있어도 위치가 맞다', () => {
  const sql = "-- 주석 INSERT INTO places (a) VALUES ('x');\nINSERT INTO places (name, lat, note) VALUES ( 'a''b, (c)' , 37.5 , NULL );\n";
  const [r] = parseSeedInsertsWithSpans(sql);
  assert.deepEqual(r.row, { name: "a'b, (c)", lat: 37.5, note: null });
  assert.equal(sql.slice(...r.spans.name), "'a''b, (c)'");
  assert.equal(sql.slice(...r.spans.lat), '37.5');
  assert.equal(sql.slice(...r.spans.note), 'NULL');
  assert.deepEqual(parseSeedInserts(sql), [r.row]);
});

test('sqlLiteral: NULL, 숫자 그대로, 문자열은 작은따옴표 이스케이프', () => {
  assert.equal(sqlLiteral(null), 'NULL');
  assert.equal(sqlLiteral(undefined), 'NULL');
  assert.equal(sqlLiteral(37.577613288258206), '37.577613288258206');
  assert.equal(sqlLiteral("어니언's"), "'어니언''s'");
  assert.throws(() => sqlLiteral(Number.NaN), /숫자가 아닙니다/);
});

test('fixDecisionList: SAMPLE 번호 순으로 돌려주고 형식이 틀리면 오류', () => {
  assert.deepEqual(fixDecisionList(MINI_DECISIONS).map((d) => d.sampleId), ['SAMPLE-001', 'SAMPLE-009', 'SAMPLE-012', 'SAMPLE-031']);
  const bad = (decisions) => () => fixDecisionList({ decisions });
  assert.throws(() => fixDecisionList({}), /decisions 객체가 없습니다/);
  assert.throws(bad({ 'SAMPLE-X': { name: 'a', action: 'keep' } }), /SAMPLE-NNN/);
  assert.throws(bad({ 'SAMPLE-001': { action: 'keep' } }), /name/);
  assert.throws(bad({ 'SAMPLE-001': { name: 'a', action: 'drop' } }), /action/);
  assert.throws(bad({ 'SAMPLE-001': { name: 'a', action: 'replace', source: 'web', kakaoPlaceId: '1', kakaoName: 'a' } }), /source/);
  assert.throws(bad({ 'SAMPLE-001': { name: 'a', action: 'replace', source: 'picked' } }), /kakaoPlaceId와 kakaoName/);
  assert.throws(bad({ 'SAMPLE-001': { name: 'a', action: 'keep' }, 'SAMPLE-002': { name: 'a', action: 'keep' } }), /이름이 겹칩니다/);
  assert.throws(bad({
    'SAMPLE-001': { name: 'a', action: 'replace', source: 'picked', kakaoPlaceId: '1', kakaoName: 'x' },
    'SAMPLE-002': { name: 'b', action: 'replace', source: 'picked', kakaoPlaceId: '1', kakaoName: 'x' },
  }), /카카오 id가 다른 결정과 겹칩니다/);
});

test('addDecisionIds: 반영하기로 한(replace) 카카오 id만 겹침 키에 더한다', () => {
  const keys = addDecisionIds({ ids: new Set(), names: new Set() }, MINI_DECISIONS);
  assert.deepEqual([...keys.ids].sort(), ['11512319', '18619553', '2047830907']);
  assert.equal(keys.ids.has('8167380'), false); // 청와대 사랑채(채택 안 함)
  assert.equal(keys.ids.has('8082652'), false); // 해온(채택 안 함)
});

test('resolveFixDecisions: picked, alternatives, places-seoul에서 값을 찾고 URL은 https, 도로명 없으면 null', () => {
  const r = resolveFixDecisions(MINI_DECISIONS, FIX_RESULTS, SEOUL_PLACES);
  assert.deepEqual(r.map((d) => [d.sampleId, d.action, d.values?.kakao_place_id ?? null]), [
    ['SAMPLE-001', 'replace', '18619553'], ['SAMPLE-009', 'keep', null], ['SAMPLE-012', 'replace', '11512319'], ['SAMPLE-031', 'replace', '2047830907'],
  ]);
  assert.deepEqual(Object.keys(r[0].values), [...FIX_COLUMNS]);
  assert.deepEqual(r[3].values, {
    address: '서울 종로구 삼청동 35-169', road_address: null, lat: 37.5843, lng: 126.9848,
    kakao_place_id: '2047830907', kakao_place_url: 'https://place.map.kakao.com/2047830907',
  });
  assert.equal(r[2].values.address, '서울 중구 태평로1가 1');
});

test('resolveFixDecisions: 못 찾거나 이름이 결정과 다르면 오류', () => {
  const one = (d) => ({ decisions: { [d.sampleId]: d } });
  assert.throws(() => resolveFixDecisions(MINI_DECISIONS, FIX_RESULTS, null), /places-seoul.json\)가 필요/);
  assert.throws(() => resolveFixDecisions(one({ sampleId: 'SAMPLE-002', name: '창덕궁', action: 'replace', source: 'picked', kakaoPlaceId: '1', kakaoName: '창덕궁' }), FIX_RESULTS),
    /보정 결과\(jongno-fix.json\)에 이 샘플이 없습니다/);
  // 첫 결과 id가 결정과 다르면(보정을 다시 받아 결과가 바뀐 경우) 멈춘다
  assert.throws(() => resolveFixDecisions(one({ sampleId: 'SAMPLE-001', name: '경복궁', action: 'replace', source: 'picked', kakaoPlaceId: '17577343', kakaoName: '경복궁 주차장' }), FIX_RESULTS),
    /picked에서 카카오 id 17577343를 찾지 못했습니다/);
  assert.throws(() => resolveFixDecisions(one({ sampleId: 'SAMPLE-001', name: '경복궁', action: 'replace', source: 'picked', kakaoPlaceId: '18619553', kakaoName: '경복궁 근정전' }), FIX_RESULTS),
    /카카오 이름\(경복궁 근정전\)과 찾은 장소 이름\(경복궁\)이 다릅니다/);
});

test('fixValues: 지번 주소가 비면 도로명으로 채우고, 값이 틀리면 오류', () => {
  assert.equal(fixValues({ kakaoPlaceId: '1', address: '', roadAddress: '서울 종로구 길 1', lat: 1, lng: 2 }).address, '서울 종로구 길 1');
  assert.equal(fixValues({ kakaoPlaceId: '1', address: '서울 a', lat: 1, lng: 2 }).kakao_place_url, 'https://place.map.kakao.com/1');
  assert.throws(() => fixValues({ kakaoPlaceId: '1', address: '', roadAddress: null, lat: 1, lng: 2 }), /주소가 없거나/);
  assert.throws(() => fixValues({ kakaoPlaceId: '1', address: '서울 a', lat: 'x', lng: 2 }), /좌표가 숫자가 아닙니다/);
  assert.throws(() => fixValues({ kakaoPlaceId: '1'.repeat(31), address: '서울 a', lat: 1, lng: 2 }), /30자를 넘습니다/);
});

test('applyFixToSeed: 바꾸기로 한 행의 6개 열만 바꾸고 이름·반경·포인트·추천·순서는 그대로, 다시 돌려도 같다', () => {
  const resolved = resolveFixDecisions(MINI_DECISIONS, FIX_RESULTS, SEOUL_PLACES);
  const r = applyFixToSeed(MINI, resolved);
  const before = parseSeedInserts(MINI);
  const after = parseSeedInserts(r.sql);
  assert.deepEqual(after.map((x) => x.name), before.map((x) => x.name));
  assert.deepEqual(changedSeedColumns(before, after).map((c) => [c.name, c.columns.sort()]), [
    ['경복궁', ['kakao_place_id', 'kakao_place_url', 'lat', 'lng']], // 지번·도로명 주소는 같은 값이라 그대로
    ['청와대', []],
    ['청계천 광화문 구간(청계광장)', [...FIX_COLUMNS].sort()],
    ['차마시는뜰(한옥 찻집)', [...FIX_COLUMNS].sort()],
    ['광화문 동네 카페(샘플)', []],
  ]);
  assert.equal(after[0].lat, 37.577613288258206);
  assert.equal(after[0].hot_type, 'CURATED');
  assert.equal(after[0].radius_m, 300);
  assert.equal(after[2].road_address, null);
  assert.equal(after[3].reward_point, 150);
  assert.equal(after[3].kakao_place_url, 'https://place.map.kakao.com/2047830907');
  assert.ok(r.sql.includes('\r\n') && !/[^\r]\n/.test(r.sql)); // CRLF 그대로
  assert.deepEqual(r.changed.map((c) => [c.sampleId, c.source, c.alreadyApplied]), [
    ['SAMPLE-001', 'picked', false], ['SAMPLE-012', 'places-seoul', false], ['SAMPLE-031', 'alternatives', false],
  ]);
  assert.equal(r.changed[0].movedM, 221);
  assert.deepEqual(r.kept, [{ sampleId: 'SAMPLE-009', name: '청와대' }]);
  assert.deepEqual(r.undecided, [{ sampleId: 'SAMPLE-033', name: '광화문 동네 카페(샘플)' }]);
  // 반영한 결과에 다시 돌려도 같다(행은 이름으로 찾는다)
  const again = applyFixToSeed(r.sql, resolved);
  assert.equal(again.sql, r.sql);
  assert.ok(again.changed.every((c) => c.alreadyApplied && c.movedM === 0));
});

test('applyFixToSeed: 이름이 없거나 두 번 나오면, 행의 id가 예상과 다르면, keep 행이 이미 바뀌었으면 오류', () => {
  const resolved = resolveFixDecisions(MINI_DECISIONS, FIX_RESULTS, SEOUL_PLACES);
  assert.throws(() => applyFixToSeed(MINI.replace("'경복궁'", "'경복궁 본궁'"), resolved), /이름이 '경복궁'인 행이 0개/);
  const twice = MINI + seedRow({ cat: 'HERITAGE', name: '경복궁', address: '서울 a', road: null, lat: 37.5, lng: 126.9, id: 'SAMPLE-099' });
  assert.throws(() => applyFixToSeed(twice, resolved), /이름이 '경복궁'인 행이 2개/);
  assert.throws(() => applyFixToSeed(MINI.replace("'SAMPLE-001'", "'777'"), resolved), /SAMPLE-001도 18619553도 아닙니다/);
  assert.throws(() => applyFixToSeed(MINI.replace("'SAMPLE-009'", "'8167380'"), resolved), /그대로 두기로 했는데/);
  // 반영할 id가 다른 행에 이미 있으면 유일 제약 때문에 멈춘다
  assert.throws(() => applyFixToSeed(MINI.replace("'SAMPLE-033'", "'18619553'"), resolved), /kakao_place_id가 겹칩니다: 18619553/);
});

test('fixHeaderLines와 replaceFixHeader: 보정 전 설명 줄을 보정 줄로 바꾸고 다시 돌려도 같다', () => {
  const resolved = resolveFixDecisions(MINI_DECISIONS, FIX_RESULTS, SEOUL_PLACES);
  const r = applyFixToSeed(MINI, resolved);
  const lines = fixHeaderLines({
    collectedDate: '2026-12-03', command: 'node scripts/collect-places.mjs --apply-fix', decisionsPath: 'scripts/jongno-fix-decisions.json',
    changed: r.changed, kept: [...r.kept, ...r.undecided],
  });
  assert.ok(lines.every((l) => l.startsWith(FIX_HEADER_PREFIX)));
  assert.match(lines[0], /5곳 중 3곳은 2026-12-03 카카오 로컬 API 값으로/);
  assert.match(lines[1], /node scripts\/collect-places\.mjs --apply-fix/);
  assert.match(lines[3], /안 함\(2곳\): 청와대, 광화문 동네 카페\(샘플\)\./);
  const out = replaceFixHeader(r.sql, lines);
  const head = out.split('\r\n').slice(0, 6);
  assert.equal(head[0], '-- LOCAL 전용 샘플 장소 시드(db/seed-local, V900+).');
  assert.deepEqual(head.slice(1, 5), lines);
  assert.equal(head[5], '-- 반경: 기본 100/200, 궁과 큰 공원 300/400(A2+).');
  assert.ok(!out.includes('-- 주의(A2):') && !out.includes('-- 샘플 표시:'));
  assert.equal(replaceFixHeader(out, lines), out);
  assert.deepEqual(parseSeedInserts(out), parseSeedInserts(r.sql));
});

// ----- 커밋된 결정 파일과 V900 -----

test('결정 파일(2026-12-03 승인): 33곳 중 바꿈 29(첫 결과 27, 2번째 결과 1, 서울 수집 1), 그대로 4', () => {
  const list = fixDecisionList(DECISIONS);
  assert.equal(list.length, 33);
  const count = (f) => list.filter(f).length;
  assert.equal(count((d) => d.action === 'replace'), 29);
  assert.equal(count((d) => d.source === 'picked'), 27);
  assert.deepEqual(list.filter((d) => d.source === 'alternatives').map((d) => [d.sampleId, d.kakaoName]), [['SAMPLE-031', '차마시는뜰 차뜰']]);
  assert.deepEqual(list.filter((d) => d.source === 'places-seoul').map((d) => [d.sampleId, d.kakaoPlaceId, d.kakaoName]), [['SAMPLE-012', '11512319', '청계광장']]);
  assert.deepEqual(list.filter((d) => d.action === 'keep').map((d) => d.name), ['청와대', '윤동주문학관', '스타벅스 종로 일대 매장(샘플)', '광화문 동네 카페(샘플)']);
  assert.ok(list.every((d) => typeof d.note === 'string' && d.note.length > 0));
  assert.equal(DECISIONS.collectedDate, '2026-12-03');
});

test('결정 파일과 V900: 결정마다 V900에 같은 이름의 행이 하나 있고 V900의 모든 행에 결정이 있다', () => {
  const rows = parseSeedInserts(V900);
  const list = fixDecisionList(DECISIONS);
  assert.equal(rows.length, 33);
  for (const d of list) assert.equal(rows.filter((r) => r.name === d.name).length, 1, d.name);
  assert.deepEqual(new Set(rows.map((r) => r.name)), new Set(list.map((d) => d.name)));
  // 채택한 카카오 id는 서울 --sql의 겹침 빼기에 들어간다
  const keys = addDecisionIds(seedPlaceKeys(rows), DECISIONS);
  assert.ok(keys.ids.has('11512319') && keys.ids.has('2047830907') && keys.ids.has('18619553'));
});
