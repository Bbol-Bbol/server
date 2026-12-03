package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.domain.userquest.service.UserQuestWithdrawalService
import com.bbolbbol.server.support.AuthFlowTest
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.RecordingEmailConfig
import com.bbolbbol.server.support.UserQuestTestCleanup
import com.bbolbbol.server.support.WithdrawalListenersConfig
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * 탈퇴 후 userquest 정리를 실제 가입, 탈퇴 흐름으로 확인한다: 가입 -> 퀘스트 만들기 -> DELETE /users/me.
 * WithdrawalListenersConfig의 Thrower가 탈퇴 이벤트마다 예외를 던지는 조건에서도 정리가 돼야 한다.
 */
@Import(MutableClockConfig::class, RecordingEmailConfig::class, WithdrawalListenersConfig::class)
class UserQuestWithdrawalTest : AuthFlowTest() {

	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var quests: UserQuestRepository
	@Autowired lateinit var members: UserQuestMemberRepository
	@Autowired lateinit var cleanup: UserQuestWithdrawalService
	@Autowired lateinit var recorder: WithdrawalListenersConfig.Recorder

	private lateinit var fx: DbFixture
	private var placeId = 0L
	private val today = LocalDate.of(2026, 11, 10)
	private val noon = LocalDateTime.of(2026, 11, 10, 12, 0)
	private val seq = AtomicInteger((System.nanoTime() % 1000).toInt())

	@BeforeEach
	fun setUp() {
		recorder.userIds.clear()
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("CAFE", "탈퇴퀘스트카페")
	}

	@AfterEach
	fun tearDown() {
		// 가입 API로 만든 사용자는 다음 테스트의 resetState가 지운다. 그 전에 사용자 퀘스트(FK)를 먼저 지운다.
		UserQuestTestCleanup.deleteAll(jdbc)
		fx.cleanUp()
	}

	private fun createQuest(s: Session, title: String, capacity: Int = 4): Long {
		val body = """{"placeId":$placeId,"title":"$title","questDate":"$today","recruitUntil":"$today","capacity":$capacity}"""
		val res = mvc.perform(
			post("/user-quests").header("Authorization", s.bearer).contentType(MediaType.APPLICATION_JSON).content(body),
		).andExpect(status().isCreated).andReturn().response.getContentAsString(Charsets.UTF_8)
		return json.readTree(res).at("/data/userQuestId").asLong()
	}

	private fun deletedAt(id: Long): Any? = jdbc.queryForMap("SELECT deleted_at FROM user_quests WHERE id = ?", id)["deleted_at"]

	private fun seed(creator: Long, title: String, questDate: LocalDate = today, recruitUntil: LocalDate = questDate): UserQuest {
		val n = seq.incrementAndGet()
		val quest = quests.saveAndFlush(
			UserQuest(
				creatorId = creator, placeId = null, kakaoPlaceId = "wd-$n", placeName = "시드 장소", placeAddress = "서울 종로구 시드로 1",
				lat = 37.58, lng = 126.98, radiusM = 100, categoryCode = "CAFE", title = title, description = "", questDate = questDate, recruitUntil = recruitUntil,
				capacity = 4, showCreatorProfile = true, shareCode = "W%05d".format(n % 100000), createdAt = noon,
			),
		)
		members.save(UserQuestMember(quest.id!!, creator, true, noon))
		return quest
	}

	@Test
	@DisplayName("탈퇴: 다른 리스너가 예외를 던져도 응답은 200이고, 탈퇴자가 만든 진행 중 퀘스트(시작 전 포함)는 삭제되고 성공했거나 끝난 퀘스트와 남의 퀘스트는 그대로다")
	fun withdrawalDeletesOpenCreatedQuests() {
		val leaver = registerEmailUser("uq-leaver@example.com", "퀘스트떠남")
		val stayer = registerEmailUser("uq-stayer@example.com", "퀘스트남음")
		val ongoing = createQuest(leaver, "진행중")
		val upcomingBody = """{"placeId":$placeId,"title":"시작전","questDate":"${today.plusDays(4)}","recruitUntil":"${today.plusDays(3)}","capacity":3}"""
		val upcoming = json.readTree(
			mvc.perform(
				post("/user-quests").header("Authorization", leaver.bearer).contentType(MediaType.APPLICATION_JSON).content(upcomingBody),
			).andExpect(status().isCreated).andReturn().response.getContentAsString(Charsets.UTF_8),
		).at("/data/userQuestId").asLong()
		val succeeded = createQuest(leaver, "성공함")
		jdbc.update("UPDATE user_quests SET succeeded_at = ? WHERE id = ?", noon, succeeded)
		val ended = seed(leaver.userId, "끝남", questDate = today.minusDays(2), recruitUntil = today.minusDays(5)).id!!
		val others = createQuest(stayer, "남의것")
		jdbc.update("INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at) VALUES (?, ?, FALSE, ?)", ongoing, stayer.userId, noon)
		joinRow(succeeded, stayer.userId) // 성공한 퀘스트는 참여자에게만 보이므로 남은 사람을 참여자로 둔다

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk).andExpect(jsonPath("$.code").value("COMMON200"))

		assertThat(recorder.userIds).containsExactly(leaver.userId)
		assertThat(deletedAt(ongoing)).describedAs("진행 중").isNotNull()
		assertThat(deletedAt(upcoming)).describedAs("시작 전").isNotNull()
		assertThat(deletedAt(succeeded)).describedAs("성공함").isNull()
		assertThat(deletedAt(ended)).describedAs("끝남").isNull()
		assertThat(deletedAt(others)).describedAs("남의 것").isNull()

		// 남은 사람 쪽에서 보면 삭제한 퀘스트는 사라지고 성공한 퀘스트는 "탈퇴한 사용자"가 만든 것으로 남는다
		getAuth("/user-quests/$ongoing", stayer.bearer).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("USERQUEST404"))
		getAuth("/user-quests/$succeeded", stayer.bearer).andExpect(status().isOk)
			.andExpect(jsonPath("$.data.creator.nickname").value("탈퇴한 사용자"))
			.andExpect(jsonPath("$.data.creator.ageGroup").value(nullValue()))
		val mine = tree(getAuth("/users/me/user-quests", stayer.bearer).andExpect(status().isOk)).at("/data/items")
		assertThat(mine.toList().map { it.at("/userQuestId").asLong() }).containsExactly(others, succeeded) // 삭제된 진행 중 퀘스트는 빠지고 성공한 퀘스트는 남는다
		// 탈퇴한 사용자의 토큰으로는 더 이상 만들 수 없다
		mvc.perform(post("/user-quests").header("Authorization", leaver.bearer)).andExpect(status().isUnauthorized)
			.andExpect(jsonPath("$.code").value("AUTH401"))
	}

	@Test
	@DisplayName("만든 퀘스트가 없는 사용자의 탈퇴도 문제없다")
	fun withdrawalWithoutQuests() {
		val nobody = registerEmailUser("uq-none@example.com", "퀘스트없음")
		deleteAuth("/users/me", nobody.bearer).andExpect(status().isOk)
		assertThat(count("SELECT COUNT(*) FROM user_quests")).isZero()
	}

	@Test
	@DisplayName("재정리: 리스너가 놓친 탈퇴 사용자의 진행 중 퀘스트를 삭제하고 활성 사용자의 퀘스트는 남기며, 다시 부르면 0이다")
	fun cleanupWithdrawnUsersRemovesLeftovers() {
		val ghost = fx.user("퀘스트유령", withdrawn = true) // 탈퇴 처리만 되고 정리는 받지 못한 사용자
		val active = fx.user("퀘스트지킴")
		val ghostOpen1 = seed(ghost, "유령1")
		val ghostOpen2 = seed(ghost, "유령2", questDate = today.plusDays(2), recruitUntil = today.plusDays(1))
		val ghostSucceeded = seed(ghost, "유령성공").also { jdbc.update("UPDATE user_quests SET succeeded_at = ? WHERE id = ?", noon, it.id) }
		val ghostEnded = seed(ghost, "유령끝남", questDate = today.minusDays(1), recruitUntil = today.minusDays(5))
		val keeper = seed(active, "지킴")

		assertThat(cleanup.cleanupWithdrawnUsers()).isEqualTo(2)

		assertThat(deletedAt(ghostOpen1.id!!)).isNotNull()
		assertThat(deletedAt(ghostOpen2.id!!)).isNotNull()
		assertThat(deletedAt(ghostSucceeded.id!!)).isNull()
		assertThat(deletedAt(ghostEnded.id!!)).isNull()
		assertThat(deletedAt(keeper.id!!)).isNull()
		assertThat(cleanup.cleanupWithdrawnUsers()).isZero()
	}

	@Test
	@DisplayName("안전장치: 탈퇴하지 않은 사용자(활성, 없는 사용자)의 정리 요청은 아무것도 지우지 않고 0을 돌려준다. 탈퇴 처리되면 지운다(여러 번 불러도 같다)")
	fun cleanupUserIgnoresUsersWhoHaveNotWithdrawn() {
		val active = fx.user("퀘스트활성")
		val q = seed(active, "활성의 퀘스트")
		assertThat(cleanup.cleanupUser(active)).isZero()
		assertThat(cleanup.cleanupUser(987654321L)).isZero()
		assertThat(deletedAt(q.id!!)).isNull()

		jdbc.update("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP WHERE id = ?", active)
		assertThat(cleanup.cleanupUser(active)).isEqualTo(1)
		assertThat(deletedAt(q.id!!)).isNotNull()
		assertThat(cleanup.cleanupUser(active)).isZero()
	}

	// ---- 참여자의 탈퇴

	private fun joinRow(questId: Long, userId: Long, verified: Boolean = false) {
		jdbc.update("INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at) VALUES (?, ?, FALSE, ?)", questId, userId, noon)
		if (verified) markVerified(questId, userId)
	}

	private fun markVerified(questId: Long, userId: Long) {
		jdbc.update(
			"UPDATE user_quest_members SET verified_at = ?, verified_lat = 37.58, verified_lng = 126.98, verified_accuracy_m = 12.5 " +
				"WHERE user_quest_id = ? AND user_id = ?",
			noon, questId, userId,
		)
	}

	private fun memberRow(questId: Long, userId: Long): Map<String, Any?>? =
		jdbc.queryForList("SELECT * FROM user_quest_members WHERE user_quest_id = ? AND user_id = ?", questId, userId).firstOrNull()

	private fun succeededAt(id: Long): Any? = jdbc.queryForMap("SELECT succeeded_at FROM user_quests WHERE id = ?", id)["succeeded_at"]

	@Test
	@DisplayName("탈퇴: 인증하지 않은 참여는 취소와 같게 빠지고 성공 판정은 하지 않는다(성공은 인증할 때만 판정한다). 남은 사람이 인증하면 그때 성공한다")
	fun withdrawalCancelsUnverifiedMembershipWithoutJudging() {
		val leaver = registerEmailUser("uq-wl@example.com", "참여떠남")
		val stayer = registerEmailUser("uq-ws@example.com", "참여남음")
		val third = registerEmailUser("uq-w3@example.com", "참여셋째")
		val q = createQuest(stayer, "같이가요")
		joinRow(q, third.userId, verified = true)
		joinRow(q, leaver.userId)
		assertThat(succeededAt(q)).isNull()

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)

		assertThat(memberRow(q, leaver.userId)).describedAs("인증하지 않은 참여는 빠진다").isNull()
		assertThat(succeededAt(q)).describedAs("탈퇴로는 인증 수가 늘지 않으므로 성공하지 않는다").isNull()

		jdbc.update("UPDATE users SET onboarding_completed = TRUE WHERE id = ?", stayer.userId)
		verifyArrival(q, stayer).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.succeeded").value(true))
			.andExpect(jsonPath("$.data.earnedPoint").value(100))
		assertThat(succeededAt(q)).describedAs("두 번째 인증에서 성공").isNotNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = $q AND user_id = ${leaver.userId}")).isZero()
	}

	@Test
	@DisplayName("탈퇴: 인증한 참여자도 진행 중인 퀘스트에서는 빠진다(정원을 계속 차지하지 않는다). 남은 활성 참여자가 만든 사람 하나뿐이면 성공하지 않는다")
	fun withdrawalRemovesVerifiedMembershipFromOpenQuest() {
		val leaver = registerEmailUser("uq-vl@example.com", "인증떠남")
		val stayer = registerEmailUser("uq-vs@example.com", "인증남음")
		val q = createQuest(stayer, "인증하고떠나요")
		joinRow(q, leaver.userId, verified = true)
		assertThat(memberRow(q, leaver.userId)!!["verified_lat"]).isNotNull()

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)

		assertThat(memberRow(q, leaver.userId)).describedAs("인증한 참여자도 진행 중인 퀘스트에서는 빠진다").isNull()

		// 성공 판정을 실제로 돌려 본다(SQL로 인증 상태만 바꾸면 판정이 돌지 않아 "성공하지 않았다"가 늘 참이 된다):
		// 남은 활성 참여자가 만든 사람 하나뿐이면 그가 인증해도 성공하지 않는다(탈퇴한 사람의 인증은 세지 않는다)
		jdbc.update("UPDATE users SET onboarding_completed = TRUE WHERE id = ?", stayer.userId)
		verifyArrival(q, stayer).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.succeeded").value(false))
			.andExpect(jsonPath("$.data.earnedPoint").value(0))
			.andExpect(jsonPath("$.data.remainingCount").value(1))
		assertThat(memberRow(q, stayer.userId)!!["verified_at"]).describedAs("인증은 기록된다").isNotNull()
		assertThat(succeededAt(q)).describedAs("남은 참여자가 만든 사람 하나뿐이라 성공하지 않는다").isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = $q")).describedAs("보너스도 없다").isZero()
	}

	@Test
	@DisplayName("탈퇴: 모집 마감 뒤에 참여자가 탈퇴하면 참여 기록이 남아 모집 실패(CANCELLED)가 되지 않고, 혼자 남은 만든 사람도 수행일에 인증할 수 있다(성공·점수는 없다)")
	fun withdrawalAfterRecruitDeadlineKeepsRecordSoStayerCanVerify() {
		val leaver = registerEmailUser("uq-dl@example.com", "마감뒤떠남")
		val stayer = registerEmailUser("uq-ds@example.com", "마감뒤남음")
		val q = createQuest(stayer, "마감뒤탈퇴")
		joinRow(q, leaver.userId)
		// 모집은 어제 끝났고 오늘이 수행일이다
		jdbc.update("UPDATE user_quests SET recruit_until = ? WHERE id = ?", today.minusDays(1), q)

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)

		assertThat(memberRow(q, leaver.userId)).describedAs("모집이 끝난 퀘스트의 참여 기록은 남는다").isNotNull()
		getAuth("/user-quests/$q", stayer.bearer).andExpect(status().isOk)
			.andExpect(jsonPath("$.data.status").value("TODAY"))

		jdbc.update("UPDATE users SET onboarding_completed = TRUE WHERE id = ?", stayer.userId)
		verifyArrival(q, stayer).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.succeeded").value(false))
			.andExpect(jsonPath("$.data.earnedPoint").value(0))
			.andExpect(jsonPath("$.data.remainingCount").value(1))
		assertThat(succeededAt(q)).describedAs("활성 참여자가 하나뿐이라 성공하지 않는다").isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = $q")).isZero()
	}

	@Test
	@DisplayName("탈퇴: 정원 2명 퀘스트에서 인증한 참여자가 탈퇴하면 자리가 비어 다른 사람이 참여할 수 있고, 만든 사람과 새 참여자가 인증하면 성공한다(탈퇴한 사람은 점수가 없다)")
	fun verifiedMemberWithdrawalFreesTheSlot() {
		val a = registerEmailUser("uq-slot-a@example.com", "자리주인")
		val b = registerEmailUser("uq-slot-b@example.com", "인증하고떠남")
		val c = registerEmailUser("uq-slot-c@example.com", "빈자리참여")
		for (s in listOf(a, b, c)) jdbc.update("UPDATE users SET onboarding_completed = TRUE WHERE id = ?", s.userId)
		val q = createQuest(a, "두명만", capacity = 2)

		postJson("/user-quests/$q/members", emptyMap(), b.bearer).andExpect(status().isCreated)
		verifyArrival(q, b).andExpect(status().isCreated).andExpect(jsonPath("$.data.succeeded").value(false))
		// 정원 2명이 찼다
		postJson("/user-quests/$q/members", emptyMap(), c.bearer).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("USERQUEST4092"))

		deleteAuth("/users/me", b.bearer).andExpect(status().isOk)
		assertThat(memberRow(q, b.userId)).describedAs("인증한 참여자도 진행 중인 퀘스트에서는 빠진다").isNull()
		assertThat(succeededAt(q)).isNull()

		postJson("/user-quests/$q/members", emptyMap(), c.bearer).andExpect(status().isCreated) // 비워진 자리에 참여한다
		verifyArrival(q, a).andExpect(status().isCreated).andExpect(jsonPath("$.data.succeeded").value(false))
		verifyArrival(q, c).andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.succeeded").value(true))
			.andExpect(jsonPath("$.data.earnedPoint").value(100))
		assertThat(succeededAt(q)).describedAs("만든 사람과 새 참여자가 모두 인증해서 성공").isNotNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = $q")).describedAs("보너스는 A와 C 둘에게만").isEqualTo(2)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = $q AND user_id = ${b.userId}")).isZero()
	}

	@Test
	@DisplayName("탈퇴: 성공했거나 수행일이 지난 퀘스트의 참여 기록은 남지만 인증 좌표와 정확도는 지워지고, 인증했다는 사실과 받은 점수는 그대로다")
	fun withdrawalKeepsRecordsOfFinishedQuestsButClearsCoordinates() {
		val leaver = registerEmailUser("uq-fl@example.com", "기록떠남")
		val stayer = registerEmailUser("uq-fs@example.com", "기록남음")
		val ended = createQuest(stayer, "끝난기록")
		jdbc.update("UPDATE user_quests SET recruit_until = ?, quest_date = ? WHERE id = ?", today.minusDays(5), today.minusDays(2), ended)
		joinRow(ended, leaver.userId, verified = true)
		val done = createQuest(stayer, "성공기록")
		joinRow(done, leaver.userId, verified = true)
		jdbc.update("UPDATE user_quest_members SET reward_point = 100, rewarded_at = ? WHERE user_quest_id = ? AND user_id = ?", noon, done, leaver.userId)
		jdbc.update("UPDATE user_quests SET succeeded_at = ? WHERE id = ?", noon, done)

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)

		for (id in listOf(ended, done)) {
			val row = memberRow(id, leaver.userId)!!
			assertThat(row["verified_at"]).describedAs("인증했다는 기록은 남는다").isNotNull()
			assertThat(row["verified_lat"]).isNull()
			assertThat(row["verified_lng"]).isNull()
			assertThat(row["verified_accuracy_m"]).isNull()
		}
		assertThat((memberRow(done, leaver.userId)!!["reward_point"] as Number).toInt()).describedAs("받은 점수 기록도 남는다").isEqualTo(100)
		assertThat(succeededAt(ended)).describedAs("수행일이 지난 퀘스트는 판정하지 않는다").isNull()
	}

	@Test
	@DisplayName("탈퇴: 수행일이 지난 퀘스트의 참여 기록은 인증하지 않았어도 남고, 판정 없이 성공으로 바뀌지 않는다")
	fun withdrawalFromEndedQuestDoesNotJudge() {
		val leaver = registerEmailUser("uq-el@example.com", "끝난떠남")
		val stayer = registerEmailUser("uq-es@example.com", "끝난남음")
		val third = registerEmailUser("uq-e3@example.com", "끝난셋째")
		val q = createQuest(stayer, "끝난퀘스트")
		jdbc.update("UPDATE user_quests SET recruit_until = ?, quest_date = ? WHERE id = ?", today.minusDays(5), today.minusDays(2), q)
		joinRow(q, third.userId, verified = true)
		markVerified(q, stayer.userId)
		joinRow(q, leaver.userId)

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)

		assertThat(memberRow(q, leaver.userId)).describedAs("끝난 퀘스트의 참여 기록은 남는다").isNotNull()
		assertThat(succeededAt(q)).describedAs("수행일이 지난 퀘스트는 판정하지 않는다").isNull()
	}

	@Test
	@DisplayName("탈퇴: 성공한 퀘스트의 참여 기록은 건드리지 않고, 만든 퀘스트에 참여자가 있어도 퀘스트는 삭제되어 참여자의 목록에서 사라진다")
	fun withdrawalOfCreatorWithMembersAndSucceededQuest() {
		val leaver = registerEmailUser("uq-cl@example.com", "만든이떠남")
		val stayer = registerEmailUser("uq-cs@example.com", "만든이남음")
		val mine = createQuest(leaver, "내가만든것")
		joinRow(mine, stayer.userId)
		val done = createQuest(stayer, "성공한것")
		joinRow(done, leaver.userId, verified = true)
		jdbc.update("UPDATE user_quests SET succeeded_at = ? WHERE id = ?", noon, done)

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)

		assertThat(deletedAt(mine)).isNotNull()
		getAuth("/user-quests/$mine", stayer.bearer).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("USERQUEST404"))
		assertThat(tree(getAuth("/users/me/user-quests", stayer.bearer).andExpect(status().isOk)).at("/data/items").toList().map { it.at("/userQuestId").asLong() })
			.containsExactly(done)
		assertThat(memberRow(done, leaver.userId)!!["verified_at"]).describedAs("성공한 퀘스트의 기록은 남는다").isNotNull()
		assertThat(succeededAt(done)).isNotNull()
	}

	@Test
	@DisplayName("재정리: 리스너가 놓친 탈퇴 사용자의 진행 중 퀘스트 참여(인증 여부와 상관없이)를 빼고, 끝난 퀘스트의 기록은 남기되 인증 좌표를 지우며, 다시 부르면 0이다")
	fun cleanupWithdrawnUsersCancelsMembershipsAndClearsCoordinates() {
		val ghost = fx.user("참여유령", withdrawn = true)
		val active = fx.user("참여지킴")
		val unverified = seed(active, "유령이 참여중")
		val verified = seed(active, "유령이 인증함")
		val ended = seed(active, "유령이 끝난 퀘스트에 인증함", questDate = today.minusDays(2), recruitUntil = today.minusDays(5))
		joinRow(unverified.id!!, ghost)
		joinRow(verified.id!!, ghost, verified = true)
		joinRow(ended.id!!, ghost, verified = true)

		assertThat(cleanup.cleanupWithdrawnUsers()).isEqualTo(3) // 취소한 참여 2(인증 여부와 상관없이) + 좌표를 지운 기록 1

		assertThat(memberRow(unverified.id!!, ghost)).isNull()
		assertThat(memberRow(verified.id!!, ghost)).describedAs("인증한 참여도 진행 중인 퀘스트에서는 빠진다").isNull()
		assertThat(memberRow(ended.id!!, ghost)!!["verified_lat"]).isNull()
		assertThat(memberRow(ended.id!!, ghost)!!["verified_at"]).describedAs("끝난 퀘스트의 인증 기록은 남는다").isNotNull()
		assertThat(memberRow(unverified.id!!, active)).describedAs("활성 사용자의 기록은 그대로").isNotNull()
		assertThat(cleanup.cleanupWithdrawnUsers()).isZero()
	}

	private fun verifyArrival(questId: Long, s: Session) = mvc.perform(
		post("/user-quests/$questId/verifications").header("Authorization", s.bearer).contentType(MediaType.APPLICATION_JSON)
			.content("""{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""),
	)
}
