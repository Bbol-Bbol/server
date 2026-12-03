package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.service.UserQuestWithdrawalService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 성공 보너스(USER_QUEST_BONUS 100점): 수행일에 인증한 사람이 2명이 되는 순간 그때까지 인증한 사람 모두에게, 성공 뒤 같은 날 인증한 사람에게는 인증할 때.
 * 인증하지 않은 참여자는 받지 않는다. 한 사람당 하루(한국 시간) 1번. 포인트 내역과 요약의 모양도 본다.
 * 시계는 2026-11-10(화) 12:00 KST에서 시작한다. 장소는 DbFixture 카페(37.58, 126.98, 인증 반경 100m)다.
 */
class UserQuestPointTest : UserQuestTestBase() {

	@Autowired lateinit var withdrawal: UserQuestWithdrawalService

	private fun verifyBody() = """{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""

	private fun verify(id: Long, viewer: Long) = postJson("/user-quests/$id/verifications", verifyBody(), viewer)

	private fun verified(id: Long, viewer: Long): JsonNode = data(verify(id, viewer).andExpect(status().isCreated))

	private fun histories(query: String = "", viewer: Long = me): JsonNode =
		data(getUrl("/users/me/point-histories" + (if (query.isEmpty()) "" else "?$query"), viewer).andExpect(status().isOk))

	private fun points(viewer: Long = me): JsonNode = data(getUrl("/users/me/points", viewer).andExpect(status().isOk))

	private fun detail(id: Long, viewer: Long = me): JsonNode = data(getUrl("/user-quests/$id", viewer).andExpect(status().isOk))

	private fun bonusRows(questId: Long): List<Map<String, Any?>> =
		jdbc.queryForList("SELECT * FROM point_histories WHERE user_quest_id = ? ORDER BY user_id", questId)

	private fun bonusTotal(userId: Long): Int =
		count("SELECT COALESCE(SUM(point), 0) FROM point_histories WHERE user_id = ? AND type = 'USER_QUEST_BONUS'", userId)

	private fun memberRow(questId: Long, userId: Long): Map<String, Any?> =
		jdbc.queryForMap("SELECT * FROM user_quest_members WHERE user_quest_id = ? AND user_id = ?", questId, userId)

	private fun timeOf(value: Any?): String = value.toString().replace(' ', 'T')

	/** 만든 사람과 joiners가 참여한 퀘스트(기본은 오늘 수행). */
	private fun questWith(vararg joiners: Long, title: String = "시드 퀘스트", questDate: java.time.LocalDate = today, capacity: Int = 4): UserQuest {
		val q = seedQuest(title = title, questDate = questDate, recruitUntil = today, capacity = capacity)
		joiners.forEach { join(q, it) }
		return q
	}

	// ---- 인증한 사람에게

	@Test
	@DisplayName("두 번째 인증에서 성공하면 인증한 두 사람이 100점, 성공 뒤 인증한 셋째도 인증할 때 100점: 포인트 내역(퀘스트를 가리킴, 완료 기록과 장소 없음)과 참여 기록의 점수가 생긴다")
	fun successGivesBonusToVerifiers() {
		val third = fx.user("셋째")
		val absent = fx.user("안온이")
		val q = questWith(other, third, absent)
		val id = q.id!!
		clock.setKst("2026-11-10T15:00:00")
		val first = verified(id, me)
		assertThat(first.at("/succeeded").asBoolean()).isFalse()
		assertThat(first.at("/earnedPoint").asInt()).isZero()
		assertThat(first.at("/totalPoint").asLong()).isZero()
		assertThat(bonusRows(id)).isEmpty()

		val second = verified(id, other)
		assertThat(second.at("/succeeded").asBoolean()).isTrue()
		assertThat(second.at("/earnedPoint").asInt()).isEqualTo(100)
		assertThat(second.at("/totalPoint").asLong()).isEqualTo(100)
		assertThat(second.at("/remainingCount").asInt()).isZero()

		clock.setKst("2026-11-10T17:00:00")
		val late = verified(id, third)
		assertThat(late.at("/succeeded").asBoolean()).isTrue()
		assertThat(late.at("/earnedPoint").asInt()).isEqualTo(100)
		assertThat(late.at("/totalPoint").asLong()).isEqualTo(100)

		val rows = bonusRows(id)
		assertThat(rows.map { (it["user_id"] as Number).toLong() }).containsExactlyInAnyOrder(me, other, third)
		val expectedAt = mapOf(me to "2026-11-10T15:00:00", other to "2026-11-10T15:00:00", third to "2026-11-10T17:00:00")
		for (row in rows) {
			assertThat(row["type"]).isEqualTo("USER_QUEST_BONUS")
			assertThat(row["point"]).isEqualTo(100)
			assertThat(row["completion_id"]).isNull()
			assertThat(row["place_id"]).isNull()
			assertThat((row["user_quest_id"] as Number).toLong()).isEqualTo(id)
			assertThat(timeOf(row["earned_at"])).startsWith(expectedAt.getValue((row["user_id"] as Number).toLong()))
		}
		assertThat(bonusTotal(absent)).describedAs("인증하지 않은 참여자는 받지 않는다").isZero()
		assertThat(memberRow(id, absent)["reward_point"]).isEqualTo(0)
		for (userId in listOf(me, other, third)) {
			val m = memberRow(id, userId)
			assertThat(m["reward_point"]).isEqualTo(100)
			assertThat(timeOf(m["rewarded_at"])).startsWith(expectedAt.getValue(userId))
			assertThat(detail(id, userId).at("/myRewardPoint").asInt()).isEqualTo(100)
			val summary = points(userId)
			assertThat(summary.at("/totalPoint").asLong()).isEqualTo(100)
			assertThat(summary.at("/todayPoint").asLong()).isEqualTo(100)
			assertThat(summary.at("/completionCount").asLong()).describedAs("도착 인증 횟수에는 들어가지 않는다").isZero()
		}
		assertThat(data(getUrl("/users/me/user-quests", other)).at("/items/0/rewardPoint").asInt()).isEqualTo(100)
	}

	@Test
	@DisplayName("포인트 내역: 보너스 줄은 completionId, placeId가 null이고 userQuestId와 퀘스트 제목, 카테고리가 보이며, 종류(type)로 거를 수 있다")
	fun historyShape() {
		val place = fx.place("CAFE", "내역카페")
		fx.completion(me, place, LocalDateTime.of(2026, 11, 10, 9, 0), point = 50)
		val q = questWith(other, title = "내역 퀘스트")
		clock.setKst("2026-11-10T15:00:00")
		verified(q.id!!, me)
		verified(q.id!!, other)

		val h = histories()
		assertThat(h.propertyNames().toList()).containsExactlyInAnyOrder("histories", "nextCursor", "hasNext")
		val items = h.at("/histories").toList()
		assertThat(items.map { it.at("/type").asString() }).containsExactly("USER_QUEST_BONUS", "QUEST_COMPLETE")
		val bonus = items[0]
		assertThat(bonus.propertyNames().toList()).containsExactlyInAnyOrder(
			"historyId", "type", "point", "completionId", "placeId", "userQuestId", "placeName", "category", "createdAt",
		)
		assertThat(bonus.at("/point").asInt()).isEqualTo(100)
		assertThat(bonus.at("/completionId").isNull).isTrue()
		assertThat(bonus.at("/placeId").isNull).isTrue()
		assertThat(bonus.at("/userQuestId").asLong()).isEqualTo(q.id)
		assertThat(bonus.at("/placeName").asString()).isEqualTo("내역 퀘스트")
		assertThat(bonus.at("/category").asString()).isEqualTo("CAFE")
		assertThat(bonus.at("/createdAt").asString()).isEqualTo("2026-11-10T15:00:00")
		val completion = items[1]
		assertThat(completion.at("/userQuestId").isNull).isTrue()
		assertThat(completion.at("/completionId").asLong()).isPositive()
		assertThat(completion.at("/placeId").asLong()).isEqualTo(place)
		assertThat(completion.at("/placeName").asString()).startsWith("내역카페")

		assertThat(histories("type=USER_QUEST_BONUS").at("/histories").size()).isEqualTo(1)
		assertThat(histories("type=QUEST_COMPLETE").at("/histories").toList().map { it.at("/type").asString() }).containsExactly("QUEST_COMPLETE")
		assertThat(histories("type=PHOTO_BONUS").at("/histories").size()).isZero()
		errorFields(getUrl("/users/me/point-histories?type=NOPE")).also { assertThat(it).containsExactly("type") }

		val page1 = histories("size=1")
		assertThat(page1.at("/histories/0/type").asString()).isEqualTo("USER_QUEST_BONUS")
		assertThat(page1.at("/hasNext").asBoolean()).isTrue()
		val page2 = histories("size=1&cursor=${page1.at("/nextCursor").asLong()}")
		assertThat(page2.at("/histories/0/type").asString()).isEqualTo("QUEST_COMPLETE")
		assertThat(page2.at("/hasNext").asBoolean()).isFalse()
	}

	@Test
	@DisplayName("포인트 내역의 보너스 줄은 삭제한 퀘스트, 숨긴 퀘스트의 제목도 보여 주고, 카테고리 없는 퀘스트는 category가 빈 문자열이다")
	fun historyNameSurvivesDeleteAndHide() {
		val withCategory = fx.userQuest(me, title = "지울 퀘스트")
		val noCategory = fx.userQuest(me, title = "편의점 퀘스트", category = null)
		fx.userQuestBonus(me, withCategory, LocalDateTime.of(2026, 11, 10, 8, 0))
		fx.userQuestBonus(me, noCategory, LocalDateTime.of(2026, 11, 10, 9, 0))
		setQuest(withCategory, "deleted_at", noon)
		setQuest(noCategory, "hidden", true)

		val items = histories().at("/histories").toList()
		assertThat(items.map { it.at("/placeName").asString() }).containsExactly("편의점 퀘스트", "지울 퀘스트")
		assertThat(items.map { it.at("/category").asString() }).containsExactly("", "CAFE")
		assertThat(items.map { it.at("/userQuestId").asLong() }).containsExactly(noCategory, withCategory)
	}

	// ---- 하루 1번

	@Test
	@DisplayName("보너스는 한 사람당 하루 1번: 같은 날 두 번째 성공은 완료 표시만 하고 0점이며, 다른 참여자는 그대로 100점을 받는다. 날짜가 바뀌면 다시 받는다")
	fun oncePerDay() {
		val third = fx.user("셋째")
		val first = questWith(other, title = "첫 퀘스트")
		val second = questWith(third, title = "둘째 퀘스트") // 두 퀘스트 모두 만든 사람이 나(me)다

		clock.setKst("2026-11-10T13:00:00")
		verified(first.id!!, me)
		assertThat(verified(first.id!!, other).at("/earnedPoint").asInt()).isEqualTo(100)
		assertThat(bonusTotal(me)).isEqualTo(100)

		clock.setKst("2026-11-10T18:00:00")
		verified(second.id!!, third)
		val r = verified(second.id!!, me) // 이 인증으로 둘째 퀘스트가 성공하지만 나는 오늘 이미 받았다
		assertThat(r.at("/succeeded").asBoolean()).isTrue()
		assertThat(r.at("/earnedPoint").asInt()).isZero()
		assertThat(r.at("/totalPoint").asLong()).isEqualTo(100)
		assertThat(detail(second.id!!, me).at("/status").asString()).isEqualTo("SUCCEEDED")
		assertThat(detail(second.id!!, me).at("/myRewardPoint").asInt()).isZero()
		assertThat(memberRow(second.id!!, me)["reward_point"]).isEqualTo(0)
		assertThat(memberRow(second.id!!, me)["rewarded_at"]).isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_id = ? AND user_quest_id = ?", me, second.id!!)).isZero()
		assertThat(bonusTotal(third)).describedAs("오늘 처음 받는 사람은 100점").isEqualTo(100)
		assertThat(points(me).at("/totalPoint").asLong()).isEqualTo(100)
		assertThat(data(getUrl("/users/me/user-quests", me)).at("/items").toList().map { it.at("/rewardPoint").asInt() }).containsExactly(0, 100)
	}

	@Test
	@DisplayName("하루의 경계는 한국 시간 자정이다: 23:59:59의 두 번째 성공은 0점이고 다음 날 00:00:00의 성공은 다시 100점이다")
	fun dayBoundary() {
		val a = questWith(other, title = "가")
		val b = questWith(other, title = "나")
		val c = questWith(other, title = "다", questDate = today.plusDays(1))
		clock.setKst("2026-11-10T00:30:00")
		verified(a.id!!, me)
		verified(a.id!!, other) // 00:30 성공: 둘 다 100점
		assertThat(bonusTotal(me)).isEqualTo(100)

		clock.setKst("2026-11-10T23:59:59")
		verified(b.id!!, me)
		assertThat(verified(b.id!!, other).at("/earnedPoint").asInt()).describedAs("같은 날 두 번째").isZero()
		assertThat(bonusTotal(me)).isEqualTo(100)

		clock.setKst("2026-11-11T00:00:00")
		verified(c.id!!, me)
		assertThat(verified(c.id!!, other).at("/earnedPoint").asInt()).describedAs("다음 날 첫 성공").isEqualTo(100)
		assertThat(bonusTotal(me)).isEqualTo(200)
		assertThat(bonusTotal(other)).isEqualTo(200)
	}

	// ---- 성공을 만들지 않는 경로

	@Test
	@DisplayName("참여 취소, 내보내기, 탈퇴 정리는 성공을 만들지 않는다(인증 수가 늘지 않는다): 한 명만 인증한 채 다른 참여자가 빠져도 점수가 없고, 다른 사람이 인증해야 성공한다")
	fun leavingDoesNotTriggerBonus() {
		val cancelled = fx.user("취소하는이")
		val kicked = fx.user("내보낼이")
		val leaver = fx.user("떠나는이")
		val q = questWith(other, cancelled, kicked, leaver, title = "빠져도 성공 아님", capacity = 6)
		clock.setKst("2026-11-10T15:00:00")
		verified(q.id!!, me)
		call(delete("/user-quests/${q.id}/members/me"), cancelled).andExpect(status().isOk)
		call(delete("/user-quests/${q.id}/members/$kicked"), me).andExpect(status().isOk)
		jdbc.update("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP WHERE id = ?", leaver)
		assertThat(withdrawal.cleanupUser(leaver)).isGreaterThanOrEqualTo(1)
		assertThat(detail(q.id!!).at("/status").asString()).isEqualTo("TODAY")
		assertThat(bonusRows(q.id!!)).isEmpty()

		verified(q.id!!, other)
		assertThat(bonusRows(q.id!!).map { (it["user_id"] as Number).toLong() }).containsExactlyInAnyOrder(me, other)
		for (gone in listOf(cancelled, kicked, leaver)) assertThat(bonusTotal(gone)).isZero()
	}

	@Test
	@DisplayName("성공하지 못하면 점수가 없다: 일부만 인증, 혼자 인증, 수행일 지남, 위치 판정 실패")
	fun noBonusWithoutSuccess() {
		val partial = questWith(other)
		verified(partial.id!!, me)
		val alone = questWith()
		verified(alone.id!!, me)
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(4))
		join(ended, other)
		verifiedMember(ended, other)
		verify(ended.id!!, me).expectError(400, "USERQUEST4001")
		verify(partial.id!!, other).andExpect(status().isCreated) // 성공: 이 퀘스트만 점수가 있다
		val farBody = """{"lat":38.0,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""
		val unverified = questWith(other)
		postJson("/user-quests/${unverified.id}/verifications", farBody, me).expectError(400, "COMPLETION4001")

		assertThat(bonusRows(alone.id!!)).isEmpty()
		assertThat(bonusRows(ended.id!!)).isEmpty()
		assertThat(bonusRows(unverified.id!!)).isEmpty()
		assertThat(bonusRows(partial.id!!)).hasSize(2)
	}

	// ---- 동시성

	private fun runConcurrently(vararg jobs: () -> Pair<Int, String>): List<Pair<Int, String>> {
		val results = Collections.synchronizedList(mutableListOf<Pair<Int, String>>())
		val pool = Executors.newFixedThreadPool(jobs.size)
		val ready = CountDownLatch(jobs.size)
		val go = CountDownLatch(1)
		jobs.forEach { job ->
			pool.submit {
				ready.countDown()
				go.await()
				results += job()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		return results
	}

	private fun verifyJob(id: Long, token: String): () -> Pair<Int, String> = {
		val res = mvc.perform(
			post("/user-quests/$id/verifications").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(verifyBody()),
		).andReturn().response
		res.status to res.getContentAsString(Charsets.UTF_8)
	}

	@Test
	@DisplayName("두 명이 동시에 인증해도 보너스는 사람마다 정확히 한 번이다(내역 2줄, 응답 중 earnedPoint 100은 성공시킨 하나)")
	fun concurrentLastTwoGetOneBonusEach() {
		val q = questWith(other)
		val results = runConcurrently(verifyJob(q.id!!, auth(me)), verifyJob(q.id!!, auth(other)))
		assertThat(results.map { it.first }).containsExactly(201, 201)
		val earned = results.map { mapper.readTree(it.second).at("/data/earnedPoint").asInt() }
		assertThat(earned.sorted()).describedAs("두 번째로 인증한 한 명만 응답에서 100점을 본다(먼저 인증한 사람의 점수는 그때 들어간다)").containsExactly(0, 100)
		assertThat(bonusRows(q.id!!)).hasSize(2)
		assertThat(bonusTotal(me)).isEqualTo(100)
		assertThat(bonusTotal(other)).isEqualTo(100)
	}

	@Test
	@DisplayName("같은 사람이 속한 서로 다른 두 퀘스트가 동시에 성공해도 그 사람은 하루에 한 번만 받는다(전역 잠금), 나머지 참여자는 각자 100점이다")
	fun concurrentDifferentQuestsSameUser() {
		val partnerA = fx.user("짝A")
		val partnerB = fx.user("짝B")
		val qa = seedQuest(creator = partnerA, title = "A 퀘스트")
		val qb = seedQuest(creator = partnerB, title = "B 퀘스트")
		join(qa, me)
		join(qb, me)
		verifiedMember(qa, partnerA)
		verifiedMember(qb, partnerB)

		val results = runConcurrently(verifyJob(qa.id!!, auth(me)), verifyJob(qb.id!!, auth(me)))
		assertThat(results.map { it.first }).containsExactly(201, 201)
		assertThat(results.map { mapper.readTree(it.second).at("/data/succeeded").asBoolean() }).containsExactly(true, true)
		val earned = results.map { mapper.readTree(it.second).at("/data/earnedPoint").asInt() }
		assertThat(earned.sorted()).describedAs("하루 1번: 한 퀘스트에서만 100점").containsExactly(0, 100)
		assertThat(bonusTotal(me)).isEqualTo(100)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_id = ? AND type = 'USER_QUEST_BONUS'", me)).isEqualTo(1)
		assertThat(bonusTotal(partnerA)).isEqualTo(100)
		assertThat(bonusTotal(partnerB)).isEqualTo(100)
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE id IN (?, ?) AND succeeded_at IS NOT NULL", qa.id!!, qb.id!!)).isEqualTo(2)
	}

	// ---- 스키마(V702)

	@Test
	@DisplayName("V702: 같은 퀘스트의 같은 종류 보너스는 한 사람에게 한 번만 들어가고(유니크), 완료 기록도 퀘스트도 가리키지 않는 줄은 들어가지 않는다(CHECK)")
	fun schemaConstraints() {
		val questId = fx.userQuest(me)
		fx.userQuestBonus(me, questId, noon)
		assertThrows<DataIntegrityViolationException> { fx.userQuestBonus(me, questId, noon.plusHours(1)) }
		fx.userQuestBonus(other, questId, noon) // 다른 사람은 된다

		assertThrows<DataIntegrityViolationException> {
			jdbc.update(
				"INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at) " +
					"VALUES (?, NULL, NULL, NULL, 'USER_QUEST_BONUS', 100, ?)",
				me, noon,
			)
		}
		assertThrows<DataIntegrityViolationException> {
			jdbc.update(
				"INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at) " +
					"VALUES (?, NULL, NULL, 987654321, 'USER_QUEST_BONUS', 100, ?)",
				me, noon,
			)
		}
		// 기존 줄(도착 인증, 사진 보너스)은 그대로 들어간다: user_quest_id가 NULL이어도 (completion, type) 유니크는 따로 지켜진다
		val place = fx.place("CAFE")
		val completion = fx.completion(me, place, noon, point = 100, photoBonusAt = noon.plusMinutes(5))
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE completion_id = ? AND user_quest_id IS NULL", completion)).isEqualTo(2)
		assertThrows<DataIntegrityViolationException> {
			jdbc.update(
				"INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at) VALUES (?, ?, ?, 'PHOTO_BONUS', 50, ?)",
				me, completion, place, noon,
			)
		}
	}
}
