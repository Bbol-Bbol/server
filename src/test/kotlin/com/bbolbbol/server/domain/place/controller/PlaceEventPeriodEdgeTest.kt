package com.bbolbbol.server.domain.place.controller

import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate

/**
 * 기간 한정 장소(행사)의 가장자리 경우(H2, 고정 시계). [PlaceEventPeriodApiTest]에 없는 것만 본다.
 * - 시간대: 날짜는 한국 날짜로 나눈다(UTC 날짜가 아니다)
 * - 비활성이 기간보다 앞선다, 시작일이 종료일보다 늦은 잘못된 기간은 어느 날에도 열리지 않는다
 * - 행사가 끝난 뒤에도 그 방문의 사진 보너스(1시간 안)와 한줄평 쓰기는 된다(과거 기록은 기간을 보지 않는다)
 * 행사는 2026-12-12 ~ 2026-12-25. [DbFixture]의 장소는 모두 위도 37.58, 경도 126.98, 인증 반경 100m다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceEventPeriodEdgeTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var clock: MutableClock

	private lateinit var fx: DbFixture
	private val mapper = JsonMapper.builder().build()
	private val from: LocalDate = LocalDate.of(2026, 12, 12)
	private val until: LocalDate = LocalDate.of(2026, 12, 25)

	private var userId = 0L
	private var eventId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst("2026-12-18T12:00:00")
		userId = fx.user()
		eventId = fx.place("EVENT", "겨울축제", availableFrom = from, availableUntil = until, hot = HotType.CURATED)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	// ---- 도우미

	private fun call(request: MockHttpServletRequestBuilder): ResultActions =
		mvc.perform(request.header("Authorization", "Bearer ${jwt.createAccessToken(userId)}"))

	private fun json(r: ResultActions): JsonNode = mapper.readTree(r.andReturn().response.getContentAsString(Charsets.UTF_8))

	private fun listedIds(): List<Long> =
		json(call(get("/places?lat=37.58&lng=126.98&radius=300&size=200")).andExpect(status().isOk)).at("/data/places").toList()
			.map { it.at("/placeId").asLong() }

	private fun recommendedIds(): List<Long> =
		json(call(get("/places/recommendations?lat=37.58&lng=126.98&size=10")).andExpect(status().isOk)).at("/data/sections").toList()
			.flatMap { it.at("/places").toList() }.map { it.at("/placeId").asLong() }

	private fun detail(placeId: Long): ResultActions = call(get("/places/$placeId"))

	private fun accept(placeId: Long): ResultActions = call(post("/places/$placeId/quest"))

	private fun arrive(placeId: Long): ResultActions = call(
		post("/places/$placeId/completions").contentType(MediaType.APPLICATION_JSON)
			.content("""{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""),
	)

	private fun ResultActions.expectPlace404(): ResultActions =
		andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("PLACE404"))

	private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

	// ---- 시간대

	@Test
	@DisplayName("날짜는 한국 날짜로 나눈다: UTC 12-11 15:00(한국 12-12 00:00)에 열리고 UTC 12-25 15:00(한국 12-26 00:00)에 닫힌다")
	fun koreanDateBoundary() {
		for ((utc, open) in listOf(
			"2026-12-11T14:59:59Z" to false, // 한국 12-11 23:59:59, UTC로도 12-11
			"2026-12-11T15:00:00Z" to true, // 한국 12-12 00:00, UTC로는 아직 12-11
			"2026-12-25T14:59:59Z" to true, // 한국 12-25 23:59:59
			"2026-12-25T15:00:00Z" to false, // 한국 12-26 00:00, UTC로는 아직 12-25
		)) {
			clock.setInstant(Instant.parse(utc))
			assertThat(eventId in listedIds()).describedAs("목록 $utc").isEqualTo(open)
			assertThat(eventId in recommendedIds()).describedAs("추천 $utc").isEqualTo(open)
			if (open) detail(eventId).andExpect(status().isOk) else detail(eventId).expectPlace404()
		}
	}

	// ---- 비활성, 잘못된 기간

	@Test
	@DisplayName("비활성 행사는 기간 안이어도 없는 장소다: 목록, 추천에 없고 상세, 수락, 도착 인증이 PLACE404다")
	fun inactiveEventInsidePeriod() {
		val closed = fx.place("EVENT", "취소된축제", active = false, availableFrom = from, availableUntil = until, hot = HotType.CURATED)
		for (at in listOf("2026-12-12T00:00:00", "2026-12-18T12:00:00", "2026-12-25T23:59:59")) {
			clock.setKst(at)
			assertThat(listedIds()).describedAs("목록 $at").contains(eventId).doesNotContain(closed)
			assertThat(recommendedIds()).describedAs("추천 $at").contains(eventId).doesNotContain(closed)
			detail(closed).expectPlace404()
			accept(closed).expectPlace404()
			arrive(closed).expectPlace404()
		}
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE place_id = ?", closed)).isZero()
		assertThat(count("SELECT COUNT(*) FROM completions WHERE place_id = ?", closed)).isZero()
	}

	@Test
	@DisplayName("시작일이 종료일보다 늦은 잘못된 기간은 어느 날에도 열리지 않는다(시작일, 종료일, 그 사이 모두 PLACE404)")
	fun invertedPeriodNeverOpen() {
		val broken = fx.place("EVENT", "뒤집힌행사", availableFrom = LocalDate.of(2026, 12, 20), availableUntil = LocalDate.of(2026, 12, 15))
		for (at in listOf("2026-12-15T12:00:00", "2026-12-17T12:00:00", "2026-12-20T12:00:00")) {
			clock.setKst(at)
			assertThat(listedIds()).describedAs("목록 $at").doesNotContain(broken)
			detail(broken).expectPlace404()
			accept(broken).expectPlace404()
			arrive(broken).expectPlace404()
		}
	}

	// ---- 끝난 행사의 지난 방문

	@Test
	@DisplayName("종료일 23:30에 인증하고 행사가 끝난 다음 날 00:10에 사진을 올리면 보너스 50점을 받는다(사진 기한 1시간은 기간과 상관없다)")
	fun photoBonusAfterEventEnded() {
		clock.setKst("2026-12-25T23:30:00")
		val completionId = json(arrive(eventId).andExpect(status().isCreated)).at("/data/completionId").asLong()

		clock.setKst("2026-12-26T00:10:00")
		detail(eventId).expectPlace404()
		mvc.perform(
			multipart("/completions/$completionId/photo")
				.file(MockMultipartFile("photo", "quest.jpg", "image/jpeg", ImageTestSupport.jpeg()))
				.header("Authorization", "Bearer ${jwt.createAccessToken(userId)}"),
		)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(50))
			.andExpect(jsonPath("$.data.totalPoint").value(550))
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE completion_id = ? AND type = 'PHOTO_BONUS'", completionId)).isEqualTo(1)
	}

	@Test
	@DisplayName("끝난 행사의 지난 방문에도 한줄평을 쓸 수 있고(201), 그 한줄평이 목록에 내 것으로 나온다")
	fun writeReviewAfterEventEnded() {
		clock.setKst("2026-12-25T15:00:00")
		val completionId = json(arrive(eventId).andExpect(status().isCreated)).at("/data/completionId").asLong()

		clock.setKst("2026-12-27T10:00:00")
		detail(eventId).expectPlace404()
		call(get("/places/$eventId/reviews"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.canWrite").value(true))
			.andExpect(jsonPath("$.data.writableVisits[0].completionId").value(completionId))

		call(post("/completions/$completionId/review").contentType(MediaType.APPLICATION_JSON).content("""{"content":"불빛이 예뻤어요"}"""))
			.andExpect(status().isCreated)

		call(get("/places/$eventId/reviews"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.totalCount").value(1))
			.andExpect(jsonPath("$.data.canWrite").value(false))
			.andExpect(jsonPath("$.data.items[0].content").value("불빛이 예뻤어요"))
			.andExpect(jsonPath("$.data.items[0].isMine").value(true))
	}
}
