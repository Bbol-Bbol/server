package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.service.UserQuestLoader
import com.bbolbbol.server.domain.userquest.service.UserQuestLocks
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

/**
 * 잠금 방어 코드: 퀘스트 행과 전역 보너스 행의 잠금(SELECT ... FOR UPDATE)은 쓰기 트랜잭션에서만 걸린다.
 * PostgreSQL은 읽기 전용 트랜잭션이나 트랜잭션 밖의 FOR UPDATE를 거절하고 H2는 통과시키므로, 서비스의 @Transactional을 잘못 고치는 회귀가
 * H2 테스트에서도 바로 드러나도록 잠그기 전에 직접 확인한다([UserQuestLocks]).
 */
class UserQuestLocksTest : UserQuestTestBase() {

	@Autowired lateinit var locks: UserQuestLocks
	@Autowired lateinit var loader: UserQuestLoader
	@Autowired lateinit var txManager: PlatformTransactionManager

	private fun writeTx() = TransactionTemplate(txManager)

	private fun readOnlyTx() = TransactionTemplate(txManager).also { it.isReadOnly = true }

	@Test
	@DisplayName("퀘스트 행 잠금은 쓰기 트랜잭션에서는 되고(없는 id는 null), 트랜잭션 밖이나 읽기 전용 트랜잭션에서는 IllegalStateException이다")
	fun lockQuestNeedsWriteTransaction() {
		val q = seedQuest()
		assertThat(writeTx().execute { locks.lockQuest(q.id!!) }?.id).isEqualTo(q.id)
		assertThat(writeTx().execute { locks.lockQuest(987654321L) }).isNull()

		assertThatThrownBy { locks.lockQuest(q.id!!) }
			.isInstanceOf(IllegalStateException::class.java).hasMessageContaining("쓰기 트랜잭션")
		assertThatThrownBy { readOnlyTx().execute { locks.lockQuest(q.id!!) } }
			.isInstanceOf(IllegalStateException::class.java).hasMessageContaining("쓰기 트랜잭션")
	}

	@Test
	@DisplayName("성공 보너스 잠금과 만들기 한도 잠금도 쓰기 트랜잭션에서만 걸리고, 트랜잭션 밖이나 읽기 전용에서는 IllegalStateException이다")
	fun lockRowsNeedWriteTransaction() {
		writeTx().executeWithoutResult { locks.lockReward() }
		writeTx().executeWithoutResult { locks.lockCreate() }
		assertThatThrownBy { locks.lockReward() }.isInstanceOf(IllegalStateException::class.java)
		assertThatThrownBy { locks.lockCreate() }.isInstanceOf(IllegalStateException::class.java)
		assertThatThrownBy { readOnlyTx().executeWithoutResult { locks.lockReward() } }.isInstanceOf(IllegalStateException::class.java)
		assertThatThrownBy { readOnlyTx().executeWithoutResult { locks.lockCreate() } }.isInstanceOf(IllegalStateException::class.java)
	}

	@Test
	@DisplayName("쓰기용 로더(visibleForUpdate)도 읽기 전용 트랜잭션이나 트랜잭션 밖에서 부르면 실패한다(서비스 메서드의 @Transactional을 읽기 전용으로 되돌린 회귀가 드러난다)")
	fun writeLoaderFailsOutsideWriteTransaction() {
		val q = seedQuest()
		assertThat(writeTx().execute { loader.visibleForUpdate(q.id!!, me) }?.id).isEqualTo(q.id)
		assertThatThrownBy { readOnlyTx().execute { loader.visibleForUpdate(q.id!!, me) } }.isInstanceOf(IllegalStateException::class.java)
		assertThatThrownBy { loader.visibleForUpdate(q.id!!, me) }.isInstanceOf(IllegalStateException::class.java)
		// 읽기용 로더는 잠그지 않으므로 어디서든 된다
		assertThat(loader.visible(q.id!!, me, today).id).isEqualTo(q.id)
		assertThat(readOnlyTx().execute { loader.visible(q.id!!, me, today) }?.id).isEqualTo(q.id)
	}

	@Test
	@DisplayName("잠금 행이 없으면 하루 1번, 하루 3개 보장이 조용히 사라지므로 넘어가지 않고 IllegalStateException이다")
	fun missingLockRowFails() {
		jdbc.update("DELETE FROM user_quest_lock")
		try {
			assertThatThrownBy { writeTx().executeWithoutResult { locks.lockReward() } }
				.isInstanceOf(IllegalStateException::class.java).hasMessageContaining("성공 보너스 잠금 행")
			assertThatThrownBy { writeTx().executeWithoutResult { locks.lockCreate() } }
				.isInstanceOf(IllegalStateException::class.java).hasMessageContaining("만들기 한도 잠금 행")
		} finally {
			jdbc.update("INSERT INTO user_quest_lock (id) VALUES (1)") // 다른 테스트가 기대하는 V701의 행을 되돌린다
			jdbc.update("INSERT INTO user_quest_lock (id) VALUES (2)")
		}
		assertThat(count("SELECT COUNT(*) FROM user_quest_lock")).isEqualTo(2)
		writeTx().executeWithoutResult { locks.lockReward() }
		writeTx().executeWithoutResult { locks.lockCreate() }
	}
}
