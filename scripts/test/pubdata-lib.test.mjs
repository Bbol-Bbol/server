// 17단계 공공데이터 받기(fetch-pubdata.mjs) 단위 테스트. 네트워크 없음.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  DATASETS, HERITAGE_PAGE_UNIT, PAGE_ROWS, cleanText, countBy, dedupeBy, extractRows, getDataset, heritageListUrl, maskKey,
  maskedOpenApiUrl, normalizeRows, openApiUrl, pageRanges, parseHeritageXml, parseLooseJson, parseOpenApiPage, toLatLng,
} from '../lib/pubdata-lib.mjs';

test('parseLooseJson: 올바른 JSON은 그대로 읽는다', () => {
  assert.deepEqual(parseLooseJson('{"list":[{"SN":"1","PARK_NM":"남산공원"}]}'), { list: [{ SN: '1', PARK_NM: '남산공원' }] });
  assert.deepEqual(parseLooseJson('﻿ [1, 2] '), [1, 2]);
});

test('parseLooseJson: 따옴표 없는 키에 따옴표를 붙인다', () => {
  const text = '{list:[{SN:"1",PARK_NM:"남산공원",YCRD:"37.55"}],page:{totalCount:133, pageCount : 1}}';
  assert.deepEqual(parseLooseJson(text), {
    list: [{ SN: '1', PARK_NM: '남산공원', YCRD: '37.55' }],
    page: { totalCount: 133, pageCount: 1 },
  });
});

test('parseLooseJson: 배열과 객체 끝에 남은 쉼표를 뺀다', () => {
  assert.deepEqual(parseLooseJson('{list:[{A:"1",},{A:"2"} , ],}'), { list: [{ A: '1' }, { A: '2' }] });
  assert.deepEqual(parseLooseJson('[1,2,\n]'), [1, 2]);
});

test('parseLooseJson: 문자열 안의 제어문자를 공백으로 바꾼다', () => {
  const text = '{list:[{NAME:"첫 줄\n둘째 줄\t끝\r"}]}';
  assert.deepEqual(parseLooseJson(text), { list: [{ NAME: '첫 줄 둘째 줄 끝 ' }] });
});

test('parseLooseJson: 문자열 안의 글자는 키로 보지 않고, 값의 쉼표와 괄호도 그대로 둔다', () => {
  const text = '{list:[{OP_TIME:"평일 : 09:00~22:00, 주말 : 09:00~17:00",ADRES:"자곡로 116 (1층),]}",OK:true,NONE:null}]}';
  assert.deepEqual(parseLooseJson(text), {
    list: [{ OP_TIME: '평일 : 09:00~22:00, 주말 : 09:00~17:00', ADRES: '자곡로 116 (1층),]}', OK: true, NONE: null }],
  });
});

test('parseLooseJson: 문자열 안의 이스케이프(\\", \\\\, \\\')를 읽는다', () => {
  const text = '{list:[{A:"따옴표 \\" 안",B:"역슬래시 \\\\",C:"작은따옴표 \\\' 안"}]}';
  assert.deepEqual(parseLooseJson(text), { list: [{ A: '따옴표 " 안', B: '역슬래시 \\', C: "작은따옴표 ' 안" }] });
});

test('parseLooseJson: 읽을 수 없으면 한국어 오류를 던진다', () => {
  assert.throws(() => parseLooseJson('<html>서비스 지연</html>'), /응답을 읽지 못했습니다/);
});

test('extractRows: 줄 배열, 화면용 주소, 정식 API, 결과 파일, 쪽 배열을 모두 받는다', () => {
  const rows = [{ SN: '1' }, { SN: '2' }];
  assert.deepEqual(extractRows(rows), rows);
  assert.deepEqual(extractRows({ list: rows, page: { totalCount: 2 } }), rows);
  assert.deepEqual(extractRows({ SearchParkInfoService: { list_total_count: 2, RESULT: { CODE: 'INFO-000' }, row: rows } }), rows);
  assert.deepEqual(extractRows({ dataset: 'parks', rows }), rows);
  assert.deepEqual(extractRows([{ list: [rows[0]] }, { list: [rows[1]] }]), rows);
  assert.throws(() => extractRows({ message: '없음' }), /줄 목록을 찾지 못했습니다/);
});

test('dedupeBy: 키가 같은 줄은 처음 것만 남기고, 키가 없는 줄은 남긴다', () => {
  const rows = [{ id: '1', v: 'a' }, { id: '2', v: 'b' }, { id: '1', v: 'c' }, { id: null, v: 'd' }, { id: null, v: 'e' }];
  const r = dedupeBy(rows, (row) => row.id);
  assert.deepEqual(r.rows.map((row) => row.v), ['a', 'b', 'd', 'e']);
  assert.equal(r.duplicates, 1);
});

test('toLatLng: 위도·경도 순서가 뒤집혀도 바로잡고, 없거나 한국 밖이면 null', () => {
  assert.deepEqual(toLatLng('37.5207695', '127.0245651'), { lat: 37.5207695, lng: 127.0245651 });
  assert.deepEqual(toLatLng('127.0245651', '37.5207695'), { lat: 37.5207695, lng: 127.0245651 });
  assert.equal(toLatLng('0', '0'), null);
  assert.equal(toLatLng('', ''), null);
  assert.equal(toLatLng('450395.554', '198364.107'), null); // TM 좌표
});

test('cleanText: 빈 값과 글자 "null"은 null', () => {
  assert.equal(cleanText(' 남산공원 '), '남산공원');
  assert.equal(cleanText('null'), null);
  assert.equal(cleanText(''), null);
  assert.equal(cleanText(undefined), null);
});

test('도서관: LBRRY_SEQ_NO로 중복을 빼고 XCNTS를 위도, YDNTS를 경도로 읽는다', () => {
  const raw = [
    { LBRRY_SEQ_NO: '2413', LBRRY_NAME: 'BIBLIOTECA', LBRRY_SE_NAME: '작은도서관', CODE_VALUE: '강남구', ADRES: '서울특별시 강남구 도산대로 25길 15-4 1층', XCNTS: '37.5207695', YDNTS: '127.0245651', TEL_NO: 'null' },
    { LBRRY_SEQ_NO: '1935', LBRRY_NAME: '강남구립못골도서관', LBRRY_SE_NAME: '공공도서관', CODE_VALUE: '강남구', ADRES: '서울특별시 강남구 자곡로 116', XCNTS: '37.47153836', YDNTS: '127.096582' },
    { LBRRY_SEQ_NO: '2413', LBRRY_NAME: 'BIBLIOTECA', LBRRY_SE_NAME: '작은도서관', CODE_VALUE: '강남구', ADRES: '겹친 쪽', XCNTS: '37.5207695', YDNTS: '127.0245651' },
  ];
  const r = normalizeRows('library', raw);
  assert.equal(r.rawCount, 3);
  assert.equal(r.duplicates, 1);
  assert.deepEqual(r.rows, [
    { id: '2413', name: 'BIBLIOTECA', type: '작은도서관', gu: '강남구', address: '서울특별시 강남구 도산대로 25길 15-4 1층', lat: 37.5207695, lng: 127.0245651 },
    { id: '1935', name: '강남구립못골도서관', type: '공공도서관', gu: '강남구', address: '서울특별시 강남구 자곡로 116', lat: 37.47153836, lng: 127.096582 },
  ]);
});

test('공원: SN으로 중복을 빼고 YCRD를 위도, XCRD를 경도로 읽는다(TM 좌표 *_G는 쓰지 않는다)', () => {
  const raw = [
    { SN: '1', PARK_NM: '남산공원', RGN: '중구', PARK_ADDR: '서울특별시 중구 삼일대로 231(예장동)', YCRD: '37.5501402', XCRD: '126.9903773', YCRD_G: '450395.554', XCRD_G: '198364.107' },
    { SN: '1', PARK_NM: '남산공원', RGN: '중구', PARK_ADDR: '겹친 쪽', YCRD: '37.5501402', XCRD: '126.9903773' },
    { SN: '99', PARK_NM: '서울로7017', RGN: '중구', PARK_ADDR: 'null', YCRD: '', XCRD: '', YCRD_G: '450000', XCRD_G: '197000' },
  ];
  const r = normalizeRows('parks', raw);
  assert.equal(r.duplicates, 1);
  assert.equal(r.noCoords, 1);
  assert.deepEqual(r.rows, [
    { id: '1', name: '남산공원', gu: '중구', address: '서울특별시 중구 삼일대로 231(예장동)', lat: 37.5501402, lng: 126.9903773 },
    { id: '99', name: '서울로7017', gu: '중구', address: null, lat: null, lng: null },
  ]);
});

test('데이터 표: 정식 API 서비스 이름과 모르는 데이터 오류', () => {
  assert.deepEqual(DATASETS.library.services, ['SeoulSmallLibraryInfo', 'SeoulPublicLibraryInfo']);
  assert.deepEqual(DATASETS.parks.services, ['SearchParkInfoService']);
  assert.equal(getDataset('heritage').services.length, 0);
  assert.throws(() => getDataset('events'), /알 수 없는 데이터: events \(지원: library, parks, heritage\)/);
});

test('pageRanges: 200줄씩 나눈다', () => {
  assert.equal(PAGE_ROWS, 200);
  assert.deepEqual(pageRanges(450), [[1, 200], [201, 400], [401, 450]]);
  assert.deepEqual(pageRanges(200), [[1, 200]]);
  assert.deepEqual(pageRanges(0), []);
  assert.equal(pageRanges(1536).length, 8);
});

test('정식 API 주소에는 인증키가 들어가고, 안내용 주소와 가린 글자에는 들어가지 않는다', () => {
  const key = 'abc123KEY';
  assert.equal(openApiUrl(key, 'SearchParkInfoService', 1, 200), 'http://openapi.seoul.go.kr:8088/abc123KEY/json/SearchParkInfoService/1/200/');
  const masked = maskedOpenApiUrl('SearchParkInfoService', 1, 200);
  assert.equal(masked, 'http://openapi.seoul.go.kr:8088/{KEY}/json/SearchParkInfoService/1/200/');
  assert.ok(!masked.includes(key));
  const message = `fetch failed: ${openApiUrl(key, 'SearchParkInfoService', 1, 200)}`;
  assert.ok(!maskKey(message, key).includes(key));
  assert.ok(maskKey(message, key).includes('{KEY}'));
  assert.equal(maskKey('키 없음', null), '키 없음');
});

test('parseOpenApiPage: 정상 응답, 데이터 없음, JSON 오류, XML 오류', () => {
  const ok = JSON.stringify({ SearchParkInfoService: { list_total_count: 133, RESULT: { CODE: 'INFO-000', MESSAGE: '정상 처리되었습니다' }, row: [{ SN: '1' }] } });
  assert.deepEqual(parseOpenApiPage(ok, 'SearchParkInfoService'), { total: 133, rows: [{ SN: '1' }] });
  const none = JSON.stringify({ RESULT: { CODE: 'INFO-200', MESSAGE: '해당하는 데이터가 없습니다.' } });
  assert.deepEqual(parseOpenApiPage(none, 'SearchParkInfoService'), { total: 0, rows: [] });
  const bad = JSON.stringify({ RESULT: { CODE: 'ERROR-500', MESSAGE: '서버 오류입니다.\n지속적으로 발생시 문의 바랍니다.' } });
  assert.throws(() => parseOpenApiPage(bad, 'SearchParkInfoService'), /SearchParkInfoService: ERROR-500 서버 오류입니다\. 지속적으로/);
  const xml = '<RESULT><CODE>INFO-100</CODE><MESSAGE><![CDATA[인증키가 유효하지 않습니다.]]></MESSAGE></RESULT>';
  assert.throws(() => parseOpenApiPage(xml, 'SeoulSmallLibraryInfo'), /SeoulSmallLibraryInfo: INFO-100 인증키가 유효하지 않습니다\./);
});

test('parseHeritageXml: CDATA, 좌표 0, 지정 해제, 중복 제거 키를 읽는다', () => {
  const xml = `<?xml version="1.0" encoding="utf-8"?>
<result>
<totalCnt>2331</totalCnt>
<pageUnit>500</pageUnit>
<pageIndex>1</pageIndex>
<item>
	<sn>1</sn>
	<ccmaName><![CDATA[국보]]></ccmaName>
	<ccbaMnm1><![CDATA[서울 숭례문]]></ccbaMnm1>
	<ccsiName><![CDATA[중구]]></ccsiName>
	<ccbaKdcd>11</ccbaKdcd>
	<ccbaCtcd>11</ccbaCtcd>
	<ccbaAsno>0000010000000</ccbaAsno>
	<ccbaCncl>N</ccbaCncl>
	<longitude>126.975312652739</longitude>
	<latitude>37.559975221378</latitude>
</item>
<item>
	<sn>2</sn>
	<ccmaName><![CDATA[국가등록문화유산]]></ccmaName>
	<ccbaMnm1><![CDATA[1906년 개정 대한제국 칙임관 문관 대례복]]></ccbaMnm1>
	<ccsiName><![CDATA[중구]]></ccsiName>
	<ccbaKdcd>79</ccbaKdcd>
	<ccbaCtcd>11</ccbaCtcd>
	<ccbaAsno>0008760000000</ccbaAsno>
	<ccbaCncl>Y</ccbaCncl>
	<longitude>0</longitude>
	<latitude>0</latitude>
</item>
</result>`;
  const r = parseHeritageXml(xml);
  assert.equal(r.totalCnt, 2331);
  assert.equal(r.pageUnit, 500);
  assert.equal(r.pageIndex, 1);
  assert.deepEqual(r.items, [
    { id: '11-0000010000000-11', kind: '국보', name: '서울 숭례문', gu: '중구', lat: 37.559975221378, lng: 126.975312652739, cancelled: false },
    { id: '79-0008760000000-11', kind: '국가등록문화유산', name: '1906년 개정 대한제국 칙임관 문관 대례복', gu: '중구', lat: null, lng: null, cancelled: true },
  ]);
});

test('parseHeritageXml: CDATA가 아닌 값의 XML 문자 참조를 푼다', () => {
  const xml = '<result><item><ccmaName>사적</ccmaName><ccbaMnm1>A &amp; B &lt;터&gt;</ccbaMnm1><ccbaKdcd>13</ccbaKdcd><ccbaAsno>1</ccbaAsno><ccbaCtcd>11</ccbaCtcd></item></result>';
  const [item] = parseHeritageXml(xml).items;
  assert.equal(item.name, 'A & B <터>');
  assert.equal(item.kind, '사적');
  assert.equal(item.cancelled, false);
});

test('heritageListUrl: 서울(시도 코드 11)을 500줄씩 부른다', () => {
  assert.equal(HERITAGE_PAGE_UNIT, 500);
  assert.equal(heritageListUrl(3), 'https://www.khs.go.kr/cha/SearchKindOpenapiList.do?pageUnit=500&pageIndex=3&ccbaCtcd=11');
});

test('countBy: 많은 것부터 센다', () => {
  assert.deepEqual(countBy([{ t: '작은도서관' }, { t: '공공도서관' }, { t: '작은도서관' }, { t: null }], (r) => r.t), {
    작은도서관: 2, '(없음)': 1, 공공도서관: 1,
  });
});
