package com.bbolbbol.server.domain.user.service

import com.bbolbbol.server.domain.user.event.UserWithdrawnEvent
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component

/**
 * 탈퇴 이벤트를 받아 그 사용자의 프로필 사진(파일과 key)을 지운다. 이벤트는 탈퇴 DB 트랜잭션이 커밋된 뒤 트랜잭션 밖에서 발행되므로
 * 일반 리스너(동기)로 충분하다. 예외는 여기서 잡아 로그로만 남긴다(탈퇴 응답에 영향 없음). 못 한 정리는 key가 DB에 남아 있어서
 * [UserProfileService.cleanupWithdrawnUsers]를 매일 부르는 WithdrawalCleanupScheduler가 이어서 한다.
 * 순서는 가장 먼저(다른 도메인 리스너가 예외를 던져 뒤의 리스너가 실행되지 못하는 일을 피한다).
 *
 * 프로필 색은 파일이 없어서 탈퇴 트랜잭션(UserWithdrawalService)이 바로 지운다. 사진은 파일을 지운 뒤에만 key를 떼야 해서
 * 탈퇴 트랜잭션에 넣지 않고 여기서 한다(파일 삭제가 실패해도 탈퇴는 끝나야 하고, key가 남아야 다시 시도할 수 있다).
 */
@Component
class UserProfileWithdrawalListener(private val userProfileService: UserProfileService) {

	@Order(Ordered.HIGHEST_PRECEDENCE)
	@EventListener
	fun on(event: UserWithdrawnEvent) {
		try {
			userProfileService.cleanupWithdrawn(event.userId)
		} catch (e: Exception) {
			log.error("탈퇴 후 프로필 사진 정리 실패(예약 재정리가 다시 시도): userId={}, {}", event.userId, UserProfileService.describe(e))
		}
	}

	private companion object {
		val log = LoggerFactory.getLogger(UserProfileWithdrawalListener::class.java)
	}
}
