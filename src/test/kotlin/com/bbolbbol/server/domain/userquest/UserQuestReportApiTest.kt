package com.bbolbbol.server.domain.userquest

import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** POST /user-quests/{id}/reports(신고)와 3명이 신고하면 숨김. */
class UserQuestReportApiTest : UserQuestTestBase() {

	private fun report(id: Long, viewer: Long? = other, reason: String? = "SPAM") =
		postJson("/user-quests/$id/reports", if (reason == null) "{}" else """{"reason":"$reason"}""", viewer)

	private fun reportCount(id: Long) = count("SELECT report_count FROM user_quests WHERE id = ?", id)

	private fun hidden(id: Long): Boolean = jdbc.queryForObject("SELECT hidden FROM user_quests WHERE id = ?", Boolean::class.java, id)!!

	private fun reporters(n: Int) = (1..n).map { fx.user("신고자$it") }

	@Test
	@DisplayName("신고 성공: 201과 data null, 신고 기록(사유, 한국 시간)이 남고 신고 수가 1이 된다. 아직 숨기지 않는다")
	fun reportSuccess() {
		val q = seedQuest()
		clock.setKst("2026-11-10T14:30:00")
		report(q.id!!, other, "DANGEROUS_PLACE")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.message").value("신고했습니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		val row = jdbc.queryForMap("SELECT reason, created_at, reporter_id FROM user_quest_reports WHERE user_quest_id = ?", q.id)
		assertThat(row["reason"]).isEqualTo("DANGEROUS_PLACE")
		assertThat((row["reporter_id"] as Number).toLong()).isEqualTo(other)
		assertThat(row["created_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T14:30:00")
		assertThat(reportCount(q.id!!)).isEqualTo(1)
		assertThat(hidden(q.id!!)).isFalse()
		assertThat(data(getUrl("/user-quests", other)).at("/items").size()).isEqualTo(1) // 아직 보인다
	}

	@Test
	@DisplayName("사유 코드 5가지(SPAM, ABUSE, INAPPROPRIATE, DANGEROUS_PLACE, OTHER)를 모두 받는다")
	fun allReasons() {
		val reasons = listOf("SPAM", "ABUSE", "INAPPROPRIATE", "DANGEROUS_PLACE", "OTHER")
		val users = reporters(reasons.size)
		val q = seedQuest(capacity = 10)
		reasons.forEachIndexed { i, reason ->
			if (i < 2) report(q.id!!, users[i], reason).andExpect(status().isCreated)
		}
		// 3명이 되면 숨겨지므로 나머지는 다른 퀘스트에 하나씩
		reasons.drop(2).forEachIndexed { i, reason -> report(seedQuest().id!!, users[i], reason).andExpect(status().isCreated) }
		assertThat(count("SELECT COUNT(DISTINCT reason) FROM user_quest_reports")).isEqualTo(5)
	}

	@Test
	@DisplayName("3명이 신고하면 퀘스트가 숨겨진다: 공개 목록, 상세, 초대 코드, 참여가 참여자가 아닌 사람에게 404이고 참여자에게는 그대로 보인다")
	fun threeReportsHideTheQuest() {
		val q = seedQuest()
		val joined = fx.user("참여중")
		join(q, joined)
		val users = reporters(3)
		report(q.id!!, users[0]).andExpect(status().isCreated)
		report(q.id!!, users[1]).andExpect(status().isCreated)
		assertThat(hidden(q.id!!)).isFalse()
		assertThat(data(getUrl("/user-quests", other)).at("/items").size()).isEqualTo(1)
		report(q.id!!, users[2]).andExpect(status().isCreated)
		assertThat(reportCount(q.id!!)).isEqualTo(3)
		assertThat(hidden(q.id!!)).isTrue()

		// 참여자가 아닌 사람(신고한 사람 포함)에게는 사라진다
		for (viewer in listOf(other, users[0])) {
			assertThat(data(getUrl("/user-quests", viewer)).at("/items").size()).isZero()
			getUrl("/user-quests/${q.id}", viewer).expectError(404, "USERQUEST404")
			getUrl("/user-quests/codes/${q.shareCode}", viewer).expectError(404, "USERQUEST404")
			apiJoin(q.id!!, viewer).expectError(404, "USERQUEST404")
			report(q.id!!, viewer, "OTHER").expectError(404, "USERQUEST404")
		}
		// 참여자(만든 사람 포함)에게는 그대로 보이고 내 목록에도 나온다
		for (viewer in listOf(me, joined)) {
			assertThat(data(getUrl("/user-quests/${q.id}", viewer).andExpect(status().isOk)).at("/userQuestId").asLong()).isEqualTo(q.id)
			getUrl("/user-quests/codes/${q.shareCode}", viewer).andExpect(status().isOk)
			assertThat(data(getUrl("/users/me/user-quests", viewer)).at("/items").toList().map { it.at("/userQuestId").asLong() }).contains(q.id)
		}
		assertThat(data(getUrl("/user-quests", me)).at("/items").size()).describedAs("공개 목록에서는 참여자에게도 빠진다").isZero()
	}

	@Test
	@DisplayName("숨긴 퀘스트도 참여자는 인증하고 성공할 수 있다. 참여자는 숨긴 퀘스트를 신고할 수도 있다(신고 수가 계속 쌓인다)")
	fun hiddenQuestStillWorksForMembers() {
		val q = seedQuest()
		join(q, other)
		reporters(3).forEach { report(q.id!!, it).andExpect(status().isCreated) } // 세 번째 신고로 숨겨진다
		assertThat(hidden(q.id!!)).isTrue()
		// 참여자 신고: other는 참여자라 숨긴 퀘스트가 보인다
		report(q.id!!, other).andExpect(status().isCreated)
		assertThat(reportCount(q.id!!)).isEqualTo(4)

		val body = """{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""
		postJson("/user-quests/${q.id}/verifications", body, me).andExpect(status().isCreated)
		assertThat(data(postJson("/user-quests/${q.id}/verifications", body, other).andExpect(status().isCreated)).at("/succeeded").asBoolean()).isTrue()
	}

	@Test
	@DisplayName("만든 사람은 자기 퀘스트를 신고할 수 없고(USERQUEST4005), 같은 사람이 두 번 신고할 수 없다(USERQUEST4095). 실패하면 신고 수는 그대로다")
	fun reportErrors() {
		val q = seedQuest()
		report(q.id!!, me).expectError(400, "USERQUEST4005")
		report(q.id!!, other).andExpect(status().isCreated)
		report(q.id!!, other, "ABUSE").expectError(409, "USERQUEST4095")
		assertThat(reportCount(q.id!!)).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM user_quest_reports WHERE user_quest_id = ?", q.id!!)).isEqualTo(1)
	}

	@Test
	@DisplayName("없는 퀘스트와 삭제한 퀘스트는 USERQUEST404이고, 숫자가 아닌 id는 COMMON400이다. 성공했거나 끝난 퀘스트는 볼 수 있는 참여자만 신고할 수 있다")
	fun reportStates() {
		report(987654321L).expectError(404, "USERQUEST404")
		val deleted = seedQuest().also { setQuest(it.id!!, "deleted_at", noon) }
		report(deleted.id!!).expectError(404, "USERQUEST404")
		postJson("/user-quests/abc/reports", """{"reason":"SPAM"}""", other).expectError(400, "COMMON400")

		// 성공했거나 끝난 퀘스트: 참여자가 아니면 상세처럼 USERQUEST404이고 신고가 남지 않는다. 참여자는 신고할 수 있다
		val joined = fx.user("끝난참여자")
		val succeeded = seedQuest().also { join(it, joined); setQuest(it.id!!, "succeeded_at", noon) }
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(4)).also { join(it, joined) }
		for (q in listOf(succeeded, ended)) {
			getUrl("/user-quests/${q.id}", other).expectError(404, "USERQUEST404")
			report(q.id!!, other).expectError(404, "USERQUEST404")
			assertThat(reportCount(q.id!!)).isZero()
			report(q.id!!, joined).andExpect(status().isCreated)
			assertThat(reportCount(q.id!!)).isEqualTo(1)
		}
		assertThat(count("SELECT COUNT(*) FROM user_quest_reports WHERE reporter_id = ?", other)).isZero()
	}

	@Test
	@DisplayName("수행일까지는 참여자가 아니어도 신고할 수 있고, 다음 날(한국 시간 자정 뒤)부터는 참여자가 아니면 USERQUEST404다")
	fun reportFollowsReadRuleOverMidnight() {
		val q = seedQuest(questDate = today, recruitUntil = today)
		clock.setKst("${today}T23:59:59")
		report(q.id!!, other).andExpect(status().isCreated)
		clock.setKst("${today.plusDays(1)}T00:00:00")
		report(q.id!!, fx.user("다음날신고")).expectError(404, "USERQUEST404")
		assertThat(reportCount(q.id!!)).isEqualTo(1)
	}

	@Test
	@DisplayName("사유가 없거나 모르는 값이면 COMMON400(필드 reason)이고 본문이 이상해도 COMMON400이며, 신고는 남지 않는다")
	fun reportValidation() {
		val q = seedQuest()
		assertThat(errorFields(report(q.id!!, other, reason = null))).containsExactly("reason")
		assertThat(errorFields(report(q.id!!, other, reason = "NOPE"))).containsExactly("reason")
		assertThat(errorFields(report(q.id!!, other, reason = "spam"))).containsExactly("reason") // 대소문자를 구분한다
		postJson("/user-quests/${q.id}/reports", "not json", other).expectError(400, "COMMON400")
		postJson("/user-quests/${q.id}/reports", "", other).expectError(400, "COMMON400")
		assertThat(count("SELECT COUNT(*) FROM user_quest_reports")).isZero()
	}

	@Test
	@DisplayName("동시에 신고가 몰려도 신고 수와 숨김이 맞다: 3명이 동시에 신고하면 신고 3건, 숨김. 같은 사람의 동시 신고는 하나만 성공한다")
	fun concurrentReports() {
		val q = seedQuest()
		val users = reporters(3)
		val tokens = users.map { auth(it) }
		val pool = Executors.newFixedThreadPool(tokens.size)
		val ready = CountDownLatch(tokens.size)
		val go = CountDownLatch(1)
		val statuses = Collections.synchronizedList(mutableListOf<Int>())
		tokens.forEach { token ->
			pool.submit {
				ready.countDown()
				go.await()
				statuses += mvc.perform(
					post("/user-quests/${q.id}/reports").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"SPAM"}"""),
				).andReturn().response.status
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses).containsExactly(201, 201, 201)
		assertThat(reportCount(q.id!!)).isEqualTo(3)
		assertThat(hidden(q.id!!)).isTrue()

		val q2 = seedQuest()
		val same = auth(other)
		val statuses2 = Collections.synchronizedList(mutableListOf<Int>())
		val pool2 = Executors.newFixedThreadPool(2)
		val ready2 = CountDownLatch(2)
		val go2 = CountDownLatch(1)
		repeat(2) {
			pool2.submit {
				ready2.countDown()
				go2.await()
				statuses2 += mvc.perform(
					post("/user-quests/${q2.id}/reports").header("Authorization", same).contentType(MediaType.APPLICATION_JSON).content("""{"reason":"SPAM"}"""),
				).andReturn().response.status
			}
		}
		ready2.await()
		go2.countDown()
		pool2.shutdown()
		assertThat(pool2.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses2.sorted()).containsExactly(201, 409)
		assertThat(reportCount(q2.id!!)).isEqualTo(1)
	}

	@Test
	@DisplayName("신고는 로그인이 필요하다(토큰이 없으면 AUTH401)")
	fun authRequired() {
		report(1, viewer = null).expectError(401, "AUTH401")
	}

	private fun apiJoin(id: Long, viewer: Long) = call(post("/user-quests/$id/members"), viewer)
}
