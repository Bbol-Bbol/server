package com.bbolbbol.server.domain.place.controller

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.place.service.VisitorStatsFactory
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime

/**
 * GET /places/{placeId}의 visitorStats(다녀간 사람들). 방문자 수와 키워드는 항상 주고,
 * 연령대·성별·관심사 구성은 방문자가 [VisitorStatsFactory.MIN_VISITORS_FOR_STATS]명 이상일 때만 준다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlaceDetailVisitorStatsApiTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var objectMapper: JsonMapper

	private lateinit var fx: DbFixture
	private var me = 0L
	private var placeId = 0L
	private val day = LocalDateTime.of(2026, 11, 1, 10, 0)

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		me = fx.user()
		placeId = fx.place("CAFE", "찻집")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun stats(): JsonNode {
		val body = mvc.perform(get("/places/$placeId").header("Authorization", "Bearer ${jwt.createAccessToken(me)}"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.visitorStats").exists())
			.andReturn().response.contentAsString
		return objectMapper.readTree(body).at("/data/visitorStats")
	}

	/** 연령대·성별(null이면 안 정함)과 관심 카테고리를 정한 사용자가 이 장소를 인증한다. 반환값은 (사용자 id, 인증 id). */
	private fun visitor(age: String?, gender: String?, vararg interests: String, at: LocalDateTime = day): Pair<Long, Long> {
		val u = fx.user()
		jdbc.update("UPDATE users SET age_group = ?, gender = ? WHERE id = ?", age, gender, u)
		interests.forEachIndexed { i, code ->
			jdbc.update("INSERT INTO user_interests (user_id, category_code, sort_order) VALUES (?, ?, ?)", u, code, i)
		}
		return u to fx.completion(u, placeId, at)
	}

	/** 한줄평을 직접 넣는다(hidden이면 신고로 숨겨진 한줄평). */
	private fun review(visit: Pair<Long, Long>, vararg tags: String, hidden: Boolean = false) {
		val (userId, completionId) = visit
		jdbc.update(
			"INSERT INTO place_reviews (user_id, place_id, completion_id, content, created_at, updated_at, hidden) VALUES (?, ?, ?, NULL, ?, ?, ?)",
			userId, placeId, completionId, day, day, hidden,
		)
		val reviewId = jdbc.queryForObject("SELECT id FROM place_reviews WHERE completion_id = ?", Long::class.java, completionId)!!
		tags.forEach { jdbc.update("INSERT INTO place_review_tags (review_id, tag_code) VALUES (?, ?)", reviewId, it) }
	}

	private fun JsonNode.pairs(key: String): List<Pair<String, Int>> =
		toList().map { it.get(key).asString() to it.get("ratio").asInt() }

	@Test
	@DisplayName("아무도 안 다녀갔으면 방문자 0명, 구성은 null, 키워드는 빈 목록이다")
	fun noVisitors() {
		val s = stats()
		assertEquals(0, s.get("visitorCount").asLong())
		assertEquals(VisitorStatsFactory.MIN_VISITORS_FOR_STATS, s.get("minVisitorsForStats").asInt())
		assertEquals(true, s.get("demographics").isNull)
		assertEquals(0, s.get("topKeywords").size())
	}

	@Test
	@DisplayName("방문자가 기준보다 적으면 구성은 null이지만 방문자 수와 키워드는 준다")
	fun fewVisitorsHideDemographics() {
		val first = visitor("TWENTIES", "MALE", "CAFE")
		repeat(3) { visitor("TWENTIES", "FEMALE") }
		review(first, "QUIET")

		val s = stats()
		assertEquals(4, s.get("visitorCount").asLong())
		assertEquals(true, s.get("demographics").isNull)
		assertEquals(listOf("QUIET" to 1L), s.get("topKeywords").toList().map { it.get("code").asString() to it.get("count").asLong() })
		assertEquals("조용해요", s.at("/topKeywords/0/name").asString())
	}

	@Test
	@DisplayName("방문자가 기준 이상이면 연령대·성별·관심사 비율을 준다(같은 사람 재방문은 한 명, 탈퇴한 사람은 빼고, 모르는 값은 비율에서 뺀다)")
	fun demographics() {
		val (again, _) = visitor("TWENTIES", "MALE", "CAFE", "PARK")
		fx.completion(again, placeId, day.plusDays(1)) // 재방문해도 한 명
		visitor("TWENTIES", "MALE", "CAFE", "PARK")
		visitor("TWENTIES", "MALE", "CAFE", "MOVIE")
		visitor("TWENTIES", "FEMALE", "CAFE")
		visitor("THIRTIES", "FEMALE", "HERITAGE")
		visitor("UNDISCLOSED", null) // 예전 사용자: 방문자 수에는 들어가고 비율에서는 빠진다
		val (withdrawn, _) = visitor("FORTIES", "MALE", "PARK")
		jdbc.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", withdrawn)

		val s = stats()
		assertEquals(6, s.get("visitorCount").asLong())
		val d = s.get("demographics")
		assertEquals("TWENTIES", d.at("/topGroup/ageGroup").asString())
		assertEquals("MALE", d.at("/topGroup/gender").asString())
		assertEquals("20대 남성", d.at("/topGroup/label").asString())
		assertEquals(50, d.at("/topGroup/ratio").asInt())
		// 비율은 방문자 6명 대비 반올림
		assertEquals(listOf("TWENTIES" to 67, "THIRTIES" to 17), d.get("ageRatios").pairs("ageGroup"))
		assertEquals(listOf("20대", "30대"), d.get("ageRatios").toList().map { it.get("label").asString() })
		assertEquals(listOf("MALE" to 50, "FEMALE" to 33), d.get("genderRatios").pairs("gender"))
		assertEquals(listOf("남성", "여성"), d.get("genderRatios").toList().map { it.get("label").asString() })
		// 많은 순으로 3개, 같으면 카테고리 순서(MOVIE가 HERITAGE보다 앞)
		assertEquals(listOf("CAFE" to 67, "PARK" to 33, "MOVIE" to 17), d.get("visitorInterests").pairs("category"))
		assertEquals(listOf("카페", "공원", "영화관"), d.get("visitorInterests").toList().map { it.get("label").asString() })
	}

	@Test
	@DisplayName("연령대·성별을 둘 다 아는 방문자가 없으면 topGroup은 null이다")
	fun noTopGroupWithoutKnownPairs() {
		repeat(3) { visitor("TWENTIES", null) }
		repeat(2) { visitor(null, "FEMALE") }

		val d = stats().get("demographics")
		assertEquals(true, d.get("topGroup").isNull)
		assertEquals(listOf("TWENTIES" to 60), d.get("ageRatios").pairs("ageGroup"))
		assertEquals(listOf("FEMALE" to 40), d.get("genderRatios").pairs("gender"))
		assertEquals(0, d.get("visitorInterests").size())
	}

	@Test
	@DisplayName("키워드는 많은 순으로 3개, 같으면 키워드 순서이고 숨긴 한줄평은 세지 않는다")
	fun topKeywords() {
		review(visitor("TWENTIES", "MALE"), "QUIET", "COZY")
		review(visitor("TWENTIES", "MALE"), "QUIET", "VIEW")
		review(visitor("TWENTIES", "MALE"), "COZY", "PHOTO_SPOT")
		review(visitor("TWENTIES", "MALE"), "VIEW", "WALK", hidden = true) // 세면 VIEW가 2개가 된다

		val keywords = stats().get("topKeywords").toList()
		assertEquals(
			listOf("COZY" to 2L, "QUIET" to 2L, "PHOTO_SPOT" to 1L),
			keywords.map { it.get("code").asString() to it.get("count").asLong() },
		)
		assertEquals(listOf("아늑해요", "조용해요", "사진 명소"), keywords.map { it.get("name").asString() })
	}
}
