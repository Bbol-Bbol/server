package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import com.bbolbbol.server.support.UserQuestTestCleanup
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * 사용자 퀘스트 API 통합 테스트(H2)의 공통 틀. 시계는 2026-11-10(화) 12:00 KST(MutableClock)로 맞추고, 한국 시간이라 테스트를 돌리는 PC의 시간대와 무관하다.
 * 동시성 테스트가 있어서 테스트 트랜잭션을 쓰지 않고 [DbFixture]와 [UserQuestTestCleanup]이 만든 데이터를 지운다.
 * [DbFixture]의 장소는 모두 위도 37.58, 경도 126.98, 인증 반경 100m다(CAFE는 100점).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
abstract class UserQuestTestBase {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var quests: UserQuestRepository
	@Autowired lateinit var members: UserQuestMemberRepository
	@Autowired lateinit var clock: MutableClock

	protected lateinit var fx: DbFixture
	protected val mapper: JsonMapper = JsonMapper.builder().build()
	protected val today: LocalDate = LocalDate.of(2026, 11, 10)
	protected val noon: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)

	/** 퀘스트를 만드는 사용자(닉네임 "만든이"). */
	protected var me = 0L

	/** 다른 사용자(닉네임 "참여자"). */
	protected var other = 0L
	protected var cafeId = 0L
	protected var heritageId = 0L

	private val ownPlaces = mutableListOf<Long>()
	private val seq = AtomicInteger((System.nanoTime() % 100000).toInt())

	@BeforeEach
	fun baseSetUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst("2026-11-10T12:00:00")
		me = fx.user("만든이")
		other = fx.user("참여자")
		cafeId = fx.place("CAFE", "퀘스트카페")
		heritageId = fx.place("HERITAGE", "퀘스트궁")
	}

	@AfterEach
	fun baseCleanUp() {
		for (id in ownPlaces) UserQuestTestCleanup.deleteForPlace(jdbc, id)
		fx.cleanUp()
		for (id in ownPlaces) jdbc.update("DELETE FROM places WHERE id = ?", id)
		ownPlaces.clear()
	}

	// ---- 호출 도우미

	protected fun auth(id: Long = me) = "Bearer ${jwt.createAccessToken(id)}"

	protected fun call(request: MockHttpServletRequestBuilder, id: Long? = me): ResultActions =
		mvc.perform(request.also { if (id != null) it.header("Authorization", auth(id)) })

	protected fun json(r: ResultActions): JsonNode = mapper.readTree(r.andReturn().response.getContentAsString(Charsets.UTF_8))

	protected fun data(r: ResultActions): JsonNode = json(r).at("/data")

	protected fun postJson(url: String, body: String, id: Long? = me): ResultActions =
		call(post(url).contentType(MediaType.APPLICATION_JSON).content(body), id)

	protected fun patchJson(url: String, body: String, id: Long? = me): ResultActions =
		call(patch(url).contentType(MediaType.APPLICATION_JSON).content(body), id)

	protected fun getUrl(url: String, id: Long? = me): ResultActions = call(get(url), id)

	protected fun deleteUrl(url: String, id: Long? = me): ResultActions = call(delete(url), id)

	protected fun ResultActions.expectError(httpStatus: Int, code: String): ResultActions =
		andExpect(status().`is`(httpStatus))
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.code").value(code))

	protected fun errorFields(r: ResultActions): List<String> =
		json(r.andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("COMMON400")))
			.at("/data/errors").toList().map { it.at("/field").asString() }

	protected fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

	// ---- 퀘스트 만들기(API)

	/** 만들기 요청 본문. 값이 null인 필드는 본문에서 뺀다(누락 검증용). 기본은 오늘 수행, 오늘 모집 마감(만들고 바로 참여, 인증할 수 있다). */
	protected fun createBody(
		placeId: Long? = cafeId,
		title: String? = "카페 같이 가요",
		description: String? = "한옥 카페 투어",
		questDate: LocalDate? = today,
		recruitUntil: LocalDate? = today,
		capacity: Int? = 3,
		showCreatorProfile: Boolean? = null,
		extra: Map<String, Any?> = emptyMap(),
	): String {
		val body = LinkedHashMap<String, Any?>()
		placeId?.let { body["placeId"] = it }
		title?.let { body["title"] = it }
		description?.let { body["description"] = it }
		questDate?.let { body["questDate"] = it.toString() }
		recruitUntil?.let { body["recruitUntil"] = it.toString() }
		capacity?.let { body["capacity"] = it }
		showCreatorProfile?.let { body["showCreatorProfile"] = it }
		body.putAll(extra)
		return mapper.writeValueAsString(body)
	}

	protected fun createQuest(body: String = createBody(), id: Long = me): ResultActions = postJson("/user-quests", body, id)

	/** 만들기가 201이어야 하는 요청. 응답의 data(상세)를 돌려준다. */
	protected fun created(body: String = createBody(), id: Long = me): JsonNode =
		data(createQuest(body, id).andExpect(status().isCreated))

	protected fun questId(detail: JsonNode): Long = detail.at("/userQuestId").asLong()

	// ---- 직접 넣기(많이 만들거나 특수한 상태가 필요할 때. 하루 만들기 한도를 거치지 않는다)

	/** 이 테스트가 만든 장소(퀘스트와 함께 정리된다). kakaoId를 주면 그 카카오 장소 id를 가진 장소가 된다(가짜 카카오의 id와 맞출 때). */
	protected fun placeAt(
		lat: Double, lng: Double, category: String = "CAFE", radius: Int = 100, kakaoId: String? = null, active: Boolean = true,
	): Long {
		val n = seq.incrementAndGet()
		val place = places.saveAndFlush(
			Place(
				category = categories.findAll().first { it.code == category }, name = "위치장소$n", address = "서울 종로구 위치장소$n", roadAddress = null,
				phone = null, lat = lat, lng = lng, radiusM = radius, notifyRadiusM = radius + 100, rewardPoint = null,
				kakaoPlaceId = kakaoId ?: "uq-$n", kakaoPlaceUrl = "https://example.com/uq$n", hotType = null, active = active,
			),
		)
		return place.id!!.also { ownPlaces += it }
	}

	/** 퀘스트를 직접 넣는다. 기본은 오늘 수행, 오늘 모집 마감이다. */
	protected fun seedQuest(
		creator: Long = me,
		lat: Double = 37.58,
		lng: Double = 126.98,
		title: String = "시드 퀘스트",
		questDate: LocalDate = today,
		recruitUntil: LocalDate = questDate,
		capacity: Int = 4,
		showCreatorProfile: Boolean = true,
		shareCode: String? = null,
		createdAt: LocalDateTime = noon,
		withCreatorMember: Boolean = true,
	): UserQuest {
		val n = seq.incrementAndGet()
		val quest = quests.saveAndFlush(
			UserQuest(
				creatorId = creator, placeId = null, kakaoPlaceId = "seed-$n", placeName = "시드 장소 $n", placeAddress = "서울 종로구 시드로 $n",
				lat = lat, lng = lng, radiusM = 100, categoryCode = "CAFE", title = title, description = "", questDate = questDate, recruitUntil = recruitUntil,
				capacity = capacity, showCreatorProfile = showCreatorProfile, shareCode = shareCode ?: "S%05d".format(n % 100000), createdAt = createdAt,
			),
		)
		if (withCreatorMember) members.save(UserQuestMember(quest.id!!, creator, true, createdAt))
		return quest
	}

	protected fun join(quest: UserQuest, userId: Long): UserQuestMember = members.save(UserQuestMember(quest.id!!, userId, false, noon))

	/** 이 사용자를 참여자로 만들고(없으면 넣고) 인증한 상태로 바꾼다(인증 위치는 퀘스트 장소 근처). */
	protected fun verifiedMember(quest: UserQuest, userId: Long) {
		val member = members.findByUserQuestIdAndUserId(quest.id!!, userId) ?: join(quest, userId)
		member.verifiedAt = noon
		member.verifiedLat = 37.58
		member.verifiedLng = 126.98
		member.verifiedAccuracyM = 10.0
		members.save(member)
	}

	/** 사용자의 온보딩 정보를 DB에 직접 넣는다(연령대, 성별, 관심 카테고리 코드들). */
	protected fun onboard(userId: Long, ageGroup: String?, gender: String?, interests: List<String> = emptyList()) {
		fun literal(value: String?) = if (value == null) "NULL" else "'$value'" // 테스트 상수만 받는다
		jdbc.update("UPDATE users SET age_group = ${literal(ageGroup)}, gender = ${literal(gender)} WHERE id = ?", userId)
		jdbc.update("DELETE FROM user_interests WHERE user_id = ?", userId)
		interests.forEachIndexed { i, code ->
			jdbc.update("INSERT INTO user_interests (user_id, category_code, sort_order) VALUES (?, ?, ?)", userId, code, i)
		}
	}

	/** 퀘스트의 한 컬럼을 직접 바꾼다(숨김, 삭제, 성공 같은 상태를 만들 때). value가 null이면 NULL로 둔다. */
	protected fun setQuest(id: Long, column: String, value: Any?) {
		if (value == null) {
			jdbc.update("UPDATE user_quests SET $column = NULL WHERE id = ?", id)
		} else {
			jdbc.update("UPDATE user_quests SET $column = ? WHERE id = ?", value, id)
		}
	}

	companion object {
		/** 제목, 설명에서 막히는 금칙어(forbidden-words.txt의 욕설 구역에 있는 낱말 하나). 테스트 데이터로만 쓴다. */
		const val PROFANITY = "시발"
	}
}
