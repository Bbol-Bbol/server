package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.dto.UserQuestCreateRequest
import com.bbolbbol.server.domain.userquest.entity.UserQuestReportReason
import com.bbolbbol.server.domain.userquest.service.UserQuestCreationService
import com.bbolbbol.server.domain.userquest.service.UserQuestParticipationService
import com.bbolbbol.server.domain.userquest.service.UserQuestReportService
import com.bbolbbol.server.support.RowLockContention
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode

/**
 * 잠금(퀘스트 행, 성공 보너스 행, 만들기 한도 행)이 제 일을 하는지 확인한다. 요청 둘이 우연히 겹치기를 바라지 않고 [RowLockContention]으로 겹침을 직접 만든다:
 * 첫 요청(holder)이 잠금을 잡고 커밋하지 않은 동안 두 번째 요청(contender)을 보내면, 잠금이 있을 때만 두 번째 요청이 기다렸다가(contenderWaited) 첫 요청의 결과를 보고 판단한다.
 * 기다리는지는 DB가 알려 주는 대기 세션으로 보므로 H2와 PostgreSQL 모두에서 돈다.
 * 잠금을 빼면 두 번째 요청이 기다리지 않고 끝나서 정원 초과, 보너스 두 번, 한도 초과, 성공 처리 누락 같은 잘못된 최종 상태가 매번 나온다.
 * 스레드를 동시에 출발시키는 기존 동시성 테스트(UserQuestMemberApiTest 등)는 잠금을 빼도 통과하는 때가 있어서(퀘스트 잠금을 일반 조회로 바꾸면
 * 동시 참여 테스트가 3번 중 1번 놓쳤다) 잠금의 증거로는 이 테스트를 쓴다.
 */
class UserQuestLockContentionTest : UserQuestTestBase() {

	@Autowired lateinit var participation: UserQuestParticipationService
	@Autowired lateinit var reportService: UserQuestReportService
	@Autowired lateinit var creation: UserQuestCreationService
	@Autowired lateinit var txTemplate: TransactionTemplate

	private lateinit var contention: RowLockContention

	@BeforeEach
	fun setUpContention() {
		contention = RowLockContention(jdbc, txTemplate)
	}

	/** HTTP 응답(상태 코드와 본문). 두 번째 요청을 다른 스레드에서 보낼 때 쓴다. */
	private class Http(val status: Int, val body: JsonNode) {
		val code: String get() = body.at("/code").asString()
		val succeeded: Boolean get() = body.at("/data/succeeded").asBoolean()
		val earnedPoint: Int get() = body.at("/data/earnedPoint").asInt()
	}

	private fun httpPost(url: String, userId: Long, body: String? = null): Http {
		val request = post(url).header("Authorization", auth(userId))
		if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
		val res = mvc.perform(request).andReturn().response
		return Http(res.status, mapper.readTree(res.getContentAsString(Charsets.UTF_8)))
	}

	private val verifyBody = """{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""

	private fun bonusRows(userId: Long): Int =
		count("SELECT COUNT(*) FROM point_histories WHERE user_id = ? AND type = 'USER_QUEST_BONUS'", userId)

	private fun succeededAt(id: Long): Any? = jdbc.queryForMap("SELECT succeeded_at FROM user_quests WHERE id = ?", id)["succeeded_at"]

	@Test
	@DisplayName("정원: 첫 참여가 마지막 자리를 잡고 커밋하기 전에 온 참여는 퀘스트 행 잠금을 기다렸다가 정원이 찬 것을 보고 USERQUEST4092가 된다(잠금을 빼면 정원을 넘는다)")
	fun joinWaitsForQuestLockAndSeesFullQuest() {
		val q = seedQuest(capacity = 2)
		val late = fx.user("늦은이")
		val r = contention.run(
			holder = { participation.join(other, q.id!!) },
			contender = { httpPost("/user-quests/${q.id}/members", late) },
		)
		assertThat(r.holder.memberCount).isEqualTo(2)
		assertThat(r.contenderWaited).describedAs("두 번째 참여가 퀘스트 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(409)
		assertThat(r.contender.code).isEqualTo("USERQUEST4092")
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ?", q.id!!)).describedAs("정원(2명)을 넘지 않는다").isEqualTo(2)
	}

	@Test
	@DisplayName("두 명 동시 인증: 첫 인증이 커밋되기 전에 온 두 번째 인증은 퀘스트 행 잠금을 기다렸다가 첫 인증을 보고 성공 처리한다(잠금을 빼면 서로를 못 봐서 아무도 성공 처리하지 못한다)")
	fun lastTwoVerificationsJudgeSuccessExactlyOnce() {
		val q = seedQuest()
		join(q, other)
		val r = contention.run(
			holder = { participation.verify(me, q.id!!, 37.58, 126.98, 10.0, false) },
			contender = { httpPost("/user-quests/${q.id}/verifications", other, verifyBody) },
		)
		assertThat(r.holder.succeeded).describedAs("먼저 인증한 쪽은 아직 상대가 인증하지 않아 성공이 아니다").isFalse()
		assertThat(r.contenderWaited).describedAs("두 번째 인증이 퀘스트 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(201)
		assertThat(r.contender.succeeded).describedAs("마지막으로 인증한 쪽이 성공 처리한다").isTrue()
		assertThat(r.contender.earnedPoint).isEqualTo(100)
		assertThat(succeededAt(q.id!!)).isNotNull()
		assertThat(bonusRows(me)).isEqualTo(1)
		assertThat(bonusRows(other)).isEqualTo(1)
	}

	@Test
	@DisplayName("성공 뒤 동시 인증: 성공한 퀘스트에서 셋째의 인증이 커밋되기 전에 온 넷째의 인증은 퀘스트 행 잠금을 기다렸다가 둘 다 100점을 한 번씩 받는다(성공 시각은 그대로)")
	fun verificationsAfterSuccessEachRewardedOnce() {
		val q = seedQuest(capacity = 5)
		val third = fx.user("셋째")
		val fourth = fx.user("넷째")
		listOf(other, third, fourth).forEach { join(q, it) }
		participation.verify(me, q.id!!, 37.58, 126.98, 10.0, false)
		assertThat(participation.verify(other, q.id!!, 37.58, 126.98, 10.0, false).succeeded).isTrue()
		val successAt = succeededAt(q.id!!)
		val r = contention.run(
			holder = { participation.verify(third, q.id!!, 37.58, 126.98, 10.0, false) },
			contender = { httpPost("/user-quests/${q.id}/verifications", fourth, verifyBody) },
		)
		assertThat(r.holder.succeeded).isTrue()
		assertThat(r.holder.earnedPoint).isEqualTo(100)
		assertThat(r.contenderWaited).describedAs("넷째의 인증이 퀘스트 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(201)
		assertThat(r.contender.succeeded).isTrue()
		assertThat(r.contender.earnedPoint).isEqualTo(100)
		for (user in listOf(me, other, third, fourth)) assertThat(bonusRows(user)).describedAs("사람마다 한 번").isEqualTo(1)
		assertThat(succeededAt(q.id!!)).isEqualTo(successAt)
	}

	@Test
	@DisplayName("하루 1번: 같은 사람이 속한 다른 퀘스트의 성공이 커밋되기 전에 온 두 번째 성공은 보너스 잠금을 기다렸다가 오늘 받은 것을 보고 0점이 된다(잠금을 빼면 두 번 받는다)")
	fun bonusOncePerDayAcrossQuestsUnderRewardLock() {
		val partnerA = fx.user("짝A")
		val partnerB = fx.user("짝B")
		val qa = seedQuest(creator = partnerA, title = "A 퀘스트")
		val qb = seedQuest(creator = partnerB, title = "B 퀘스트")
		join(qa, me)
		join(qb, me)
		verifiedMember(qa, partnerA)
		verifiedMember(qb, partnerB)
		val r = contention.run(
			holder = { participation.verify(me, qa.id!!, 37.58, 126.98, 10.0, false) },
			contender = { httpPost("/user-quests/${qb.id}/verifications", me, verifyBody) },
		)
		assertThat(r.holder.succeeded).isTrue()
		assertThat(r.holder.earnedPoint).describedAs("오늘 처음 받는 보너스").isEqualTo(100)
		assertThat(r.contenderWaited).describedAs("두 번째 성공이 보너스 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(201)
		assertThat(r.contender.succeeded).describedAs("퀘스트는 성공으로 끝난다").isTrue()
		assertThat(r.contender.earnedPoint).describedAs("같은 날 두 번째 성공은 점수가 없다").isZero()
		assertThat(bonusRows(me)).describedAs("한 사람이 하루에 한 번만 받는다").isEqualTo(1)
		assertThat(bonusRows(partnerA)).isEqualTo(1)
		assertThat(bonusRows(partnerB)).describedAs("짝은 각자 오늘 처음이라 받는다").isEqualTo(1)
	}

	@Test
	@DisplayName("하루 한도: 세 번째 만들기가 커밋되기 전에 온 네 번째 만들기는 만들기 한도 잠금을 기다렸다가 세 개가 된 것을 보고 USERQUEST429가 된다(잠금을 빼면 4개가 만들어진다)")
	fun dailyCreateLimitUnderCreateLock() {
		repeat(2) { seedQuest() } // 오늘 이미 2개 만들었다
		val request = UserQuestCreateRequest(
			placeId = cafeId, kakaoPlaceId = null, placeName = null, lat = null, lng = null, title = "세 번째", description = null,
			questDate = today.plusDays(1), recruitUntil = today, capacity = 3, showCreatorProfile = null,
		)
		val r = contention.run(
			holder = { creation.create(me, request) },
			contender = { httpPost("/user-quests", me, createBody(title = "네 번째")) },
		)
		assertThat(r.holder.title).isEqualTo("세 번째")
		assertThat(r.contenderWaited).describedAs("네 번째 만들기가 만들기 한도 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(429)
		assertThat(r.contender.code).isEqualTo("USERQUEST429")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).describedAs("하루 한도(3개)를 넘지 않는다").isEqualTo(3)
	}

	@Test
	@DisplayName("신고 3명 숨김: 두 번째 신고가 커밋되기 전에 온 세 번째 신고는 퀘스트 행 잠금을 기다렸다가 신고 수를 3으로 세어 숨긴다(잠금을 빼면 서로를 못 봐서 숨기지 못한다)")
	fun hideAtThreeReportsUnderQuestLock() {
		val q = seedQuest()
		val reporters = (1..3).map { fx.user("신고자$it") }
		assertThat(httpPost("/user-quests/${q.id}/reports", reporters[0], """{"reason":"SPAM"}""").status).isEqualTo(201)
		val r = contention.run(
			holder = { reportService.report(reporters[1], q.id!!, UserQuestReportReason.SPAM) },
			contender = { httpPost("/user-quests/${q.id}/reports", reporters[2], """{"reason":"SPAM"}""") },
		)
		assertThat(r.contenderWaited).describedAs("세 번째 신고가 퀘스트 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(201)
		assertThat(count("SELECT COUNT(*) FROM user_quest_reports WHERE user_quest_id = ?", q.id!!)).isEqualTo(3)
		assertThat(count("SELECT report_count FROM user_quests WHERE id = ?", q.id!!)).describedAs("신고 수는 신고 기록 수와 같다").isEqualTo(3)
		assertThat(jdbc.queryForObject("SELECT hidden FROM user_quests WHERE id = ?", Boolean::class.java, q.id)).describedAs("3명이 신고하면 숨긴다").isTrue()
	}
}
