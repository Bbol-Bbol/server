package com.bbolbbol.server.domain.userquest.repository

import com.bbolbbol.server.domain.userquest.entity.UserQuestLock
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface UserQuestLockRepository : JpaRepository<UserQuestLock, Long> {

	/**
	 * 전역 잠금 행 하나를 잠근다(SELECT ... FOR UPDATE). 값은 읽지 않고 잠그는 것이 목적이다. 서비스는 이 메서드를 직접 부르지 말고
	 * UserQuestLocks를 쓴다(쓰기 트랜잭션인지 먼저 확인하고, 행이 없으면 예외를 던진다).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select l from UserQuestLock l where l.id = :id")
	fun lockById(@Param("id") id: Long): UserQuestLock?
}
