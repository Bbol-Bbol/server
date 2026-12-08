// 공공데이터 받기의 네트워크 부분. fetch-pubdata.mjs와 collect-events.mjs가 함께 쓴다.
// 열린데이터광장 인증키는 주소를 만들 때만 쓰고, 안내 문구와 오류 문구에는 넣지 않는다(maskKey).
import { PAGE_ROWS, maskKey, openApiUrl, pageRanges, parseOpenApiPage } from './pubdata-lib.mjs';

/** 쪽과 쪽 사이에 쉬는 시간(ms). */
export const DELAY_MS = 150;

/** 한 주소를 부르는 최대 횟수(실패하면 1초, 2초, 4초 쉬고 다시 부른다). */
export const MAX_RETRY = 4;

export function sleep(ms) {
  return new Promise((ok) => setTimeout(ok, ms));
}

/** 글자를 받아 온다. 실패하면 잠시 쉬고 다시 부른다. 오류 문구에는 주소를 넣지 않는다(인증키가 주소에 들어 있다). */
export async function fetchText(url, what, key = null) {
  for (let attempt = 1; ; attempt++) {
    try {
      const res = await fetch(url);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      return await res.text();
    } catch (e) {
      const message = maskKey(`${e.message}${e.cause?.code ? ` (${e.cause.code})` : ''}`, key);
      if (attempt >= MAX_RETRY) throw new Error(`${what}: ${message}`);
      console.log(`  다시 시도 ${attempt}/${MAX_RETRY - 1}: ${what}: ${message}`);
      await sleep(1000 * 2 ** (attempt - 1));
    }
  }
}

/** 열린데이터광장 정식 API로 한 서비스의 모든 줄을 PAGE_ROWS줄씩 받는다. */
export async function fetchOpenApiService(key, service) {
  const rows = [];
  const what = (start, end) => `${service} ${start}~${end}`;
  let first;
  try {
    first = parseOpenApiPage(await fetchText(openApiUrl(key, service, 1, PAGE_ROWS), what(1, PAGE_ROWS), key), service);
  } catch (e) {
    throw new Error(maskKey(e.message, key));
  }
  rows.push(...first.rows);
  for (const [start, end] of pageRanges(first.total).slice(1)) {
    await sleep(DELAY_MS);
    try {
      rows.push(...parseOpenApiPage(await fetchText(openApiUrl(key, service, start, end), what(start, end), key), service).rows);
    } catch (e) {
      throw new Error(maskKey(e.message, key));
    }
  }
  console.log(`  ${service}: 전체 ${first.total}줄, 받은 줄 ${rows.length}`);
  return rows;
}
