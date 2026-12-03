package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.user.event.UserWithdrawnEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * 탈퇴 이벤트를 받아 그 사용자의 사용자 퀘스트를 정리한다. 이벤트는 탈퇴 DB 트랜잭션이 커밋된 뒤 발행되므로 일반 리스너(동기)로 충분하다.
 * 예외는 여기서 잡아 로그로만 남긴다(탈퇴 응답에 영향 없음). 순서는 가장 먼저(다른 도메인 리스너가 예외를 던져 뒤의 리스너가 실행되지 못하는 일을 피한다).
 * 실패해도 자동으로 다시 시도하지는 않는다. 놓친 정리는 [UserQuestWithdrawalService.cleanupWithdrawnUsers]를 수동으로 실행해 복구한다(예약 실행은 없다).
 */
@Component
class UserQuestWithdrawalListener(private val cleanup: UserQuestWithdrawalService) {

	@Order(Ordered.HIGHEST_PRECEDENCE)
	@EventListener
	fun on(event: UserWithdrawnEvent) {
		try {
			cleanup.cleanupUser(event.userId)
		} catch (e: Exception) {
			log.error("탈퇴 후 userquest 정리 실패(자동 재시도 없음, cleanupWithdrawnUsers로 수동 재정리): userId={}, {}", event.userId, e.javaClass.simpleName)
		}
	}

	private companion object {
		val log = LoggerFactory.getLogger(UserQuestWithdrawalListener::class.java)
	}
}
