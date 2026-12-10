// 17단계 기간 한정 행사 장소 고르기(collect-events.mjs) 단위 테스트. 네트워크 없음.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  EVENT_ID_PREFIX, EXCLUDE_REASONS, KIND_REASONS, MAX_IMAGE_URL_LENGTH, MAX_PAGE_URL_LENGTH, NEAR_PLACE_METERS, SAME_SPOT_METERS, cultcodeOf, cutText,
  dateOf, daysBetween, dropSameSpot, eventAddress, eventName, eventPhone, kindOf, nearExistingPlaces, normalizeEvent, selectEvents, summarizeEvents,
  toDeploySql, toReportMarkdown, toSeedSql,
} from '../lib/events-lib.mjs';

const PAGE = 'https://culture.seoul.go.kr/culture/culture/cultureEvent/view.do?cultcode=';
const IMG = 'https://culture.seoul.go.kr/cmmn/file/getImage.do?atchFileId=abc&thumb=Y';

/** 원본 한 줄. 기본은 12-10~12-20 무료 전시(종로). */
function row(code, over = {}) {
  return {
    TITLE: `전시 ${code}`,
    CODENAME: '전시/미술',
    PLACE: '갤러리',
    GUNAME: '종로구',
    LAT: '37.5718',
    LOT: '126.9872',
    STRTDATE: '2026-12-10 00:00:00',
    END_DATE: '2026-12-20 00:00:00',
    IS_FREE: '무료',
    MAIN_IMG: IMG,
    HMPG_ADDR: `${PAGE}${code}&menuNo=200010`,
    INQUIRY: 'null',
    ...over,
  };
}

const WINDOW = { today: '2026-12-09', windowEnd: '2026-12-31' };

/**
 * 줄마다 경도를 0.001도(약 88m)씩 옮긴다(첫 줄은 그대로). row()의 기본 좌표가 모두 같아서,
 * 같은 자리 규칙(SAME_SPOT_METERS)을 보지 않는 테스트는 이것으로 자리를 떼어 놓는다.
 */
function spread(rows) {
  return rows.map((r, i) => (i === 0 ? r : { ...r, LOT: (126.9872 + i * 0.001).toFixed(4) }));
}

/** 기본 좌표(37.5718, 126.9872)에서 북쪽으로 meters만큼 옮긴 위도 글자. 위도 1도는 약 111,195m다. */
function northLat(meters) {
  return (37.5718 + meters / 111195).toFixed(7);
}

function select(rows, options = {}) {
  return selectEvents(rows, { ...WINDOW, ...options });
}

test('cultcodeOf: 행사 상세 주소에서 행사 번호를 읽는다', () => {
  assert.equal(cultcodeOf(`${PAGE}160464&menuNo=200010`), '160464');
  assert.equal(cultcodeOf('https://example.com/view.do?menuNo=1&cultcode=77'), '77');
  assert.equal(cultcodeOf('https://example.com/view.do?menuNo=1'), null);
  assert.equal(cultcodeOf('https://example.com/view.do?xcultcode=5'), null);
  assert.equal(cultcodeOf(null), null);
});

test('dateOf: 날짜만 읽고, 모양이 다르거나 없는 날짜는 null', () => {
  assert.equal(dateOf('2026-12-27 00:00:00'), '2026-12-27');
  assert.equal(dateOf('2026-12-27 00:00:00.0'), '2026-12-27');
  assert.equal(dateOf('2026-12-27'), '2026-12-27');
  assert.equal(dateOf('2026-12-27T09:00:00'), '2026-12-27');
  assert.equal(dateOf('2026-02-30 00:00:00'), null);
  assert.equal(dateOf('2026-12-271'), null);
  assert.equal(dateOf('20261227'), null);
  assert.equal(dateOf('null'), null);
  assert.equal(dateOf(undefined), null);
});

test('daysBetween: 시작일과 종료일을 모두 센다', () => {
  assert.equal(daysBetween('2026-12-19', '2026-12-19'), 1);
  assert.equal(daysBetween('2026-12-01', '2026-12-31'), 31);
  assert.equal(daysBetween('2026-12-09', '2027-01-08'), 31);
  assert.equal(daysBetween('2026-12-09', '2027-01-09'), 32);
});

test('cutText: 길이를 넘으면 자르고 서로게이트 쌍의 중간에서 끊지 않는다', () => {
  assert.equal(cutText('가나다', 5), '가나다');
  assert.equal(cutText('가나다라마바', 5), '가나다라마');
  assert.equal(cutText('가나 다라', 3), '가나');
  assert.equal(cutText('가나😀다', 3), '가나');
  assert.equal(cutText('가나😀다', 4), '가나😀');
});

test('eventName: 100자 이하면 공백만 고치고, 넘으면 앞의 [주최] 꼬리표를 빼고, 그래도 넘으면 100자로 자른다', () => {
  assert.equal(eventName(' [서울시]  2026   서울라이트 광화문 '), '[서울시] 2026 서울라이트 광화문');
  const long = '가'.repeat(98);
  assert.equal(eventName(`[주최] ${long}`), long); // 꼬리표를 빼면 98자
  const tooLong = '나'.repeat(130);
  assert.equal(eventName(`[주최] ${tooLong}`), '나'.repeat(100));
  assert.equal(eventName(`${'다'.repeat(60)} [부제] ${'라'.repeat(60)}`).length, 100); // 가운데 꼬리표는 건드리지 않는다
  assert.equal(eventName(null), '');
});

test('eventAddress: 주소가 들어 있으면 그대로, 아니면 "서울 <자치구>"를 붙인다', () => {
  assert.equal(eventAddress('광화문광장 북측', '종로구'), '서울 종로구 광화문광장 북측');
  assert.equal(eventAddress('서울광장', '중구'), '서울 중구 서울광장');
  assert.equal(eventAddress('동작구청 신청사 4층 대강당', '동작구'), '서울 동작구 동작구청 신청사 4층 대강당');
  assert.equal(eventAddress('서울 보신각 일대', '종로구'), '서울 종로구 보신각 일대');
  assert.equal(eventAddress('서울시 종로구 율곡로 6, 트윈트리타워', '종로구'), '서울시 종로구 율곡로 6, 트윈트리타워');
  assert.equal(eventAddress('미림아트갤러리(서울 종로구 인사동길 11-1, 3F)', '종로구'), '미림아트갤러리(서울 종로구 인사동길 11-1, 3F)');
  assert.equal(eventAddress('서울특별시 중구 세종대로 110', '종로구'), '서울특별시 중구 세종대로 110'); // 자치구 칸과 달라도 장소 글자를 믿는다
  assert.equal(eventAddress('서울 보신각 일대', null), '서울 보신각 일대');
  assert.equal(eventAddress('어딘가', null), '서울 어딘가');
  assert.equal(eventAddress(null, '중구'), '서울 중구');
  assert.equal(eventAddress(null, null), '서울');
  assert.equal(eventAddress('가'.repeat(300), '중구').length, 255);
});

test('eventPhone: 전화번호 하나일 때만 쓴다', () => {
  assert.equal(eventPhone('02-6324-1400'), '02-6324-1400');
  assert.equal(eventPhone('070-1234-5678'), '070-1234-5678');
  assert.equal(eventPhone('02-6324-1400, 02-1111-2222'), null);
  assert.equal(eventPhone('문화과 02-6324-1400'), null);
  assert.equal(eventPhone('null'), null);
  assert.equal(eventPhone(undefined), null);
});

test('normalizeEvent: 글자 "null"은 null, 좌표가 뒤집혀 와도 바로잡고, 군더더기가 붙으면 앞의 숫자만 읽는다', () => {
  const e = normalizeEvent(row('160464', { MAIN_IMG: 'null', INQUIRY: '02-6324-1400' }));
  assert.deepEqual(e, {
    cultcode: '160464',
    title: '전시 160464',
    codename: '전시/미술',
    venue: '갤러리',
    gu: '종로구',
    lat: 37.5718,
    lng: 126.9872,
    coordFixed: false,
    from: '2026-12-10',
    until: '2026-12-20',
    free: '무료',
    imageUrl: null,
    pageUrl: `${PAGE}160464&menuNo=200010`,
    phone: '02-6324-1400',
  });
  // 정식 API는 LAT과 LOT이 뒤집혀 올 수 있다
  const swapped = normalizeEvent(row('1', { LAT: '126.9872', LOT: '37.5718' }));
  assert.deepEqual([swapped.lat, swapped.lng, swapped.coordFixed], [37.5718, 126.9872, false]);
  const dirty = normalizeEvent(row('2', { LAT: '37.5718961547884~2' }));
  assert.deepEqual([dirty.lat, dirty.lng, dirty.coordFixed], [37.5718961547884, 126.9872, true]);
  const none = normalizeEvent(row('3', { LAT: 'null', LOT: '' }));
  assert.deepEqual([none.lat, none.lng, none.coordFixed], [null, null, false]);
  // http 주소는 https로 바꾼다
  assert.equal(normalizeEvent(row('4', { MAIN_IMG: 'http://culture.seoul.go.kr/a.jpg' })).imageUrl, 'https://culture.seoul.go.kr/a.jpg');
});

test('kindOf: 축제는 기간과 유료 여부를 가리지 않고, 전시는 무료이고 31일 이하만, 그 밖은 뺀다', () => {
  const e = (over) => normalizeEvent(row('1', over));
  assert.deepEqual(kindOf(e({ CODENAME: '축제-문화/예술', IS_FREE: '유료', STRTDATE: '2026-06-04 00:00:00', END_DATE: '2026-12-23 00:00:00' })), { kind: 'festival' });
  assert.deepEqual(kindOf(e({ CODENAME: '축제-기타' })), { kind: 'festival' });
  assert.deepEqual(kindOf(e({})), { kind: 'exhibition' });
  assert.deepEqual(kindOf(e({ STRTDATE: '2026-12-01 00:00:00', END_DATE: '2026-12-31 00:00:00' })), { kind: 'exhibition' }); // 31일
  assert.deepEqual(kindOf(e({ STRTDATE: '2026-12-01 00:00:00', END_DATE: '2027-01-01 00:00:00' })), { reason: 'longExhibition' }); // 32일
  assert.deepEqual(kindOf(e({ IS_FREE: '유료' })), { reason: 'paidExhibition' });
  assert.deepEqual(kindOf(e({ IS_FREE: 'null' })), { reason: 'paidExhibition' });
  assert.deepEqual(kindOf(e({ CODENAME: '콘서트' })), { reason: 'otherKind' });
  assert.deepEqual(kindOf(e({ CODENAME: '교육/체험' })), { reason: 'otherKind' });
  assert.deepEqual(kindOf(e({ CODENAME: 'null' })), { reason: 'otherKind' });
});

test('selectEvents: 창과 겹치는 행사만 본다(실행일에 끝나는 행사와 창 끝날에 시작하는 행사는 넣는다)', () => {
  const rows = [
    row('1', { STRTDATE: '2026-11-20 00:00:00', END_DATE: '2026-12-08 00:00:00' }), // 어제 끝남
    row('2', { STRTDATE: '2026-11-20 00:00:00', END_DATE: '2026-12-09 00:00:00' }), // 오늘 끝남
    row('3', { STRTDATE: '2026-12-31 00:00:00', END_DATE: '2027-01-05 00:00:00' }), // 창 끝날에 시작
    row('4', { STRTDATE: '2027-01-01 00:00:00', END_DATE: '2027-01-05 00:00:00' }), // 창 뒤에 시작
    row('5', { STRTDATE: 'null' }), // 날짜 없음
    row('6', { STRTDATE: '2026-12-20 00:00:00', END_DATE: '2026-12-10 00:00:00' }), // 날짜가 뒤집힘
  ];
  const result = select(spread(rows));
  assert.deepEqual(result.selected.map((s) => s.event.cultcode), ['2', '3']);
  assert.equal(result.counts.badDates, 2);
  assert.equal(result.counts.inWindow, 2);
  assert.throws(() => selectEvents(rows, { today: '2026-12-09', windowEnd: '2026-12-08' }), /앞입니다/);
  assert.throws(() => selectEvents(rows, { today: '12/09', windowEnd: '2026-12-31' }), /YYYY-MM-DD/);
});

test('selectEvents: 행사 번호가 없는 줄을 빼고, 같은 번호는 처음 것만 남긴다', () => {
  const rows = [row('10'), row('10', { TITLE: '두 번째' }), row('11'), { ...row('12'), HMPG_ADDR: 'https://example.com/none' }];
  const result = select(spread(rows));
  assert.deepEqual(result.selected.map((s) => s.place.name), ['전시 10', '전시 11']);
  assert.deepEqual(
    [result.counts.raw, result.counts.noCode, result.counts.duplicates, result.counts.unique],
    [4, 1, 1, 2],
  );
});

test('selectEvents: 종류로 거른 것은 사유와 함께 남고, 고른 것은 축제 먼저, 시작일, 행사 번호 순이다', () => {
  const rows = [
    row('30', { STRTDATE: '2026-12-12 00:00:00' }),
    row('20', { STRTDATE: '2026-12-12 00:00:00' }),
    row('25', { STRTDATE: '2026-12-11 00:00:00' }),
    row('40', { CODENAME: '축제-시민화합', STRTDATE: '2026-12-31 00:00:00', END_DATE: '2027-01-01 00:00:00' }),
    row('41', { CODENAME: '축제-기타', IS_FREE: '유료', STRTDATE: '2026-06-04 00:00:00', END_DATE: '2026-12-23 00:00:00' }),
    row('50', { CODENAME: '콘서트' }),
    row('51', { IS_FREE: '유료' }),
    row('52', { STRTDATE: '2026-11-01 00:00:00', END_DATE: '2026-12-31 00:00:00' }),
  ];
  const result = select(spread(rows));
  assert.deepEqual(result.selected.map((s) => [s.kind, s.event.cultcode]), [
    ['festival', '41'], ['festival', '40'], ['exhibition', '25'], ['exhibition', '20'], ['exhibition', '30'],
  ]);
  assert.deepEqual(result.excluded.map((x) => [x.event.cultcode, x.reason]), [['50', 'otherKind'], ['51', 'paidExhibition'], ['52', 'longExhibition']]);
  assert.equal(result.counts.candidates, 5);
});

test('selectEvents: 축제는 반경 300m·알림 500m, 전시는 100m·200m이고 장소 값을 채운다', () => {
  const result = select(spread([
    row('160464', { CODENAME: '축제-문화/예술', TITLE: '산타마을', PLACE: '서울광장', GUNAME: '중구', INQUIRY: '02-6324-1400' }),
    row('7', { MAIN_IMG: 'null' }),
  ]));
  assert.deepEqual(result.selected[0].place, {
    kakaoPlaceId: `${EVENT_ID_PREFIX}160464`,
    name: '산타마을',
    address: '서울 중구 서울광장',
    phone: '02-6324-1400',
    lat: 37.5718,
    lng: 126.9872,
    radiusM: 300,
    notifyRadiusM: 500,
    kakaoPlaceUrl: `${PAGE}160464&menuNo=200010`,
    imageUrl: IMG,
    availableFrom: '2026-12-10',
    availableUntil: '2026-12-20',
  });
  const exhibition = result.selected[1].place;
  assert.deepEqual([exhibition.radiusM, exhibition.notifyRadiusM, exhibition.imageUrl, exhibition.phone], [100, 200, null, null]);
});

test('selectEvents: 좌표가 없거나 서울 범위 밖이면 뺀다(경계는 넣는다)', () => {
  const result = select([
    row('1', { LAT: 'null', LOT: 'null' }),
    row('2', { LAT: '37.3999', LOT: '127.0' }),
    row('3', { LAT: '37.5', LOT: '127.2001' }),
    row('4', { LAT: '37.4', LOT: '126.7' }),
    row('5', { LAT: '37.72', LOT: '127.2' }),
    row('6', { LAT: '0', LOT: '0' }),
  ]);
  assert.deepEqual(result.selected.map((s) => s.event.cultcode), ['4', '5']);
  assert.deepEqual(result.excluded.map((x) => [x.event.cultcode, x.reason]), [
    ['1', 'noCoords'], ['2', 'outOfSeoul'], ['3', 'outOfSeoul'], ['6', 'noCoords'],
  ]);
});

test('selectEvents: 이름이 기존 장소나 먼저 고른 행사와 같으면 뺀다', () => {
  const result = select(
    [row('1', { TITLE: '경복궁' }), row('2', { TITLE: '겨울 전시' }), row('3', { TITLE: ' 겨울  전시 ' }), row('4', { TITLE: 'null' })],
    { existingNames: ['경복궁', '창덕궁'] },
  );
  assert.deepEqual(result.selected.map((s) => s.event.cultcode), ['2']);
  assert.deepEqual(result.excluded.map((x) => [x.event.cultcode, x.reason, x.name]), [
    ['1', 'sameNameAsPlace', '경복궁'], ['3', 'sameNameAsEvent', '겨울 전시'], ['4', 'noTitle', ''],
  ]);
});

test('selectEvents: 같은 자리(10m 안)의 행사는 하나만 남긴다. 종료일이 늦은 것, 같으면 행사 번호가 작은 것', () => {
  assert.equal(SAME_SPOT_METERS, 10);
  const result = select([
    // 같은 좌표: 축제가 먼저 끝나고 전시가 늦게 끝난다 -> 종류와 상관없이 늦게 끝나는 전시가 남는다
    row('100', { CODENAME: '축제-기타', TITLE: '먼저 끝나는 축제', END_DATE: '2026-12-15 00:00:00' }),
    row('101', { TITLE: '늦게 끝나는 전시', STRTDATE: '2026-12-16 00:00:00', END_DATE: '2026-12-25 00:00:00' }),
    // 9m 떨어진 곳도 같은 자리다(101보다 먼저 끝난다)
    row('102', { TITLE: '9m 옆 전시', LAT: northLat(9) }),
    // 11m 떨어진 곳은 다른 자리다(100, 101과는 11m, 102와는 2m지만 102는 이미 빠졌다)
    row('103', { TITLE: '11m 옆 전시', LAT: northLat(11) }),
    // 멀리 있는 같은 좌표 둘: 종료일이 같으면 행사 번호가 작은 것
    row('205', { TITLE: '도서관 전시 나', LOT: '127.0500' }),
    row('201', { TITLE: '도서관 전시 가', LOT: '127.0500' }),
  ]);
  // 남긴 것의 순서는 그대로다(축제 먼저, 시작일, 행사 번호)
  assert.deepEqual(result.selected.map((s) => s.event.cultcode), ['103', '201', '101']);
  assert.deepEqual(
    result.excluded.map((x) => [x.event.cultcode, x.reason, x.name, x.keptName]),
    [
      ['100', 'sameSpotAsEvent', '먼저 끝나는 축제', '늦게 끝나는 전시'],
      ['102', 'sameSpotAsEvent', '9m 옆 전시', '늦게 끝나는 전시'],
      ['205', 'sameSpotAsEvent', '도서관 전시 나', '도서관 전시 가'],
    ],
  );
  assert.deepEqual([result.counts.candidates, result.counts.sameSpot, result.counts.selected], [6, 3, 3]);
  assert.ok(EXCLUDE_REASONS.sameSpotAsEvent);
});

test('selectEvents: 다른 이유로 이미 빠진 행사는 같은 자리 판정에 끼지 않는다', () => {
  const result = select(
    [row('1', { TITLE: '경복궁', END_DATE: '2026-12-30 00:00:00' }), row('2', { TITLE: '겨울 전시' })],
    { existingNames: ['경복궁'] },
  );
  assert.deepEqual(result.selected.map((s) => s.event.cultcode), ['2']);
  assert.deepEqual(result.excluded.map((x) => [x.event.cultcode, x.reason]), [['1', 'sameNameAsPlace']]);
  assert.equal(result.counts.sameSpot, 0);
});

test('dropSameSpot: 거리 기준을 바꿀 수 있고, 받은 순서를 지킨다', () => {
  const items = select(spread([row('1'), row('2'), row('3')])).selected; // 약 88m 간격
  assert.deepEqual(dropSameSpot(items).kept.map((s) => s.event.cultcode), ['1', '2', '3']);
  const wide = dropSameSpot(items, 100);
  // 종료일이 같아 번호가 작은 1이 먼저 남고, 1과 100m 안인 2가 빠진다. 3은 1에서 약 176m라 남는다
  assert.deepEqual(wide.kept.map((s) => s.event.cultcode), ['1', '3']);
  assert.deepEqual(wide.dropped.map((d) => [d.item.event.cultcode, d.keptBy.event.cultcode]), [['2', '1']]);
  assert.deepEqual(dropSameSpot([]), { kept: [], dropped: [] });
});

test('nearExistingPlaces: 50m 안의 기존 장소를 가까운 순으로 적고 행사는 빼지 않는다', () => {
  assert.equal(NEAR_PLACE_METERS, 50);
  const selected = select(spread([row('1', { TITLE: '보신각 타종' }), row('2', { TITLE: '먼 전시' })])).selected;
  const places = [
    { name: '45m 공원', lat: Number(northLat(45)), lng: 126.9872 },
    { name: '보신각', lat: Number(northLat(3)), lng: 126.9872 },
    { name: '55m 카페', lat: Number(northLat(55)), lng: 126.9872 },
    { name: '숨긴 카페', lat: Number(northLat(30)), lng: 126.9872, hidden: true },
  ];
  const near = nearExistingPlaces(selected, places);
  assert.deepEqual(near.map(({ item, near: n }) => [item.event.cultcode, n]), [
    ['1', [{ name: '보신각', meters: 3, hidden: false }, { name: '숨긴 카페', meters: 30, hidden: true }, { name: '45m 공원', meters: 45, hidden: false }]],
  ]);
  // 기준을 넓히면 55m 카페도 나온다. 기존 장소가 없으면 빈 목록이다
  assert.deepEqual(nearExistingPlaces(selected, places, 60)[0].near.map((n) => n.name), ['보신각', '숨긴 카페', '45m 공원', '55m 카페']);
  assert.deepEqual(nearExistingPlaces(selected, []), []);
});

test('selectEvents: 주소가 길면 그 행사를 빼고, https가 아닌 상세 주소도 뺀다. 이미지가 없으면 이미지 없이 넣는다', () => {
  const longPage = `${PAGE}9&x=${'a'.repeat(MAX_PAGE_URL_LENGTH)}`;
  const imageHead = 'https://culture.seoul.go.kr/img?x=';
  const longImage = `${imageHead}${'a'.repeat(MAX_IMAGE_URL_LENGTH)}`;
  const okImage = `${imageHead}${'a'.repeat(MAX_IMAGE_URL_LENGTH - imageHead.length)}`; // 딱 500자
  assert.equal(okImage.length, MAX_IMAGE_URL_LENGTH);
  const result = select(spread([
    row('9', { HMPG_ADDR: longPage }),
    row('10', { MAIN_IMG: longImage }),
    row('11', { MAIN_IMG: okImage }),
    row('12', { HMPG_ADDR: 'ftp://culture.seoul.go.kr/view.do?cultcode=12' }),
    row('13', { MAIN_IMG: 'ftp://culture.seoul.go.kr/a.jpg' }),
    row('14', { HMPG_ADDR: 'http://culture.seoul.go.kr/view.do?cultcode=14' }),
    row('1234567890123456789', {}),
  ]));
  assert.deepEqual(result.selected.map((s) => [s.event.cultcode, s.place.imageUrl]), [
    ['11', okImage], ['13', null], ['14', IMG],
  ]);
  assert.equal(result.selected[2].place.kakaoPlaceUrl, 'https://culture.seoul.go.kr/view.do?cultcode=14');
  assert.deepEqual(result.excluded.map((x) => [x.event.cultcode, x.reason]), [
    ['9', 'longPageUrl'], ['10', 'longImageUrl'], ['12', 'noPageUrl'], ['1234567890123456789', 'longPlaceId'],
  ]);
});

test('toSeedSql: 행마다 INSERT 한 줄이고 EVENT 카테고리, CURATED, 기간, 이미지 주소가 들어간다', () => {
  const result = select(spread([
    row('160464', { CODENAME: '축제-문화/예술', TITLE: "산타's 마을", PLACE: '서울광장', GUNAME: '중구', INQUIRY: '02-6324-1400' }),
    row('7', { MAIN_IMG: 'null' }),
  ]));
  const { sql, statements } = toSeedSql(result.selected, { header: ['머리말 하나', '머리말 둘'] });
  assert.equal(statements, 2);
  const lines = sql.split('\n');
  assert.deepEqual(lines.slice(0, 2), ['-- 머리말 하나', '-- 머리말 둘']);
  assert.equal(lines.at(-1), '');
  assert.equal(
    lines[2],
    'INSERT INTO places (category_id, name, address, road_address, phone, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, ' +
      "kakao_place_url, hot_type, active, available_from, available_until, image_url) VALUES ((SELECT id FROM place_categories WHERE code = 'EVENT'), " +
      "'산타''s 마을', '서울 중구 서울광장', NULL, '02-6324-1400', 37.5718, 126.9872, 300, 500, NULL, 'SEOUL-EVENT-160464', " +
      `'${PAGE}160464&menuNo=200010', 'CURATED', TRUE, DATE '2026-12-10', DATE '2026-12-20', '${IMG}'); -- 축제-문화/예술 2026-12-10~2026-12-20`,
  );
  assert.match(lines[3], /'전시 7', '서울 종로구 갤러리', NULL, NULL, 37\.5718, 126\.9882, 100, 200, NULL, 'SEOUL-EVENT-7', .*DATE '2026-12-20', NULL\); -- 전시\/미술/);
});

test('toDeploySql: 같은 kakao_place_id가 있으면 넣지 않는 INSERT … SELECT이고 NULL에 형을 적는다', () => {
  const result = select([row('7', { MAIN_IMG: 'null' })]);
  const { sql, statements } = toDeploySql(result.selected, { header: ['실서버'] });
  assert.equal(statements, 1);
  const lines = sql.split('\n');
  assert.equal(lines[0], '-- 실서버');
  // 다른 실서버 시드처럼 세션 시간대를 한국으로 맞춘 뒤 넣는다
  assert.equal(lines[1], "SET TIME ZONE 'Asia/Seoul';");
  assert.equal(
    lines[2],
    'INSERT INTO places (category_id, name, address, road_address, phone, lat, lng, radius_m, notify_radius_m, reward_point, kakao_place_id, ' +
      "kakao_place_url, hot_type, active, available_from, available_until, image_url) SELECT (SELECT id FROM place_categories WHERE code = 'EVENT'), " +
      "'전시 7', '서울 종로구 갤러리', CAST(NULL AS VARCHAR), CAST(NULL AS VARCHAR), 37.5718, 126.9872, 100, 200, CAST(NULL AS INTEGER), 'SEOUL-EVENT-7', " +
      `'${PAGE}7&menuNo=200010', 'CURATED', TRUE, DATE '2026-12-10', DATE '2026-12-20', CAST(NULL AS VARCHAR) ` +
      "WHERE NOT EXISTS (SELECT 1 FROM places WHERE kakao_place_id = 'SEOUL-EVENT-7'); -- 전시/미술 2026-12-10~2026-12-20",
  );
  // 같은 행사가 local 시드와 실서버 SQL에 같은 값으로 들어간다
  assert.equal(toSeedSql(result.selected).statements, statements);
});

test('summarizeEvents, toReportMarkdown: 종류별·분류별 수와 뺀 이유가 리포트에 나온다', () => {
  const result = select(
    [
      ...spread([
        row('1', { CODENAME: '축제-기타', TITLE: '겨울 축제' }),
        row('2', { TITLE: '  그림  전시 ', LAT: '37.5718961547884~2', MAIN_IMG: 'null' }),
        row('3', { CODENAME: '콘서트' }),
        row('4', { CODENAME: '연극' }),
        row('5', { CODENAME: '콘서트' }),
        row('6', { IS_FREE: '유료' }),
        row('7', { TITLE: '경복궁' }),
      ]),
      row('8', { TITLE: '같은 자리 전시', END_DATE: '2026-12-15 00:00:00' }), // 겨울 축제(1)와 같은 좌표, 먼저 끝난다
    ],
    { existingNames: ['경복궁'] },
  );
  // 기존 장소: 겨울 축제에서 북쪽 20m(지금 나오는 곳), 5m(숨긴 곳), 60m(멀어서 적지 않는다)
  const existingPlaces = [
    { name: '멀리 있는 공원', lat: Number(northLat(60)), lng: 126.9872 },
    { name: '옆 도서관', lat: Number(northLat(20)), lng: 126.9872 },
    { name: '숨긴 카페', lat: Number(northLat(5)), lng: 126.9872, hidden: true },
  ];
  const summary = summarizeEvents(result, { existingPlaces });
  assert.deepEqual(summary.byKind, { festival: 1, exhibition: 1 });
  assert.deepEqual(summary.byCodename, { '축제-기타': 1, '전시/미술': 1 });
  assert.deepEqual(summary.excludedByReason, { otherKind: 3, paidExhibition: 1, sameNameAsPlace: 1, sameSpotAsEvent: 1 });
  assert.deepEqual(summary.otherKindByCodename, { 콘서트: 2, 연극: 1 });
  assert.deepEqual(summary.listed.map((x) => x.event.cultcode), ['7', '8']);
  assert.deepEqual(summary.nearPlaces.map(({ item, near }) => [item.place.name, near]), [
    ['겨울 축제', [{ name: '숨긴 카페', meters: 5, hidden: true }, { name: '옆 도서관', meters: 20, hidden: false }]],
  ]);
  // 기존 장소를 주지 않으면 가까운 장소를 찾지 않는다
  assert.deepEqual(summarizeEvents(result).nearPlaces, []);
  assert.deepEqual(summary.coordFixed.map((s) => s.place.name), ['그림 전시']);
  assert.deepEqual(summary.nameChanged.map((s) => s.place.name), ['그림 전시']);
  assert.deepEqual(summary.noImage.map((s) => s.place.name), ['그림 전시']);

  const md = toReportMarkdown(
    { generatedAt: '2026-12-09 03:00', command: 'node scripts/collect-events.mjs', input: '파일', today: '2026-12-09', windowEnd: '2026-12-31', sqlPath: 'a.sql', deploySqlPath: 'b.sql', notes: ['참고 줄'] },
    result,
    summary,
  );
  assert.match(md, /\*\*고른 것 2건\*\*\(축제 1, 무료 전시 1\)/);
  assert.match(md, /\| 축제 \| 축제-기타 \| 겨울 축제 \| 2026-12-10 ~ 2026-12-20 \| 서울 종로구 갤러리 \| 300m \|/);
  assert.match(md, /- 축제·전시가 아님\(공연, 교육\/체험 등\): 3건\(콘서트 2, 연극 1\)/);
  assert.match(md, /- 전시 기간이 31일을 넘음: 0건/);
  assert.match(md, /\| 이름이 기존 장소와 같음 \| 전시\/미술 \| 경복궁 \| 2026-12-10 ~ 2026-12-20 \|/);
  assert.match(md, /- 같은 자리\(10m 안\)에 행사가 여럿이라 하나만 남기고 뺀 것 1건.*기존 장소와 50m 안에 있는 행사 1건\(빼지 않음, 4절\)/);
  assert.match(md, /\| 같은 자리\(10m 안\)의 다른 행사를 남김\(남긴 행사: 겨울 축제\) \| 전시\/미술 \| 같은 자리 전시 \| 2026-12-10 ~ 2026-12-15 \|/);
  assert.match(md, /## 4\. 기존 장소와 50m 안에 있는 행사\(빼지 않는다\)/);
  assert.match(md, /\| 겨울 축제 \| 2026-12-10 ~ 2026-12-20 \| 숨긴 카페\(5m, 숨긴 곳\), 옆 도서관\(20m\) \|/);
  assert.doesNotMatch(md, /멀리 있는 공원/);
  // 가까운 장소가 없으면 4절은 "(없음)"이다
  assert.match(toReportMarkdown({ generatedAt: '', command: '', input: '', today: '', windowEnd: '', sqlPath: '' }, result, summarizeEvents(result)), /빼지 않는다\)\n\n.*\n\n\(없음\)\n\n## 5\. 참고/);
  assert.match(md, /- local 시드: a\.sql, 실서버용: b\.sql/);
  assert.match(md, /- 참고 줄/);
  // 모든 사유에 표시 문구가 있고, 종류로 거른 사유는 그 안에 있다
  for (const reason of KIND_REASONS) assert.ok(EXCLUDE_REASONS[reason]);
});
