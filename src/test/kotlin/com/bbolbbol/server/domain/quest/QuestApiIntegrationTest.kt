package com.bbolbbol.server.domain.quest

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.quest.entity.QuestAcceptance
import com.bbolbbol.server.domain.quest.repository.QuestAcceptanceRepository
import com.bbolbbol.server.domain.quest.service.QuestService
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 퀘스트 수락, 포기, 진행 중 목록 통합 테스트(H2). 동시성 테스트가 있어서 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 정리한다.
 * 시각은 MutableClock(한국 시간)으로 옮기므로 테스트를 돌리는 PC나 CI의 시간대와 무관하다.
 * [DbFixture]의 장소는 모두 위도 37.58, 경도 126.98, 인증 반경 100m, 알림 반경 200m다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class QuestApiIntegrationTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var acceptances: QuestAcceptanceRepository
	@Autowired lateinit var clock: MutableClock

	private lateinit var fx: DbFixture
	private val mapper = JsonMapper.builder().build()
	private val today: LocalDate = LocalDate.of(2026, 11, 10)
	private val noon: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)

	private var userId = 0L
	private var cafeId = 0L // CAFE 100점
	private var heritageId = 0L // HERITAGE 300점
	private var specialId = 0L // CAFE 장소 값 150점
	private var inactiveId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst("2026-11-10T12:00:00")
		userId = fx.user()
		cafeId = fx.place("CAFE", "수락카페")
		heritageId = fx.place("HERITAGE", "수락궁")
		specialId = fx.place("CAFE", "특별카페", reward = 150)
		inactiveId = fx.place("CAFE", "폐업카페", active = false)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	// ---- 도우미

	private fun auth(id: Long = userId) = "Bearer ${jwt.createAccessToken(id)}"

	private fun call(request: MockHttpServletRequestBuilder, token: String?): ResultActions =
		mvc.perform(request.also { if (token != null) it.header("Authorization", token) })

	private fun accept(placeId: Long, token: String? = auth()) = call(post("/places/$placeId/quest"), token)

	private fun abandon(placeId: Long, token: String? = auth()) = call(delete("/places/$placeId/quest"), token)

	private fun quests(token: String? = auth()) = call(get("/users/me/quests"), token)

	/** 장소 위치에서 하는 도착 인증(실제 API). */
	private fun arrive(placeId: Long, id: Long = userId): ResultActions = call(
		post("/places/$placeId/completions").contentType(MediaType.APPLICATION_JSON)
			.content("""{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""),
		auth(id),
	)

	private fun json(r: ResultActions): JsonNode = mapper.readTree(r.andReturn().response.getContentAsString(Charsets.UTF_8))

	private fun keys(r: ResultActions, pointer: String): List<String> = json(r).at(pointer).propertyNames().toList()

	private fun questItems(id: Long = userId): List<JsonNode> =
		json(quests(auth(id)).andExpect(status().isOk)).at("/data/quests").toList()

	private fun questPlaceIds(id: Long = userId): List<Long> = questItems(id).map { it.at("/placeId").asLong() }

	private fun placeName(placeId: Long): String =
		jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String::class.java, placeId)!!

	private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

	private fun rows(id: Long = userId) = count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ?", id)

	private fun ResultActions.expectError(httpStatus: Int, code: String): ResultActions =
		andExpect(status().`is`(httpStatus))
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.code").value(code))

	// ---- POST /places/{placeId}/quest

	@Test
	@DisplayName("수락 성공: HTTP 201, 응답 키는 정확히 4개, acceptedAt은 초 단위로 자르고 expiresAt은 다음 날 0시이며 수락 기록이 생긴다")
	fun acceptSuccess() {
		clock.setKst("2026-11-10T12:34:56.789")
		val r = accept(cafeId)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.message").value("퀘스트를 수락했습니다."))
			.andExpect(jsonPath("$.data.placeId").value(cafeId))
			.andExpect(jsonPath("$.data.placeName").value(placeName(cafeId)))
			.andExpect(jsonPath("$.data.acceptedAt").value("2026-11-10T12:34:56"))
			.andExpect(jsonPath("$.data.expiresAt").value("2026-11-11T00:00:00"))
		assertThat(keys(r, "/data")).containsExactly("placeId", "placeName", "acceptedAt", "expiresAt")

		val saved = acceptances.findByUserIdAndAcceptDateOrderByAcceptedAtAscIdAsc(userId, today).single()
		assertThat(saved.placeId).isEqualTo(cafeId)
		assertThat(saved.acceptedAt).isEqualTo(LocalDateTime.of(2026, 11, 10, 12, 34, 56))
		assertThat(rows()).isEqualTo(1)
	}

	@Test
	@DisplayName("수락에는 개수 제한, 온보딩 검사, 위치 검사가 없다: 온보딩 전 사용자도 본문 없이 여러 장소를 수락한다")
	fun noLimitAndNoOnboardingCheck() {
		val newbie = fx.user(onboarded = false)
		val many = listOf(cafeId, heritageId, specialId) + (1..7).map { fx.place("CAFE", "여러곳$it") }
		for (placeId in many) accept(placeId, auth(newbie)).andExpect(status().isCreated)
		assertThat(questPlaceIds(newbie)).containsExactlyElementsOf(many)
	}

	@Test
	@DisplayName("없는 장소와 비활성 장소는 PLACE404이고 기록이 남지 않는다. 숫자가 아닌 placeId는 COMMON400이다")
	fun placeNotFound() {
		accept(987654321L).expectError(404, "PLACE404")
		accept(inactiveId).expectError(404, "PLACE404")
		call(post("/places/abc/quest"), auth()).expectError(400, "COMMON400")
		call(delete("/places/abc/quest"), auth()).expectError(400, "COMMON400")
		assertThat(rows()).isZero()
	}

	@Test
	@DisplayName("이미 진행 중인 퀘스트를 다시 수락하면 QUEST409(409)이고 기록과 수락 시각은 그대로다")
	fun alreadyAccepted() {
		accept(cafeId).andExpect(status().isCreated)
		clock.setKst("2026-11-10T13:00:00")
		accept(cafeId).expectError(409, "QUEST409")
			.andExpect(jsonPath("$.message").value("이미 수락한 퀘스트입니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		assertThat(rows()).isEqualTo(1)
		assertThat(questItems().single().at("/acceptedAt").asString()).isEqualTo("2026-11-10T12:00:00")
		// 다른 장소는 수락할 수 있다
		accept(heritageId).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("오늘 이미 인증한 장소는 COMPLETION409: 수락 없이 인증했든 수락한 뒤 인증했든 같고(진행 중 검사보다 먼저), 어제 인증한 장소는 수락할 수 있다")
	fun completedTodayCannotBeAccepted() {
		fx.completion(userId, cafeId, LocalDateTime.of(2026, 11, 10, 9, 0)) // 수락 기록 없이 오늘 인증한 장소
		accept(cafeId).expectError(409, "COMPLETION409")
			.andExpect(jsonPath("$.message").value("오늘 이미 이 장소를 인증했습니다."))
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ? AND place_id = ?", userId, cafeId)).isZero()

		accept(heritageId).andExpect(status().isCreated)
		arrive(heritageId).andExpect(status().isCreated)
		// 수락 기록이 남아 있어도 QUEST409가 아니라 COMPLETION409다
		accept(heritageId).expectError(409, "COMPLETION409")

		fx.completion(userId, specialId, LocalDateTime.of(2026, 11, 9, 9, 0), firstVisit = false)
		accept(specialId).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("검사 순서: 장소(PLACE404)가 가장 먼저다. 비활성이 된 장소는 오늘 수락했고 인증했어도 PLACE404")
	fun placeCheckComesFirst() {
		fx.acceptance(userId, inactiveId, noon.minusHours(2))
		fx.completion(userId, inactiveId, noon.minusHours(1))
		accept(inactiveId).expectError(404, "PLACE404")
	}

	// ---- DELETE /places/{placeId}/quest

	@Test
	@DisplayName("포기 성공: 200과 data null, 기록이 지워지고 목록에서 빠지며 같은 날 다시 수락할 수 있다")
	fun abandonAndReaccept() {
		accept(cafeId).andExpect(status().isCreated)
		accept(heritageId).andExpect(status().isCreated)

		abandon(cafeId)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("퀘스트를 포기했습니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ? AND place_id = ?", userId, cafeId)).isZero()
		assertThat(questPlaceIds()).containsExactly(heritageId)

		clock.setKst("2026-11-10T15:00:00")
		accept(cafeId).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.acceptedAt").value("2026-11-10T15:00:00"))
		assertThat(questPlaceIds()).containsExactly(heritageId, cafeId)
	}

	@Test
	@DisplayName("진행 중이 아닌 퀘스트를 포기하면 QUEST404(404): 수락한 적 없음, 없는 장소, 두 번째 포기, 오늘 이미 인증함(수락 기록은 남는다)")
	fun abandonNotInProgress() {
		abandon(cafeId).expectError(404, "QUEST404")
			.andExpect(jsonPath("$.message").value("진행 중인 퀘스트가 아닙니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		abandon(987654321L).expectError(404, "QUEST404")

		accept(cafeId).andExpect(status().isCreated)
		abandon(cafeId).andExpect(status().isOk)
		abandon(cafeId).expectError(404, "QUEST404")

		accept(heritageId).andExpect(status().isCreated)
		arrive(heritageId).andExpect(status().isCreated)
		abandon(heritageId).expectError(404, "QUEST404")
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ? AND place_id = ?", userId, heritageId)).isEqualTo(1)
	}

	@Test
	@DisplayName("포기는 장소를 검사하지 않는다: 수락한 뒤 장소가 비활성이 되어도 포기는 200이고 수락 기록이 지워진다")
	fun abandonWorksWhilePlaceIsInactive() {
		accept(specialId).andExpect(status().isCreated)
		jdbc.update("UPDATE places SET active = FALSE WHERE id = ?", specialId)
		assertThat(questPlaceIds()).isEmpty() // 목록에는 나오지 않지만 수락 기록은 남아 있다
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ? AND place_id = ?", userId, specialId)).isEqualTo(1)

		abandon(specialId)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.data").value(nullValue()))
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ? AND place_id = ?", userId, specialId)).isZero()
		// 다시 운영하는 장소에는 지운 수락이 돌아오지 않는다
		jdbc.update("UPDATE places SET active = TRUE WHERE id = ?", specialId)
		assertThat(questPlaceIds()).isEmpty()
	}

	// ---- GET /users/me/quests

	@Test
	@DisplayName("목록: 수락한 것이 없으면 quests는 빈 배열이다")
	fun emptyList() {
		val r = quests()
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.data.quests").isArray)
			.andExpect(jsonPath("$.data.quests.length()").value(0))
		assertThat(keys(r, "/data")).containsExactly("quests")
	}

	@Test
	@DisplayName("목록: 항목 키는 정확히 9개이고 카테고리 코드, 좌표, 인증 반경(알림 반경 아님), 예상 점수, 수락·만료 시각이 들어 있다")
	fun listFields() {
		clock.setKst("2026-11-10T09:15:00")
		accept(heritageId).andExpect(status().isCreated)
		clock.setKst("2026-11-10T12:00:00")

		val r = quests()
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.quests.length()").value(1))
			.andExpect(jsonPath("$.data.quests[0].placeId").value(heritageId))
			.andExpect(jsonPath("$.data.quests[0].name").value(placeName(heritageId)))
			.andExpect(jsonPath("$.data.quests[0].category").value("HERITAGE"))
			.andExpect(jsonPath("$.data.quests[0].lat").value(37.58))
			.andExpect(jsonPath("$.data.quests[0].lng").value(126.98))
			.andExpect(jsonPath("$.data.quests[0].radius").value(100))
			.andExpect(jsonPath("$.data.quests[0].expectedPoint").value(300))
			.andExpect(jsonPath("$.data.quests[0].acceptedAt").value("2026-11-10T09:15:00"))
			.andExpect(jsonPath("$.data.quests[0].expiresAt").value("2026-11-11T00:00:00"))
		assertThat(keys(r, "/data/quests/0")).containsExactly(
			"placeId", "name", "category", "lat", "lng", "radius", "expectedPoint", "acceptedAt", "expiresAt",
		)
	}

	@Test
	@DisplayName("목록: expectedPoint는 첫 방문이면 전액, 가본 곳이면 절반(내림)이고 장소 값이 카테고리 값을 덮는다")
	fun expectedPoint() {
		val oddId = fx.place("CAFE", "홀수카페", reward = 75)
		val yesterday = LocalDateTime.of(2026, 11, 9, 10, 0)
		fx.completion(userId, heritageId, yesterday)
		fx.completion(userId, oddId, yesterday)
		for (placeId in listOf(cafeId, heritageId, specialId, oddId)) accept(placeId).andExpect(status().isCreated)

		val points = questItems().associate { it.at("/placeId").asLong() to it.at("/expectedPoint").asInt() }
		assertThat(points).containsExactlyInAnyOrderEntriesOf(
			mapOf(cafeId to 100, heritageId to 150, specialId to 150, oddId to 37),
		)
	}

	@Test
	@DisplayName("목록 정렬: 수락 시각 오름차순이고 같은 시각이면 먼저 수락한(id가 작은) 것이 앞이다")
	fun listOrder() {
		accept(heritageId).andExpect(status().isCreated)
		accept(cafeId).andExpect(status().isCreated) // 같은 초에 두 번째로 수락
		clock.setKst("2026-11-10T08:00:00")
		accept(specialId).andExpect(status().isCreated) // 나중에 넣었지만 수락 시각은 가장 이르다
		clock.setKst("2026-11-10T12:00:00")

		assertThat(questPlaceIds()).containsExactly(specialId, heritageId, cafeId)
		assertThat(questItems().map { it.at("/acceptedAt").asString() })
			.containsExactly("2026-11-10T08:00:00", "2026-11-10T12:00:00", "2026-11-10T12:00:00")
	}

	@Test
	@DisplayName("목록에서 빠지는 것: 오늘 인증을 마친 퀘스트와 비활성이 된 장소의 퀘스트")
	fun listExcludesCompletedAndInactive() {
		for (placeId in listOf(cafeId, heritageId, specialId)) accept(placeId).andExpect(status().isCreated)
		assertThat(questPlaceIds()).containsExactly(cafeId, heritageId, specialId)

		arrive(heritageId).andExpect(status().isCreated)
		assertThat(questPlaceIds()).containsExactly(cafeId, specialId)

		jdbc.update("UPDATE places SET active = FALSE WHERE id = ?", specialId)
		assertThat(questPlaceIds()).containsExactly(cafeId)
		// 수락 기록은 남아 있어서 다시 운영하면 목록에 돌아온다
		jdbc.update("UPDATE places SET active = TRUE WHERE id = ?", specialId)
		assertThat(questPlaceIds()).containsExactly(cafeId, specialId)
	}

	// ---- 하루 단위 만료(한국 시간)

	@Test
	@DisplayName("날짜가 바뀌면 만료: 23:59:59까지는 진행 중, 다음 날 0시부터는 목록에 없고 포기는 QUEST404이며 다시 수락하면 새 기록이 생긴다")
	fun expiresAtMidnight() {
		clock.setKst("2026-11-10T23:59:30")
		accept(cafeId).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.acceptedAt").value("2026-11-10T23:59:30"))
			.andExpect(jsonPath("$.data.expiresAt").value("2026-11-11T00:00:00"))

		clock.setKst("2026-11-10T23:59:59")
		assertThat(questPlaceIds()).containsExactly(cafeId)
		accept(cafeId).expectError(409, "QUEST409")

		clock.setKst("2026-11-11T00:00:00")
		assertThat(questPlaceIds()).isEmpty()
		abandon(cafeId).expectError(404, "QUEST404")
		accept(cafeId).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.acceptedAt").value("2026-11-11T00:00:00"))
			.andExpect(jsonPath("$.data.expiresAt").value("2026-11-12T00:00:00"))
		assertThat(questPlaceIds()).containsExactly(cafeId)

		// 만료된 어제 기록은 지우지 않고 날짜로만 거른다
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, cafeId, today)).isTrue()
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, cafeId, today.plusDays(1))).isTrue()
		assertThat(rows()).isEqualTo(2)
	}

	@Test
	@DisplayName("날짜 경계는 한국 시간이다: UTC로는 날짜가 바뀌는 오전 9시 전후에도 같은 날이라 수락이 유지된다")
	fun dateBoundaryIsKoreanTime() {
		clock.setKst("2026-11-10T08:59:00") // UTC 11-09 23:59
		accept(cafeId).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.expiresAt").value("2026-11-11T00:00:00"))
		clock.setKst("2026-11-10T09:01:00") // UTC 11-10 00:01
		assertThat(questPlaceIds()).containsExactly(cafeId)
		accept(cafeId).expectError(409, "QUEST409")
	}

	@Test
	@DisplayName("지난 날짜에 수락한 기록은 진행 중이 아니다: 목록에 없고 포기할 수 없으며 오늘 수락을 막지 않는다")
	fun pastAcceptanceIsExpired() {
		fx.acceptance(userId, cafeId, LocalDateTime.of(2026, 11, 9, 23, 59, 59))
		assertThat(questPlaceIds()).isEmpty()
		abandon(cafeId).expectError(404, "QUEST404")
		accept(cafeId).andExpect(status().isCreated)
		assertThat(questPlaceIds()).containsExactly(cafeId)
	}

	// ---- 장소 응답의 isAccepted (GET /places, /places/{placeId}, /places/recommendations)

	private fun getJson(url: String, id: Long = userId): JsonNode = json(call(get(url), auth(id)).andExpect(status().isOk))

	/** 장소 목록(data.places)과 추천(data.sections[].places)을 모두 읽는다 */
	private fun acceptedFlags(url: String, id: Long): Map<Long, Boolean> {
		val data = getJson(url, id).at("/data")
		val places = if (data.has("sections")) data.get("sections").flatMap { it.get("places").toList() } else data.get("places").toList()
		return places.associate { it.at("/placeId").asLong() to it.at("/isAccepted").asBoolean() }
	}

	private fun acceptedInList(id: Long = userId) = acceptedFlags("/places?lat=37.58&lng=126.98&radius=500", id)

	private fun acceptedInRecommendations(id: Long = userId) = acceptedFlags("/places/recommendations?lat=37.58&lng=126.98&size=10", id)

	private fun acceptedInDetail(placeId: Long, id: Long = userId): Boolean = getJson("/places/$placeId", id).at("/data/isAccepted").asBoolean()

	@Test
	@DisplayName("장소 목록·상세·추천의 isAccepted: 진행 중인 퀘스트의 장소만 true이고 다른 사용자에게는 false다")
	fun placesShowAccepted() {
		jdbc.update("UPDATE places SET hot_type = 'CURATED' WHERE id IN (?, ?)", cafeId, heritageId) // 추천 후보로 만든다
		assertThat(acceptedInList()).containsEntry(cafeId, false).containsEntry(heritageId, false).containsEntry(specialId, false)
		assertThat(acceptedInDetail(cafeId)).isFalse()
		assertThat(acceptedInRecommendations()).containsEntry(cafeId, false).containsEntry(heritageId, false)

		accept(cafeId).andExpect(status().isCreated)

		assertThat(acceptedInList()).containsEntry(cafeId, true).containsEntry(heritageId, false).containsEntry(specialId, false)
		assertThat(acceptedInDetail(cafeId)).isTrue()
		assertThat(acceptedInDetail(heritageId)).isFalse()
		assertThat(acceptedInRecommendations()).containsEntry(cafeId, true).containsEntry(heritageId, false)

		val other = fx.user()
		assertThat(acceptedInList(other)).containsEntry(cafeId, false)
		assertThat(acceptedInDetail(cafeId, other)).isFalse()
		assertThat(acceptedInRecommendations(other)).containsEntry(cafeId, false)
	}

	@Test
	@DisplayName("isAccepted는 진행 중일 때만 true다: 포기하거나 오늘 인증을 마치거나 날짜가 바뀌면 false로 돌아간다")
	fun acceptedFlagFollowsProgress() {
		for (placeId in listOf(cafeId, heritageId, specialId)) accept(placeId).andExpect(status().isCreated)
		assertThat(acceptedInList()).containsEntry(cafeId, true).containsEntry(heritageId, true).containsEntry(specialId, true)

		abandon(cafeId).andExpect(status().isOk)
		assertThat(acceptedInList()).containsEntry(cafeId, false).containsEntry(heritageId, true).containsEntry(specialId, true)
		assertThat(acceptedInDetail(cafeId)).isFalse()

		arrive(heritageId).andExpect(status().isCreated)
		assertThat(acceptedInList()).containsEntry(heritageId, false).containsEntry(specialId, true)
		val done = getJson("/places/$heritageId").at("/data")
		assertThat(done.at("/isAccepted").asBoolean()).isFalse()
		assertThat(done.at("/isCompleted").asBoolean()).isTrue()

		clock.setKst("2026-11-11T00:00:00")
		assertThat(acceptedInList()).containsEntry(specialId, false)
		assertThat(acceptedInDetail(specialId)).isFalse()
		// 새 날에 다시 수락하면 다시 true다
		accept(specialId).andExpect(status().isCreated)
		assertThat(acceptedInDetail(specialId)).isTrue()
	}

	// ---- 사용자 분리와 인증

	@Test
	@DisplayName("다른 사용자와 분리: 같은 장소를 각자 수락하고, 남의 수락은 내 목록에 없고 내 포기로 지워지지 않는다")
	fun isolatedPerUser() {
		val other = fx.user()
		accept(cafeId).andExpect(status().isCreated)
		assertThat(questPlaceIds(other)).isEmpty()
		abandon(cafeId, auth(other)).expectError(404, "QUEST404")
		assertThat(questPlaceIds()).containsExactly(cafeId)

		accept(cafeId, auth(other)).andExpect(status().isCreated)
		abandon(cafeId).andExpect(status().isOk)
		assertThat(questPlaceIds()).isEmpty()
		assertThat(questPlaceIds(other)).containsExactly(cafeId)

		// 다른 사용자가 오늘 인증한 장소여도 나는 수락할 수 있다
		fx.completion(other, heritageId, noon.minusHours(1))
		accept(heritageId).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("인증: 토큰이 없거나 잘못됐거나 탈퇴한 사용자면 세 API 모두 AUTH401이고 기록이 생기지 않는다")
	fun authErrors() {
		for (token in listOf(null, "Bearer bad.token.value")) {
			accept(cafeId, token).expectError(401, "AUTH401")
			abandon(cafeId, token).expectError(401, "AUTH401")
			quests(token).expectError(401, "AUTH401")
		}
		jdbc.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", userId)
		accept(cafeId).expectError(401, "AUTH401")
		abandon(cafeId).expectError(401, "AUTH401")
		quests().expectError(401, "AUTH401")
		assertThat(rows()).isZero()
	}

	@Test
	@DisplayName("탈퇴하면 그 사용자의 수락 기록이 지난 날짜 것까지 모두 지워지고 다른 사용자의 기록은 남는다")
	fun withdrawalDeletesAcceptances() {
		val other = fx.user()
		fx.acceptance(userId, heritageId, LocalDateTime.of(2026, 11, 8, 10, 0))
		accept(cafeId).andExpect(status().isCreated)
		accept(cafeId, auth(other)).andExpect(status().isCreated)
		assertThat(rows()).isEqualTo(2)

		call(delete("/users/me"), auth()).andExpect(status().isOk)

		assertThat(rows()).isZero()
		assertThat(rows(other)).isEqualTo(1)
		assertThat(questPlaceIds(other)).containsExactly(cafeId)
	}

	// ---- 동시성과 DB 제약

	@Test
	@DisplayName("같은 수락 요청 8개를 동시에 보내면 201은 정확히 1개, 나머지는 QUEST409(500 없음)이고 기록은 1건이다")
	fun concurrentAccepts() {
		val threads = 8
		val pool = Executors.newFixedThreadPool(threads)
		val ready = CountDownLatch(threads)
		val go = CountDownLatch(1)
		val token = auth()
		val statuses = java.util.Collections.synchronizedList(mutableListOf<Int>())
		val codes = java.util.Collections.synchronizedList(mutableListOf<String>())
		repeat(threads) {
			pool.submit {
				ready.countDown()
				go.await()
				val res = accept(cafeId, token).andReturn().response
				statuses += res.status
				codes += mapper.readTree(res.getContentAsString(Charsets.UTF_8)).at("/code").asString()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses.count { it == 201 }).isEqualTo(1)
		assertThat(statuses.count { it == 409 }).isEqualTo(threads - 1)
		assertThat(statuses).doesNotContain(500)
		assertThat(codes.filter { it != "COMMON201" }).allMatch { it == "QUEST409" }
		assertThat(rows()).isEqualTo(1)
	}

	@Test
	@DisplayName("같은 포기 요청 8개를 동시에 보내면 200은 정확히 1개, 나머지는 QUEST404(500 없음)이고 수락 기록은 0건이다")
	fun concurrentAbandons() {
		accept(cafeId).andExpect(status().isCreated)
		val threads = 8
		val pool = Executors.newFixedThreadPool(threads)
		val ready = CountDownLatch(threads)
		val go = CountDownLatch(1)
		val token = auth()
		val statuses = java.util.Collections.synchronizedList(mutableListOf<Int>())
		val codes = java.util.Collections.synchronizedList(mutableListOf<String>())
		repeat(threads) {
			pool.submit {
				ready.countDown()
				go.await()
				val res = abandon(cafeId, token).andReturn().response
				statuses += res.status
				codes += mapper.readTree(res.getContentAsString(Charsets.UTF_8)).at("/code").asString()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses).hasSize(threads)
		assertThat(statuses.count { it == 200 }).isEqualTo(1)
		assertThat(statuses.count { it == 404 }).isEqualTo(threads - 1)
		assertThat(statuses).doesNotContain(500)
		assertThat(codes.filter { it != "COMMON200" }).allMatch { it == "QUEST404" }
		assertThat(rows()).isZero()
	}

	@Test
	@DisplayName("유니크 위반은 제약 이름으로 식별되고(H2), 다른 무결성 위반(FK)은 409로 바뀌지 않는다")
	fun onlyDuplicateConstraintIsConflict() {
		fun row(user: Long = userId) = QuestAcceptance(user, cafeId, today, noon)
		acceptances.saveAndFlush(row())
		val dup = assertThrows<DataIntegrityViolationException> { acceptances.saveAndFlush(row()) }
		assertThat(QuestService.isDuplicateAcceptance(dup)).isTrue()
		val fk = assertThrows<DataIntegrityViolationException> { acceptances.saveAndFlush(row(user = 987654321L)) }
		assertThat(QuestService.isDuplicateAcceptance(fk)).isFalse()
	}
}
