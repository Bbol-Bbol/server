package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Component
import java.time.LocalDate

/**
 * 퀘스트를 읽는 공통 규칙. 읽기와 쓰기의 보임 규칙이 다르다. 어느 쪽이든 안 보이는 퀘스트는 모두 USERQUEST404다(없음, 삭제, 숨김, 끝남을 구분해 알려 주지 않는다).
 *
 * - 읽기(상세, 초대 코드 찾기: [visible], [visibleByShareCode]): 삭제하지 않은 퀘스트 가운데 숨겼거나 성공했거나 수행일이 지났거나(ENDED) 모집에 실패한(CANCELLED)
 *   퀘스트는 참여자(만든 사람 포함)에게만 보인다. 끝난 퀘스트를 아이디나 초대 코드로 누구나 읽을 수 있으면 참여자의 닉네임, 인증 여부, 성공 시각이 새어 나가기 때문이다.
 * - 쓰기([visibleForUpdate]: 참여, 취소, 내보내기, 인증, 수정, 삭제): 삭제했거나, 숨겼는데 참여자가 아니면 404다. 성공했거나 끝난 퀘스트는 그대로 열어서
 *   서비스가 상태에 맞는 에러(USERQUEST4094, USERQUEST4007, USERQUEST4008, USERQUEST4001 등)를 돌려준다(앱이 "이미 끝남" 안내에 쓴다).
 * - 신고([readableForUpdate]): 잠그는 것은 쓰기와 같지만 읽기 규칙을 쓴다. 볼 수 없는 퀘스트를 신고해 숨김 수를 채울 수 없게 하려는 것이다.
 */
@Component
class UserQuestLoader(
	private val quests: UserQuestRepository,
	private val members: UserQuestMemberRepository,
	private val locks: UserQuestLocks,
) {

	/** 읽기용(잠그지 않는다). today는 한국 시간 기준 오늘이고 "끝났는가"를 가르는 데 쓴다. */
	fun visible(id: Long, userId: Long, today: LocalDate): UserQuest = checkRead(quests.findById(id).orElse(null), userId, today)

	/**
	 * 쓰기용: 퀘스트 행을 먼저 잠그고(FOR UPDATE) 쓰기 규칙으로 읽는다. 잠그는 쿼리라 쓰기 트랜잭션에서만 불러야 하고, 아니면 [UserQuestLocks]가
	 * 예외를 던진다. 참여, 취소, 내보내기, 인증, 수정, 삭제는 모두 이 메서드로 시작해서(신고는 [readableForUpdate]) "잠그고 읽고 검사하고 바꾼다".
	 */
	fun visibleForUpdate(id: Long, userId: Long): UserQuest = checkWrite(locks.lockQuest(id), userId)

	/**
	 * 잠그고 읽기 규칙으로 읽는다(신고). 볼 수 없는 퀘스트(성공했거나 끝났는데 참여자가 아님 등)는 바꿀 수도 없게 해야 할 때 쓴다.
	 * [visibleForUpdate]처럼 퀘스트 행을 먼저 잠그므로 쓰기 트랜잭션에서만 부른다. today는 한국 시간 기준 오늘이다.
	 */
	fun readableForUpdate(id: Long, userId: Long, today: LocalDate): UserQuest = checkRead(locks.lockQuest(id), userId, today)

	/** 초대 코드로 찾기(대소문자 무시, 읽기 규칙). 잘못된 코드도 USERQUEST404다. */
	fun visibleByShareCode(shareCode: String, userId: Long, today: LocalDate): UserQuest =
		checkRead(quests.findByShareCode(UserQuestPolicy.normalizeShareCode(shareCode)), userId, today)

	private fun checkRead(quest: UserQuest?, userId: Long, today: LocalDate): UserQuest {
		if (quest == null || quest.deletedAt != null) throw BusinessException(UserQuestErrorCode.NOT_FOUND)
		val status = UserQuestPolicy.statusOf(quest, today, members.countByUserQuestId(quest.id!!).toInt())
		val closed = status == UserQuestStatus.SUCCEEDED || status == UserQuestStatus.ENDED || status == UserQuestStatus.CANCELLED
		if ((quest.hidden || closed) && !isMember(quest, userId)) throw BusinessException(UserQuestErrorCode.NOT_FOUND)
		return quest
	}

	private fun checkWrite(quest: UserQuest?, userId: Long): UserQuest {
		if (quest == null || quest.deletedAt != null) throw BusinessException(UserQuestErrorCode.NOT_FOUND)
		if (quest.hidden && !isMember(quest, userId)) throw BusinessException(UserQuestErrorCode.NOT_FOUND)
		return quest
	}

	private fun isMember(quest: UserQuest, userId: Long): Boolean = members.existsByUserQuestIdAndUserId(quest.id!!, userId)
}
