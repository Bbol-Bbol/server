package com.bbolbbol.server.domain.userquest

import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * POST /user-quests/{id}/members(참여), DELETE .../members/me(참여 취소), DELETE .../members/{userId}(내보내기).
 * 이름 규칙: apiJoin, cancel, kick은 API 호출이고, 기본 클래스의 join(퀘스트, 사용자)은 참여 기록을 직접 넣는다.
 */
class UserQuestMemberApiTest : UserQuestTestBase() {

	private fun apiJoin(id: Long, viewer: Long? = other) = call(post("/user-quests/$id/members"), viewer)

	private fun cancel(id: Long, viewer: Long? = other) = call(delete("/user-quests/$id/members/me"), viewer)

	private fun kick(id: Long, target: Long, viewer: Long? = me) = call(delete("/user-quests/$id/members/$target"), viewer)

	private fun detail(id: Long, viewer: Long = me) = data(getUrl("/user-quests/$id", viewer).andExpect(status().isOk))

	private fun memberCount(id: Long) = count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ?", id)

	private fun succeededAt(id: Long): Any? = jdbc.queryForMap("SELECT succeeded_at FROM user_quests WHERE id = ?", id)["succeeded_at"]

	// ---- 참여

	@Test
	@DisplayName("참여 성공: 201과 {userQuestId, memberCount, capacity}, 참여 기록(한국 시간 참여 시각)이 생기고 상세의 참여자 목록에 참여한 순서로 보인다")
	fun joinSuccess() {
		val q = created(createBody(capacity = 3))
		val id = questId(q)
		clock.setKst("2026-11-10T13:20:30")
		val r = apiJoin(id)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.message").value("퀘스트에 참여했습니다."))
			.andExpect(jsonPath("$.data.userQuestId").value(id))
			.andExpect(jsonPath("$.data.memberCount").value(2))
			.andExpect(jsonPath("$.data.capacity").value(3))
		assertThat(data(r).propertyNames().toList()).containsExactlyInAnyOrder("userQuestId", "memberCount", "capacity")
		val row = jdbc.queryForMap("SELECT is_creator, joined_at, verified_at FROM user_quest_members WHERE user_quest_id = ? AND user_id = ?", id, other)
		assertThat(row["is_creator"]).isEqualTo(false)
		assertThat(row["joined_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T13:20:30")
		assertThat(row["verified_at"]).isNull()

		val d = detail(id, other)
		assertThat(d.at("/isMember").asBoolean()).isTrue()
		assertThat(d.at("/memberCount").asInt()).isEqualTo(2)
		assertThat(d.at("/members").toList().map { it.at("/nickname").asString() }).containsExactly("만든이", "참여자")
	}

	@Test
	@DisplayName("정원까지만 참여할 수 있다: 가득 차면 USERQUEST4092이고 인원은 그대로다. 취소하면 자리가 난다")
	fun capacity() {
		val id = questId(created(createBody(capacity = 3)))
		apiJoin(id).andExpect(status().isCreated)
		val third = fx.user("셋째")
		apiJoin(id, third).andExpect(status().isCreated).andExpect(jsonPath("$.data.memberCount").value(3))
		apiJoin(id, fx.user("넷째")).expectError(409, "USERQUEST4092")
		assertThat(memberCount(id)).isEqualTo(3)
		cancel(id, third).andExpect(status().isOk)
		apiJoin(id, fx.user("다섯째")).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("이미 참여한 퀘스트에 다시 참여하면 USERQUEST4091이다(만든 사람 포함)")
	fun joinTwice() {
		val id = questId(created())
		apiJoin(id).andExpect(status().isCreated)
		apiJoin(id).expectError(409, "USERQUEST4091")
		apiJoin(id, me).expectError(409, "USERQUEST4091")
		assertThat(memberCount(id)).isEqualTo(2)
	}

	@Test
	@DisplayName("참여할 수 없는 퀘스트: 없음, 삭제, 참여자가 아닌 사람에게 숨김은 USERQUEST404, 성공함은 4094, 모집 끝남은 4007. 모집 마감일 당일까지는 참여할 수 있다")
	fun joinStates() {
		apiJoin(987654321L).expectError(404, "USERQUEST404")
		apiJoin(0L).expectError(404, "USERQUEST404")
		call(post("/user-quests/abc/members"), other).expectError(400, "COMMON400")

		val deleted = seedQuest().also { setQuest(it.id!!, "deleted_at", noon) }
		apiJoin(deleted.id!!).expectError(404, "USERQUEST404")
		val hidden = seedQuest().also { setQuest(it.id!!, "hidden", true) }
		apiJoin(hidden.id!!).expectError(404, "USERQUEST404")

		val succeeded = seedQuest().also { setQuest(it.id!!, "succeeded_at", noon) }
		apiJoin(succeeded.id!!).expectError(409, "USERQUEST4094")
		val closed = seedQuest(questDate = today.plusDays(2), recruitUntil = today.minusDays(1))
		join(closed, fx.user("먼저온이"))
		apiJoin(closed.id!!).expectError(400, "USERQUEST4007")
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(3))
		apiJoin(ended.id!!).expectError(400, "USERQUEST4007")

		val recruiting = seedQuest(questDate = today.plusDays(3), recruitUntil = today.plusDays(2))
		apiJoin(recruiting.id!!).andExpect(status().isCreated)
		// 마감일 당일까지 참여할 수 있고 다음 날 0시부터 4007이다
		val lastDay = seedQuest(questDate = today.plusDays(2), recruitUntil = today)
		clock.setKst("2026-11-10T23:59:59")
		apiJoin(lastDay.id!!).andExpect(status().isCreated)
		clock.setKst("2026-11-11T00:00:00")
		apiJoin(lastDay.id!!, fx.user("늦은이")).expectError(400, "USERQUEST4007")
		assertThat(detail(lastDay.id!!).at("/recruiting").asBoolean()).isFalse()
	}

	@Test
	@DisplayName("마감일 = 수행일이면 수행일 당일에도 참여할 수 있다(TODAY이면서 recruiting). 성공한 뒤에는 아직 모집 중이어도 USERQUEST4094다")
	fun joinOnQuestDay() {
		val q = seedQuest(questDate = today, recruitUntil = today)
		val d = detail(q.id!!)
		assertThat(d.at("/status").asString()).isEqualTo("TODAY")
		assertThat(d.at("/recruiting").asBoolean()).isTrue()
		apiJoin(q.id!!).andExpect(status().isCreated)
		setQuest(q.id!!, "succeeded_at", noon)
		assertThat(detail(q.id!!).at("/recruiting").asBoolean()).describedAs("recruiting은 날짜만 본다").isTrue()
		apiJoin(q.id!!, fx.user("늦은이")).expectError(409, "USERQUEST4094")
	}

	@Test
	@DisplayName("참여 검사 순서: 성공함(4094)과 모집 끝남(4007)이 이미 참여(4091), 정원 참(4092)보다 먼저다")
	fun joinCheckOrder() {
		val full = seedQuest(capacity = 2)
		join(full, other)
		setQuest(full.id!!, "succeeded_at", noon)
		apiJoin(full.id!!, other).expectError(409, "USERQUEST4094") // 이미 참여했고 정원도 찼지만 성공한 퀘스트가 먼저다
		apiJoin(full.id!!, fx.user("셋째")).expectError(409, "USERQUEST4094")
		val closed = seedQuest(capacity = 2, questDate = today.plusDays(1), recruitUntil = today.minusDays(1))
		join(closed, other)
		apiJoin(closed.id!!, other).expectError(400, "USERQUEST4007")
		apiJoin(closed.id!!, fx.user("넷째")).expectError(400, "USERQUEST4007")
	}

	@Test
	@DisplayName("온보딩을 마치지 않은 사용자도 참여할 수 있다(참여는 온보딩을 검사하지 않는다)")
	fun joinWithoutOnboarding() {
		val id = questId(created())
		apiJoin(id, fx.user("새내기", onboarded = false)).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("정원이 남은 퀘스트에 동시에 4명이 참여하면 남은 자리만큼만 201이고 나머지는 USERQUEST4092다(500 없음, 인원 초과 없음)")
	fun concurrentJoin() {
		val id = questId(created(createBody(capacity = 3))) // 만든 사람 + 빈자리 2
		val users = (1..4).map { fx.user("동시참여$it") }
		val tokens = users.map { auth(it) }
		val statuses = Collections.synchronizedList(mutableListOf<Int>())
		val codes = Collections.synchronizedList(mutableListOf<String>())
		val pool = Executors.newFixedThreadPool(users.size)
		val ready = CountDownLatch(users.size)
		val go = CountDownLatch(1)
		tokens.forEach { token ->
			pool.submit {
				ready.countDown()
				go.await()
				val res = mvc.perform(post("/user-quests/$id/members").header("Authorization", token)).andReturn().response
				statuses += res.status
				codes += mapper.readTree(res.getContentAsString(Charsets.UTF_8)).at("/code").asString()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses).doesNotContain(500)
		assertThat(statuses.count { it == 201 }).isEqualTo(2)
		assertThat(statuses.count { it == 409 }).isEqualTo(2)
		assertThat(codes.filter { it != "COMMON201" }).allMatch { it == "USERQUEST4092" }
		assertThat(memberCount(id)).isEqualTo(3)
	}

	// ---- 참여 취소

	@Test
	@DisplayName("참여 취소 성공: 200과 data null, 참여 기록이 지워지고 다시 참여할 수 있다")
	fun cancelSuccess() {
		val id = questId(created())
		apiJoin(id).andExpect(status().isCreated)
		cancel(id)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("참여를 취소했습니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		assertThat(memberCount(id)).isEqualTo(1)
		assertThat(detail(id, other).at("/isMember").asBoolean()).isFalse()
		apiJoin(id).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("참여 취소가 안 되는 경우: 참여자가 아님 USERQUEST4041, 만든 사람 4005, 이미 인증함 4006, 성공함 4094, 모집 끝남 4007, 없는 퀘스트 404")
	fun cancelErrors() {
		val q = seedQuest()
		cancel(q.id!!).expectError(404, "USERQUEST4041")
		cancel(q.id!!, me).expectError(400, "USERQUEST4005")
		join(q, other)
		verifiedMember(q, other)
		cancel(q.id!!).expectError(400, "USERQUEST4006")
		assertThat(memberCount(q.id!!)).isEqualTo(2)

		val succeeded = seedQuest()
		join(succeeded, other)
		setQuest(succeeded.id!!, "succeeded_at", noon)
		cancel(succeeded.id!!).expectError(409, "USERQUEST4094")
		val closed = seedQuest(questDate = today.plusDays(1), recruitUntil = today.minusDays(1))
		join(closed, other)
		cancel(closed.id!!).expectError(400, "USERQUEST4007")
		cancel(987654321L).expectError(404, "USERQUEST404")

		// 마감일 당일에는 취소할 수 있고 다음 날부터 4007이다
		val lastDay = seedQuest(questDate = today.plusDays(2), recruitUntil = today)
		join(lastDay, other)
		join(lastDay, fx.user("셋째"))
		clock.setKst("2026-11-11T00:00:00")
		cancel(lastDay.id!!).expectError(400, "USERQUEST4007")
		clock.setKst("2026-11-10T23:00:00")
		cancel(lastDay.id!!).andExpect(status().isOk)

		val hidden = seedQuest().also { setQuest(it.id!!, "hidden", true) }
		cancel(hidden.id!!, fx.user("지나가던이")).expectError(404, "USERQUEST404")
	}

	@Test
	@DisplayName("참여 취소는 성공 판정을 하지 않는다(인증 수가 늘지 않는다): 만든 사람만 인증한 퀘스트에서 다른 참여자가 빠져도 성공이 아니다")
	fun cancelDoesNotTriggerSuccess() {
		val lone = seedQuest()
		verifiedMember(lone, me)
		join(lone, other)
		cancel(lone.id!!).andExpect(status().isOk)
		assertThat(succeededAt(lone.id!!)).describedAs("인증한 사람이 1명이라 성공하지 않는다").isNull()
		assertThat(memberCount(lone.id!!)).isEqualTo(1)
		val d = detail(lone.id!!)
		assertThat(d.at("/status").asString()).isEqualTo("TODAY")
		assertThat(d.at("/verifiedCount").asInt()).isEqualTo(1)
	}

	// ---- 내보내기

	@Test
	@DisplayName("내보내기 성공: 만든 사람이 인증하지 않은 참여자를 내보내면 200과 data null이고 참여 기록이 지워진다. 내보낸 사람의 재참여는 막지 않는다")
	fun kickSuccess() {
		val id = questId(created())
		apiJoin(id).andExpect(status().isCreated)
		kick(id, other)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("참여자를 내보냈습니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		assertThat(memberCount(id)).isEqualTo(1)
		assertThat(detail(id, other).at("/isMember").asBoolean()).isFalse()
		apiJoin(id).andExpect(status().isCreated) // 한계: 내보낸 사람이 다시 들어올 수 있다
	}

	@Test
	@DisplayName("내보내기가 안 되는 경우: 만든 사람이 아님 403, 대상이 참여자가 아님 4041, 대상이 만든 사람(자기) 4005, 대상이 이미 인증함 4006, 성공함 4094, 모집 끝남 4007")
	fun kickErrors() {
		val q = seedQuest()
		join(q, other)
		val third = fx.user("셋째")
		join(q, third)
		kick(q.id!!, third, viewer = other).expectError(403, "USERQUEST403") // 참여자는 못 한다
		kick(q.id!!, third, viewer = fx.user("지나가던이")).expectError(403, "USERQUEST403")
		kick(q.id!!, fx.user("모르는이")).expectError(404, "USERQUEST4041")
		kick(q.id!!, me).expectError(400, "USERQUEST4005")
		verifiedMember(q, third)
		kick(q.id!!, third).expectError(400, "USERQUEST4006")
		assertThat(memberCount(q.id!!)).isEqualTo(3)

		val succeeded = seedQuest()
		join(succeeded, other)
		setQuest(succeeded.id!!, "succeeded_at", noon)
		kick(succeeded.id!!, other).expectError(409, "USERQUEST4094")
		val closed = seedQuest(questDate = today.plusDays(1), recruitUntil = today.minusDays(1))
		join(closed, other)
		kick(closed.id!!, other).expectError(400, "USERQUEST4007")
		kick(987654321L, other).expectError(404, "USERQUEST404")
		call(delete("/user-quests/${q.id}/members/abc"), me).expectError(400, "COMMON400")
	}

	@Test
	@DisplayName("내보내기는 성공 판정을 하지 않는다: 안 오는 참여자를 내보내도 인증한 사람이 1명이면 성공이 아니다(성공은 수행일에 인증한 사람이 2명이 될 때만)")
	fun kickDoesNotTriggerSuccess() {
		val q = seedQuest()
		verifiedMember(q, me)
		val lurker = fx.user("안오는이")
		join(q, lurker)
		join(q, other)
		kick(q.id!!, lurker).andExpect(status().isOk)
		assertThat(succeededAt(q.id!!)).isNull()
		assertThat(memberCount(q.id!!)).isEqualTo(2)
	}

	@Test
	@DisplayName("검사 순서 조합: 성공함(4094) > 모집 끝남(4007) > 이미 인증함(4006). 참여, 취소, 내보내기 모두 같다")
	fun checkOrderCombinations() {
		// 4007이 4006보다 먼저: 마감이 지난 퀘스트(오늘 수행)에서 이미 인증한 참여자를 취소하거나 내보내려 하면 4006이 아니라 4007이다
		val closed = seedQuest(questDate = today, recruitUntil = today.minusDays(1))
		verifiedMember(closed, other)
		cancel(closed.id!!).expectError(400, "USERQUEST4007")
		kick(closed.id!!, other).expectError(400, "USERQUEST4007")
		assertThat(memberCount(closed.id!!)).describedAs("실패한 요청은 참여 기록을 지우지 않는다").isEqualTo(2)

		// 4094가 4007보다 먼저: 성공했고 마감도 지난 퀘스트는 4094다
		val doneAndEnded = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(4)).also { setQuest(it.id!!, "succeeded_at", noon) }
		verifiedMember(doneAndEnded, other)
		apiJoin(doneAndEnded.id!!, fx.user("새손님")).expectError(409, "USERQUEST4094")
		cancel(doneAndEnded.id!!).expectError(409, "USERQUEST4094")
		kick(doneAndEnded.id!!, other).expectError(409, "USERQUEST4094")

		// 4094가 4006보다 먼저: 성공한 퀘스트(아직 모집 중)에서 이미 인증한 참여자는 4006이 아니라 4094다
		val done = seedQuest().also { setQuest(it.id!!, "succeeded_at", noon) }
		verifiedMember(done, other)
		cancel(done.id!!).expectError(409, "USERQUEST4094")
		kick(done.id!!, other).expectError(409, "USERQUEST4094")
		assertThat(memberCount(done.id!!)).isEqualTo(2)
	}

	@Test
	@DisplayName("참여, 취소, 내보내기는 로그인이 필요하다(토큰이 없으면 AUTH401)")
	fun authRequired() {
		apiJoin(1, viewer = null).expectError(401, "AUTH401")
		cancel(1, viewer = null).expectError(401, "AUTH401")
		kick(1, 2, viewer = null).expectError(401, "AUTH401")
	}
}
