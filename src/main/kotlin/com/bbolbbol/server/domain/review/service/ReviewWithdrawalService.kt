package com.bbolbbol.server.domain.review.service

import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.global.infra.storage.FileStorage
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 회원 탈퇴 뒤 review 도메인 정리: 탈퇴한 사람의 한줄평을 모두 지운다(사진 파일, 키워드, 그 한줄평이 받은 신고 포함).
 * 한줄평은 포인트를 주지 않아 다른 기록이 가리키지 않으므로 행째 지운다. 탈퇴한 사람이 남의 한줄평에 남긴 신고는 그대로 둔다
 * (신고 수와 숨김이 탈퇴로 바뀌지 않게).
 *
 * 멱등이고 다시 실행해도 안전하다. 순서가 재시도 가능성을 보장한다(인증 사진 정리와 같은 원칙):
 * 1) 사진 파일을 먼저 지운다(이미 없으면 성공으로 본다). 2) 파일을 지웠거나 사진이 없는 한줄평만 행을 지운다.
 * 파일 삭제에 실패한 한줄평은 key와 함께 남아서 다음 실행([cleanupWithdrawnUsers] 또는 같은 이벤트 재전달)이 다시 시도한다.
 * 로그에는 파일 key를 남기지 않고 사용자 id, 건수, 예외 종류만 남긴다.
 *
 * 안전장치: 탈퇴한 사용자가 아니면 아무것도 하지 않는다(실수로 활성 사용자의 한줄평을 지우지 않게).
 */
@Service
class ReviewWithdrawalService(
	private val reviews: PlaceReviewRepository,
	private val fileStorage: FileStorage,
	private val userQueryService: UserQueryService,
) {

	data class Result(val skipped: Boolean = false, val deleted: Int = 0, val failed: Int = 0) {
		/** 모두 정리됐으면 true(건너뛴 것은 정리된 것이 아니다). */
		val complete: Boolean get() = !skipped && failed == 0
	}

	data class Summary(val checked: Int, val cleaned: Int, val incomplete: Int)

	fun cleanupUser(userId: Long): Result {
		if (!userQueryService.isWithdrawn(userId)) {
			log.warn("탈퇴하지 않은 사용자의 한줄평 정리 요청을 무시한다: userId={}", userId)
			return Result(skipped = true)
		}
		val refs = reviews.findRefsByUserId(userId)
		val done = ArrayList<Long>(refs.size)
		var failed = 0
		for (ref in refs) {
			val key = ref.photoKey
			if (key == null) {
				done += ref.id
				continue
			}
			try {
				fileStorage.delete(key) // 이미 없으면 그냥 지나간다
				done += ref.id
			} catch (e: Exception) {
				failed++
				log.error("탈퇴 사용자의 한줄평 사진 삭제 실패(다음 정리 때 다시 시도): userId={}, {}", userId, e.javaClass.simpleName)
			}
		}
		val deleted = if (done.isEmpty()) 0 else done.chunked(CHUNK).sumOf { reviews.deleteAllByIdIn(it) }
		log.info("탈퇴 사용자 한줄평 정리: userId={}, 삭제={}, 사진 실패={}", userId, deleted, failed)
		return Result(deleted = deleted, failed = failed)
	}

	/**
	 * 재정리(매일 WithdrawalCleanupScheduler가 부른다): 탈퇴한 사용자 중 한줄평이 남은 사용자만 골라 [cleanupUser]를 다시 실행한다.
	 * 리스너가 놓친 경우(이벤트 미발행, 커밋과 발행 사이 서버 재시작, 리스너 실패)와 파일 삭제 실패를 복구한다. 여러 번 불러도 결과가 같다.
	 */
	fun cleanupWithdrawnUsers(): Summary {
		val pending = userQueryService.withdrawnUserIds().chunked(CHUNK).flatMap { reviews.findUserIdsWithReviews(it) }
		var cleaned = 0
		var incomplete = 0
		for (userId in pending) {
			val r = try {
				cleanupUser(userId)
			} catch (e: Exception) {
				log.error("탈퇴 사용자 한줄평 정리 중 오류: userId={}, {}", userId, e.javaClass.simpleName)
				null
			}
			if (r != null && r.complete) cleaned++ else incomplete++
		}
		log.info("탈퇴 사용자 한줄평 재정리: 대상={}, 완료={}, 미완료={}", pending.size, cleaned, incomplete)
		return Summary(pending.size, cleaned, incomplete)
	}

	private companion object {
		val log = LoggerFactory.getLogger(ReviewWithdrawalService::class.java)
		const val CHUNK = 500
	}
}
