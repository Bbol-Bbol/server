package com.bbolbbol.server.global.infra.kakao

import com.bbolbbol.server.domain.auth.exception.KakaoErrorCode
import com.bbolbbol.server.global.error.BusinessException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Duration

/**
 * 실제 카카오 로컬 API 호출. !!! 미검증 !!! REST API 키로 한 번도 호출해 보지 못했고, 요청과 응답 형식은 카카오 공식 문서
 * (키워드로 장소 검색: GET https://dapi.kakao.com/v2/local/search/keyword.json)와 장소 수집 스크립트(scripts/collect-places.mjs)가
 * 실제로 받은 응답을 보고 옮겼다. 응답 파싱은 저장해 둔 JSON으로 테스트했다.
 * - 헤더: `Authorization: KakaoAK {REST API 키}`
 * - 쿼리: `query`, `size`(1~15), 좌표가 있으면 `x`(경도), `y`(위도), 거리순이면 `sort=distance`(아니면 sort를 빼서 정확도 순), 반경이 있으면 `radius`(m)
 * 키는 환경변수 KAKAO_REST_API_KEY로만 받고(코드, 로그에 쓰지 않는다), 주소는 KAKAO_LOCAL_API_BASE_URL(기본 https://dapi.kakao.com)이다.
 * 검색어와 좌표도 로그에 남기지 않는다. 실패는 모두 KAKAO502이고 로그에는 HTTP 상태나 예외 클래스 이름만 남긴다(예외 원인은 붙이지 않는다:
 * 원인 메시지에 요청 주소와 검색어가 들어 있을 수 있다).
 */
class RestKakaoLocalClient(private val client: RestClient, apiKey: String) : KakaoLocalClient {

	private val log = LoggerFactory.getLogger(javaClass)
	private val authorization = "KakaoAK $apiKey"

	override fun searchKeyword(query: String, lat: Double?, lng: Double?, radiusM: Int?, size: Int, sortByDistance: Boolean): List<KakaoPlaceDoc> {
		val body: JsonNode = try {
			client.get()
				.uri { builder ->
					builder.path(PATH).queryParam("query", "{query}").queryParam("size", size)
					if (lat != null && lng != null) {
						builder.queryParam("x", coordinate(lng)).queryParam("y", coordinate(lat))
						// sort를 빼면 카카오 기본값(정확도 순)이다. 좌표와 반경은 검색 범위로만 쓰인다
						if (sortByDistance) builder.queryParam("sort", "distance")
						if (radiusM != null) builder.queryParam("radius", radiusM)
					}
					builder.build(mapOf("query" to query))
				}
				.header(HttpHeaders.AUTHORIZATION, authorization)
				.retrieve()
				.body(JsonNode::class.java)
		} catch (e: RestClientResponseException) {
			log.warn("카카오 장소 검색 실패: HTTP {}", e.statusCode.value())
			throw BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR)
		} catch (e: RestClientException) {
			log.warn("카카오 장소 검색 실패: {}", e.javaClass.simpleName)
			throw BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR)
		} ?: run {
			log.warn("카카오 장소 검색 실패: 응답 본문 없음")
			throw BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR)
		}
		return parseDocuments(body) ?: run {
			log.warn("카카오 장소 검색 실패: 응답에 documents가 없음")
			throw BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR)
		}
	}

	companion object {
		private const val PATH = "/v2/local/search/keyword.json"

		/** 운영용: 연결 3초, 읽기 5초 제한을 둔 RestClient로 만든다. */
		fun create(apiKey: String, baseUrl: String): RestKakaoLocalClient {
			val client = RestClient.builder()
				.baseUrl(baseUrl)
				.requestFactory(
					SimpleClientHttpRequestFactory().apply {
						setConnectTimeout(Duration.ofSeconds(3))
						setReadTimeout(Duration.ofSeconds(5))
					},
				)
				.build()
			return RestKakaoLocalClient(client, apiKey)
		}

		/** 좌표를 지수 표기 없는 문자열로(쿼리에 넣는 값). */
		private fun coordinate(value: Double): String = BigDecimal.valueOf(value).toPlainString()

		/**
		 * 카카오 응답(`{ meta, documents: [...] }`)의 documents를 읽는다. documents가 없거나 배열이 아니면 null(응답 형식 오류).
		 * id, 이름, 좌표가 비정상인 장소는 조용히 건너뛴다. x는 경도, y는 위도이고 문자열이나 숫자로 온다.
		 */
		internal fun parseDocuments(body: JsonNode): List<KakaoPlaceDoc>? {
			val documents = body.get("documents")?.takeIf { it.isArray } ?: return null
			return documents.mapNotNull { toDoc(it) }
		}

		private fun toDoc(node: JsonNode): KakaoPlaceDoc? {
			val id = text(node, "id")
			val name = text(node, "place_name")
			val lng = number(node, "x")
			val lat = number(node, "y")
			if (id.isBlank() || name.isBlank() || lat == null || lng == null) return null
			if (!lat.isFinite() || !lng.isFinite() || lat < -90 || lat > 90 || lng < -180 || lng > 180) return null
			return KakaoPlaceDoc(
				id = id,
				name = name,
				categoryName = text(node, "category_name"),
				categoryGroupCode = text(node, "category_group_code"),
				address = text(node, "address_name"),
				roadAddress = text(node, "road_address_name"),
				lat = lat,
				lng = lng,
			)
		}

		private fun text(node: JsonNode, name: String): String =
			node.get(name)?.takeIf { it.isString || it.isNumber }?.asString().orEmpty().trim()

		private fun number(node: JsonNode, name: String): Double? {
			val value = node.get(name) ?: return null
			return when {
				value.isNumber -> value.asDouble()
				value.isString -> value.asString().trim().toDoubleOrNull()
				else -> null
			}
		}
	}
}
