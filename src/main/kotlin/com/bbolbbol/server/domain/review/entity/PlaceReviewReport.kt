package com.bbolbbol.server.domain.review.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.LocalDateTime

/** 한줄평 신고 사유. 앱은 이 코드를 보낸다. */
enum class ReviewReportReason {
	/** 광고, 도배 */
	SPAM,

	/** 욕설, 혐오 표현 */
	ABUSE,

	/** 그 밖의 부적절한 내용(선정적인 사진 포함) */
	INAPPROPRIATE,

	/** 장소와 상관없거나 사실과 다른 내용 */
	MISLEADING,

	OTHER,
}

/** 한줄평 신고. (review_id, reporter_id)는 DB 유니크라 한 사람이 한 한줄평을 한 번만 신고한다. */
@Entity
@Table(name = "place_review_reports")
class PlaceReviewReport(
	@Column(name = "review_id", nullable = false, updatable = false)
	val reviewId: Long,

	@Column(name = "reporter_id", nullable = false, updatable = false)
	val reporterId: Long,

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@Column(name = "reason", nullable = false, updatable = false)
	val reason: ReviewReportReason,

	@Column(name = "created_at", nullable = false, updatable = false)
	val createdAt: LocalDateTime,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null
}
