package com.bbolbbol.server.domain.quest.service

import com.bbolbbol.server.domain.user.event.UserWithdrawnEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * 탈퇴 이벤트를 받아 그 사용자의 퀘스트 수락 기록을 지운다. 이벤트는 탈퇴 DB 트랜잭션이 커밋된 뒤 발행되므로
 * 일반 리스너(동기)로 충분하다. 예외는 여기서 잡아 로그로만 남긴다(탈퇴 응답에 영향 없음).
 * 순서는 가장 먼저(다른 도메인 리스너가 예외를 던져 뒤의 리스너가 실행되지 못하는 일을 피한다).
 * 놓친 정리는 [QuestService.cleanupWithdrawnUsers]를 매일 부르는 WithdrawalCleanupScheduler가 복구한다.
 * 수락 기록은 본인에게만 보이는 값이라, 남더라도 탈퇴한 뒤에는 어떤 API에도 나오지 않는다.
 */
@Component
class QuestWithdrawalListener(private val questService: QuestService) {

	@Order(Ordered.HIGHEST_PRECEDENCE)
	@EventListener
	fun on(event: UserWithdrawnEvent) {
		try {
			val deleted = questService.deleteAllByUser(event.userId)
			log.info("탈퇴 사용자 퀘스트 수락 기록 정리: userId={}, 삭제={}", event.userId, deleted)
		} catch (e: Exception) {
			log.error("탈퇴 후 quest 정리 실패(예약 재정리가 다시 시도): userId={}, {}", event.userId, e.javaClass.simpleName)
		}
	}

	private companion object {
		val log = LoggerFactory.getLogger(QuestWithdrawalListener::class.java)
	}
}
