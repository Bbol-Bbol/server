package com.bbolbbol.server.domain.review.dto

import com.bbolbbol.server.domain.review.entity.PlaceReview
import com.bbolbbol.server.domain.review.entity.ReviewTag
import java.time.LocalDateTime

/** 키워드 하나(코드와 화면 문구). 목록에서는 정해진 순서(분류 순서, 분류 안 선언 순서)로 준다. */
data class ReviewTagItem(val code: String, val name: String) {
	companion object {
		fun of(tag: ReviewTag) = ReviewTagItem(tag.name, tag.label)

		fun sorted(tags: Collection<ReviewTag>): List<ReviewTagItem> = tags.sortedBy { it.ordinal }.map(::of)
	}
}

/** 내 한줄평(쓰기, 고치기 응답). content는 키워드만 고르면 null이다. */
data class MyPlaceReview(
	val reviewId: Long,
	val content: String?,
	val tags: List<ReviewTagItem>,
	val createdAt: LocalDateTime,
	val updatedAt: LocalDateTime,
) {
	companion object {
		fun of(review: PlaceReview) = MyPlaceReview(
			reviewId = review.id!!,
			content = review.content,
			tags = ReviewTagItem.sorted(review.tags),
			createdAt = review.createdAt,
			updatedAt = review.updatedAt,
		)
	}
}
