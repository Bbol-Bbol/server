package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.point.service.PointService
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 퀘스트의 성공 판정과 보너스. 인증이 하나 늘 때마다(인증 요청 안에서) "수행일에 인증한 참여자가 2명 이상인가"를 본다. 정산 작업(스케줄러)은 없다.
 * 참여 취소, 내보내기, 탈퇴 정리는 인증 수를 늘리지 않으므로 성공을 만들지 않아 이것을 부르지 않는다.
 *
 * - 판정은 수행일 당일에만 한다(인증이 그날만 되므로 늘 그렇다).
 * - 성공 전: 인증한 참여자(탈퇴 제외)가 [UserQuestPolicy.MIN_SUCCESS_MEMBERS]명이 되는 순간 succeeded_at을 채우고, 그때까지 인증한 사람 모두에게 보너스를 준다.
 * - 성공 뒤: 같은 날 인증한 사람은 인증하는 순간 그 사람만 보너스를 받는다. 인증은 사람마다 한 번이라 같은 퀘스트의 같은 보너스가 두 번 나가지 않는다.
 * - 성공 판정과 보너스는 탈퇴하지 않은 참여자만 센다. 탈퇴한 사람(탈퇴 정리가 아직 끝나지 않았거나 성공했거나 끝난 퀘스트에 기록으로 남은 사람)은
 *   인원에도, 보너스에도 들어가지 않는다. 진행 중인 퀘스트에서는 탈퇴 정리가 참여 자체를 지우므로 정원을 차지하지도 않는다.
 * - 호출하는 쪽은 퀘스트 행을 이미 잠근 쓰기 트랜잭션이어야 한다(그래야 두 사람이 동시에 인증해도 성공 처리와 보너스가 한 번씩만 일어난다:
 *   뒤에 잠금을 얻은 요청이 앞 요청이 커밋한 인증과 succeeded_at을 본다).
 *
 * 보너스는 [UserQuestPolicy.BONUS_POINT]점(USER_QUEST_BONUS)이고 한 사람당 하루(한국 시간) 1번까지다:
 * 그날 이미 보너스를 받은 사람은 같은 날 두 번째 성공부터 완료 표시만 하고 점수는 0이다(reward_point 0, rewarded_at null).
 * 같은 사람이 속한 서로 다른 퀘스트가 동시에 성공해도 한 번만 주도록, 퀘스트 행을 잠근 다음 전역 잠금 행([UserQuestLocks.lockReward])을 잡고 나서
 * "오늘 받았는지"를 본다(순서는 늘 퀘스트 -> 전역이라 교착이 없다). 포인트 내역의 (user_quest_id, user_id, type) 유니크는 같은 퀘스트의 같은 보너스를
 * 두 번 주지 못하게 하는 두 번째 방어선일 뿐이고, "하루 1번"(서로 다른 퀘스트)은 이 전역 잠금과 아래의 격리 수준 전제가 지킨다.
 *
 * 격리 수준 전제: "오늘 받았는지" 조회는 READ COMMITTED(PostgreSQL과 H2의 기본값)여서 맞다. 전역 잠금을 얻은 뒤에 읽는 조회가 그 잠금을 먼저 잡았던 트랜잭션의
 * 커밋을 보기 때문이다. REPEATABLE READ 이상으로 바꾸면 조회가 트랜잭션 처음의 스냅숏을 봐서 같은 사람에게 보너스를 두 번 줄 수 있다
 * (그때는 잠금을 얻은 뒤에 새로 읽도록 바꾸거나 (사용자, 날짜) 유니크 같은 제약이 필요하다).
 */
@Component
class UserQuestSuccessEvaluator(
	private val members: UserQuestMemberRepository,
	private val locks: UserQuestLocks,
	private val userQueryService: UserQueryService,
	private val pointService: PointService,
) {

	/**
	 * verifier가 방금 인증한(verifiedAt을 채운) 직후에 부른다. 이 인증으로 성공으로 바뀌었거나 이미 성공한 퀘스트라 보너스 대상이 되었으면 true다.
	 * 수행일이 아니거나, 성공 전인데 인증한 사람이 아직 모자라면 아무것도 바꾸지 않고 false다.
	 */
	fun onVerified(quest: UserQuest, verifier: UserQuestMember, today: LocalDate, now: LocalDateTime): Boolean {
		if (!UserQuestPolicy.isQuestDay(quest, today)) return false
		if (quest.succeededAt != null) {
			// 성공 뒤 같은 날 인증: 이번 인증자 한 명만 보너스 대상이다(탈퇴한 사람은 API를 부를 수 없지만 규칙대로 거른다)
			if (verifier.userId !in userQueryService.filterActive(listOf(verifier.userId))) return false
			grantRewards(quest, listOf(verifier), today, now)
			return true
		}
		val verified = activeMembers(quest.id!!).filter { it.verified }
		if (verified.size < UserQuestPolicy.MIN_SUCCESS_MEMBERS) return false
		quest.succeededAt = now
		quest.updatedAt = now
		grantRewards(quest, verified, today, now)
		return true
	}

	/** 인증한 사람들에게 성공 보너스를 준다. 이미 오늘 받은 사람은 점수 없이 완료 표시만 한다. */
	private fun grantRewards(quest: UserQuest, targets: List<UserQuestMember>, today: LocalDate, now: LocalDateTime) {
		locks.lockReward() // 퀘스트 행은 호출하는 쪽이 이미 잠갔다(늘 퀘스트 -> 전역). 이 뒤의 조회가 READ COMMITTED라서 앞선 커밋을 본다
		val dayStart = today.atStartOfDay()
		val alreadyToday = members.findUserIdsRewardedBetween(targets.map { it.userId }, dayStart, dayStart.plusDays(1)).toSet()
		for (member in targets) {
			if (member.userId in alreadyToday) {
				member.rewardPoint = 0
				member.rewardedAt = null
				continue
			}
			member.rewardPoint = UserQuestPolicy.BONUS_POINT
			member.rewardedAt = now
			pointService.recordUserQuestBonus(member.userId, quest.id!!, UserQuestPolicy.BONUS_POINT, now)
		}
	}

	/** 탈퇴하지 않은 참여자(참여한 순서). 성공 판정, 보너스, 성공까지 남은 인증 수가 이 목록을 기준으로 한다. */
	fun activeMembers(questId: Long): List<UserQuestMember> {
		val rows = members.findByUserQuestIdOrderByIdAsc(questId)
		val active = userQueryService.filterActive(rows.map { it.userId })
		return rows.filter { it.userId in active }
	}
}
