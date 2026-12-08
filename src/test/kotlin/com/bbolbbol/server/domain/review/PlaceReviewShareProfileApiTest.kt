package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.arr
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime

/**
 * 한줄평 API의 쓴 사람 정보 공개(HTTP, H2): 요청의 `shareProfile` 읽기(없거나 null이면 false, 고치기도 같다)와
 * 응답 JSON의 키 이름과 모양(`shareProfile`, `writer`, `matchedInterests`, `similarItems`). 규칙 자체는 서비스 테스트가 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceReviewShareProfileApiTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var json: JsonMapper
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var placeId = 0L
	private var me = 0L
	private var visitDay = 0L

	@BeforeEach
	fun setUp() {
		clock.setKst("2026-11-10T12:00:00")
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("HERITAGE", "궁")
		me = fx.user("나")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private class Res(val status: Int, val body: JsonNode) {
		val data: JsonNode get() = body.get("data")
	}

	private fun call(method: HttpMethod, path: String, userId: Long, body: String? = null): Res {
		val builder = request(method, path).header("Authorization", "Bearer " + jwt.createAccessToken(userId))
		if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(body)
		val response = mvc.perform(builder).andReturn().response
		return Res(response.status, json.readTree(response.getContentAsString(Charsets.UTF_8)))
	}

	private fun visit(userId: Long): Long = fx.completion(userId, placeId, LocalDateTime.of(2026, 11, 1, 10, 0).plusDays(visitDay++))

	private fun write(userId: Long, body: String): Res = call(HttpMethod.POST, "/completions/${visit(userId)}/review", userId, body)

	private fun keys(node: JsonNode): List<String> = node.propertyNames().toList()

	private fun sharedInDb(reviewId: Long): Boolean =
		jdbc.queryForObject("SELECT share_profile FROM place_reviews WHERE id = ?", Boolean::class.java, reviewId)!!

	@Test
	@DisplayName("쓰기: shareProfile true를 저장해 응답에 담고(201), 빼거나 null로 보내면 false다")
	fun writeShareProfile() {
		val shared = write(me, """{"content":"공개","shareProfile":true}""")
		val omitted = write(me, """{"content":"뺌"}""")
		val explicitNull = write(me, """{"tags":["COZY"],"shareProfile":null}""")
		val explicitFalse = write(me, """{"content":"끔","shareProfile":false}""")

		assertThat(listOf(shared, omitted, explicitNull, explicitFalse).map { it.status }).containsOnly(201)
		assertThat(shared.data.get("shareProfile").asBoolean()).isTrue()
		assertThat(sharedInDb(shared.data.get("reviewId").asLong())).isTrue()
		for (notShared in listOf(omitted, explicitNull, explicitFalse)) {
			assertThat(notShared.data.get("shareProfile").isBoolean).isTrue()
			assertThat(notShared.data.get("shareProfile").asBoolean()).isFalse()
			assertThat(sharedInDb(notShared.data.get("reviewId").asLong())).isFalse()
		}
		assertThat(keys(shared.data))
			.containsExactlyInAnyOrder("reviewId", "content", "tags", "photoUrl", "hidden", "shareProfile", "visitedAt", "createdAt", "updatedAt")
	}

	@Test
	@DisplayName("고치기: 통째로 바꾸므로 shareProfile을 빼거나 null로 보내면 false로 돌아가고, true를 보내면 켜진다")
	fun editShareProfile() {
		val reviewId = write(me, """{"content":"처음","shareProfile":true}""").data.get("reviewId").asLong()
		fun edit(body: String): Res = call(HttpMethod.PATCH, "/reviews/$reviewId", me, body)

		val omitted = edit("""{"content":"고침"}""")
		assertThat(omitted.status).isEqualTo(200)
		assertThat(omitted.data.get("shareProfile").asBoolean()).isFalse()
		assertThat(sharedInDb(reviewId)).isFalse()

		val turnedOn = edit("""{"content":"고침","shareProfile":true}""")
		assertThat(turnedOn.data.get("shareProfile").asBoolean()).isTrue()
		assertThat(sharedInDb(reviewId)).isTrue()

		val explicitNull = edit("""{"content":"고침","shareProfile":null}""")
		assertThat(explicitNull.data.get("shareProfile").asBoolean()).isFalse()
		assertThat(sharedInDb(reviewId)).isFalse()
	}

	@Test
	@DisplayName("쓰기: shareProfile이 참/거짓이 아니면 COMMON400이고 저장하지 않는다")
	fun shareProfileWrongType() {
		val bad = write(me, """{"content":"공개","shareProfile":{"on":true}}""")

		assertThat(bad.status).isEqualTo(400)
		assertThat(bad.body.get("code").asString()).isEqualTo("COMMON400")
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place_reviews WHERE user_id = ?", Int::class.java, me)).isZero()
	}

	@Test
	@DisplayName("목록 응답 모양: 한 줄에 shareProfile, writer(공개 안 했으면 null), matchedInterests가 있고 첫 쪽에 similarItems가 채워진다. 보는 사람 정보는 없다")
	fun listShape() {
		fx.onboarding(me, "TWENTIES", "MALE", listOf("CAFE", "HERITAGE"))
		val writer = fx.user("글쓴이")
		fx.onboarding(writer, "THIRTIES", "UNDISCLOSED", listOf("PARK", "CAFE"))
		val shared = write(writer, """{"content":"공개","shareProfile":true}""").data.get("reviewId").asLong()
		val notShared = write(writer, """{"content":"공개 안 함"}""").data.get("reviewId").asLong()

		val page = call(HttpMethod.GET, "/places/$placeId/reviews", me)

		assertThat(page.status).isEqualTo(200)
		assertThat(keys(page.data)).containsExactlyInAnyOrder(
			"canWrite", "writableVisits", "totalCount", "tagCounts", "items", "similarItems", "nextCursor", "hasNext",
		)
		val items = page.data.get("items").arr().associateBy { it.get("reviewId").asLong() }
		val sharedItem = items.getValue(shared)
		assertThat(keys(sharedItem)).containsExactlyInAnyOrder(
			"reviewId", "nickname", "profileColor", "profileImageUrl", "content", "tags", "photoUrl", "visitedAt", "createdAt", "updatedAt",
			"isMine", "hidden", "shareProfile", "writer", "matchedInterests",
		)
		assertThat(sharedItem.get("shareProfile").asBoolean()).isTrue()
		assertThat(keys(sharedItem.get("writer"))).containsExactlyInAnyOrder("ageGroup", "gender", "interests")
		assertThat(sharedItem.get("writer").get("ageGroup").asString()).isEqualTo("THIRTIES")
		assertThat(sharedItem.get("writer").get("gender").isNull).isTrue()
		assertThat(sharedItem.get("writer").get("interests").arr().map { it.asString() }).containsExactly("PARK", "CAFE")
		assertThat(sharedItem.get("matchedInterests").arr().map { it.asString() }).containsExactly("CAFE")

		val notSharedItem = items.getValue(notShared)
		assertThat(notSharedItem.get("shareProfile").asBoolean()).isFalse()
		assertThat(notSharedItem.has("writer")).isTrue()
		assertThat(notSharedItem.get("writer").isNull).isTrue()
		assertThat(notSharedItem.get("matchedInterests").isArray).isTrue()
		assertThat(notSharedItem.get("matchedInterests").arr()).isEmpty()

		val similar = page.data.get("similarItems").arr()
		assertThat(similar.map { it.get("reviewId").asLong() }).containsExactly(shared)
		assertThat(similar.single()).isEqualTo(sharedItem)
	}

	@Test
	@DisplayName("목록: cursor를 보내면(다음 쪽) similarItems는 빈 배열이다(키는 있다)")
	fun listNextPageHasNoSimilar() {
		fx.onboarding(me, "TWENTIES", "MALE", listOf("CAFE", "HERITAGE"))
		val writer = fx.user("글쓴이")
		fx.onboarding(writer, "THIRTIES", "FEMALE", listOf("CAFE"))
		write(writer, """{"content":"첫째","shareProfile":true}""")
		write(writer, """{"content":"둘째","shareProfile":true}""")

		val first = call(HttpMethod.GET, "/places/$placeId/reviews?size=1", me)
		val next = call(HttpMethod.GET, "/places/$placeId/reviews?size=1&cursor=${first.data.get("nextCursor").asLong()}", me)

		assertThat(first.data.get("similarItems").arr()).hasSize(1)
		assertThat(next.status).isEqualTo(200)
		assertThat(next.data.get("similarItems").isArray).isTrue()
		assertThat(next.data.get("similarItems").arr()).isEmpty()
		assertThat(next.data.get("items").arr()).hasSize(1)
	}
}
