package com.bbolbbol.server.contract

import com.bbolbbol.server.contract.ContractSupport.Golden
import com.bbolbbol.server.contract.ContractSupport.RequestSpec
import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.domain.userquest.UserQuestTestBase
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.AcceptingVerifierConfig
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import com.bbolbbol.server.support.UserQuestTestCleanup
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.mock.web.MockMultipartFile
import org.springframework.mock.web.MockPart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

/**
 * 앱-서버 계약 테스트(서버 쪽, 권위 있는 쪽).
 *
 * - 요청 골든(`contract/requests 폴더의 JSON`, 앱이 보내는 JSON/쿼리)을 그대로 보내 서버가 받아들이는지 확인한다.
 * - 응답은 모양(shape)으로 줄여 `contract/responses 폴더의 JSON`과 비교한다. 의도한 변경이면 `-Dcontract.update=true`로 갱신한다.
 * - 새 엔드포인트 추가 절차는 docs/contract-testing.md.
 *
 * 한 번 만든 데이터로 순서대로 호출하는 흐름이라 @TestFactory로 단계마다 동적 테스트 하나씩 돌린다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class, AcceptingVerifierConfig::class)
class ContractGoldenTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var clock: MutableClock
	@Autowired lateinit var verifier: AcceptingVerifierConfig.FakeVerifier

	private val mapper = ContractSupport.mapper
	private val baseLat = 37.5796
	private val baseLng = 126.9770
	private val seq = AtomicInteger((System.nanoTime() % 100000).toInt())

	private val createdPlaces = mutableListOf<Long>()
	private val touched = linkedSetOf<String>()
	private var heritageId = 0L
	private var cafeId = 0L
	private var dormantId = 0L
	private var eventId = 0L
	private var otherNickname = "계약타인"
	private var otherUserId = 0L
	private var otherCompletionId = 0L

	@BeforeEach
	fun setUp() {
		clock.setKst("2026-11-10T12:00:00")
		verifier.consumed.clear()
		cleanUp()
		val other = userService.createEmailUser("contract-other@example.com", "x", otherNickname)
		otherUserId = other.id!!
		// 도착 인증은 온보딩 완료자만 가능하다(COMPLETION4031). 계약 테스트 사용자는 지원되는 경로로 온보딩을 마친다.
		val otherBearer = "Bearer " + jwt.createAccessToken(other.id!!)
		val onb = mvc.perform(
			request(HttpMethod.PATCH, "/users/me/onboarding").header("Authorization", otherBearer)
				.contentType(MediaType.APPLICATION_JSON).content("""{"ageGroup":"THIRTIES","gender":"MALE"}"""),
		).andReturn().response
		check(onb.status == 200) { "온보딩 준비 실패: ${onb.status} ${onb.getContentAsString(Charsets.UTF_8)}" }
		heritageId = newPlace("HERITAGE", "계약궁", null, null, 300, 0.0, null)
		// 핫플(CURATED) + 도로명주소/전화번호가 있는 장소: null 가능 필드의 "값이 있는" 표본
		cafeId = newPlace("CAFE", "계약카페", "서울 종로구 계약로 1", "02-000-0000", 100, 0.001, HotType.CURATED)
		dormantId = newPlace("CAFE", "계약휴게소", null, null, 100, 0.002, null)
		// 기간 한정 장소(행사): availableFrom, availableUntil, imageUrl의 "값이 있는" 표본. 계약 테스트의 날짜(2026-11-10 안팎)가 기간 안이다
		eventId = newPlace(
			"EVENT", "계약축제", null, null, 300, 0.003, HotType.CURATED,
			from = LocalDate.of(2026, 11, 1), until = LocalDate.of(2026, 11, 30), imageUrl = "https://example.com/contract-event.jpg",
		)
		// 다른 사용자의 완료 기록(사진 업로드의 COMPLETION403, 랭킹의 isMe=false 표본)
		val otherDone = request(HttpMethod.POST, "/places/$dormantId/completions")
			.header("Authorization", otherBearer)
			.contentType(MediaType.APPLICATION_JSON)
			.content("""{"lat":${baseLat + 0.002},"lng":$baseLng,"accuracy":10.0,"isMockLocation":false}""")
		val r = mvc.perform(otherDone).andReturn().response
		check(r.status == 201) { "다른 사용자 완료 준비 실패: ${r.status} ${r.getContentAsString(Charsets.UTF_8)}" }
		otherCompletionId = mapper.readTree(r.getContentAsString(Charsets.UTF_8)).get("data").get("completionId").asLong()
	}

	@AfterEach
	fun cleanUp() {
		val ids = "SELECT id FROM users WHERE email LIKE 'contract-%' OR nickname LIKE '계약%' OR nickname LIKE '새이름%'"
		UserQuestTestCleanup.deleteInvolving(jdbc, ids)
		for (id in createdPlaces) UserQuestTestCleanup.deleteForPlace(jdbc, id)
		jdbc.update("DELETE FROM place_review_reports WHERE reporter_id IN ($ids)")
		jdbc.update("DELETE FROM place_reviews WHERE user_id IN ($ids)")
		for (id in createdPlaces) jdbc.update("DELETE FROM place_reviews WHERE place_id = ?", id)
		jdbc.update("DELETE FROM quest_acceptances WHERE user_id IN ($ids)")
		jdbc.update("DELETE FROM point_histories WHERE user_id IN ($ids)")
		jdbc.update("DELETE FROM completions WHERE user_id IN ($ids)")
		for (id in createdPlaces) jdbc.update("DELETE FROM places WHERE id = ?", id)
		createdPlaces.clear()
		jdbc.update("DELETE FROM user_interests WHERE user_id IN ($ids)")
		jdbc.update("DELETE FROM users WHERE email LIKE 'contract-%' OR nickname LIKE '계약%' OR nickname LIKE '새이름%'")
	}

	private fun newPlace(
		code: String, name: String, road: String?, phone: String?, radius: Int, dLat: Double, hot: HotType?, kakaoId: String? = null,
		from: LocalDate? = null, until: LocalDate? = null, imageUrl: String? = null,
	): Long {
		val c = categories.findAll().first { it.code == code }
		val n = seq.incrementAndGet()
		val p = places.saveAndFlush(
			Place(
				category = c, name = name, address = "서울 종로구 $name 1", roadAddress = road, phone = phone,
				lat = baseLat + dLat, lng = baseLng, radiusM = radius, notifyRadiusM = radius + 100, rewardPoint = null,
				kakaoPlaceId = kakaoId ?: "contract-$n", kakaoPlaceUrl = "https://example.com/contract-$n",
				hotType = hot, active = true, availableFrom = from, availableUntil = until, imageUrl = imageUrl,
			),
		)
		return p.id!!.also { createdPlaces += it }
	}

	/** 사용자 퀘스트 성공 보너스(USER_QUEST_BONUS) 내역 한 줄을 직접 넣는다(퀘스트 한 줄과 함께). [cleanUp]이 지운다. */
	private fun insertUserQuestBonus(userId: Long) {
		jdbc.update(
			"INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, " +
				"description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at) " +
				"VALUES (?, NULL, 'contract-uq', '계약 장소', '서울 종로구 계약', 37.58, 126.98, 100, 'CAFE', '계약 퀘스트', '', '2026-11-12', '2026-11-11', " +
				"4, TRUE, 'CONTR1', '2026-11-10 09:00:00', '2026-11-10 09:00:00')", // 어제 만든 퀘스트(오늘 만들기 한도 3개에 세지 않는다)
			userId,
		)
		val questId = jdbc.queryForObject("SELECT id FROM user_quests WHERE share_code = 'CONTR1'", Long::class.java)!!
		// 만든 사람은 늘 첫 참여자다(실제 퀘스트처럼 참여 행도 있어야 내 목록, 상세, 참여자 수가 실제와 같은 모양으로 읽힌다)
		jdbc.update(
			"INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at) VALUES (?, ?, TRUE, '2026-11-10 09:00:00')",
			questId, userId,
		)
		jdbc.update(
			"INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at) " +
				"VALUES (?, NULL, NULL, ?, 'USER_QUEST_BONUS', 100, '2026-11-11 12:00:01')",
			userId, questId,
		)
	}

	// ---- 호출 도우미

	private class Res(val status: Int, val body: String) {
		val node: JsonNode by lazy { ContractSupport.mapper.readTree(body) }
		val code: String get() = node.get("code").asString()
		fun data(name: String): JsonNode = node.get("data").get(name)
	}

	private fun send(
		spec: RequestSpec,
		token: String?,
		body: String? = spec.bodyJson(),
		query: Map<String, String> = spec.query(),
		vars: Map<String, Any> = emptyMap(),
	): Res {
		var path = spec.path
		for ((k, v) in vars) path = path.replace("{$k}", v.toString())
		val b = request(HttpMethod.valueOf(spec.method), path)
		for ((k, v) in query) b.param(k, v)
		if (token != null) b.header("Authorization", "Bearer $token")
		if (body != null) b.contentType(MediaType.APPLICATION_JSON).content(body)
		val r = mvc.perform(b).andReturn().response
		return Res(r.status, r.getContentAsString(Charsets.UTF_8))
	}

	/** multipart 업로드(파트 하나, 경로 변수 없는 엔드포인트용). bytes가 null이면 파트 없이 보낸다. 파트 이름의 기본값은 요청 골든의 multipart.part다. */
	private fun sendPart(
		spec: RequestSpec,
		token: String?,
		bytes: ByteArray? = ImageTestSupport.jpeg(),
		type: String = "image/jpeg",
		part: String = spec.multipart!!.get("part").asString(),
	): Res {
		val b = multipart(spec.path)
		if (bytes != null) b.file(MockMultipartFile(part, "profile.jpg", type, bytes))
		if (token != null) b.header("Authorization", "Bearer $token")
		val r = mvc.perform(b).andReturn().response
		return Res(r.status, r.getContentAsString(Charsets.UTF_8))
	}

	private fun setBody(body: String, key: String, value: Any?): String {
		val n = mapper.readTree(body) as ObjectNode
		n.set(key, mapper.valueToTree<JsonNode>(value))
		return mapper.writeValueAsString(n)
	}

	/** 본문에서 키를 빼고([remove]) 값을 바꾸거나 넣는다([set]). */
	private fun editBody(body: String, remove: List<String> = emptyList(), set: Map<String, Any?> = emptyMap()): String {
		val n = mapper.readTree(body) as ObjectNode
		remove.forEach { n.remove(it) }
		for ((key, value) in set) n.set(key, mapper.valueToTree<JsonNode>(value))
		return mapper.writeValueAsString(n)
	}

	/** 표본들의 상태/코드가 기대와 같은지 확인하고, 합친 shape를 골든과 비교한다. */
	private fun golden(endpoint: String, id: String, case: String, status: Int, code: String, vararg samples: Res) {
		for (s in samples) {
			if (s.status != status || s.code != code) {
				throw AssertionError("[$endpoint / $case] 기대 HTTP $status $code, 실제 HTTP ${s.status} ${s.body}")
			}
		}
		touched += "$id.$case.json"
		val shape = ContractSupport.shapeOf(*samples.map { it.body }.toTypedArray())
		ContractSupport.verify(id, Golden(endpoint, case, status, code, shape))?.let { throw AssertionError(it) }
	}

	private fun golden(spec: RequestSpec, case: String, status: Int, code: String, vararg samples: Res) =
		golden("${spec.method} ${spec.path}", spec.id, case, status, code, *samples)

	// ---- 계약 흐름

	@TestFactory
	fun responseContracts(): List<DynamicTest> {
		val steps = mutableListOf<DynamicTest>()
		fun step(name: String, block: () -> Unit) { steps += DynamicTest.dynamicTest(name, block) }

		val signup = ContractSupport.request("auth-signup")
		val login = ContractSupport.request("auth-login")
		val me = ContractSupport.request("users-me")
		val patch = ContractSupport.request("users-me-patch")
		val profile = ContractSupport.request("users-me-profile-patch")
		val profileImage = ContractSupport.request("users-me-profile-image")
		val profileImageDelete = ContractSupport.request("users-me-profile-image-delete")
		val email = ContractSupport.request("auth-email-availability")
		val nick = ContractSupport.request("auth-nickname-availability")
		val cats = ContractSupport.request("place-categories")
		val search = ContractSupport.request("places")
		val detail = ContractSupport.request("places-detail")
		val recs = ContractSupport.request("places-recommendations")
		val complete = ContractSupport.request("places-completions")
		val questAccept = ContractSupport.request("places-quest")
		val questAbandon = ContractSupport.request("places-quest-delete")
		val questList = ContractSupport.request("users-me-quests")
		val points = ContractSupport.request("users-me-points")
		val histories = ContractSupport.request("users-me-point-histories")
		val log = ContractSupport.request("users-me-completions")
		val onbGet = ContractSupport.request("users-me-onboarding")
		val onbPatch = ContractSupport.request("users-me-onboarding-patch")
		val photo = ContractSupport.request("completions-photo")
		val card = ContractSupport.request("completions-card")
		val stats = ContractSupport.request("users-me-stats")
		val rankUsers = ContractSupport.request("rankings-users")
		val rankPlaces = ContractSupport.request("rankings-places")
		val rankStreaks = ContractSupport.request("rankings-streaks")
		val candidates = ContractSupport.request("user-quests-place-candidates")
		val uqCreate = ContractSupport.request("user-quests-create")
		val uqList = ContractSupport.request("user-quests-list")
		val uqDetail = ContractSupport.request("user-quests-detail")
		val uqCode = ContractSupport.request("user-quests-code")
		val uqPatch = ContractSupport.request("user-quests-patch")
		val uqDelete = ContractSupport.request("user-quests-delete")
		val reviewTags = ContractSupport.request("review-tags")
		val rvList = ContractSupport.request("places-reviews")
		val rvCreate = ContractSupport.request("completions-review")
		val rvPatch = ContractSupport.request("reviews-patch")
		val rvDelete = ContractSupport.request("reviews-delete")
		val rvPhoto = ContractSupport.request("reviews-photo")
		val rvPhotoDelete = ContractSupport.request("reviews-photo-delete")
		val rvReport = ContractSupport.request("reviews-reports")
		val uqJoin = ContractSupport.request("user-quests-members-join")
		val uqLeave = ContractSupport.request("user-quests-members-me-delete")
		val uqKick = ContractSupport.request("user-quests-members-kick")
		val uqVerify = ContractSupport.request("user-quests-verifications")
		val uqReport = ContractSupport.request("user-quests-reports")
		val uqMine = ContractSupport.request("users-me-user-quests")

		var token = ""
		var nullUserId = 0L
		var nullToken = "" // 닉네임/이메일이 없고 온보딩 전인 사용자(온보딩 게이트, 랭킹 me=null 표본)
		var firstCompletionId = 0L
		var revisitCompletionId = 0L
		var cafeCompletionId = 0L
		var linkedPlaceId = 0L // 카카오 장소 id가 18619553인 뽈뽈 장소(장소 검색 결과의 placeId 표본)
		var mainUserId = 0L
		var otherToken = ""
		var thirdUserId = 0L
		var thirdToken = ""
		var q1 = 0L
		var q1Code = ""
		var q2 = 0L
		var q2Code = ""
		var q3 = 0L

		step("auth-signup") {
			val ok = send(signup, null)
			golden(signup, "success", 201, "COMMON201", ok)
			token = ok.data("accessToken").asString()
			val badToken = send(signup, null, setBody(signup.bodyJson()!!, "verificationToken", "garbage"))
			golden(signup, "error-EMAIL4003", 400, "EMAIL4003", badToken)
			// 같은 이메일(대소문자만 다름) + 다른 닉네임
			val dupEmail = send(signup, null, setBody(setBody(signup.bodyJson()!!, "verificationToken", "ok:Contract-New@example.com"), "nickname", "계약가입2"))
			golden(signup, "error-USER409", 409, "USER409", dupEmail)
			val dupNick = send(signup, null, setBody(signup.bodyJson()!!, "verificationToken", "ok:contract-new2@example.com"))
			golden(signup, "error-USER4092", 409, "USER4092", dupNick)
			val forbidden = send(signup, null, setBody(setBody(signup.bodyJson()!!, "verificationToken", "ok:contract-new3@example.com"), "nickname", "관리자님"))
			golden(signup, "error-USER4001", 400, "USER4001", forbidden)
			golden(signup, "error-COMMON400", 400, "COMMON400", send(signup, null, signup.bodyWithout("password")))
		}

		step("auth-login") {
			golden(login, "success", 200, "COMMON200", send(login, null))
			golden(login, "error-AUTH4011", 401, "AUTH4011", send(login, null, setBody(login.bodyJson()!!, "password", "Wrong1234!x")))
			golden(login, "error-COMMON400", 400, "COMMON400", send(login, null, login.bodyWithout("email")))
		}

		step("users-me") {
			val a = send(me, token)
			// 이메일/닉네임이 비어 있는(카카오 가입 직후 같은) 사용자: nullable 필드의 null 표본
			val u = userService.createEmailUser("contract-null@example.com", "x", "계약널")
			jdbc.update("UPDATE users SET email = NULL, nickname = NULL, onboarding_completed = FALSE WHERE id = ?", u.id)
			nullUserId = u.id!!
			nullToken = jwt.createAccessToken(nullUserId)
			val b = send(me, nullToken)
			// 프로필 색을 고르고 사진을 올린 뒤: profileColor와 profileImageUrl에 값이 있는 표본(a는 그 전이라 둘 다 null)
			val colored = send(profile, token)
			check(colored.status == 200) { "프로필 색 준비 실패: ${colored.status} ${colored.body}" }
			val pictured = sendPart(profileImage, token)
			check(pictured.status == 201) { "프로필 사진 준비 실패: ${pictured.status} ${pictured.body}" }
			val c = send(me, token)
			golden(me, "success", 200, "COMMON200", a, b, c)
		}

		step("users-me-profile-patch") {
			golden(profile, "success", 200, "COMMON200", send(profile, token))
			golden(
				profile, "error-COMMON400", 400, "COMMON400",
				send(profile, token, "{}"), send(profile, token, setBody(profile.bodyJson()!!, "profileColor", "red")),
			)
		}

		step("users-me-profile-image") {
			// users-me 단계에서 올린 사진을 바꾸는 호출이다(이미 있으면 바꾼다)
			golden(profileImage, "success", 201, "COMMON201", sendPart(profileImage, token))
			golden(
				profileImage, "error-FILE4001", 400, "FILE4001",
				sendPart(profileImage, token, bytes = null), sendPart(profileImage, token, part = "file"),
				sendPart(profileImage, token, "plain text".toByteArray()), sendPart(profileImage, token, type = "image/gif"),
			)
			golden(profileImage, "error-FILE413", 413, "FILE413", sendPart(profileImage, token, ByteArray(10 * 1024 * 1024 + 1)))
			// 지우기는 사진이 있을 때와 없을 때 모두 200이다(이 호출로 계약 테스트가 올린 파일도 지워진다)
			golden(profileImageDelete, "success", 200, "COMMON200", send(profileImageDelete, token), send(profileImageDelete, token))
		}

		step("users-me-onboarding") {
			val before = send(onbGet, token)
			golden(onbPatch, "error-COMMON400", 400, "COMMON400", send(onbPatch, token, setBody(onbPatch.bodyJson()!!, "ageGroup", "NOPE")))
			val done = send(onbPatch, token)
			val after = send(onbGet, token)
			golden(onbGet, "success", 200, "COMMON200", before, after)
			// 닉네임이 없는 사용자의 온보딩 결과(nickname=null 표본)
			val u = userService.createEmailUser("contract-onb2@example.com", "x", "계약온보")
			jdbc.update("UPDATE users SET nickname = NULL WHERE id = ?", u.id)
			val noNick = send(onbPatch, jwt.createAccessToken(u.id!!))
			golden(onbPatch, "success", 200, "COMMON200", done, noNick)
		}

		step("users-me-patch") {
			golden(patch, "error-COMMON400", 400, "COMMON400", send(patch, token, "{}"))
			golden(patch, "error-USER4001", 400, "USER4001", send(patch, token, setBody(patch.bodyJson()!!, "nickname", "관리자님")))
			golden(patch, "error-USER4092", 409, "USER4092", send(patch, token, setBody(patch.bodyJson()!!, "nickname", otherNickname)))
			golden(patch, "success", 200, "COMMON200", send(patch, token))
			golden(patch, "error-USER4002", 400, "USER4002", send(patch, token, setBody(patch.bodyJson()!!, "nickname", "새이름2")))
		}

		step("auth-email-availability") {
			val taken = send(email, null)
			val free = send(email, null, query = mapOf("email" to "contract-free@example.com"))
			golden(email, "success", 200, "COMMON200", taken, free)
			golden(email, "error-COMMON400", 400, "COMMON400", send(email, null, query = mapOf("email" to "not-an-email")))
		}

		step("auth-nickname-availability") {
			val free = send(nick, null)
			val dup = send(nick, null, query = mapOf("nickname" to otherNickname))
			golden(nick, "success", 200, "COMMON200", free, dup)
			golden(nick, "error-COMMON400", 400, "COMMON400", send(nick, null, query = mapOf("nickname" to "")))
		}

		step("place-categories") {
			golden(cats, "success", 200, "COMMON200", send(cats, token))
		}

		step("places-completions") {
			val v = mapOf("placeId" to heritageId)
			val far = setBody(complete.bodyJson()!!, "lat", baseLat + 0.01)
			golden(complete, "error-COMPLETION4031", 403, "COMPLETION4031", send(complete, nullToken, vars = v))
			golden(complete, "error-PLACE404", 404, "PLACE404", send(complete, token, vars = mapOf("placeId" to 999_999_999L)))
			golden(complete, "error-COMPLETION4003", 400, "COMPLETION4003", send(complete, token, setBody(complete.bodyJson()!!, "isMockLocation", true), vars = v))
			golden(complete, "error-COMPLETION4002", 400, "COMPLETION4002", send(complete, token, setBody(complete.bodyJson()!!, "accuracy", 1000.0), vars = v))
			golden(complete, "error-COMPLETION4001", 400, "COMPLETION4001", send(complete, token, far, vars = v))
			golden(complete, "error-COMMON400", 400, "COMMON400", send(complete, token, complete.bodyWithout("accuracy"), vars = v))
			val first = send(complete, token, vars = v)
			golden(complete, "error-COMPLETION409", 409, "COMPLETION409", send(complete, token, vars = v))
			// 다음 날 재방문(isFirstVisit=false, photoDeadline=null) + 핫플 첫 방문(photoDeadline 있음)
			clock.setKst("2026-11-11T12:00:00")
			// 액세스 토큰은 Clock 기준으로 만료되므로 하루 뒤에는 다시 로그인한다
			token = send(login, null).data("accessToken").asString()
			nullToken = jwt.createAccessToken(nullUserId)
			val revisit = send(complete, token, vars = v)
			val cafe = send(complete, token, setBody(complete.bodyJson()!!, "lat", baseLat + 0.001), vars = mapOf("placeId" to cafeId))
			golden(complete, "success", 201, "COMMON201", first, revisit, cafe)
			firstCompletionId = first.data("completionId").asLong()
			revisitCompletionId = revisit.data("completionId").asLong()
			cafeCompletionId = cafe.data("completionId").asLong()
		}

		// 이 시점(11/11): 계약궁과 계약카페는 오늘 인증했고, 계약휴게소는 이 사용자가 인증한 적이 없다.
		step("places-quest") {
			val dormant = mapOf("placeId" to dormantId)
			golden(questAccept, "error-PLACE404", 404, "PLACE404", send(questAccept, token, vars = mapOf("placeId" to 999_999_999L)))
			golden(questAccept, "error-COMPLETION409", 409, "COMPLETION409", send(questAccept, token, vars = mapOf("placeId" to heritageId)))
			golden(questAccept, "success", 201, "COMMON201", send(questAccept, token, vars = dormant))
			golden(questAccept, "error-QUEST409", 409, "QUEST409", send(questAccept, token, vars = dormant))
			// 원소 모양이 비지 않게 진행 중인 퀘스트가 있는 상태에서 목록을 부른다
			golden(questList, "success", 200, "COMMON200", send(questList, token))
			golden(questAbandon, "success", 200, "COMMON200", send(questAbandon, token, vars = dormant))
			golden(questAbandon, "error-QUEST404", 404, "QUEST404", send(questAbandon, token, vars = dormant))
		}

		step("completions-photo") {
			// 장소 임무 폼 필드(선택): 요청 골든의 multipart.optionalFields. 앱이 보내는 모양대로 파일 이름이 없는 평문 파트로 보낸다.
			val missionFields: Map<String, String> = photo.multipart!!.get("optionalFields").let { f -> f.propertyNames().associateWith { f.get(it).asString() } }
			fun upload(
				id: Long, bytes: ByteArray? = ImageTestSupport.jpeg(), type: String = "image/jpeg",
				part: String = photo.multipart!!.get("part").asString(), bearer: String? = token, fields: Map<String, String> = emptyMap(),
			): Res {
				val b = multipart(photo.path.replace("{completionId}", id.toString()))
				if (bytes != null) b.file(MockMultipartFile(part, "quest.jpg", type, bytes))
				fields.forEach { (name, value) -> b.part(MockPart(name, value.toByteArray())) }
				if (bearer != null) b.header("Authorization", "Bearer $bearer")
				val r = mvc.perform(b).andReturn().response
				return Res(r.status, r.getContentAsString(Charsets.UTF_8))
			}
			// 마감(인증 후 1시간)이 지난 어제 첫 방문 기록
			golden(photo, "error-COMPLETION4004", 400, "COMPLETION4004", upload(firstCompletionId))
			golden(photo, "error-COMPLETION404", 404, "COMPLETION404", upload(999_999_999L))
			golden(photo, "error-COMPLETION403", 403, "COMPLETION403", upload(otherCompletionId))
			golden(
				photo, "error-FILE4001", 400, "FILE4001",
				upload(cafeCompletionId, bytes = null), upload(cafeCompletionId, part = "file"),
				upload(cafeCompletionId, "plain text".toByteArray()), upload(cafeCompletionId, type = "image/gif"),
			)
			golden(photo, "error-FILE413", 413, "FILE413", upload(cafeCompletionId, ByteArray(10 * 1024 * 1024 + 1)))
			// 임무 필드는 둘 다 보내거나 둘 다 빼야 한다: 하나씩만 보낸 표본과 형식이 틀린 표본
			golden(
				photo, "error-COMMON400", 400, "COMMON400",
				*missionFields.keys.map { upload(cafeCompletionId, fields = missionFields - it) }.toTypedArray(),
				upload(cafeCompletionId, fields = missionFields.mapValues { "\"" + it.value + "\"" }),
			)
			// 첫 방문 + 임무 통과(사진 보너스 50, 임무 보너스 30)와 임무 필드 없는 재방문(둘 다 0, 옛 앱) 표본
			val bonus = upload(cafeCompletionId, fields = missionFields)
			val noBonus = upload(revisitCompletionId)
			golden(photo, "success", 201, "COMMON201", bonus, noBonus)
			check(bonus.data("bonusPoint").asInt() == 50 && bonus.data("missionBonusPoint").asInt() == 30) { "임무 통과 표본의 보너스가 다르다: ${bonus.body}" }
			check(noBonus.data("bonusPoint").asInt() == 0 && noBonus.data("missionBonusPoint").asInt() == 0) { "임무 없는 재방문 표본의 보너스가 다르다: ${noBonus.body}" }
			golden(photo, "error-COMPLETION4091", 409, "COMPLETION4091", upload(cafeCompletionId))
		}

		step("completions-card") {
			fun cardOf(id: Long): Res = send(card, token, vars = mapOf("completionId" to id))
			// 사진 있음(앞 단계에서 올린 카페 인증)과 사진 없음(어제 첫 방문), 재방문 표본: photoUrl이 nullable로 골든에 남는다
			golden(card, "success", 200, "COMMON200", cardOf(cafeCompletionId), cardOf(firstCompletionId), cardOf(revisitCompletionId))
			golden(card, "error-COMPLETION404", 404, "COMPLETION404", cardOf(999_999_999L))
			golden(card, "error-COMPLETION403", 403, "COMPLETION403", cardOf(otherCompletionId))
		}

		step("places") {
			val withCategory = send(search, token)
			val all = send(search, token, query = search.query() - "category")
			golden(search, "success", 200, "COMMON200", withCategory, all)
			golden(search, "error-COMMON400", 400, "COMMON400", send(search, token, query = search.query() - "lat"))
		}

		step("places-detail") {
			// 행사(계약축제)는 기간과 포스터가 있는 표본, 나머지는 셋 다 null인 표본
			val samples = listOf(heritageId, cafeId, dormantId, eventId).map { send(detail, token, vars = mapOf("placeId" to it)) }
			golden(detail, "success", 200, "COMMON200", *samples.toTypedArray())
			golden(detail, "error-PLACE404", 404, "PLACE404", send(detail, token, vars = mapOf("placeId" to 999_999_999L)))
		}

		step("places-recommendations") {
			golden(recs, "success", 200, "COMMON200", send(recs, token))
			golden(recs, "error-COMMON400", 400, "COMMON400", send(recs, token, query = recs.query() - "lat"))
		}

		step("users-me-points") {
			golden(points, "success", 200, "COMMON200", send(points, token))
		}

		step("users-me-point-histories") {
			// 사용자 퀘스트 성공 보너스 줄(completionId, placeId가 null이고 userQuestId가 있다)이 있는 사용자 표본: 이 필드들이 nullable로 골든에 남는다
			insertUserQuestBonus(jwt.getUserIdFromAccessToken(token)!!)
			val full = send(histories, token)
			val paged = send(histories, token, query = mapOf("size" to "1"))
			golden(histories, "success", 200, "COMMON200", full, paged)
			golden(histories, "error-COMMON400", 400, "COMMON400", send(histories, token, query = histories.query() + ("size" to "0")))
		}

		step("users-me-completions") {
			// 임무 없는 줄(계약궁의 두 인증, 임무 칸 null)과 임무를 통과한 줄(가장 최근인 계약카페 인증) 표본: 임무 칸이 nullable로 골든에 남는다
			val full = send(log, token)
			val paged = send(log, token, query = mapOf("size" to "1"))
			golden(log, "success", 200, "COMMON200", full, paged)
			val missionLine = paged.data("completions").get(0)
			check(missionLine.get("missionCode").isString && missionLine.get("missionPassed").asBoolean() && missionLine.get("missionBonusPoint").asInt() == 30) {
				"임무를 통과한 줄 표본이 아니다: ${paged.body}"
			}
			check(full.data("completions").values().all { it.get("missionCode").isNull && it.get("missionPassed").isNull && it.get("missionBonusPoint").asInt() == 0 }) {
				"임무 없는 줄 표본이 아니다: ${full.body}"
			}
			golden(log, "error-COMMON400", 400, "COMMON400", send(log, token, query = log.query() + ("size" to "0")))
		}

		step("users-me-stats") {
			val week = send(stats, token)
			val month = send(stats, token, query = mapOf("period" to "MONTH"))
			val year = send(stats, token, query = mapOf("period" to "YEAR"))
			golden(stats, "success", 200, "COMMON200", week, month, year)
			golden(stats, "error-COMMON400", 400, "COMMON400", send(stats, token, query = mapOf("period" to "WEEK", "date" to "2099-01-01")))
		}

		step("rankings-users") {
			golden(rankUsers, "success", 200, "COMMON200", send(rankUsers, token), send(rankUsers, nullToken))
			golden(rankUsers, "error-COMMON400", 400, "COMMON400", send(rankUsers, token, query = rankUsers.query() + ("size" to "0")))
		}

		step("rankings-places") {
			val withCategory = send(rankPlaces, token)
			val noQuery = send(rankPlaces, token, query = emptyMap())
			golden(rankPlaces, "success", 200, "COMMON200", withCategory, noQuery)
			golden(rankPlaces, "error-COMMON400", 400, "COMMON400", send(rankPlaces, token, query = mapOf("category" to "NOPE")))
		}

		step("rankings-streaks") {
			golden(rankStreaks, "success", 200, "COMMON200", send(rankStreaks, token), send(rankStreaks, nullToken))
			golden(rankStreaks, "error-COMMON400", 400, "COMMON400", send(rankStreaks, token, query = mapOf("size" to "0")))
		}

		// ---- 사용자 퀘스트(만들기, 같이 인증). 시계는 11/11 12:00(오늘)에 멈춰 있다. token의 사용자가 만든 사람이고 계약타인, 계약셋째가 참여한다.
		//   세 퀘스트 모두 오늘(11/11) 수행하고 오늘 모집이 끝난다(오늘까지 참여할 수 있고 오늘 인증할 수 있다)
		//   Q1 카페(카카오 새 장소, 정원 4): 참여, 취소, 인증, 내보내기, 신고
		//   Q2 뽈뽈 장소(정원 2, 만든 사람 정보 끔): 둘이 인증해 성공(두 번째 인증에서 성공)
		//   Q3 편의점(카카오 새 장소, 카테고리 없음, 정원 3): 수정, 모집 끝남, 수행일 지남, 삭제
		//   CONTR1(insertUserQuestBonus가 넣은 퀘스트, 만든 사람 혼자): 모집 실패
		// 에러 표본이 이 흐름의 상태(성공, 모집 끝남, 수행일 지남)에 기대므로 순서를 바꾸지 않는다.

		val missing = 999_999_999L
		fun uq(id: Long, vararg more: Pair<String, Any>): Map<String, Any> = mapOf<String, Any>("userQuestId" to id) + more
		fun placeBody(placeId: Long, vararg set: Pair<String, Any?>): String =
			editBody(uqCreate.bodyJson()!!, remove = listOf("kakaoPlaceId", "placeName", "lat", "lng"), set = mapOf("placeId" to placeId) + set)
		fun verifyBody(vararg set: Pair<String, Any?>): String = editBody(uqVerify.bodyJson()!!, set = mapOf(*set))
		fun joined(bearer: String, id: Long): Res =
			send(uqJoin, bearer, vars = uq(id)).also { check(it.status == 201) { "참여 준비 실패: HTTP ${it.status} ${it.body}" } }

		step("user-quests-place-candidates") {
			// 이미 뽈뽈에 있는 장소(같은 카카오 장소 id)는 placeId가 채워진다
			linkedPlaceId = newPlace("HERITAGE", "계약경복궁", null, null, 300, 0.0, null, kakaoId = "18619553")
			val cafes = send(candidates, token) // 좌표를 보냄: distance가 채워진다
			val noCategory = send(candidates, token, query = mapOf("query" to "편의점")) // 좌표 없음: distance null, 카테고리 없음: category null
			val linked = send(candidates, token, query = candidates.query() + ("query" to "경복궁"))
			golden(candidates, "success", 200, "COMMON200", cafes, noCategory, linked)
			golden(candidates, "error-COMMON400", 400, "COMMON400", send(candidates, token, query = candidates.query() - "query"))
			golden(candidates, "error-KAKAO502", 502, "KAKAO502", send(candidates, token, query = mapOf("query" to "DEV-KAKAO-DOWN")))
		}

		step("user-quests-create") {
			mainUserId = jwt.getUserIdFromAccessToken(token)!!
			otherToken = jwt.createAccessToken(otherUserId)
			thirdUserId = userService.createEmailUser("contract-third@example.com", "x", "계약셋째").id!!
			thirdToken = jwt.createAccessToken(thirdUserId)
			val base = uqCreate.bodyJson()!!
			// 입력, 금칙어, 장소 오류는 하루 만들기 한도(3개)를 쓰지 않는다
			golden(uqCreate, "error-COMMON400", 400, "COMMON400", send(uqCreate, token, uqCreate.bodyWithout("title")))
			golden(uqCreate, "error-USERQUEST4002", 400, "USERQUEST4002", send(uqCreate, token, setBody(base, "title", "${UserQuestTestBase.PROFANITY} 모집")))
			golden(uqCreate, "error-PLACE404", 404, "PLACE404", send(uqCreate, token, placeBody(missing)))
			val abroad = editBody(base, set = mapOf("kakaoPlaceId" to "FAKE-1004", "placeName" to "해운대 해수욕장", "lat" to 35.1587, "lng" to 129.1604))
			golden(uqCreate, "error-USERQUEST4003", 400, "USERQUEST4003", send(uqCreate, token, abroad))
			// 대형 프랜차이즈 카페(가짜 카카오의 스타벅스 중앙대점): 후보에서 빠지지만 id를 직접 보내면 USERQUEST4009다
			val franchise = editBody(
				base, set = mapOf("kakaoPlaceId" to "1746397370", "placeName" to "스타벅스 중앙대점", "lat" to 37.5069760639586, "lng" to 126.958134851629),
			)
			golden(uqCreate, "error-USERQUEST4009", 400, "USERQUEST4009", send(uqCreate, token, franchise))
			golden(uqCreate, "error-KAKAO502", 502, "KAKAO502", send(uqCreate, token, setBody(base, "placeName", "DEV-KAKAO-DOWN")))
			// 성공 표본: 카카오 새 장소(카테고리 있음), 뽈뽈 장소(만든 사람 정보 끔, 설명 빈 문자열), 카카오 새 장소(카테고리 없음)
			val first = send(uqCreate, token)
			val second = send(uqCreate, token, placeBody(linkedPlaceId, "capacity" to 2, "showCreatorProfile" to false, "description" to ""))
			val convenience = editBody(
				base,
				set = mapOf("kakaoPlaceId" to "FAKE-1002", "placeName" to "뽈뽈 편의점 종각점", "lat" to 37.5702, "lng" to 126.9830, "capacity" to 3, "title" to "종각 편의점 간식 인증"),
			)
			val third = send(uqCreate, token, convenience)
			golden(uqCreate, "success", 201, "COMMON201", first, second, third)
			golden(uqCreate, "error-USERQUEST429", 429, "USERQUEST429", send(uqCreate, token))
			q1 = first.data("userQuestId").asLong()
			q1Code = first.data("shareCode").asString()
			q2 = second.data("userQuestId").asLong()
			q2Code = second.data("shareCode").asString()
			q3 = third.data("userQuestId").asLong()
		}

		step("user-quests-rate-limit") {
			// 카카오 호출 제한(사용자별 1분 창, 시계가 멈춰 있어 창이 끝나지 않는다): 다른 흐름의 횟수와 섞이지 않게 새 사용자로 센다
			val limited = jwt.createAccessToken(userService.createEmailUser("contract-rate@example.com", "x", "계약제한").id!!)
			repeat(30) { check(send(candidates, limited).status == 200) { "장소 검색 준비 실패" } }
			golden(candidates, "error-USERQUEST4291", 429, "USERQUEST4291", send(candidates, limited))
			val abroad = editBody(uqCreate.bodyJson()!!, set = mapOf("kakaoPlaceId" to "FAKE-1004", "placeName" to "해운대 해수욕장", "lat" to 35.1587, "lng" to 129.1604))
			repeat(10) { check(send(uqCreate, limited, abroad).status == 400) { "카카오 장소 확인 준비 실패" } }
			golden(uqCreate, "error-USERQUEST4291", 429, "USERQUEST4291", send(uqCreate, limited))
		}

		step("user-quests-list") {
			val all = send(uqList, token)
			val page = send(uqList, token, query = mapOf("size" to "1")) // 좌표 없음(distance null)이고 다음 쪽이 있다(nextCursor)
			val viewer = send(uqList, otherToken)
			golden(uqList, "success", 200, "COMMON200", all, page, viewer)
			golden(uqList, "error-COMMON400", 400, "COMMON400", send(uqList, token, query = uqList.query() + ("size" to "0")))
			val created = send(uqMine, token) // 진행 중 목록(active=true, 홈이 쓴다)
			val createdAll = send(uqMine, token, query = uqMine.query() - "active") // active를 보내지 않으면 끝난 것까지 모두
			val createdPage = send(uqMine, token, query = mapOf("size" to "1"))
			val none = send(uqMine, otherToken) // 만든 퀘스트가 없는 사용자: items가 빈 배열
			golden(uqMine, "success", 200, "COMMON200", created, createdAll, createdPage, none)
			golden(uqMine, "error-COMMON400", 400, "COMMON400", send(uqMine, token, query = uqMine.query() + ("size" to "0")))
		}

		step("user-quests-members-join") {
			golden(uqJoin, "success", 201, "COMMON201", joined(otherToken, q1), joined(otherToken, q2))
			golden(uqJoin, "error-USERQUEST4091", 409, "USERQUEST4091", send(uqJoin, otherToken, vars = uq(q1)))
			golden(uqJoin, "error-USERQUEST4092", 409, "USERQUEST4092", send(uqJoin, thirdToken, vars = uq(q2))) // Q2는 정원 2가 찼다
			golden(uqJoin, "error-USERQUEST404", 404, "USERQUEST404", send(uqJoin, otherToken, vars = uq(missing)))
			// 참여 취소: 인증하기 전에는 취소할 수 있고 다시 참여할 수 있다
			golden(uqLeave, "success", 200, "COMMON200", send(uqLeave, otherToken, vars = uq(q1)))
			golden(uqLeave, "error-USERQUEST4041", 404, "USERQUEST4041", send(uqLeave, otherToken, vars = uq(q1)))
			golden(uqLeave, "error-USERQUEST4005", 400, "USERQUEST4005", send(uqLeave, token, vars = uq(q1)))
			golden(uqLeave, "error-USERQUEST404", 404, "USERQUEST404", send(uqLeave, token, vars = uq(missing)))
			joined(otherToken, q1)
			joined(thirdToken, q1)
		}

		step("user-quests-verifications") {
			val atQ1 = verifyBody("lat" to 37.5725, "lng" to 126.9765) // Q1(광화문 카페) 위치. 기본 본문은 Q2(뽈뽈 장소) 위치다
			val partial = send(uqVerify, otherToken, atQ1, vars = uq(q1)) // Q1의 첫 인증: 아직 성공하지 않는다(remainingCount 1)
			val firstOfTwo = send(uqVerify, token, vars = uq(q2))
			val second = send(uqVerify, otherToken, vars = uq(q2)) // 두 번째 인증이면 성공(succeeded true, 100점)
			check(second.data("succeeded").asBoolean()) { "두 번째 인증으로 성공해야 한다: ${second.body}" }
			golden(uqVerify, "success", 201, "COMMON201", partial, firstOfTwo, second)
			golden(uqVerify, "error-USERQUEST4093", 409, "USERQUEST4093", send(uqVerify, otherToken, atQ1, vars = uq(q1)))
			golden(uqVerify, "error-USERQUEST4041", 404, "USERQUEST4041", send(uqVerify, thirdToken, vars = uq(q2))) // 참여자가 아니다
			golden(uqVerify, "error-USERQUEST404", 404, "USERQUEST404", send(uqVerify, token, vars = uq(missing)))
			golden(
				uqVerify, "error-COMPLETION4003", 400, "COMPLETION4003",
				send(uqVerify, token, verifyBody("lat" to 37.5725, "lng" to 126.9765, "isMockLocation" to true), vars = uq(q1)),
			)
			golden(
				uqVerify, "error-COMPLETION4002", 400, "COMPLETION4002",
				send(uqVerify, token, verifyBody("lat" to 37.5725, "lng" to 126.9765, "accuracy" to 1000.0), vars = uq(q1)),
			)
			golden(uqVerify, "error-COMPLETION4001", 400, "COMPLETION4001", send(uqVerify, token, verifyBody("lat" to 37.5825, "lng" to 126.9765), vars = uq(q1)))
			golden(uqVerify, "error-COMMON400", 400, "COMMON400", send(uqVerify, token, uqVerify.bodyWithout("accuracy"), vars = uq(q1)))
		}

		step("user-quests-members-kick") {
			golden(uqKick, "error-USERQUEST403", 403, "USERQUEST403", send(uqKick, otherToken, vars = uq(q1, "userId" to thirdUserId)))
			golden(uqKick, "success", 200, "COMMON200", send(uqKick, token, vars = uq(q1, "userId" to thirdUserId)))
			golden(uqKick, "error-USERQUEST4041", 404, "USERQUEST4041", send(uqKick, token, vars = uq(q1, "userId" to thirdUserId)))
			golden(uqKick, "error-USERQUEST4005", 400, "USERQUEST4005", send(uqKick, token, vars = uq(q1, "userId" to mainUserId)))
			golden(uqKick, "error-USERQUEST4006", 400, "USERQUEST4006", send(uqKick, token, vars = uq(q1, "userId" to otherUserId))) // 이미 인증한 참여자
			golden(uqKick, "error-USERQUEST404", 404, "USERQUEST404", send(uqKick, token, vars = uq(missing, "userId" to thirdUserId)))
			golden(uqLeave, "error-USERQUEST4006", 400, "USERQUEST4006", send(uqLeave, otherToken, vars = uq(q1))) // 인증한 뒤에는 취소할 수 없다
		}

		step("user-quests-patch") {
			joined(otherToken, q3)
			joined(thirdToken, q3)
			val body = uqPatch.bodyJson()!!
			golden(uqPatch, "error-USERQUEST403", 403, "USERQUEST403", send(uqPatch, otherToken, vars = uq(q3)))
			golden(uqPatch, "error-USERQUEST404", 404, "USERQUEST404", send(uqPatch, token, vars = uq(missing)))
			golden(uqPatch, "error-COMMON400", 400, "COMMON400", send(uqPatch, token, "{}", vars = uq(q3)))
			golden(uqPatch, "error-USERQUEST4002", 400, "USERQUEST4002", send(uqPatch, token, setBody(body, "title", "${UserQuestTestBase.PROFANITY} 모집"), vars = uq(q3)))
			golden(uqPatch, "error-USERQUEST4004", 400, "USERQUEST4004", send(uqPatch, token, setBody(body, "capacity", 2), vars = uq(q3))) // 참여자 3명보다 적게는 못 줄인다
			golden(uqPatch, "error-USERQUEST4094", 409, "USERQUEST4094", send(uqPatch, token, vars = uq(q2))) // Q2는 성공해서 끝났다
			val patchedCafe = send(uqPatch, token, editBody(body, set = mapOf("showCreatorProfile" to true)), vars = uq(q1)) // 카테고리가 있는 장소, 만든 사람 정보를 켠 채로
			val patchedStore = send(uqPatch, token, vars = uq(q3)) // 카테고리가 없는 장소, 만든 사람 정보를 끔
			golden(uqPatch, "success", 200, "COMMON200", patchedCafe, patchedStore)
		}

		step("user-quests-reports") {
			golden(uqReport, "success", 201, "COMMON201", send(uqReport, otherToken, vars = uq(q1)))
			golden(uqReport, "error-USERQUEST4095", 409, "USERQUEST4095", send(uqReport, otherToken, vars = uq(q1)))
			golden(uqReport, "error-USERQUEST4005", 400, "USERQUEST4005", send(uqReport, token, vars = uq(q1))) // 만든 사람은 자기 퀘스트를 신고할 수 없다
			golden(uqReport, "error-USERQUEST404", 404, "USERQUEST404", send(uqReport, otherToken, vars = uq(missing)))
			golden(uqReport, "error-COMMON400", 400, "COMMON400", send(uqReport, otherToken, "{}", vars = uq(q1)))
		}

		step("user-quests-detail") {
			val byCreator = send(uqDetail, token, vars = uq(q1)) // 만든 사람이 봄: members[].userId가 모두 채워진다
			val byMember = send(uqDetail, otherToken, vars = uq(q1)) // 참여자가 봄: 내 줄만 userId가 있다
			val succeeded = send(uqDetail, otherToken, vars = uq(q2)) // 성공한 퀘스트(succeededAt 있음), 만든 사람 정보를 꺼서 연령대와 성별이 null
			val uncategorized = send(uqDetail, token, vars = uq(q3)) // 카테고리가 없는 장소(category null)
			val byOutsider = send(uqDetail, thirdToken, vars = uq(q1)) // 참여하지 않은 사람: 진행 중인 퀘스트는 보이지만 members는 빈 배열
			golden(uqDetail, "success", 200, "COMMON200", byCreator, byMember, succeeded, uncategorized, byOutsider)
			// 성공했거나 끝났거나 모집에 실패한 퀘스트는 참여자에게만 보인다: 참여하지 않은 사람은 404
			golden(uqDetail, "error-USERQUEST404", 404, "USERQUEST404", send(uqDetail, thirdToken, vars = uq(q2)))
			val byCode = send(uqCode, token, vars = mapOf("shareCode" to q1Code))
			val lowerCase = send(uqCode, otherToken, vars = mapOf("shareCode" to q2Code.lowercase())) // 대소문자를 구분하지 않는다
			golden(uqCode, "success", 200, "COMMON200", byCode, lowerCase)
			golden(
				uqCode, "error-USERQUEST404", 404, "USERQUEST404",
				send(uqCode, token, vars = mapOf("shareCode" to "ZZZZZZ")), send(uqCode, thirdToken, vars = mapOf("shareCode" to q2Code)),
			)
		}

		step("user-quests-terminal-states") {
			// Q2는 성공해서 끝났다: 참여, 취소, 내보내기는 USERQUEST4094
			golden(uqJoin, "error-USERQUEST4094", 409, "USERQUEST4094", send(uqJoin, thirdToken, vars = uq(q2)))
			golden(uqLeave, "error-USERQUEST4094", 409, "USERQUEST4094", send(uqLeave, otherToken, vars = uq(q2)))
			golden(uqKick, "error-USERQUEST4094", 409, "USERQUEST4094", send(uqKick, token, vars = uq(q2, "userId" to otherUserId)))
			// 시계를 옮기면 토큰이 모두 만료되므로 날짜는 DB 값을 바꿔 만든다.
			// Q3의 모집 마감을 어제로 옮긴다(수행일은 오늘, 참여자 3명이라 모집 실패는 아니다): 참여, 취소, 내보내기, 마감일 수정은 USERQUEST4007
			check(jdbc.update("UPDATE user_quests SET recruit_until = '2026-11-10' WHERE id = ?", q3) == 1)
			val joinClosed = send(uqJoin, jwt.createAccessToken(userService.createEmailUser("contract-fourth@example.com", "x", "계약넷째").id!!), vars = uq(q3))
			val leaveClosed = send(uqLeave, otherToken, vars = uq(q3))
			val kickClosed = send(uqKick, token, vars = uq(q3, "userId" to thirdUserId))
			golden(uqPatch, "error-USERQUEST4007", 400, "USERQUEST4007", send(uqPatch, token, vars = uq(q3))) // 마감일을 보내면 막힌다
			// 모집 실패: CONTR1(만든 사람 혼자)의 모집 마감을 어제로 옮긴다. 인증과 수정은 USERQUEST4008
			val contr1 = jdbc.queryForObject("SELECT id FROM user_quests WHERE share_code = 'CONTR1'", Long::class.java)!!
			check(jdbc.update("UPDATE user_quests SET recruit_until = '2026-11-10' WHERE id = ?", contr1) == 1)
			golden(uqVerify, "error-USERQUEST4008", 400, "USERQUEST4008", send(uqVerify, token, vars = uq(contr1)))
			val patchFailed = send(uqPatch, token, vars = uq(contr1))
			// Q3의 수행일을 어제로 옮긴다(수행일 지남): 인증은 USERQUEST4001, 수정은 USERQUEST4008, 참여와 취소와 내보내기는 USERQUEST4007
			check(jdbc.update("UPDATE user_quests SET quest_date = '2026-11-10', recruit_until = '2026-11-09' WHERE id = ?", q3) == 1)
			golden(uqVerify, "error-USERQUEST4001", 400, "USERQUEST4001", send(uqVerify, token, vars = uq(q3)))
			golden(uqPatch, "error-USERQUEST4008", 400, "USERQUEST4008", patchFailed, send(uqPatch, token, vars = uq(q3)))
			golden(uqJoin, "error-USERQUEST4007", 400, "USERQUEST4007", joinClosed, send(uqJoin, jwt.createAccessToken(userService.createEmailUser("contract-fifth@example.com", "x", "계약다섯째").id!!), vars = uq(q3)))
			golden(uqLeave, "error-USERQUEST4007", 400, "USERQUEST4007", leaveClosed, send(uqLeave, otherToken, vars = uq(q3)))
			golden(uqKick, "error-USERQUEST4007", 400, "USERQUEST4007", kickClosed, send(uqKick, token, vars = uq(q3, "userId" to thirdUserId)))
		}

		step("user-quests-delete") {
			golden(uqDelete, "error-USERQUEST403", 403, "USERQUEST403", send(uqDelete, otherToken, vars = uq(q1)))
			golden(uqDelete, "success", 200, "COMMON200", send(uqDelete, token, vars = uq(q3))) // 수행일이 지난 퀘스트도 삭제할 수 있다
			golden(uqDelete, "error-USERQUEST404", 404, "USERQUEST404", send(uqDelete, token, vars = uq(q3)), send(uqDelete, token, vars = uq(missing)))
			golden(uqDetail, "error-USERQUEST404", 404, "USERQUEST404", send(uqDetail, token, vars = uq(missing)), send(uqDetail, token, vars = uq(q3))) // 삭제한 퀘스트도 404
		}

		// ---- 장소 한줄평. 이 시점(11/11): token의 사용자는 계약궁을 두 번(11/10 첫 방문, 11/11 재방문), 계약카페를 한 번 인증했다.
		// 한줄평은 방문(도착 인증 기록) 하나에 하나다. 계약궁 재방문에는 쓰지 않고 남겨 둔다(목록의 canWrite = true 표본).
		// 계약타인(otherToken)은 계약휴게소를 인증했고(otherCompletionId), 아래에서 계약궁도 인증해 한줄평을 쓴다(계약궁 한줄평 2개: 다음 쪽 표본).
		// 쓰기 요청 골든이 shareProfile = true라 세 한줄평 모두 쓴 사람 정보를 공개한다. 목록 단계에서 계약타인의 관심 카테고리를 token의 사용자와 겹치게 넣어
		// writer, matchedInterests, similarItems 표본을 만들고, 끝에 계약타인이 공개를 꺼서 writer = null 표본을 만든다.
		var myReviewId = 0L
		var cafeReviewId = 0L
		var otherReviewId = 0L
		val missingReview = mapOf("reviewId" to 999_999_999L)

		step("review-tags") {
			golden(reviewTags, "success", 200, "COMMON200", send(reviewTags, token))
		}

		step("completions-review") {
			val first = mapOf("completionId" to firstCompletionId)
			val body = rvCreate.bodyJson()!!
			golden(
				rvCreate, "error-COMMON400", 400, "COMMON400",
				send(rvCreate, token, "{}", vars = first),
				send(rvCreate, token, editBody(body, set = mapOf("tags" to listOf("COZY", "QUIET", "SOLO", "FAMILY"))), vars = first),
				send(rvCreate, token, editBody(body, set = mapOf("tags" to listOf("NOPE"))), vars = first),
			)
			golden(rvCreate, "error-REVIEW4001", 400, "REVIEW4001", send(rvCreate, token, editBody(body, set = mapOf("content" to "${UserQuestTestBase.PROFANITY} 여기")), vars = first))
			golden(rvCreate, "error-COMPLETION404", 404, "COMPLETION404", send(rvCreate, token, vars = mapOf("completionId" to 999_999_999L)))
			golden(rvCreate, "error-COMPLETION403", 403, "COMPLETION403", send(rvCreate, token, vars = mapOf("completionId" to otherCompletionId)))
			val mine = send(rvCreate, token, vars = first)
			val tagsOnly = send(rvCreate, token, editBody(body, remove = listOf("content")), vars = mapOf("completionId" to cafeCompletionId))
			val otherVisit = send(complete, otherToken, vars = mapOf("placeId" to heritageId))
			check(otherVisit.status == 201) { "다른 사용자 계약궁 인증 준비 실패: ${otherVisit.status} ${otherVisit.body}" }
			val contentOnly = send(rvCreate, otherToken, editBody(body, remove = listOf("tags")), vars = mapOf("completionId" to otherVisit.data("completionId").asLong()))
			golden(rvCreate, "success", 201, "COMMON201", mine, tagsOnly, contentOnly)
			golden(rvCreate, "error-REVIEW409", 409, "REVIEW409", send(rvCreate, token, vars = first))
			myReviewId = mine.data("reviewId").asLong()
			cafeReviewId = tagsOnly.data("reviewId").asLong()
			otherReviewId = contentOnly.data("reviewId").asLong()
		}

		step("reviews-photo") {
			fun upload(reviewId: Long, bytes: ByteArray? = ImageTestSupport.jpeg(), type: String = "image/jpeg", part: String = rvPhoto.multipart!!.get("part").asString()): Res {
				val b = multipart(rvPhoto.path.replace("{reviewId}", reviewId.toString()))
				if (bytes != null) b.file(MockMultipartFile(part, "review.jpg", type, bytes))
				b.header("Authorization", "Bearer $token")
				val r = mvc.perform(b).andReturn().response
				return Res(r.status, r.getContentAsString(Charsets.UTF_8))
			}
			golden(rvPhoto, "error-REVIEW404", 404, "REVIEW404", upload(999_999_999L))
			golden(rvPhoto, "error-REVIEW403", 403, "REVIEW403", upload(otherReviewId))
			golden(
				rvPhoto, "error-FILE4001", 400, "FILE4001",
				upload(myReviewId, bytes = null), upload(myReviewId, part = "file"),
				upload(myReviewId, "plain text".toByteArray()), upload(myReviewId, type = "image/gif"),
			)
			golden(rvPhoto, "error-FILE413", 413, "FILE413", upload(myReviewId, ByteArray(10 * 1024 * 1024 + 1)))
			// 처음 올리기와 바꾸기(PNG)
			golden(rvPhoto, "success", 201, "COMMON201", upload(myReviewId), upload(myReviewId, ImageTestSupport.png(), "image/png"))
		}

		step("places-reviews") {
			val heritage = mapOf("placeId" to heritageId)
			fun firstPage() = send(rvList, token, query = mapOf("size" to "1"), vars = heritage)
			fun nextPage() = send(rvList, token, query = mapOf("size" to "1", "cursor" to firstPage().data("nextCursor").asString()), vars = heritage)
			// 계약궁: token은 재방문에 아직 안 써서 canWrite = true, 계약타인은 쓸 방문이 없어 false. 계약카페: 키워드만 쓴 한줄평(content null, 사진 없음) 하나(다음 쪽 없음).
			// 계약타인은 프로필 사진이 있고(profileImageUrl 값 표본) token의 사용자는 앞 단계에서 지웠다
			check(jdbc.update("UPDATE users SET profile_image_key = 'profiles/contract-review.jpg' WHERE id = ?", otherUserId) == 1)
			// 쓴 사람 정보: 세 한줄평 모두 공개(shareProfile = true)로 썼다. token의 사용자는 20대, 여성, 관심 카페·유적지(온보딩 단계)이고
			// 계약타인(30대, 남성)에게 관심 카테고리 유적지·공원을 넣어 유적지가 겹치게 한다(지원되는 경로인 온보딩 수정으로 넣는다).
			//  - items[].writer 값, matchedInterests 원소: 서로의 한줄평을 볼 때. 내 한줄평은 writer만 있고 matchedInterests는 빈 배열이다
			//  - similarItems[] 원소: token이 본 계약궁(계약타인의 글만 쓴 한줄평), 계약타인이 본 계약궁(사진 있는 한줄평)과 계약카페(키워드만, content null)
			//  - 다음 쪽(cursor)은 similarItems가 빈 배열이다
			val overlap = send(onbPatch, otherToken, """{"interests":["HERITAGE","PARK"]}""")
			check(overlap.status == 200) { "계약타인 관심 카테고리 준비 실패: ${overlap.status} ${overlap.body}" }
			val shared = arrayOf(
				send(rvList, token, vars = heritage), send(rvList, otherToken, vars = heritage), firstPage(), nextPage(),
				send(rvList, otherToken, vars = mapOf("placeId" to cafeId)), send(rvList, token, vars = mapOf("placeId" to cafeId)),
			)
			// writer.ageGroup, writer.gender의 null 표본: 계약타인이 연령대와 성별을 비공개로 한 경우(예전에 저장된 값이라 DB로 넣고 되돌린다)
			check(jdbc.update("UPDATE users SET age_group = 'UNDISCLOSED', gender = 'UNDISCLOSED' WHERE id = ?", otherUserId) == 1)
			val undisclosed = send(rvList, token, vars = heritage)
			check(jdbc.update("UPDATE users SET age_group = 'THIRTIES', gender = 'MALE' WHERE id = ?", otherUserId) == 1)
			// writer = null 표본: 계약타인이 shareProfile을 빼고 고치면 공개가 꺼진다(통째로 바꾸는 규칙). 이때 token의 similarItems도 빈다
			val unshared = send(rvPatch, otherToken, editBody(rvPatch.bodyJson()!!, remove = listOf("shareProfile")), vars = mapOf("reviewId" to otherReviewId))
			check(unshared.status == 200 && !unshared.data("shareProfile").asBoolean()) { "계약타인 공개 끄기 준비 실패: ${unshared.status} ${unshared.body}" }
			golden(rvList, "success", 200, "COMMON200", *shared, undisclosed, send(rvList, token, vars = heritage))
			golden(
				rvList, "error-COMMON400", 400, "COMMON400",
				send(rvList, token, query = mapOf("size" to "0"), vars = heritage), send(rvList, token, query = mapOf("cursor" to "0"), vars = heritage),
			)
			golden(rvList, "error-PLACE404", 404, "PLACE404", send(rvList, token, vars = mapOf("placeId" to 999_999_999L)))
		}

		step("reviews-patch") {
			val body = rvPatch.bodyJson()!!
			val mine = mapOf("reviewId" to myReviewId)
			// 사진 있는 한줄평(계약궁)과 사진 없는 한줄평(계약카페, 키워드를 비우고 글만)
			golden(
				rvPatch, "success", 200, "COMMON200",
				send(rvPatch, token, vars = mine), send(rvPatch, token, editBody(body, remove = listOf("tags")), vars = mapOf("reviewId" to cafeReviewId)),
			)
			golden(rvPatch, "error-COMMON400", 400, "COMMON400", send(rvPatch, token, "{}", vars = mine))
			golden(rvPatch, "error-REVIEW4001", 400, "REVIEW4001", send(rvPatch, token, editBody(body, set = mapOf("content" to UserQuestTestBase.PROFANITY)), vars = mine))
			golden(rvPatch, "error-REVIEW404", 404, "REVIEW404", send(rvPatch, token, vars = missingReview))
			golden(rvPatch, "error-REVIEW403", 403, "REVIEW403", send(rvPatch, token, vars = mapOf("reviewId" to otherReviewId)))
		}

		step("reviews-photo-delete") {
			val mine = mapOf("reviewId" to myReviewId)
			// 사진이 있을 때와 이미 없을 때 모두 성공이다
			golden(rvPhotoDelete, "success", 200, "COMMON200", send(rvPhotoDelete, token, vars = mine), send(rvPhotoDelete, token, vars = mine))
			golden(rvPhotoDelete, "error-REVIEW404", 404, "REVIEW404", send(rvPhotoDelete, token, vars = missingReview))
			golden(rvPhotoDelete, "error-REVIEW403", 403, "REVIEW403", send(rvPhotoDelete, token, vars = mapOf("reviewId" to otherReviewId)))
		}

		step("reviews-reports") {
			val mine = mapOf("reviewId" to myReviewId)
			golden(rvReport, "success", 201, "COMMON201", send(rvReport, otherToken, vars = mine))
			golden(rvReport, "error-REVIEW4091", 409, "REVIEW4091", send(rvReport, otherToken, vars = mine))
			golden(rvReport, "error-REVIEW4002", 400, "REVIEW4002", send(rvReport, token, vars = mine))
			golden(rvReport, "error-REVIEW4041", 404, "REVIEW4041", send(rvReport, otherToken, vars = missingReview))
			golden(
				rvReport, "error-COMMON400", 400, "COMMON400",
				send(rvReport, otherToken, "{}", vars = mine), send(rvReport, otherToken, """{"reason":"NOPE"}""", vars = mine),
			)
		}

		step("reviews-delete") {
			val mine = mapOf("reviewId" to myReviewId)
			golden(rvDelete, "error-REVIEW403", 403, "REVIEW403", send(rvDelete, token, vars = mapOf("reviewId" to otherReviewId)))
			golden(rvDelete, "success", 200, "COMMON200", send(rvDelete, token, vars = mine))
			golden(rvDelete, "error-REVIEW404", 404, "REVIEW404", send(rvDelete, token, vars = mine))
		}

		step("AUTH401: 토큰 없이 인증 엔드포인트 호출") {
			val samples = ContractSupport.requestIds().filter { it !in ContractSupport.authFlowIds }.map { ContractSupport.request(it) }.filter { it.auth }.map { spec ->
				val r = send(spec, null, vars = mapOf("placeId" to heritageId, "completionId" to cafeCompletionId, "userQuestId" to 1L, "userId" to 1L, "shareCode" to "ABCDEF", "reviewId" to 1L))
				if (r.status != 401 || r.code != "AUTH401") {
					throw AssertionError("[${spec.method} ${spec.path}] 토큰 없이 호출했는데 AUTH401이 아니다: HTTP ${r.status} ${r.body}")
				}
				r
			}
			golden("(auth: true 인 모든 엔드포인트)", "common", "error-AUTH401", 401, "AUTH401", *samples.toTypedArray())
		}

		step("auth: false 엔드포인트는 토큰 없이 401이 아니다") {
			for (spec in ContractSupport.requestIds().filter { it !in ContractSupport.authFlowIds }.map { ContractSupport.request(it) }.filter { !it.auth }) {
				val r = send(spec, null)
				if (r.status == 401 && r.code == "AUTH401") throw AssertionError("[${spec.method} ${spec.path}] auth=false 인데 AUTH401")
			}
		}

		step("고아 골든 없음(코드가 더 이상 만들지 않는 응답 골든)") {
			val onDisk = Files.list(ContractSupport.responsesDir).use { s -> s.map { it.fileName.toString() }.toList() }
			val owned = onDisk.filter { it.substringBefore('.') !in ContractSupport.authFlowIds } // 인증 흐름 골든은 ContractAuthFlowTest가 관리
			val orphans = owned.filter { it !in touched }
			if (orphans.isNotEmpty()) {
				if (ContractSupport.updateMode) {
					orphans.forEach { Files.delete(ContractSupport.responsesDir.resolve(it)) }
				} else {
					throw AssertionError("테스트가 더 이상 만들지 않는 응답 골든: $orphans (엔드포인트를 지웠으면 -Dcontract.update=true 로 정리)")
				}
			}
			val unknownIds = onDisk.map { it.substringBefore('.') }.toSet() - ContractSupport.requestIds().toSet() - "common"
			if (unknownIds.isNotEmpty()) throw AssertionError("요청 골든(requests 폴더의 JSON)이 없는 응답 골든 id: $unknownIds")
		}
		return steps
	}

	// ---- 요청 계약: 필수 키가 빠지면 COMMON400 + data.errors[].field

	@TestFactory
	fun requiredFieldsAreEnforced(): List<DynamicTest> {
		val tests = mutableListOf<DynamicTest>()
		val u = userService.createEmailUser("contract-required@example.com", "x", "계약필수")
		val token = jwt.createAccessToken(u.id!!)
		val vars = mapOf("placeId" to heritageId, "completionId" to cafeId, "userQuestId" to 1L, "userId" to 1L, "shareCode" to "ABCDEF", "reviewId" to 1L)

		fun expect400(spec: RequestSpec, what: String, r: Res, field: String) {
			val fields = r.node.get("data")?.get("errors")?.let { e -> with(ContractSupport) { e.items() } }?.map { it.get("field").asString() } ?: emptyList()
			if (r.status != 400 || r.code != "COMMON400" || field !in fields) {
				throw AssertionError("[${spec.method} ${spec.path}] $what 빠졌는데 COMMON400 + errors[].field=$field 가 아니다: HTTP ${r.status} ${r.body}")
			}
		}

		for (id in ContractSupport.requestIds()) {
			val spec = ContractSupport.request(id)
			spec.requiredBody.forEach { key ->
				tests += DynamicTest.dynamicTest("$id: 본문 $key 누락 -> COMMON400") {
					val r = send(spec, token, body = spec.bodyWithout(key), vars = vars)
					expect400(spec, "본문 키 '$key' 가", r, key)
				}
			}
			for (q in spec.requiredQuery) {
				tests += DynamicTest.dynamicTest("$id: 쿼리 $q 누락 -> COMMON400") {
					val r = send(spec, token, query = spec.query() - q, vars = vars)
					expect400(spec, "쿼리 '$q' 가", r, q)
				}
			}
		}
		return tests
	}
}
