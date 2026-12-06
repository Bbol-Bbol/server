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

/**
 * 내 한줄평(쓰기, 고치기, 사진 올리기 응답). content는 키워드만 고르면 null이고, photoUrl은 사진이 없으면 null이다.
 * hidden은 신고가 쌓여 다른 사람에게 숨겨졌으면 true다(쓴 사람에게만 알린다).
 */
data class MyPlaceReview(
	val reviewId: Long,
	val content: String?,
	val tags: List<ReviewTagItem>,
	val photoUrl: String?,
	val hidden: Boolean,
	val createdAt: LocalDateTime,
	val updatedAt: LocalDateTime,
) {
	companion object {
		/** photoUrl은 저장 key를 주소로 바꾼 값이다(주소 형식은 저장소가 정하므로 호출하는 쪽이 만들어 넘긴다). */
		fun of(review: PlaceReview, photoUrl: String?) = MyPlaceReview(
			reviewId = review.id!!,
			content = review.content,
			tags = ReviewTagItem.sorted(review.tags),
			photoUrl = photoUrl,
			hidden = review.hidden,
			createdAt = review.createdAt,
			updatedAt = review.updatedAt,
		)
	}
}

/** 장소별 한줄평 목록의 한 줄. 쓴 사람의 공개 프로필(닉네임, 색, 사진)을 함께 준다. 색과 사진은 고르지 않았으면 null이다. */
data class PlaceReviewItem(
	val reviewId: Long,
	val nickname: String,
	val profileColor: String?,
	val profileImageUrl: String?,
	val content: String?,
	val tags: List<ReviewTagItem>,
	/** 한줄평 사진 주소(`/files/reviews/....jpg`). 사진이 없으면 null이다. */
	val photoUrl: String?,
	val createdAt: LocalDateTime,
	val updatedAt: LocalDateTime,
	/** 보는 사람이 쓴 한줄평이면 true(앱이 수정, 삭제 버튼을 보인다). */
	val isMine: Boolean,
)

/** 장소에서 이 키워드를 고른 한줄평 수. group은 큰 분류 코드(MOOD 등)다. */
data class ReviewTagCountItem(val code: String, val name: String, val group: String, val count: Long)

/**
 * 장소별 한줄평 목록(최신순 커서). totalCount와 tagCounts는 쪽과 상관없이 그 장소 전체 기준이다. 숨긴 한줄평은 items, totalCount, tagCounts에서 빠진다.
 * myReview는 보는 사람이 쓴 한줄평(없으면 null)이고, canWrite는 그 장소에 인증한 적이 있고 아직 안 썼을 때만 true다.
 */
data class PlaceReviewPage(
	val canWrite: Boolean,
	val myReview: MyPlaceReview?,
	val totalCount: Long,
	val tagCounts: List<ReviewTagCountItem>,
	val items: List<PlaceReviewItem>,
	val nextCursor: Long?,
	val hasNext: Boolean,
)
