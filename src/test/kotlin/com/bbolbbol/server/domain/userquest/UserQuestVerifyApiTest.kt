package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * POST /user-quests/{id}/verifications(인증과 성공 판정). 장소는 DbFixture의 카페(37.58, 126.98, 인증 반경 100m)다.
 * 위도 0.0008도는 약 89m, 0.0012도는 약 133m다. 퀘스트는 기본으로 오늘(2026-11-10) 수행이다.
 * 규칙: 수행일 당일에만 인증하고, 인증한 사람이 2명이 되는 순간 성공(그때까지 인증한 사람 모두 +100), 성공 뒤 같은 날 인증한 사람도 즉시 +100.
 */
class UserQuestVerifyApiTest : UserQuestTestBase() {

	private fun verifyBody(lat: Double = 37.58, lng: Double = 126.98, accuracy: Double = 10.0, mock: Boolean = false) =
		"""{"lat":$lat,"lng":$lng,"accuracy":$accuracy,"isMockLocation":$mock}"""

	private fun verify(id: Long, viewer: Long? = me, body: String = verifyBody()) = postJson("/user-quests/$id/verifications", body, viewer)

	private fun verified(id: Long, viewer: Long = me, body: String = verifyBody()): JsonNode =
		data(verify(id, viewer, body).andExpect(status().isCreated))

	private fun detail(id: Long, viewer: Long = me) = data(getUrl("/user-quests/$id", viewer).andExpect(status().isOk))

	private fun succeededAt(id: Long): Any? = jdbc.queryForMap("SELECT succeeded_at FROM user_quests WHERE id = ?", id)["succeeded_at"]

	/** 이 퀘스트로 이 사용자가 받은 성공 보너스 합(포인트 내역). */
	private fun bonus(id: Long, userId: Long): Int = count(
		"SELECT COALESCE(SUM(point), 0) FROM point_histories WHERE user_quest_id = ? AND user_id = ? AND type = 'USER_QUEST_BONUS'", id, userId,
	)

	/** 만든 사람 + 참여자들이 있는 퀘스트(카페). */
	private fun questWith(vararg joiners: Long, capacity: Int = 4): UserQuest {
		val q = seedQuest(capacity = capacity)
		joiners.forEach { join(q, it) }
		return q
	}

	// ---- 인증과 성공

	@Test
	@DisplayName("인증 흐름(2명): 한 명이 인증하면 201과 {verifiedAt, succeeded=false, earnedPoint=0, totalPoint, remainingCount=1}, 두 번째 인증에서 성공하고 둘 다 +100")
	fun twoPeopleFlow() {
		val q = questWith(other)
		val id = q.id!!
		clock.setKst("2026-11-10T14:05:09")
		val r = verify(id)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.message").value("퀘스트를 인증했습니다."))
		val first = data(r)
		assertThat(first.propertyNames().toList()).containsExactlyInAnyOrder("verifiedAt", "succeeded", "earnedPoint", "totalPoint", "remainingCount")
		assertThat(first.at("/verifiedAt").asString()).isEqualTo("2026-11-10T14:05:09")
		assertThat(first.at("/succeeded").asBoolean()).isFalse()
		assertThat(first.at("/earnedPoint").asInt()).isZero()
		assertThat(first.at("/totalPoint").asLong()).isZero()
		assertThat(first.at("/remainingCount").asInt()).isEqualTo(1)
		assertThat(succeededAt(id)).isNull()
		val afterFirst = detail(id, other)
		assertThat(afterFirst.at("/members").toList().map { it.at("/verified").asBoolean() }).containsExactly(true, false)
		assertThat(afterFirst.at("/status").asString()).isEqualTo("TODAY")
		assertThat(afterFirst.at("/verifiedCount").asInt()).isEqualTo(1)
		assertThat(afterFirst.at("/verified").asBoolean()).isFalse()
		assertThat(bonus(id, me)).describedAs("성공 전에는 점수가 없다").isZero()

		clock.setKst("2026-11-10T14:30:00")
		val second = verified(id, other)
		assertThat(second.at("/succeeded").asBoolean()).isTrue()
		assertThat(second.at("/earnedPoint").asInt()).isEqualTo(100)
		assertThat(second.at("/totalPoint").asLong()).isEqualTo(100)
		assertThat(second.at("/remainingCount").asInt()).isZero()
		assertThat(succeededAt(id)).isNotNull()
		val done = detail(id)
		assertThat(done.at("/status").asString()).isEqualTo("SUCCEEDED")
		assertThat(done.at("/succeededAt").asString()).isEqualTo("2026-11-10T14:30:00")
		assertThat(done.at("/verifiedCount").asInt()).isEqualTo(2)
		assertThat(done.at("/members").toList().map { it.at("/verified").asBoolean() }).containsExactly(true, true)
		assertThat(done.at("/myRewardPoint").asInt()).describedAs("먼저 인증한 사람도 성공하는 순간 받는다").isEqualTo(100)
		assertThat(bonus(id, me)).isEqualTo(100)
		assertThat(bonus(id, other)).isEqualTo(100)
		// 이미 인증한 사람이 다시 인증하면 4093이다(성공한 퀘스트라는 4094가 아니다: 성공 뒤에도 인증은 된다)
		verify(id, me).expectError(409, "USERQUEST4093")
	}

	@Test
	@DisplayName("3명: 첫 인증은 남은 수 1, 두 번째 인증에서 성공(둘 다 +100), 성공 뒤 세 번째 인증도 인증 즉시 +100. 인증하지 않은 사람은 점수가 없다")
	fun thirdVerifierAfterSuccess() {
		val third = fx.user("셋째")
		val fourth = fx.user("넷째")
		val q = questWith(other, third, fourth)
		val first = verified(q.id!!, me)
		assertThat(first.at("/remainingCount").asInt()).isEqualTo(1)
		assertThat(first.at("/succeeded").asBoolean()).isFalse()
		clock.setKst("2026-11-10T13:00:00")
		val second = verified(q.id!!, other)
		assertThat(second.at("/remainingCount").asInt()).isZero()
		assertThat(second.at("/succeeded").asBoolean()).isTrue()
		assertThat(second.at("/earnedPoint").asInt()).isEqualTo(100)
		assertThat(bonus(q.id!!, me)).isEqualTo(100)

		clock.setKst("2026-11-10T18:00:00")
		val last = verified(q.id!!, third)
		assertThat(last.at("/succeeded").asBoolean()).describedAs("이미 성공한 퀘스트").isTrue()
		assertThat(last.at("/earnedPoint").asInt()).isEqualTo(100)
		assertThat(last.at("/totalPoint").asLong()).isEqualTo(100)
		assertThat(last.at("/remainingCount").asInt()).isZero()
		assertThat(bonus(q.id!!, third)).isEqualTo(100)
		val row = jdbc.queryForMap("SELECT reward_point, rewarded_at FROM user_quest_members WHERE user_quest_id = ? AND user_id = ?", q.id, third)
		assertThat((row["reward_point"] as Number).toInt()).isEqualTo(100)
		assertThat(row["rewarded_at"].toString().replace(' ', 'T')).describedAs("받은 시각은 자기 인증 시각").startsWith("2026-11-10T18:00")
		val d = detail(q.id!!)
		assertThat(d.at("/succeededAt").asString()).describedAs("성공 시각은 두 번째 인증 시각 그대로").isEqualTo("2026-11-10T13:00:00")
		assertThat(d.at("/verifiedCount").asInt()).isEqualTo(3)
		assertThat(bonus(q.id!!, fourth)).describedAs("인증하지 않은 사람").isZero()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ?", q.id!!)).isEqualTo(3)
	}

	@Test
	@DisplayName("1명만 인증하고 수행일이 지나면 ENDED이고 점수가 없다. 다음 날에는 남은 사람이 인증할 수 없다(USERQUEST4001)")
	fun onlyOneVerifiedEnds() {
		val q = questWith(other)
		verified(q.id!!, me)
		clock.setKst("2026-11-11T00:00:00")
		verify(q.id!!, other).expectError(400, "USERQUEST4001")
		val d = detail(q.id!!)
		assertThat(d.at("/status").asString()).isEqualTo("ENDED")
		assertThat(d.at("/myRewardPoint").asInt()).isZero()
		assertThat(succeededAt(q.id!!)).isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ?", q.id!!)).isZero()
	}

	@Test
	@DisplayName("혼자서는 성공하지 않는다(남은 수 1). 다른 사람이 들어와 인증하면 그때 성공한다")
	fun needsTwoMembers() {
		val q = questWith()
		val alone = verified(q.id!!)
		assertThat(alone.at("/succeeded").asBoolean()).isFalse()
		assertThat(alone.at("/remainingCount").asInt()).isEqualTo(1)
		assertThat(detail(q.id!!).at("/status").asString()).isEqualTo("TODAY")

		join(q, other)
		assertThat(detail(q.id!!, other).at("/members").toList().map { it.at("/verified").asBoolean() }).containsExactly(true, false)
		assertThat(verified(q.id!!, other).at("/succeeded").asBoolean()).isTrue()
	}

	@Test
	@DisplayName("인증과 위치 기록: 제출한 좌표와 정확도를 남기고 인증 시각은 한국 시간이다")
	fun storesLocation() {
		val q = questWith(other)
		clock.setKst("2026-11-10T09:30:00")
		verified(q.id!!, other, verifyBody(lat = 37.5805, lng = 126.9803, accuracy = 7.5))
		val row = jdbc.queryForMap(
			"SELECT verified_at, verified_lat, verified_lng, verified_accuracy_m FROM user_quest_members WHERE user_quest_id = ? AND user_id = ?",
			q.id, other,
		)
		assertThat(row["verified_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T09:30:00")
		assertThat(row["verified_lat"]).isEqualTo(37.5805)
		assertThat(row["verified_lng"]).isEqualTo(126.9803)
		assertThat(row["verified_accuracy_m"]).isEqualTo(7.5)
	}

	// ---- 위치 판정

	@Test
	@DisplayName("위치 판정은 도착 인증과 같다: 모의 위치 COMPLETION4003, 정확도 100m 초과 COMPLETION4002, 반경(100m) 밖 COMPLETION4001. 경계값(정확도 100, 반경 안)은 통과한다")
	fun locationRules() {
		val q = questWith(other)
		val id = q.id!!
		verify(id, me, verifyBody(mock = true)).expectError(400, "COMPLETION4003")
		verify(id, me, verifyBody(accuracy = 100.1)).expectError(400, "COMPLETION4002")
		verify(id, me, verifyBody(lat = 37.5812)).expectError(400, "COMPLETION4001") // 약 133m
		verify(id, me, verifyBody(lng = 126.9815)).expectError(400, "COMPLETION4001")
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ? AND verified_at IS NOT NULL", id)).isZero()

		verified(id, me, verifyBody(accuracy = 100.0)) // 100m 이하는 허용
		verified(id, other, verifyBody(lat = 37.5808)) // 약 89m, 반경 안
	}

	@Test
	@DisplayName("위치 판정 순서: 모의 위치가 정확도보다, 정확도가 반경보다 먼저다")
	fun locationOrder() {
		val q = questWith(other)
		verify(q.id!!, me, verifyBody(lat = 38.0, accuracy = 500.0, mock = true)).expectError(400, "COMPLETION4003")
		verify(q.id!!, me, verifyBody(lat = 38.0, accuracy = 500.0)).expectError(400, "COMPLETION4002")
		verify(q.id!!, me, verifyBody(lat = 38.0)).expectError(400, "COMPLETION4001")
	}

	@Test
	@DisplayName("인증 반경은 퀘스트에 저장된 값이다: 새 장소(공원)는 300m라서 250m 떨어져도 되고 350m는 안 된다")
	fun usesQuestRadius() {
		val park = created(
			createBody(
				placeId = null,
				extra = mapOf("kakaoPlaceId" to "FAKE-1003", "placeName" to "서울숲", "lat" to 37.5444, "lng" to 127.0374),
			),
		)
		val id = questId(park)
		assertThat(park.at("/radius").asInt()).isEqualTo(300)
		verify(id, me, verifyBody(lat = 37.5444 + 0.00315, lng = 127.0374)).expectError(400, "COMPLETION4001") // 약 350m
		verified(id, me, verifyBody(lat = 37.5444 + 0.00225, lng = 127.0374)) // 약 250m
	}

	// ---- 검사 순서와 오류

	@Test
	@DisplayName("참여자가 아니면 USERQUEST4041이고(만든 사람이 아니어도, 참여하지 않았어도), 없는 퀘스트는 404, 숨긴 퀘스트는 참여자가 아닌 사람에게 404다")
	fun notAMember() {
		val q = questWith()
		verify(q.id!!, other).expectError(404, "USERQUEST4041")
		verify(987654321L).expectError(404, "USERQUEST404")
		val hidden = seedQuest().also { setQuest(it.id!!, "hidden", true) }
		verify(hidden.id!!, other).expectError(404, "USERQUEST404")
		verify(hidden.id!!, me).andExpect(status().isCreated) // 참여자는 숨긴 퀘스트도 인증한다
		call(post("/user-quests/abc/verifications").contentType(MediaType.APPLICATION_JSON).content(verifyBody()), me)
			.expectError(400, "COMMON400")
	}

	@Test
	@DisplayName("수행일 규칙: 수행일 전날과 다음 날은 USERQUEST4001, 수행일 0시부터 23:59:59까지 인증할 수 있다")
	fun questDayRules() {
		val tomorrow = seedQuest(questDate = today.plusDays(1), recruitUntil = today)
		join(tomorrow, other)
		verify(tomorrow.id!!, me).expectError(400, "USERQUEST4001") // 수행일 전날
		clock.setKst("2026-11-11T00:00:00")
		verified(tomorrow.id!!, me) // 수행일 0시
		clock.setKst("2026-11-11T23:59:59")
		assertThat(verified(tomorrow.id!!, other).at("/succeeded").asBoolean()).isTrue()

		clock.setKst("2026-11-10T12:00:00")
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(4))
		join(ended, other)
		verify(ended.id!!, me).expectError(400, "USERQUEST4001")

		val questDay = seedQuest(questDate = today, recruitUntil = today.minusDays(2))
		join(questDay, other)
		clock.setKst("2026-11-10T23:59:59")
		verified(questDay.id!!, me)
		clock.setKst("2026-11-11T00:00:00")
		verify(questDay.id!!, other).expectError(400, "USERQUEST4001")
	}

	@Test
	@DisplayName("모집 실패(마감이 지났는데 만든 사람뿐) 퀘스트는 수행일이어도 인증할 수 없다(USERQUEST4008). 4008은 수행일 검사(4001)보다 먼저다")
	fun recruitFailedCannotVerify() {
		val failed = seedQuest(questDate = today, recruitUntil = today.minusDays(1))
		assertThat(detail(failed.id!!).at("/status").asString()).isEqualTo("CANCELLED")
		verify(failed.id!!, me).expectError(400, "USERQUEST4008")
		val failedFuture = seedQuest(questDate = today.plusDays(2), recruitUntil = today.minusDays(1))
		verify(failedFuture.id!!, me).expectError(400, "USERQUEST4008") // 수행일 전이지만 4001보다 4008이 먼저
		// 마감 = 수행일이면 그날은 아직 모집 중이라 혼자여도 모집 실패가 아니다(인증은 되고 성공은 아니다)
		val sameDay = seedQuest(questDate = today, recruitUntil = today)
		assertThat(verified(sameDay.id!!, me).at("/succeeded").asBoolean()).isFalse()
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE verified_at IS NOT NULL AND user_quest_id IN (?, ?)", failed.id!!, failedFuture.id!!)).isZero()
	}

	@Test
	@DisplayName("이미 인증했으면 USERQUEST4093이고 인증 기록과 점수는 그대로다. 성공한 뒤에도 4093이다(보너스가 두 번 나가지 않는다)")
	fun alreadyVerified() {
		val third = fx.user("셋째")
		val q = questWith(other, third)
		val first = verified(q.id!!)
		verify(q.id!!).expectError(409, "USERQUEST4093")
		assertThat(first.at("/verifiedAt").asString()).isEqualTo("2026-11-10T12:00:00")
		verified(q.id!!, other) // 2명 인증해 성공
		verified(q.id!!, third)
		verify(q.id!!).expectError(409, "USERQUEST4093")
		verify(q.id!!, third).expectError(409, "USERQUEST4093")
		assertThat(bonus(q.id!!, me)).isEqualTo(100)
		assertThat(bonus(q.id!!, third)).isEqualTo(100)
	}

	@Test
	@DisplayName("온보딩을 마치지 않은 참여자는 COMPLETION4031이다. 참여는 됐지만 인증은 못 한다")
	fun onboardingRequired() {
		val newbie = fx.user("새내기", onboarded = false)
		val q = questWith(newbie)
		verify(q.id!!, newbie).expectError(403, "COMPLETION4031")
		verify(q.id!!, newbie, verifyBody(mock = true)).expectError(403, "COMPLETION4031") // 위치 판정보다 먼저
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ? AND verified_at IS NOT NULL", q.id!!)).isZero()
	}

	@Test
	@DisplayName("검사 순서 조합: 참여자 아님(4041) > 모집 실패(4008) > 수행일이 아님(4001) > 이미 인증함(4093) > 온보딩(4031) > 위치 판정")
	fun checkOrderCombinations() {
		// 4041이 4008보다 먼저: 모집 실패한 퀘스트라도 참여자가 아니면 4041이다. 성공한 퀘스트도 참여자가 아니면 4041이다
		val failed = seedQuest(questDate = today, recruitUntil = today.minusDays(1))
		verify(failed.id!!, other).expectError(404, "USERQUEST4041")
		val doneNotMine = seedQuest().also { setQuest(it.id!!, "succeeded_at", noon) }
		verify(doneNotMine.id!!, other).expectError(404, "USERQUEST4041")

		// 성공했고 수행일도 지났으면 4001이다(성공 여부는 인증을 막지 않는다)
		val doneAndEnded = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(4)).also { setQuest(it.id!!, "succeeded_at", noon) }
		join(doneAndEnded, other)
		verify(doneAndEnded.id!!, other).expectError(400, "USERQUEST4001")

		// 4001이 4093보다 먼저: 끝났거나 수행일 전인 퀘스트에서 이미 인증한 참여자는 4093이 아니라 4001이다
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(4))
		join(ended, other)
		verifiedMember(ended, me)
		verify(ended.id!!, me).expectError(400, "USERQUEST4001")
		val upcoming = seedQuest(questDate = today.plusDays(1), recruitUntil = today.plusDays(1))
		verifiedMember(upcoming, me)
		verify(upcoming.id!!, me).expectError(400, "USERQUEST4001")

		// 4093이 4031과 위치 판정보다 먼저: 이미 인증한 참여자가 온보딩을 마치지 않았고 모의 위치로 보내도 4093이다
		val newbie = fx.user("새내기", onboarded = false)
		val ongoing = seedQuest()
		verifiedMember(ongoing, newbie)
		verify(ongoing.id!!, newbie, verifyBody(mock = true)).expectError(409, "USERQUEST4093")

		// 4031이 위치 판정보다 먼저(아직 인증하지 않은 참여자)
		val newbie2 = fx.user("새내기2", onboarded = false)
		join(ongoing, newbie2)
		verify(ongoing.id!!, newbie2, verifyBody(mock = true)).expectError(403, "COMPLETION4031")
	}

	@Test
	@DisplayName("입력 오류는 COMMON400이다: lat, lng, accuracy, isMockLocation 누락, 범위 밖 좌표, 음수 정확도, 타입 오류")
	fun requestValidation() {
		val q = questWith(other)
		val url = "/user-quests/${q.id}/verifications"
		fun fields(body: String) = errorFields(postJson(url, body))
		assertThat(fields("""{"lng":126.98,"accuracy":10.0,"isMockLocation":false}""")).containsExactly("lat")
		assertThat(fields("""{"lat":37.58,"accuracy":10.0,"isMockLocation":false}""")).containsExactly("lng")
		assertThat(fields("""{"lat":37.58,"lng":126.98,"isMockLocation":false}""")).containsExactly("accuracy")
		assertThat(fields("""{"lat":37.58,"lng":126.98,"accuracy":10.0}""")).containsExactly("isMockLocation")
		assertThat(fields("""{"lat":91,"lng":126.98,"accuracy":10.0,"isMockLocation":false}""")).containsExactly("lat")
		assertThat(fields("""{"lat":37.58,"lng":181,"accuracy":10.0,"isMockLocation":false}""")).containsExactly("lng")
		assertThat(fields("""{"lat":37.58,"lng":126.98,"accuracy":-1,"isMockLocation":false}""")).containsExactly("accuracy")
		postJson(url, """{"lat":"abc","lng":126.98,"accuracy":10.0,"isMockLocation":false}""").expectError(400, "COMMON400")
		postJson(url, "").expectError(400, "COMMON400")
	}

	// ---- 탈퇴한 참여자

	@Test
	@DisplayName("성공 판정은 탈퇴한 참여자를 세지 않는다: 인증하고 탈퇴한 사람은 인증 수와 보너스에 들어가지 않고, 탈퇴하지 않은 2명이 인증해야 성공한다")
	fun withdrawnMembersAreIgnored() {
		val gone = fx.user("떠난이", withdrawn = true)
		val q = questWith(gone, other)
		members.findByUserQuestIdAndUserId(q.id!!, gone)!!.also { it.verifiedAt = noon; members.save(it) }
		val mine = verified(q.id!!, me)
		assertThat(mine.at("/succeeded").asBoolean()).describedAs("탈퇴한 사람의 인증은 세지 않는다").isFalse()
		assertThat(mine.at("/remainingCount").asInt()).describedAs("탈퇴한 사람은 인증 수에 넣지 않는다").isEqualTo(1)
		val last = verified(q.id!!, other)
		assertThat(last.at("/succeeded").asBoolean()).isTrue()
		assertThat(bonus(q.id!!, gone)).isZero()
		assertThat(bonus(q.id!!, me)).isEqualTo(100)

		val lone = questWith(fx.user("또떠난이", withdrawn = true))
		assertThat(verified(lone.id!!, me).at("/succeeded").asBoolean()).describedAs("활성 참여자가 1명뿐이다").isFalse()
	}

	// ---- 동시성

	@Test
	@DisplayName("두 명이 동시에 인증해도 성공 처리는 한 번만 일어나고(앞선 요청은 succeeded=false, 뒤 요청이 성공) 둘 다 100점씩 한 번만 받는다(500 없음)")
	fun concurrentLastTwoVerifications() {
		val q = questWith(other)
		val id = q.id!!
		val tokens = listOf(auth(me), auth(other))
		val statuses = Collections.synchronizedList(mutableListOf<Int>())
		val succeeded = Collections.synchronizedList(mutableListOf<Boolean>())
		val pool = Executors.newFixedThreadPool(tokens.size)
		val ready = CountDownLatch(tokens.size)
		val go = CountDownLatch(1)
		tokens.forEach { token ->
			pool.submit {
				ready.countDown()
				go.await()
				val res = mvc.perform(
					post("/user-quests/$id/verifications").header("Authorization", token)
						.contentType(MediaType.APPLICATION_JSON).content(verifyBody()),
				).andReturn().response
				statuses += res.status
				succeeded += mapper.readTree(res.getContentAsString(Charsets.UTF_8)).at("/data/succeeded").asBoolean()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses).containsExactly(201, 201)
		assertThat(succeeded.count { it }).describedAs("성공 처리는 한 번").isEqualTo(1)
		assertThat(succeededAt(id)).isNotNull()
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ? AND verified_at IS NOT NULL", id)).isEqualTo(2)
		assertThat(bonus(id, me)).isEqualTo(100)
		assertThat(bonus(id, other)).isEqualTo(100)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ?", id)).isEqualTo(2)
	}

	@Test
	@DisplayName("성공 뒤 두 명이 동시에 인증해도 둘 다 201이고 각자 100점을 한 번씩만 받는다(성공 시각은 그대로, 500 없음)")
	fun concurrentVerificationsAfterSuccess() {
		val third = fx.user("셋째")
		val fourth = fx.user("넷째")
		val q = questWith(other, third, fourth, capacity = 5)
		val id = q.id!!
		verified(id, me)
		clock.setKst("2026-11-10T13:00:00")
		verified(id, other) // 성공
		clock.setKst("2026-11-10T15:00:00")
		val tokens = listOf(auth(third), auth(fourth))
		val statuses = Collections.synchronizedList(mutableListOf<Int>())
		val earned = Collections.synchronizedList(mutableListOf<Int>())
		val pool = Executors.newFixedThreadPool(tokens.size)
		val ready = CountDownLatch(tokens.size)
		val go = CountDownLatch(1)
		tokens.forEach { token ->
			pool.submit {
				ready.countDown()
				go.await()
				val res = mvc.perform(
					post("/user-quests/$id/verifications").header("Authorization", token)
						.contentType(MediaType.APPLICATION_JSON).content(verifyBody()),
				).andReturn().response
				statuses += res.status
				earned += mapper.readTree(res.getContentAsString(Charsets.UTF_8)).at("/data/earnedPoint").asInt()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses).containsExactly(201, 201)
		assertThat(earned).containsExactly(100, 100)
		assertThat(bonus(id, third)).isEqualTo(100)
		assertThat(bonus(id, fourth)).isEqualTo(100)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ?", id)).isEqualTo(4)
		assertThat(detail(id).at("/succeededAt").asString()).isEqualTo("2026-11-10T13:00:00")
	}

	@Test
	@DisplayName("인증은 로그인이 필요하다(토큰이 없으면 AUTH401)")
	fun authRequired() {
		verify(1, viewer = null).expectError(401, "AUTH401")
	}
}
