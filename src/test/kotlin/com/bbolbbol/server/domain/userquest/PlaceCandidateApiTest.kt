package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** GET /user-quests/place-candidates (가짜 카카오). 이미 있는 장소(places)는 이 테스트가 만들고 지운다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlaceCandidateApiTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private val mapper = JsonMapper.builder().build()
	private var userId = 0L
	private val ownPlaces = mutableListOf<Long>()

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		userId = fx.user()
	}

	@AfterEach
	fun cleanUp() {
		ownPlaces.forEach { jdbc.update("DELETE FROM places WHERE id = ?", it) }
		ownPlaces.clear()
		fx.cleanUp()
	}

	private fun auth() = "Bearer ${jwt.createAccessToken(userId)}"

	private fun call(url: String, token: String? = auth()): ResultActions =
		mvc.perform(get(url).also { if (token != null) it.header("Authorization", token) })

	private fun candidates(url: String): List<JsonNode> {
		val body = call(url).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)
		return mapper.readTree(body).at("/data/candidates").toList()
	}

	private fun savePlace(kakaoId: String, active: Boolean): Long {
		val place = places.saveAndFlush(
			Place(
				category = categories.findAll().first { it.code == "HERITAGE" }, name = "DB 경복궁", address = "서울 종로구 DB 1", roadAddress = null,
				phone = null, lat = 37.5796, lng = 126.977, radiusM = 300, notifyRadiusM = 400, rewardPoint = null,
				kakaoPlaceId = kakaoId, kakaoPlaceUrl = "https://example.com/$kakaoId", hotType = null, active = active,
			),
		)
		return place.id!!.also { ownPlaces += it }
	}

	@Test
	@DisplayName("토큰이 없으면 AUTH401이다")
	fun unauthorized() {
		call("/user-quests/place-candidates?query=경복궁", token = null)
			.andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
	}

	@Test
	@DisplayName("검색 결과의 키는 정확히 9개이고 카테고리, 카카오 카테고리, 주소, 좌표가 들어 있다. 좌표를 안 보내면 distance와 placeId는 null이다")
	fun candidateShape() {
		val r = call("/user-quests/place-candidates?query=경복궁")
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.data.candidates.length()").value(1))
			.andExpect(jsonPath("$.data.candidates[0].kakaoPlaceId").value("18619553"))
			.andExpect(jsonPath("$.data.candidates[0].name").value("경복궁"))
			.andExpect(jsonPath("$.data.candidates[0].address").value("서울 종로구 세종로 1-1"))
			.andExpect(jsonPath("$.data.candidates[0].lat").value(37.577613288258206))
			.andExpect(jsonPath("$.data.candidates[0].lng").value(126.97689786832184))
			.andExpect(jsonPath("$.data.candidates[0].category").value("HERITAGE"))
			.andExpect(jsonPath("$.data.candidates[0].kakaoCategory").value("여행 > 관광,명소 > 고궁"))
			.andExpect(jsonPath("$.data.candidates[0].placeId").value(nullValue()))
			.andExpect(jsonPath("$.data.candidates[0].distance").value(nullValue()))
			.andReturn().response.getContentAsString(Charsets.UTF_8)
		assertThat(mapper.readTree(r).at("/data").propertyNames().toList()).containsExactly("candidates")
		assertThat(mapper.readTree(r).at("/data/candidates/0").propertyNames().toList()).containsExactly(
			"kakaoPlaceId", "name", "address", "lat", "lng", "category", "kakaoCategory", "placeId", "distance",
		)
	}

	@Test
	@DisplayName("lat, lng를 보내면 가까운 순이고 distance(m)가 채워진다")
	fun distanceAndOrder() {
		val items = candidates("/user-quests/place-candidates?query=카페&lat=37.5725&lng=126.9765")
		assertThat(items).isNotEmpty()
		val distances = items.map { it.at("/distance").asLong() }
		assertThat(distances).isSorted()
		assertThat(items.first().at("/name").asString()).isEqualTo("뽈뽈 테스트 카페 광화문점")
		assertThat(distances.first()).isZero()
	}

	@Test
	@DisplayName("대형 프랜차이즈 카페는 후보에서 빠진다: 브랜드로 검색해도 나오지 않고, 같은 분류의 다른 카페는 그대로 나온다")
	fun franchiseCafesExcluded() {
		assertThat(candidates("/user-quests/place-candidates?query=스타벅스")).isEmpty()
		val coffee = candidates("/user-quests/place-candidates?query=커피전문점").map { it.at("/name").asString() }
		assertThat(coffee).contains("어니언 안국(한옥 카페)", "뽈뽈 테스트 카페 광화문점").doesNotContain("스타벅스 중앙대점")
	}

	@Test
	@DisplayName("서울 밖(부산, 경기) 장소는 후보에서 빠진다")
	fun seoulOnly() {
		assertThat(candidates("/user-quests/place-candidates?query=해운대")).isEmpty()
		assertThat(candidates("/user-quests/place-candidates?query=광명")).isEmpty()
		val cafes = candidates("/user-quests/place-candidates?query=카페")
		assertThat(cafes).isNotEmpty()
		assertThat(cafes.map { it.at("/address").asString() }).allMatch { it.startsWith("서울") }
		assertThat(cafes.map { it.at("/name").asString() }).doesNotContain("광명 테스트 카페")
	}

	@Test
	@DisplayName("맞는 카테고리가 없는 장소(편의점)는 category가 null이고 kakaoCategory만 있다")
	fun noCategory() {
		val shop = candidates("/user-quests/place-candidates?query=편의점").single()
		assertThat(shop.at("/category").isNull).isTrue()
		assertThat(shop.at("/kakaoCategory").asString()).isEqualTo("가정,생활 > 편의점")
	}

	@Test
	@DisplayName("이미 뽈뽈에 있는(같은 카카오 장소 id의 활성) 장소는 placeId가 채워지고, 비활성 장소는 채워지지 않는다")
	fun existingPlaceId() {
		val activeId = savePlace("18619553", active = true)
		savePlace("781129546", active = false)
		assertThat(candidates("/user-quests/place-candidates?query=경복궁").single().at("/placeId").asLong()).isEqualTo(activeId)
		assertThat(candidates("/user-quests/place-candidates?query=북촌").single().at("/placeId").isNull).isTrue()
	}

	@Test
	@DisplayName("입력 오류는 COMMON400이고 data.errors에 필드가 담긴다: query 누락, 빈 query, 51자, lat만, 범위 밖")
	fun validation() {
		call("/user-quests/place-candidates").andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.code").value("COMMON400")).andExpect(jsonPath("$.data.errors[0].field").value("query"))
		call("/user-quests/place-candidates?query=").andExpect(status().isBadRequest).andExpect(jsonPath("$.data.errors[0].field").value("query"))
		call("/user-quests/place-candidates?query=${"가".repeat(51)}").andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.data.errors[0].field").value("query"))
		call("/user-quests/place-candidates?query=경복궁&lat=37.5").andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.data.errors[0].field").value("lng"))
		call("/user-quests/place-candidates?query=경복궁&lat=100&lng=126.9").andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.data.errors[0].field").value("lat"))
		call("/user-quests/place-candidates?query=경복궁&lat=abc&lng=126.9").andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.code").value("COMMON400"))
	}

	@Test
	@DisplayName("카카오 장애는 502 KAKAO502다")
	fun kakaoDown() {
		call("/user-quests/place-candidates?query=DEV-KAKAO-DOWN").andExpect(status().isBadGateway)
			.andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("KAKAO502"))
			.andExpect(jsonPath("$.data").value(nullValue()))
	}
}
