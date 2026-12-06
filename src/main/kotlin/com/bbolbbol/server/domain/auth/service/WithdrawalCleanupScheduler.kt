package com.bbolbbol.server.domain.auth.service

import com.bbolbbol.server.domain.completion.service.CompletionDataCleanupService
import com.bbolbbol.server.domain.quest.service.QuestService
import com.bbolbbol.server.domain.review.service.ReviewWithdrawalService
import com.bbolbbol.server.domain.user.service.UserProfileService
import com.bbolbbol.server.domain.userquest.service.UserQuestWithdrawalService
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 탈퇴 후 정리 재시도.
 * 탈퇴 이벤트 리스너([WithdrawalService]가 발행)가 실패했거나,
 * DB 커밋과 이벤트 발행 사이에 서버가 죽어 놓친 개인정보 정리(사진 파일, 제출 좌표, 프로필 사진, 퀘스트 기록, 한줄평)를 주기적으로 다시 실행한다.
 *
 * - 각 도메인의 cleanupWithdrawnUsers는 멱등이라 여러 번, 여러 인스턴스에서 돌아도 결과가 같다.
 * - 한 도메인의 실패가 다른 도메인의 정리를 막지 않도록 하나씩 잡아서 로그만 남긴다.
 * - 로그에는 개인정보(좌표, 파일 key)가 들어갈 수 있는 예외 메시지를 남기지 않고 도메인 이름과 예외 종류만 남긴다.
 * - bbolbbol.withdrawal-cleanup.enabled=false면 빈이 만들어지지 않는다(테스트 프로파일은 꺼 둔다).
 */
@Component
@ConditionalOnProperty(name = ["bbolbbol.withdrawal-cleanup.enabled"], havingValue = "true", matchIfMissing = true)
class WithdrawalCleanupScheduler(
	completion: CompletionDataCleanupService,
	profile: UserProfileService,
	quest: QuestService,
	userQuest: UserQuestWithdrawalService,
	review: ReviewWithdrawalService,
) {

	private val jobs: List<Pair<String, () -> Any>> = listOf(
		"completion" to { completion.cleanupWithdrawnUsers() },
		"profile" to { profile.cleanupWithdrawnUsers() },
		"quest" to { quest.cleanupWithdrawnUsers() },
		"userquest" to { userQuest.cleanupWithdrawnUsers() },
		"review" to { review.cleanupWithdrawnUsers() },
	)

	@Scheduled(cron = "\${bbolbbol.withdrawal-cleanup.cron:0 30 4 * * *}", zone = "Asia/Seoul")
	fun run() {
		for ((name, job) in jobs) {
			try {
				val result = job()
				log.info("탈퇴 후 정리 재시도 완료: domain={}, result={}", name, result)
			} catch (e: Exception) {
				log.error("탈퇴 후 정리 재시도 실패(다음 실행에서 다시 시도): domain={}, {}", name, e.javaClass.simpleName)
			}
		}
	}

	private companion object {
		val log = LoggerFactory.getLogger(WithdrawalCleanupScheduler::class.java)
	}
}
