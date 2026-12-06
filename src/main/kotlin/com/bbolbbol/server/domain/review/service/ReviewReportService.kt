package com.bbolbbol.server.domain.review.service

import com.bbolbbol.server.domain.review.entity.PlaceReviewReport
import com.bbolbbol.server.domain.review.entity.ReviewReportReason
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.review.repository.PlaceReviewReportRepository
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 한줄평 신고. 쓴 사람이 아닌 사용자가 한줄평마다 한 번씩 신고할 수 있고, [com.bbolbbol.server.domain.review.entity.PlaceReview.REPORT_HIDE_COUNT]명이 신고하면 숨긴다.
 * 쓰기 트랜잭션에서 한줄평 행을 먼저 잠그고 검사하므로 동시에 신고가 몰려도 신고 수와 숨김이 맞는다.
 * 검사 순서: 없거나 숨긴 한줄평 REVIEW4041 -> 내 한줄평 REVIEW4002 -> 이미 신고 REVIEW4091.
 * 신고 수는 신고 기록을 세어서 정한다(저장한 값이 어긋나도 스스로 바로잡힌다).
 */
@Service
@Transactional(readOnly = true)
class ReviewReportService(
	private val reviews: PlaceReviewRepository,
	private val reports: PlaceReviewReportRepository,
	private val clock: Clock,
) {

	@Transactional
	fun report(userId: Long, reviewId: Long, reason: ReviewReportReason) {
		val review = reviews.findByIdForUpdate(reviewId)
		if (review == null || review.hidden) throw BusinessException(ReviewErrorCode.REVIEW_NOT_FOUND)
		if (review.userId == userId) throw BusinessException(ReviewErrorCode.SELF_REPORT)
		if (reports.existsByReviewIdAndReporterId(reviewId, userId)) throw BusinessException(ReviewErrorCode.ALREADY_REPORTED)
		val now: LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
		reports.saveAndFlush(PlaceReviewReport(reviewId, userId, reason, now))
		review.applyReportCount(reports.countByReviewId(reviewId).toInt())
	}
}
