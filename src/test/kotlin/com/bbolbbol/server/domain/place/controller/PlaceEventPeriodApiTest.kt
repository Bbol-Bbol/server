package com.bbolbbol.server.domain.place.controller

import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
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
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate

/**
 * 기간 한정 장소(행사) 통합 테스트(H2). 행사는 2026-12-12 ~ 2026-12-25에 열리고, 시계(MutableClock, 한국 시간)를 옮겨 기간 전, 중, 후를 본다.
 * "지금 열린 장소" 규칙: 활성이고 오늘이 기간(양 끝 포함) 안이다. 기간이 없는(null) 장소는 예전과 똑같이 동작한다.
 * [DbFixture]의 장소는 모두 위도 37.58, 경도 126.98, 인증 반경 100m다. 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 정리한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceEventPeriodApiTest {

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
	private var eventId = 0L // EVENT 500점, 뽈뽈 추천, 12-12 ~ 12-25
	private var parkId = 0L // 기간 없는 일반 장소(뽈뽈 추천)

	private companion object {
		const val BEFORE = "2026-12-11T23:59:59" // 시작 전날
		const val FIRST_DAY = "2026-12-12T00:00:00"
		const val MIDDLE = "2026-12-18T12:00:00"
		const val LAST_DAY = "2026-12-25T23:59:59"
		const val AFTER = "2026-12-26T00:00:00" // 끝난 다음 날
		const val POSTER = "https://example.com/poster.jpg"
	}

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst(MIDDLE)
		userId = fx.user()
		eventId = fx.place("EVENT", "겨울축제", availableFrom = from, availableUntil = until, hot = HotType.CURATED, imageUrl = POSTER)
		parkId = fx.place("PARK", "늘열린공원", hot = HotType.CURATED)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	// ---- 도우미

	private fun call(request: MockHttpServletRequestBuilder, asUser: Long = userId): ResultActions =
		mvc.perform(request.header("Authorization", "Bearer ${jwt.createAccessToken(asUser)}"))

	private fun data(r: ResultActions): JsonNode =
		mapper.readTree(r.andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)).at("/data")

	/** 주변 장소 목록에서 그 장소의 항목. 없으면 null. */
	private fun listed(placeId: Long): JsonNode? =
		data(call(get("/places?lat=37.58&lng=126.98&radius=300&size=200"))).at("/places").toList()
			.singleOrNull { it.at("/placeId").asLong() == placeId }

	/** 추천의 뽈뽈 추천 구역에서 그 장소의 카드. 없으면 null. */
	private fun recommended(placeId: Long): JsonNode? =
		data(call(get("/places/recommendations?lat=37.58&lng=126.98&size=10"))).at("/sections").toList()
			.filter { it.at("/type").asString() == "CURATED" }
			.flatMap { it.at("/places").toList() }
			.singleOrNull { it.at("/placeId").asLong() == placeId }

	private fun detail(placeId: Long): ResultActions = call(get("/places/$placeId"))

	private fun accept(placeId: Long): ResultActions = call(post("/places/$placeId/quest"))

	/** 장소 위치에서 하는 도착 인증. */
	private fun arrive(placeId: Long, asUser: Long = userId): ResultActions = call(
		post("/places/$placeId/completions").contentType(MediaType.APPLICATION_JSON)
			.content("""{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""),
		asUser,
	)

	/** 인기 장소 랭킹의 (placeId, rank) 목록. */
	private fun placeRanking(query: String): List<Pair<Long, Int>> =
		data(call(get("/rankings/places?$query"))).at("/rankings").toList().map { it.at("/placeId").asLong() to it.at("/rank").asInt() }

	private fun ResultActions.expectPlace404(): ResultActions =
		andExpect(status().isNotFound).andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("PLACE404"))

	private fun badgeTypes(node: JsonNode): List<String> = node.at("/badges").toList().map { it.at("/type").asString() }

	// ---- 목록, 추천, 상세

	@Test
	@DisplayName("행사는 기간 안에만 목록, 추천, 상세에 나온다: 시작 전날과 끝난 다음 날에는 없고, 시작일과 종료일 당일에는 있다. 일반 장소는 늘 있다")
	fun visibleOnlyInsidePeriod() {
		for ((at, open) in listOf(BEFORE to false, FIRST_DAY to true, MIDDLE to true, LAST_DAY to true, AFTER to false)) {
			clock.setKst(at)
			assertThat(listed(eventId) != null).describedAs("목록 $at").isEqualTo(open)
			assertThat(recommended(eventId) != null).describedAs("추천 $at").isEqualTo(open)
			if (open) detail(eventId).andExpect(status().isOk) else detail(eventId).expectPlace404()

			assertThat(listed(parkId)).describedAs("일반 장소 목록 $at").isNotNull()
			assertThat(recommended(parkId)).describedAs("일반 장소 추천 $at").isNotNull()
			detail(parkId).andExpect(status().isOk)
		}
	}

	@Test
	@DisplayName("카테고리로 걸러도 같다: category=EVENT는 기간 안에만 행사를 돌려준다")
	fun categoryFilter() {
		fun eventIds() = data(call(get("/places?lat=37.58&lng=126.98&radius=300&size=200&category=EVENT"))).at("/places").toList()
			.map { it.at("/placeId").asLong() }

		assertThat(eventIds()).containsExactly(eventId)
		clock.setKst(AFTER)
		assertThat(eventIds()).isEmpty()
	}

	@Test
	@DisplayName("기간이 한쪽만 있는 장소: 시작일만 있으면 그날부터 계속, 종료일만 있으면 그날까지 나온다")
	fun openEndedPeriods() {
		val fromOnly = fx.place("EVENT", "상설전시", availableFrom = from)
		val untilOnly = fx.place("EVENT", "마감전시", availableUntil = until)

		clock.setKst(BEFORE)
		assertThat(listed(fromOnly)).isNull()
		detail(fromOnly).expectPlace404()
		assertThat(listed(untilOnly)).isNotNull()

		clock.setKst(FIRST_DAY)
		assertThat(listed(fromOnly)).isNotNull()

		clock.setKst("2027-06-01T12:00:00")
		assertThat(listed(fromOnly)).isNotNull()
		detail(fromOnly).andExpect(status().isOk)
		assertThat(listed(untilOnly)).isNull()
		detail(untilOnly).expectPlace404()
	}

	// ---- 응답 필드와 배지

	@Test
	@DisplayName("행사의 응답: 목록, 추천, 상세에 availableFrom, availableUntil이 날짜 글자로 나오고 상세에는 imageUrl이 있으며, 점수는 EVENT 카테고리의 500점이다")
	fun eventFields() {
		val item = listed(eventId)!!
		assertThat(item.at("/category").asString()).isEqualTo("EVENT")
		assertThat(item.at("/rewardPoint").asInt()).isEqualTo(500)
		assertThat(item.at("/expectedPoint").asInt()).isEqualTo(500)
		assertThat(item.at("/hotType").asString()).isEqualTo("CURATED")
		assertThat(item.at("/availableFrom").asString()).isEqualTo("2026-12-12")
		assertThat(item.at("/availableUntil").asString()).isEqualTo("2026-12-25")
		assertThat(item.has("imageUrl")).isFalse()

		val card = recommended(eventId)!!
		assertThat(card.at("/availableFrom").asString()).isEqualTo("2026-12-12")
		assertThat(card.at("/availableUntil").asString()).isEqualTo("2026-12-25")
		assertThat(card.has("imageUrl")).isFalse()

		detail(eventId)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.category").value("EVENT"))
			.andExpect(jsonPath("$.data.categoryName").value("행사"))
			.andExpect(jsonPath("$.data.rewardPoint").value(500))
			.andExpect(jsonPath("$.data.availableFrom").value("2026-12-12"))
			.andExpect(jsonPath("$.data.availableUntil").value("2026-12-25"))
			.andExpect(jsonPath("$.data.imageUrl").value(POSTER))
	}

	@Test
	@DisplayName("EVENT 배지: 종료일이 있는 장소는 상세와 추천의 배지 맨 앞에 \"12/25까지\"가 붙는다. 종료일이 없으면 붙지 않는다")
	fun eventBadge() {
		detail(eventId)
			.andExpect(jsonPath("$.data.badges.length()").value(2))
			.andExpect(jsonPath("$.data.badges[0].type").value("EVENT"))
			.andExpect(jsonPath("$.data.badges[0].label").value("12/25까지"))
			.andExpect(jsonPath("$.data.badges[1].type").value("CURATED"))
			.andExpect(jsonPath("$.data.badges[1].label").value("뽈뽈 추천"))
		val card = recommended(eventId)!!
		assertThat(badgeTypes(card)).containsExactly("EVENT", "CURATED")
		assertThat(card.at("/badges/0/label").asString()).isEqualTo("12/25까지")

		// 달과 날에 0을 채우지 않는다
		val newYear = fx.place("EVENT", "새해행사", availableUntil = LocalDate.of(2027, 1, 5))
		detail(newYear).andExpect(jsonPath("$.data.badges[0].label").value("1/5까지"))

		// 시작일만 있는 장소와 일반 장소에는 EVENT 배지가 없다
		val fromOnly = fx.place("EVENT", "상설전시", availableFrom = from)
		detail(fromOnly).andExpect(jsonPath("$.data.badges.length()").value(0))
		assertThat(badgeTypes(recommended(parkId)!!)).containsExactly("CURATED")
	}

	@Test
	@DisplayName("기간이 없는 장소는 예전과 같다: availableFrom, availableUntil, imageUrl이 null이고 배지와 점수가 그대로다")
	fun plainPlaceUnchanged() {
		val item = listed(parkId)!!
		assertThat(item.at("/availableFrom").isNull).isTrue()
		assertThat(item.at("/availableUntil").isNull).isTrue()
		assertThat(item.at("/rewardPoint").asInt()).isEqualTo(100)
		val card = recommended(parkId)!!
		assertThat(card.at("/availableFrom").isNull).isTrue()
		assertThat(card.at("/availableUntil").isNull).isTrue()
		detail(parkId)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.availableFrom").value(null as Any?))
			.andExpect(jsonPath("$.data.availableUntil").value(null as Any?))
			.andExpect(jsonPath("$.data.imageUrl").value(null as Any?))
			.andExpect(jsonPath("$.data.badges.length()").value(1))
			.andExpect(jsonPath("$.data.badges[0].type").value("CURATED"))
		accept(parkId).andExpect(status().isCreated)
		arrive(parkId).andExpect(status().isCreated).andExpect(jsonPath("$.data.earnedPoint").value(100))
	}

	// ---- 수락, 도착 인증

	@Test
	@DisplayName("기간 밖의 행사는 상세, 퀘스트 수락, 도착 인증이 모두 PLACE404이고 아무것도 저장하지 않는다")
	fun outsidePeriodIsPlace404() {
		for (at in listOf(BEFORE, AFTER)) {
			clock.setKst(at)
			detail(eventId).expectPlace404()
			accept(eventId).expectPlace404()
			arrive(eventId).expectPlace404()
		}
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quest_acceptances WHERE place_id = ?", Int::class.java, eventId)).isZero()
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM completions WHERE place_id = ?", Int::class.java, eventId)).isZero()
	}

	@Test
	@DisplayName("기간 안에는 수락하고 인증할 수 있다: 시작일과 종료일 당일에도 되고 500점을 받는다")
	fun acceptAndArriveInsidePeriod() {
		clock.setKst(FIRST_DAY)
		accept(eventId).andExpect(status().isCreated)
		arrive(eventId).andExpect(status().isCreated).andExpect(jsonPath("$.data.earnedPoint").value(500))

		clock.setKst(LAST_DAY)
		accept(eventId).andExpect(status().isCreated)
		// 재방문이라 절반
		arrive(eventId).andExpect(status().isCreated).andExpect(jsonPath("$.data.earnedPoint").value(250))
	}

	@Test
	@DisplayName("진행 중인 퀘스트 목록: 수락한 행사의 기간이 끝나면 목록에서 빠지고 일반 장소의 퀘스트는 남는다")
	fun endedEventLeavesInProgressList() {
		fun inProgress() = data(call(get("/users/me/quests"))).at("/quests").toList().map { it.at("/placeId").asLong() }

		accept(eventId).andExpect(status().isCreated)
		accept(parkId).andExpect(status().isCreated)
		assertThat(inProgress()).containsExactly(eventId, parkId)

		// 수락은 하루 단위라 날짜를 넘기면 둘 다 만료된다. 행사만 빠지는지 보려고 같은 날에 행사를 어제 끝난 것으로 바꾼다
		jdbc.update("UPDATE places SET available_until = ? WHERE id = ?", LocalDate.of(2026, 12, 17), eventId)
		assertThat(inProgress()).containsExactly(parkId)
		assertThat(listed(eventId)).isNull()
	}

	// ---- 지난 행사의 기록

	@Test
	@DisplayName("지난 행사의 인증 기록은 남는다: 행사가 끝나 상세는 PLACE404여도 내 기록, 인증 카드, 포인트 내역, 사용자 랭킹 점수는 그대로다. 인기 장소 랭킹에서만 빠진다")
	fun pastEventRecordsRemain() {
		clock.setKst("2026-12-25T15:00:00")
		val completionId = mapper.readTree(
			arrive(eventId).andExpect(status().isCreated).andReturn().response.getContentAsString(Charsets.UTF_8),
		).at("/data/completionId").asLong()

		clock.setKst("2026-12-26T10:00:00") // 같은 주(월 12-21 ~ 일 12-27)의 다음 날
		detail(eventId).expectPlace404()
		assertThat(listed(eventId)).isNull()

		val log = data(call(get("/users/me/completions"))).at("/completions").toList()
		assertThat(log).hasSize(1)
		assertThat(log[0].at("/completionId").asLong()).isEqualTo(completionId)
		assertThat(log[0].at("/placeId").asLong()).isEqualTo(eventId)
		assertThat(log[0].at("/placeName").asString()).startsWith("겨울축제")
		assertThat(log[0].at("/category").asString()).isEqualTo("EVENT")
		assertThat(log[0].at("/earnedPoint").asInt()).isEqualTo(500)

		call(get("/completions/$completionId/card")).andExpect(status().isOk)

		val histories = data(call(get("/users/me/point-histories"))).at("/histories").toList()
		assertThat(histories.map { it.at("/point").asInt() }).containsExactly(500)

		val ranking = data(call(get("/rankings/users?period=WEEK")))
		assertThat(ranking.at("/me/point").asLong()).isEqualTo(500)
		assertThat(ranking.at("/me/completionCount").asLong()).isEqualTo(1)

		// 인기 장소 랭킹은 "가 볼 곳" 목록이라 끝난 행사는 같은 주의 기록이 있어도 싣지 않는다(누르면 PLACE404가 되므로)
		assertThat(placeRanking("period=WEEK&category=EVENT")).isEmpty()
		assertThat(placeRanking("period=WEEK")).isEmpty()
	}

	// ---- 인기 장소 랭킹

	@Test
	@DisplayName("인기 장소 랭킹은 오늘 열린 행사만 싣는다: 기간 중(종료일 포함)에는 나오고, 아직 열지 않았거나 끝난 행사는 빠지며 남은 장소로 순위를 다시 매긴다")
	fun placeRankingListsOnlyEventsOpenToday() {
		// 12-18(금): 행사 2회(두 사람), 공원 1회
		val other = fx.user()
		arrive(eventId).andExpect(status().isCreated)
		arrive(eventId, other).andExpect(status().isCreated)
		arrive(parkId).andExpect(status().isCreated)

		assertThat(placeRanking("period=WEEK")).containsExactly(eventId to 1, parkId to 2)
		assertThat(placeRanking("period=WEEK&category=EVENT")).containsExactly(eventId to 1)

		// 아직 열지 않은 행사(시작일이 내일로 밀린 경우): 이번 주 기록이 있어도 빠지고 공원이 1위가 된다
		jdbc.update("UPDATE places SET available_from = ? WHERE id = ?", LocalDate.of(2026, 12, 19), eventId)
		detail(eventId).expectPlace404()
		assertThat(placeRanking("period=WEEK")).containsExactly(parkId to 1)
		assertThat(placeRanking("period=WEEK&category=EVENT")).isEmpty()
		jdbc.update("UPDATE places SET available_from = ? WHERE id = ?", from, eventId)

		// 종료일 당일까지는 나온다
		clock.setKst(LAST_DAY)
		assertThat(placeRanking("period=MONTH")).containsExactly(eventId to 1, parkId to 2)

		// 끝난 다음 날: 같은 달의 기록이 있어도 빠진다
		clock.setKst(AFTER)
		detail(eventId).expectPlace404()
		assertThat(placeRanking("period=MONTH")).containsExactly(parkId to 1)
		assertThat(placeRanking("period=MONTH&category=EVENT")).isEmpty()

		// 빠지는 것은 목록뿐이다. 두 사람의 포인트와 유저 랭킹 점수는 그대로다
		val users = data(call(get("/rankings/users?period=MONTH")))
		assertThat(users.at("/me/point").asLong()).isEqualTo(600) // 행사 500 + 공원 100
		assertThat(users.at("/me/completionCount").asLong()).isEqualTo(2)
		assertThat(data(call(get("/users/me/completions"))).at("/completions").toList().map { it.at("/placeId").asLong() })
			.containsExactlyInAnyOrder(eventId, parkId)
	}

	@Test
	@DisplayName("끝난 행사의 한줄평 목록은 200이다(상세는 PLACE404). 비활성 장소의 한줄평 목록은 그대로 PLACE404다")
	fun reviewsOfEndedEvent() {
		clock.setKst(AFTER)
		detail(eventId).expectPlace404()
		call(get("/places/$eventId/reviews"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.totalCount").value(0))
			.andExpect(jsonPath("$.data.items.length()").value(0))

		val closed = fx.place("EVENT", "취소된행사", active = false, availableFrom = from, availableUntil = until)
		call(get("/places/$closed/reviews")).expectPlace404()
	}
}
