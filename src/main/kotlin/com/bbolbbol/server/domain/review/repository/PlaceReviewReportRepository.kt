package com.bbolbbol.server.domain.review.repository

import com.bbolbbol.server.domain.review.entity.PlaceReviewReport
import org.springframework.data.jpa.repository.JpaRepository

interface PlaceReviewReportRepository : JpaRepository<PlaceReviewReport, Long> {

	fun existsByReviewIdAndReporterId(reviewId: Long, reporterId: Long): Boolean

	/** 이 한줄평에 쌓인 신고 수. */
	fun countByReviewId(reviewId: Long): Long
}
