package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 회원 탈퇴 뒤 userquest 도메인 정리. 퀘스트마다 자기 트랜잭션에서 퀘스트 행을 잠그고(id 오름차순) 처리해서, 한 퀘스트의 실패나 대기가 다른 퀘스트를
 * 되돌리지 않고 두 탈퇴 정리가 서로 반대 순서로 잠그는 일도 없다. 여러 번 불러도 결과가 같다(멱등).
 *
 * 1. 탈퇴한 사람이 만든 진행 중 퀘스트(삭제, 성공하지 않았고 수행일이 지나지 않은 것)는 삭제한다. 성공했거나 끝난 퀘스트는 기록으로 남는다(만든 사람은 "탈퇴한 사용자"로 보인다).
 * 2. 참여 중이던 모집 중 퀘스트(삭제, 성공하지 않았고 오늘 ≤ 모집 마감일)에서는 인증했는지와 상관없이 참여 취소와 같게 빠진다(자리가 비어 다른 사람이 참여할 수 있다).
 *    빠지는 것은 인증 수를 늘리지 않으므로 성공 판정은 하지 않는다.
 *    모집이 끝난 퀘스트(마감일이 지났거나 성공했거나 수행일이 지난 것)의 참여 기록은 남긴다. 마감 뒤에 빠지면 참여자가 만든 사람 하나만 남아
 *    모집 실패(CANCELLED)로 계산되고 남은 사람이 인증할 수 없게 되기 때문이다(2026-12-03 사용자 결정: 혼자 남아도 인증은 된다. 성공은 활성
 *    참여자 2명이 인증해야 하므로 점수는 없다). 남긴 기록의 탈퇴한 사람은 성공 판정과 보너스에 들어가지 않는다([UserQuestSuccessEvaluator]).
 * 3. 남은 참여 기록에서 이 사용자가 남긴 인증 좌표와 정확도를 NULL로 지운다(도착 인증의 결정 D4와 같다).
 *
 * 안전장치: 탈퇴한 사용자가 아니면 아무것도 하지 않는다(실수로 활성 사용자의 퀘스트를 지우지 않게). 로그에는 사용자 id와 건수만 남긴다.
 */
@Service
class UserQuestWithdrawalService(
	private val quests: UserQuestRepository,
	private val members: UserQuestMemberRepository,
	private val locks: UserQuestLocks,
	private val userQueryService: UserQueryService,
	private val tx: TransactionTemplate,
	private val clock: Clock,
) {

	/** 바꾼 일의 수(삭제한 퀘스트 + 취소한 참여 + 좌표를 지운 기록)를 돌려준다. 탈퇴하지 않은 사용자면 0이다. */
	fun cleanupUser(userId: Long): Int {
		if (!userQueryService.isWithdrawn(userId)) {
			log.warn("탈퇴하지 않은 사용자의 사용자 퀘스트 정리 요청을 무시한다: userId={}", userId)
			return 0
		}
		val now: LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
		val deleted = deleteCreatedQuests(userId, now)
		val cancelled = cancelJoinedQuests(userId, now)
		val cleared = tx.execute { members.anonymizeCoordinates(userId) }
		log.info("탈퇴 사용자 사용자 퀘스트 정리: userId={}, 삭제한 퀘스트={}, 취소한 참여={}, 좌표를 지운 기록={}", userId, deleted, cancelled, cleared)
		return deleted + cancelled + cleared
	}

	/**
	 * 재정리(매일 WithdrawalCleanupScheduler가 부른다): 탈퇴한 모든 사용자를 [cleanupUser]로 다시 정리하고 바꾼 일의 수의 합계를 돌려준다.
	 * 리스너가 놓친 경우(이벤트 미발행, 커밋과 발행 사이 서버 재시작, 리스너 실패)를 복구한다. 여러 번 불러도 결과가 같다.
	 */
	fun cleanupWithdrawnUsers(): Int {
		var total = 0
		for (userId in userQueryService.withdrawnUserIds()) {
			total += try {
				cleanupUser(userId)
			} catch (e: Exception) {
				log.error("탈퇴 사용자 사용자 퀘스트 정리 중 오류: userId={}, {}", userId, e.javaClass.simpleName)
				0
			}
		}
		log.info("탈퇴 사용자 사용자 퀘스트 재정리: 바꾼 일={}", total)
		return total
	}

	private fun deleteCreatedQuests(userId: Long, now: LocalDateTime): Int {
		var deleted = 0
		for (id in quests.findOpenIdsCreatedBy(userId, now.toLocalDate())) {
			tx.executeWithoutResult {
				val quest = locks.lockQuest(id) ?: return@executeWithoutResult
				// 잠그기 전에 다른 요청이 삭제했거나 성공시켰을 수 있다
				if (quest.deletedAt == null && quest.succeededAt == null) {
					quest.deletedAt = now
					quest.updatedAt = now
					deleted++
				}
			}
		}
		return deleted
	}

	/** 모집 중인 퀘스트에서 참여를 뺀다(인증했는지와 상관없이). 인증 수가 늘지 않으므로 성공 판정은 하지 않는다. 모집이 끝난 퀘스트의 기록은 남긴다. */
	private fun cancelJoinedQuests(userId: Long, now: LocalDateTime): Int {
		val today = now.toLocalDate()
		var cancelled = 0
		for (id in members.findOpenJoinedQuestIds(userId, today)) {
			tx.executeWithoutResult {
				val quest = locks.lockQuest(id) ?: return@executeWithoutResult
				// 잠그기 전에 다른 요청이 삭제했거나 성공시켰을 수 있다. 모집 마감이 지난 퀘스트는 기록을 남긴다(남은 사람이 모집 실패로 바뀌지 않게)
				if (quest.deletedAt != null || quest.succeededAt != null || !UserQuestPolicy.isRecruiting(quest, today)) return@executeWithoutResult
				val mine = members.findByUserQuestIdAndUserId(id, userId) ?: return@executeWithoutResult
				if (mine.creator) return@executeWithoutResult
				members.delete(mine)
				cancelled++
			}
		}
		return cancelled
	}

	private companion object {
		val log = LoggerFactory.getLogger(UserQuestWithdrawalService::class.java)
	}
}
