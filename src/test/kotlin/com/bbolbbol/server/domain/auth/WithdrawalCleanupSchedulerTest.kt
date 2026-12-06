package com.bbolbbol.server.domain.auth

import com.bbolbbol.server.domain.auth.service.WithdrawalCleanupScheduler
import com.bbolbbol.server.domain.completion.service.CompletionDataCleanupService
import com.bbolbbol.server.domain.quest.service.QuestService
import com.bbolbbol.server.domain.review.service.ReviewWithdrawalService
import com.bbolbbol.server.domain.user.service.UserProfileService
import com.bbolbbol.server.domain.userquest.service.UserQuestWithdrawalService
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

/**
 * 탈퇴 후 정리 재시도 스케줄러.
 * 리스너가 놓친 정리를 주기적으로 다시 돌리는 유일한 경로라서
 * "다섯 도메인을 모두 부른다"와 "하나가 실패해도 나머지는 계속한다"를 확인한다.
 */
class WithdrawalCleanupSchedulerTest {

	private val completion = mock(CompletionDataCleanupService::class.java)
	private val profile = mock(UserProfileService::class.java)
	private val quest = mock(QuestService::class.java)
	private val userQuest = mock(UserQuestWithdrawalService::class.java)
	private val review = mock(ReviewWithdrawalService::class.java)

	private val scheduler = WithdrawalCleanupScheduler(completion, profile, quest, userQuest, review)

	@Test
	@DisplayName("한 번 실행하면 다섯 도메인의 재정리를 모두 부른다")
	fun runsAllCleanups() {
		scheduler.run()

		verify(completion).cleanupWithdrawnUsers()
		verify(profile).cleanupWithdrawnUsers()
		verify(quest).cleanupWithdrawnUsers()
		verify(userQuest).cleanupWithdrawnUsers()
		verify(review).cleanupWithdrawnUsers()
	}

	@Test
	@DisplayName("앞의 정리가 예외를 던져도 뒤의 정리는 계속 실행하고, 예외를 밖으로 던지지 않는다")
	fun continuesAfterFailure() {
		`when`(completion.cleanupWithdrawnUsers()).thenThrow(IllegalStateException("storage down"))
		`when`(quest.cleanupWithdrawnUsers()).thenThrow(RuntimeException("db down"))

		assertThatCode { scheduler.run() }.doesNotThrowAnyException()

		verify(profile).cleanupWithdrawnUsers()
		verify(quest).cleanupWithdrawnUsers()
		verify(userQuest).cleanupWithdrawnUsers()
		verify(review).cleanupWithdrawnUsers()
	}
}
