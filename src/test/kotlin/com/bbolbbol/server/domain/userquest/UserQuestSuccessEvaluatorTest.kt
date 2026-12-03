package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.service.UserQuestSuccessEvaluator
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate

/**
 * 성공 판정([UserQuestSuccessEvaluator])의 규칙을 서비스 메서드로 직접 확인한다. API 흐름(인증)에서는 수행일이 아닌 퀘스트가 판정까지 오지 못하게
 * 앞에서 막혀서(USERQUEST4001) 판정 자신의 "수행일에만" 검사를 API로는 확인할 수 없다.
 */
class UserQuestSuccessEvaluatorTest : UserQuestTestBase() {

	@Autowired lateinit var evaluator: UserQuestSuccessEvaluator
	@Autowired lateinit var txTemplate: TransactionTemplate

	/** verifierId가 방금 인증한 것으로 보고 [on] 날짜로 판정한다(쓰기 트랜잭션 안에서: 보너스 잠금은 쓰기 트랜잭션에서만 걸린다). */
	private fun onVerified(questId: Long, verifierId: Long, on: LocalDate): Boolean = txTemplate.execute {
		evaluator.onVerified(
			quests.findById(questId).orElseThrow(), members.findByUserQuestIdAndUserId(questId, verifierId)!!, on, on.atTime(12, 0),
		)
	}!!

	/** 만든 사람과 참여자가 모두 인증한 퀘스트(수행일만 다르다). */
	private fun bothVerified(questDate: LocalDate): UserQuest {
		val q = seedQuest(questDate = questDate, recruitUntil = today)
		verifiedMember(q, me)
		verifiedMember(q, other)
		return q
	}

	private fun succeededAt(id: Long): Any? = jdbc.queryForMap("SELECT succeeded_at FROM user_quests WHERE id = ?", id)["succeeded_at"]

	private fun bonusRows(id: Long): Int = count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ?", id)

	@Test
	@DisplayName("성공 판정은 수행일 당일에만 한다: 2명이 인증했어도 수행일 전날이나 다음 날에는 성공으로 바꾸지 않고 보너스도 주지 않는다")
	fun judgesOnlyOnQuestDay() {
		val q = bothVerified(questDate = today.plusDays(2))
		assertThat(onVerified(q.id!!, other, today.plusDays(1))).describedAs("수행일 전날").isFalse()
		assertThat(onVerified(q.id!!, other, today.plusDays(3))).describedAs("수행일 다음 날").isFalse()
		assertThat(succeededAt(q.id!!)).isNull()
		assertThat(bonusRows(q.id!!)).isZero()

		assertThat(onVerified(q.id!!, other, today.plusDays(2))).describedAs("수행일").isTrue()
		assertThat(succeededAt(q.id!!)).isNotNull()
		assertThat(bonusRows(q.id!!)).describedAs("인증한 두 사람 모두 100점").isEqualTo(2)
	}

	@Test
	@DisplayName("성공 판정은 탈퇴하지 않은 인증자가 2명 이상일 때만 한다: 혼자이거나 다른 참여자가 인증하지 않았으면 성공하지 않는다. 인증하지 않은 참여자는 보너스가 없다")
	fun needsTwoVerifiedMembers() {
		val alone = seedQuest()
		verifiedMember(alone, me)
		assertThat(onVerified(alone.id!!, me, today)).describedAs("만든 사람 혼자").isFalse()

		val partial = seedQuest()
		verifiedMember(partial, me)
		join(partial, other)
		val lurker = fx.user("안오는이")
		join(partial, lurker)
		assertThat(onVerified(partial.id!!, me, today)).describedAs("인증한 사람이 1명").isFalse()
		assertThat(succeededAt(partial.id!!)).isNull()
		assertThat(bonusRows(partial.id!!)).isZero()

		verifiedMember(partial, other)
		assertThat(onVerified(partial.id!!, other, today)).isTrue()
		assertThat(bonusRows(partial.id!!)).isEqualTo(2)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ? AND user_id = ?", partial.id!!, lurker)).isZero()
	}

	@Test
	@DisplayName("성공 뒤 같은 날 인증하면 그 사람에게만 보너스를 준다(먼저 받은 사람은 다시 받지 않고 성공 시각은 그대로다)")
	fun rewardsOnlyTheLateVerifierAfterSuccess() {
		val q = bothVerified(questDate = today)
		assertThat(onVerified(q.id!!, other, today)).isTrue()
		val firstSuccess = succeededAt(q.id!!)
		val late = fx.user("늦은이")
		verifiedMember(q, late)
		assertThat(onVerified(q.id!!, late, today)).isTrue()
		assertThat(bonusRows(q.id!!)).isEqualTo(3)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id = ? AND user_id = ?", q.id!!, late)).isEqualTo(1)
		assertThat(succeededAt(q.id!!)).isEqualTo(firstSuccess)
	}
}
