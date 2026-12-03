package com.bbolbbol.server.global.infra.kakao

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.bbolbbol.server.global.error.BusinessException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.core.io.ClassPathResource
import org.springframework.http.HttpMethod
import org.springframework.http.client.ClientHttpRequest
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.net.URLDecoder

/**
 * 실제 카카오 클라이언트는 네트워크를 쓰지 않고 확인한다: 저장해 둔 응답 JSON(`kakao/keyword-search-sample.json`)을 파싱하고,
 * 요청(주소, 헤더, 쿼리)과 실패 처리는 MockRestServiceServer(메모리 안)로 본다. 키는 테스트용 가짜 값이다.
 */
class RestKakaoLocalClientTest {

	private val mapper = JsonMapper.builder().build()
	private val sample: String = ClassPathResource("kakao/keyword-search-sample.json").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }

	private lateinit var server: MockRestServiceServer
	private lateinit var client: RestKakaoLocalClient

	private val logger = LoggerFactory.getLogger(RestKakaoLocalClient::class.java) as Logger
	private val appender = ListAppender<ILoggingEvent>()

	@BeforeEach
	fun setUp() {
		val builder = RestClient.builder().baseUrl(BASE)
		server = MockRestServiceServer.bindTo(builder).build()
		client = RestKakaoLocalClient(builder.build(), KEY)
		appender.start()
		logger.addAppender(appender)
	}

	@AfterEach
	fun tearDown() {
		logger.detachAppender(appender)
		appender.stop()
	}

	// ---- 응답 파싱(저장해 둔 JSON)

	@Test
	@DisplayName("저장해 둔 응답에서 장소를 읽는다: 필드, 숫자나 문자열 좌표, 빠진 필드는 빈 문자열")
	fun parsesSample() {
		val docs = RestKakaoLocalClient.parseDocuments(mapper.readTree(sample))!!
		assertThat(docs.map { it.id }).containsExactly("1001", "1002", "1003", "1007")

		val cafe = docs[0]
		assertThat(cafe.name).isEqualTo("테스트카페 광화문점")
		assertThat(cafe.categoryName).isEqualTo("음식점 > 카페 > 커피전문점")
		assertThat(cafe.categoryGroupCode).isEqualTo("CE7")
		assertThat(cafe.address).isEqualTo("서울 종로구 세종로 100")
		assertThat(cafe.roadAddress).isEqualTo("서울 종로구 세종대로 100")
		assertThat(cafe.lng).isEqualTo(126.9765) // x는 경도
		assertThat(cafe.lat).isEqualTo(37.5725) // y는 위도

		val park = docs[1]
		assertThat(park.roadAddress).isEmpty()
		assertThat(park.categoryGroupCode).isEmpty()

		val busan = docs[2] // 숫자로 온 좌표
		assertThat(busan.lng).isEqualTo(129.1604)
		assertThat(busan.lat).isEqualTo(35.1587)

		val sparse = docs[3] // 이름, 좌표, id만 있는 장소: 나머지는 빈 문자열이다
		assertThat(sparse.id).isEqualTo("1007")
		assertThat(sparse.name).isEqualTo("필드가 일부 빠진 장소")
		assertThat(listOf(sparse.categoryName, sparse.categoryGroupCode, sparse.address, sparse.roadAddress)).allMatch { it.isEmpty() }
	}

	@Test
	@DisplayName("id, 이름, 좌표가 비정상인 장소는 건너뛴다(좌표 문자열 오류, 위도 범위 밖, id 없음)")
	fun skipsBrokenDocuments() {
		val ids = RestKakaoLocalClient.parseDocuments(mapper.readTree(sample))!!.map { it.id }
		assertThat(ids).doesNotContain("1004", "1005")
		assertThat(ids).hasSize(4)
	}

	@Test
	@DisplayName("documents가 없거나 배열이 아니면 null(응답 형식 오류), 빈 배열이면 빈 목록이다")
	fun malformedBodies() {
		assertThat(RestKakaoLocalClient.parseDocuments(mapper.readTree("""{"meta":{}}"""))).isNull()
		assertThat(RestKakaoLocalClient.parseDocuments(mapper.readTree("""{"documents":"x"}"""))).isNull()
		assertThat(RestKakaoLocalClient.parseDocuments(mapper.readTree("""[]"""))).isNull()
		assertThat(RestKakaoLocalClient.parseDocuments(mapper.readTree("""{"documents":[]}"""))).isEmpty()
	}

	// ---- 요청(메모리 안 서버)

	@Test
	@DisplayName("좌표 없이 검색: 주소, 헤더(KakaoAK 키), query(한글과 공백이 그대로 해석됨), size만 보내고 응답을 읽는다")
	fun requestWithoutCoordinates() {
		server.expect(requestTo(startsWith("$BASE/v2/local/search/keyword.json")))
			.andExpect(method(HttpMethod.GET))
			.andExpect(header("Authorization", "KakaoAK $KEY"))
			.andExpect { request ->
				// 검색어에 &, =가 있어도 값 안에서 인코딩되어 다른 쿼리 인자(x)로 새지 않는다
				assertThat(params(request)).containsExactlyInAnyOrderEntriesOf(mapOf("query" to "스타벅스 종로&x=1", "size" to "15"))
				assertThat(request.uri.rawQuery).contains("%26x%3D1").doesNotContain("&x=")
			}
			.andRespond(withSuccess(sample, MediaType.APPLICATION_JSON))

		val docs = client.searchKeyword("스타벅스 종로&x=1")

		assertThat(docs.map { it.id }).containsExactly("1001", "1002", "1003", "1007")
		server.verify()
	}

	@Test
	@DisplayName("좌표와 반경이 있으면 x(경도), y(위도), sort=distance, radius를 함께 보낸다")
	fun requestWithCoordinates() {
		server.expect(requestTo(startsWith("$BASE/v2/local/search/keyword.json")))
			.andExpect { request ->
				assertThat(params(request)).containsExactlyInAnyOrderEntriesOf(
					mapOf("query" to "경복궁", "x" to "126.977", "y" to "37.5796", "sort" to "distance", "radius" to "2000", "size" to "7"),
				)
			}
			.andRespond(withSuccess(sample, MediaType.APPLICATION_JSON))

		client.searchKeyword("경복궁", lat = 37.5796, lng = 126.977, radiusM = 2000, size = 7)

		server.verify()
	}

	@Test
	@DisplayName("거리순이 아니면(sortByDistance=false) x, y, radius만 보내고 sort는 보내지 않는다(카카오 기본값인 정확도 순)")
	fun requestWithoutDistanceSort() {
		server.expect(requestTo(startsWith("$BASE/v2/local/search/keyword.json")))
			.andExpect { request ->
				assertThat(params(request)).containsExactlyInAnyOrderEntriesOf(
					mapOf("query" to "카페", "x" to "126.978", "y" to "37.5665", "radius" to "20000", "size" to "15"),
				)
			}
			.andRespond(withSuccess(sample, MediaType.APPLICATION_JSON))

		client.searchKeyword("카페", lat = 37.5665, lng = 126.978, radiusM = 20_000, sortByDistance = false)

		server.verify()
	}

	@Test
	@DisplayName("lat과 lng 중 하나만 있으면 좌표 쿼리를 보내지 않는다")
	fun halfCoordinatesAreIgnored() {
		server.expect(requestTo(startsWith("$BASE/v2/local/search/keyword.json")))
			.andExpect { request -> assertThat(params(request).keys).containsExactlyInAnyOrder("query", "size") }
			.andRespond(withSuccess(sample, MediaType.APPLICATION_JSON))

		client.searchKeyword("경복궁", lat = 37.5796)

		server.verify()
	}

	// ---- 실패 처리

	@Test
	@DisplayName("카카오가 4xx, 5xx로 답하거나 연결이 끊기거나 본문이 비정상이면 모두 KAKAO502다")
	fun failuresAreKakao502() {
		fun expectFailure(respond: () -> Unit) {
			respond()
			assertThatThrownBy { client.searchKeyword("카페") }
				.isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.errorCode.code).isEqualTo("KAKAO502") }
			server.verify()
			server.reset()
		}
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond(withStatus(HttpStatus.UNAUTHORIZED)) }
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)) }
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)) }
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond { throw IOException("connection reset") } }
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond(withSuccess("not json", MediaType.APPLICATION_JSON)) }
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond(withSuccess("""{"meta":{}}""", MediaType.APPLICATION_JSON)) }
		expectFailure { server.expect(requestTo(startsWith(BASE))).andRespond(withSuccess("", MediaType.APPLICATION_JSON)) }
	}

	@Test
	@DisplayName("실패 로그에는 키, 검색어, 좌표가 남지 않는다")
	fun failureLogsDoNotLeakSecrets() {
		server.expect(requestTo(startsWith(BASE))).andRespond(withStatus(HttpStatus.UNAUTHORIZED))
		assertThatThrownBy { client.searchKeyword("비밀검색어", lat = 37.123456, lng = 126.654321) }.isInstanceOf(BusinessException::class.java)
		server.reset()
		server.expect(requestTo(startsWith(BASE))).andRespond { throw IOException("connect to https://dapi.kakao.com?query=비밀검색어 failed") }
		assertThatThrownBy { client.searchKeyword("비밀검색어", lat = 37.123456, lng = 126.654321) }.isInstanceOf(BusinessException::class.java)

		assertThat(appender.list).isNotEmpty()
		val logged = appender.list.joinToString("\n") { it.formattedMessage + " " + (it.throwableProxy?.message ?: "") }
		assertThat(logged).doesNotContain(KEY, "비밀검색어", "37.123456", "126.654321", "KakaoAK")
	}

	/** 요청 주소의 쿼리 인자를 디코딩해서 읽는다(MockRestRequestMatchers.queryParam이 디코딩하는지에 기대지 않는다). */
	private fun params(request: ClientHttpRequest): Map<String, String> =
		request.uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }.associate {
			val i = it.indexOf('=')
			URLDecoder.decode(it.substring(0, i), Charsets.UTF_8) to URLDecoder.decode(it.substring(i + 1), Charsets.UTF_8)
		}

	private companion object {
		const val BASE = "https://kakao.test"
		const val KEY = "TEST-ONLY-FAKE-REST-KEY"
	}
}
