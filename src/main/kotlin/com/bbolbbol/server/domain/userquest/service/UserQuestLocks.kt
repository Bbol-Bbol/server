package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.entity.UserQuestLock
import com.bbolbbol.server.domain.userquest.repository.UserQuestLockRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * 사용자 퀘스트의 잠금(SELECT ... FOR UPDATE)을 거는 곳을 한 군데로 모은 도우미다. 잠금을 거는 코드는 모두 여기를 거친다.
 *
 * - 쓰기 트랜잭션에서만 잠글 수 있다. PostgreSQL은 읽기 전용 트랜잭션이나 트랜잭션 밖의 FOR UPDATE를 거절하는데 H2는 통과시켜서, 서비스 메서드의
 *   @Transactional을 잘못 고치는 회귀를 H2로 도는 테스트가 못 잡는다. 그래서 잠그기 전에 직접 확인해 H2에서도 바로 실패하게 한다(IllegalStateException).
 * - 잠금 순서(교착 방지): 퀘스트 행 -> 보너스 행. 성공 보너스를 주는 트랜잭션은 호출하는 쪽이 이미 잠근 퀘스트 행 다음에 보너스 행을 잠그고,
 *   거꾸로 잠그는 곳은 없다. 만들기 한도 행은 퀘스트 행을 잠그지 않는 만들기(저장) 트랜잭션에서만 이 행 하나만 잡으므로 "퀘스트 -> 보너스" 순서와
 *   부딪히지 않고, 이 행을 잡은 채 퀘스트 행이나 보너스 행을 잠그는 곳도 없다.
 */
@Component
class UserQuestLocks(
	private val quests: UserQuestRepository,
	private val lockRows: UserQuestLockRepository,
) {

	/** 퀘스트 행을 잠그고 읽는다(없으면 null). 읽기 전에 먼저 잠그고, 쿼리는 한 행만 읽는 단순 조회다. */
	fun lockQuest(id: Long): UserQuest? {
		requireWriteTransaction("퀘스트 행")
		return quests.findByIdForUpdate(id)
	}

	/**
	 * 성공 보너스 잠금 행을 잠근다("한 사람당 하루 1번"을 지키는 직렬화 지점). 퀘스트 행을 먼저 잠근 트랜잭션에서만 불러야 한다(늘 퀘스트 -> 보너스).
	 * 행이 없으면 잠글 것이 없어 하루 1번 보장이 조용히 사라지므로 예외다.
	 */
	fun lockReward() = lockRow(UserQuestLock.REWARD_ID, "성공 보너스", "성공 보너스를 하루 1번으로 제한할 수 없습니다")

	/**
	 * 만들기 한도 잠금 행을 잠근다("한 사람당 하루 3개"를 지키는 직렬화 지점). 퀘스트를 저장하는 쓰기 트랜잭션이 "오늘 만든 수"를 세기 전에 잡는다.
	 * 이 행을 잡은 요청이 커밋해야 다음 요청이 방금 만든 퀘스트를 세고 들어온다(READ COMMITTED). 행이 없으면 예외다.
	 */
	fun lockCreate() = lockRow(UserQuestLock.CREATE_ID, "만들기 한도", "하루 만들기 한도를 지킬 수 없습니다")

	private fun lockRow(id: Long, name: String, consequence: String) {
		requireWriteTransaction("$name 잠금 행")
		checkNotNull(lockRows.lockById(id)) {
			"$name 잠금 행(user_quest_lock, id=$id)이 없습니다. V701 마이그레이션이 넣는 행이고, 없으면 $consequence."
		}
	}

	private fun requireWriteTransaction(what: String) {
		check(TransactionSynchronizationManager.isActualTransactionActive() && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
			"$what 잠금은 쓰기 트랜잭션 안에서만 걸 수 있습니다(트랜잭션이 없거나 읽기 전용입니다). PostgreSQL은 읽기 전용 트랜잭션의 FOR UPDATE를 거절합니다."
		}
	}
}
