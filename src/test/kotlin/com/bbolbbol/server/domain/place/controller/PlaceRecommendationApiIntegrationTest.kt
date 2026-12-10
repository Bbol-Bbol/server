package com.bbolbbol.server.domain.place.controller

import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.place.service.RecommendationProperties
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.AllUsersActiveConfig
import com.bbolbbol.server.support.DbFixture
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AllUsersActiveConfig::class)
@Transactional
class PlaceRecommendationApiIntegrationTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var em: EntityManager
	@Autowired lateinit var recommendationProperties: RecommendationProperties
	private lateinit var fx: DbFixture

	private val lat = 37.5759
	private val lng = 126.9768
	private val mapper = JsonMapper.builder().build()
	private val url = "/places/recommendations?lat=$lat&lng=$lng"

	private fun save(
		code: String, name: String, dLat: Double, hot: HotType?,
		active: Boolean = true, reward: Int? = null,
	): Place = places.saveAndFlush(
		Place(
			category = categories.findAll().first { it.code == code }, name = name, address = "서울 종로구 테스트 1",
			roadAddress = null, phone = null, lat = lat + dLat, lng = lng, radiusM = 120, notifyRadiusM = 250,
			rewardPoint = reward, kakaoPlaceId = "r-$name", kakaoPlaceUrl = "https://place.map.kakao.com/r-$name",
			hotType = hot, active = active,
		),
	)

	@BeforeEach
	fun fixtures() {
		fx = DbFixture(jdbc, userService, places, categories)
		save("CAFE", "중간추천", 0.0045, HotType.CURATED)
		save("PARK", "가까운추천", 0.0009, HotType.CURATED, reward = 300)
		save("CAFE", "멀리추천", 0.0135, HotType.CURATED)
		save("CAFE", "일반", 0.0001, null)
		save("CAFE", "폐업추천", 0.0002, HotType.CURATED, active = false)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	/** 기본 사용자 7은 DB에 없어서 온보딩 정보가 없다(뽈뽈 추천 구역만 나온다) */
	private fun authed(u: String, userId: Long = 7L): ResultActionsDsl =
		mvc.get(u) { header("Authorization", "Bearer ${jwt.createAccessToken(userId)}") }

	/** 뽈뽈 추천 구역의 장소 목록 */
	private fun ResultActionsDsl.curated(): List<JsonNode> =
		body().at("/data/sections").toList().single { it.get("type").asString() == "CURATED" }.get("places").toList()

	private fun ResultActionsDsl.body() =
		mapper.readTree(andReturn().response.getContentAsString(Charsets.UTF_8))

	@Test
	@DisplayName("CURATED 활성 장소만, 거리순으로 돌려준다")
	fun onlyCuratedByDistance() {
		val r = authed("$url&size=10")
		r.andExpect {
			status { isOk() }
			jsonPath("$.success") { value(true) }
			jsonPath("$.code") { value("COMMON200") }
		}
		assertEquals(listOf("CURATED"), r.body().at("/data/sections").toList().map { it.get("type").asString() })
		val ps = r.curated()
		// 테스트 프로파일에 시드가 없다면 3곳, 있어도 우리가 만든 곳의 상대 순서는 거리순이다.
		val mine = ps.map { it.get("name").asString() }.filter { it.endsWith("추천") }
		assertEquals(listOf("가까운추천", "중간추천", "멀리추천"), mine)
		assertTrue(ps.none { it.get("name").asString() in setOf("일반", "폐업추천") })
		ps.forEach { assertEquals("CURATED", it.get("hotType").asString()) }
	}

	@Test
	@DisplayName("JSON 키: 구역은 type/title/category/places, 장소는 장소 요약 필드 + reason + badges, isHot/isCompleted/isAccepted 키 고정")
	fun exactKeys() {
		val section = authed("$url&size=10").body().at("/data/sections/0")
		assertEquals(listOf("type", "title", "category", "places"), section.propertyNames().toList())
		val first = section.get("places").first { it.get("name").asString() == "가까운추천" }
		assertEquals(
			listOf(
				"placeId", "name", "category", "lat", "lng", "distance", "radius", "notifyRadius", "rewardPoint",
				"expectedPoint", "isHot", "hotType", "visitedBefore", "isCompleted", "isAccepted", "availableFrom", "availableUntil",
				"reason", "badges",
			),
			first.propertyNames().toList(),
		)
		assertEquals(300, first.get("rewardPoint").asInt())
		assertEquals(300, first.get("expectedPoint").asInt())
		assertEquals(true, first.get("isHot").asBoolean())
		assertEquals(false, first.get("isCompleted").asBoolean())
		assertEquals(false, first.get("isAccepted").asBoolean())
		assertEquals(120, first.get("radius").asInt())
		assertEquals(250, first.get("notifyRadius").asInt())
		assertEquals(100L, first.get("distance").asLong())
		assertTrue(first.get("reason").asString().isNotBlank())
		assertEquals(listOf("CURATED" to "뽈뽈 추천"), first.get("badges").toList().map { it.get("type").asString() to it.get("label").asString() })
	}

	@Test
	@DisplayName("반경: application.yml 기본값 2km/3km, 2km 안에서 채우면 2km 밖은 안 나오고 못 채우면 3km 안까지, 3km 밖은 끝까지 안 나온다")
	fun radius() {
		assertEquals(RecommendationProperties(radiusM = 2000, fallbackRadiusM = 3000), recommendationProperties)
		save("CAFE", "2.5km추천", 0.0225, HotType.CURATED)
		save("CAFE", "3.5km추천", 0.0315, HotType.CURATED)
		fun mine(size: Int) = authed("$url&size=$size").curated().map { it.get("name").asString() }.filter { it.endsWith("추천") }
		// 2km 안 뽈뽈 추천이 3곳(0.1km, 0.5km, 1.5km)이라 size 3은 2km 안에서 채운다
		assertEquals(listOf("가까운추천", "중간추천", "멀리추천"), mine(3))
		// size 10은 2km 안에서 못 채워 3km 안까지 본다(거리순 그대로). 3.5km는 빠진다.
		assertEquals(listOf("가까운추천", "중간추천", "멀리추천", "2.5km추천"), mine(10))
	}

	@Test
	@DisplayName("구역마다 size 기본 3 이하, size=1이면 1개")
	fun sizeLimits() {
		assertTrue(authed(url).curated().size <= 3)
		assertEquals(1, authed("$url&size=1").curated().size)
	}

	@Test
	@DisplayName("추천 후보가 없으면 빈 sections")
	fun empty() {
		places.deleteAll()
		places.flush()
		authed(url).andExpect {
			status { isOk() }
			jsonPath("$.data.sections") { isArray() }
			jsonPath("$.data.sections") { isEmpty() }
		}
	}

	@Test
	@DisplayName("온보딩 정보로 구역을 나눈다: 최근 30일 그룹별 3명 이상 인증한 곳이 인기, 관심 카테고리 구역, 배지는 목록과 상세가 같다")
	fun personalizedSections() {
		val me = fx.user()
		jdbc.update("UPDATE users SET age_group = 'TWENTIES', gender = 'MALE' WHERE id = ?", me)
		jdbc.update("INSERT INTO user_interests (user_id, category_code, sort_order) VALUES (?, 'PARK', 0)", me)
		val hot = save("CAFE", "인기카페", 0.0030, null).id!!
		val few = save("CAFE", "두명카페", 0.0031, null).id!!
		val old = save("CAFE", "옛날카페", 0.0032, null).id!!
		fun visitor(age: String, gender: String) = fx.user().also {
			jdbc.update("UPDATE users SET age_group = ?, gender = ? WHERE id = ?", age, gender, it)
		}
		val recent = LocalDateTime.now().minusDays(2)
		repeat(3) { val u = visitor("TWENTIES", "MALE"); fx.completion(u, hot, recent); fx.completion(u, old, recent.minusDays(40)) }
		repeat(2) { fx.completion(visitor("TWENTIES", "MALE"), few, recent) }
		val withdrawn = visitor("TWENTIES", "MALE") // 탈퇴한 사람은 세지 않는다
		jdbc.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", withdrawn)
		fx.completion(withdrawn, few, recent)
		repeat(3) { fx.completion(visitor("TWENTIES", "FEMALE"), few, recent) } // 20대는 5명, 남성은 2명
		// 사용자는 JPA로 만들고 연령대·성별은 jdbc로 바꿨으므로, 캐시된 엔티티 대신 DB 값을 읽게 비운다
		em.flush()
		em.clear()

		val sections = authed("$url&size=10", me).body().at("/data/sections").toList()
		fun section(type: String) = sections.filter { it.get("type").asString() == type }
		fun names(s: JsonNode): List<String> = s.get("places").toList().map { it.get("name").asString() }
		assertEquals(listOf("AGE_GENDER", "INTEREST", "AGE", "GENDER", "CURATED"), sections.map { it.get("type").asString() }.distinct())
		assertEquals("20대 남성에게 인기", section("AGE_GENDER").single().get("title").asString())
		assertEquals(listOf("인기카페"), names(section("AGE_GENDER").single()).filter { it.endsWith("카페") })
		assertEquals(listOf("두명카페", "인기카페"), names(section("AGE").single()).filter { it.endsWith("카페") }) // 5명 > 3명
		assertEquals(listOf("인기카페"), names(section("GENDER").single()).filter { it.endsWith("카페") })
		assertEquals("PARK", section("INTEREST").single().get("category").asString())
		assertEquals(listOf("가까운추천"), names(section("INTEREST").single()).filter { it.endsWith("추천") })

		val badge = section("AGE_GENDER").single().get("places").first { it.get("placeId").asLong() == hot }.get("badges")
		val expected = listOf("AGE_GENDER_POPULAR" to "20대 남성 인기", "AGE_POPULAR" to "20대 인기", "GENDER_POPULAR" to "남성 인기")
		assertEquals(expected, badge.toList().map { it.get("type").asString() to it.get("label").asString() })
		val detail = authed("/places/$hot", me).body().at("/data/badges")
		assertEquals(expected, detail.toList().map { it.get("type").asString() to it.get("label").asString() })
		// 근거가 없는 장소의 상세 배지는 빈 배열
		assertEquals(0, authed("/places/$old", me).body().at("/data/badges").size())
	}

	@Test
	@DisplayName("lat 누락, lng 범위 오류, size 0/11/문자는 COMMON400")
	fun validation() {
		authed("/places/recommendations?lng=$lng").andExpect {
			status { isBadRequest() }
			jsonPath("$.code") { value("COMMON400") }
			jsonPath("$.data.errors[0].field") { value("lat") }
		}
		authed("/places/recommendations?lat=$lat&lng=181").andExpect {
			status { isBadRequest() }
			jsonPath("$.data.errors[0].field") { value("lng") }
		}
		listOf(0, 11).forEach {
			authed("$url&size=$it").andExpect {
				status { isBadRequest() }
				jsonPath("$.code") { value("COMMON400") }
				jsonPath("$.data.errors[0].field") { value("size") }
			}
		}
		authed("$url&size=abc").andExpect { status { isBadRequest() } }
	}

	@Test
	@DisplayName("토큰이 없거나 잘못되면 AUTH401")
	fun unauthorized() {
		mvc.get(url).andExpect {
			status { isUnauthorized() }
			jsonPath("$.code") { value("AUTH401") }
		}
		mvc.get(url) { header("Authorization", "Bearer bad") }.andExpect {
			status { isUnauthorized() }
			jsonPath("$.code") { value("AUTH401") }
		}
	}

	@Test
	@DisplayName("/places/{placeId}와 경로가 겹치지 않는다")
	fun routeDoesNotClash() {
		authed(url).andExpect { status { isOk() } }
		authed("/places/999999").andExpect {
			status { isNotFound() }
			jsonPath("$.code") { value("PLACE404") }
		}
	}
}
