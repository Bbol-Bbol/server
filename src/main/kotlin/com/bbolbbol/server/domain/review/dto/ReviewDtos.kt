package com.bbolbbol.server.domain.review.dto

import com.bbolbbol.server.domain.review.entity.PlaceReview
import com.bbolbbol.server.domain.review.entity.ReviewTag
import com.bbolbbol.server.domain.review.entity.ReviewTagGroup
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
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
 * shareProfile은 이 한줄평에 내 정보(연령대, 성별, 관심 카테고리)를 함께 보이기로 했으면 true다(쓰기, 고치기 요청의 값).
 */
data class MyPlaceReview(
	val reviewId: Long,
	val content: String?,
	val tags: List<ReviewTagItem>,
	val photoUrl: String?,
	val hidden: Boolean,
	val shareProfile: Boolean,
	/** 이 한줄평이 묶인 방문(도착 인증) 시각. */
	val visitedAt: LocalDateTime,
	val createdAt: LocalDateTime,
	val updatedAt: LocalDateTime,
) {
	companion object {
		/** photoUrl은 저장 key를 주소로 바꾼 값이다(주소 형식은 저장소가 정하므로 호출하는 쪽이 만들어 넘긴다). */
		fun of(review: PlaceReview, photoUrl: String?, visitedAt: LocalDateTime) = MyPlaceReview(
			reviewId = review.id!!,
			content = review.content,
			tags = ReviewTagItem.sorted(review.tags),
			photoUrl = photoUrl,
			hidden = review.hidden,
			shareProfile = review.shareProfile,
			visitedAt = visitedAt,
			createdAt = review.createdAt,
			updatedAt = review.updatedAt,
		)
	}
}

/**
 * 한줄평에 함께 보이는 쓴 사람 정보. 값은 회원 도메인 코드 그대로다(ageGroup `TWENTIES`, gender `MALE`, interests는 장소 카테고리 코드, 온보딩에서 고른 순서).
 * 화면 문구("20대 · 남성 · 카페")는 앱이 만든다. 쓸 때의 값이 아니라 **읽을 때의 회원 정보**다(온보딩을 고치면 바뀐 값이 보인다).
 * ageGroup, gender는 쓴 사람이 비공개를 골랐거나 아직 입력하지 않았으면 그 칸만 null이다.
 */
data class ReviewWriter(val ageGroup: String?, val gender: String?, val interests: List<String>) {
	companion object {
		/** 보일 것이 하나도 없으면(연령대, 성별이 없고 관심 카테고리도 없음) null이다. */
		fun ofOrNull(ageGroup: String?, gender: String?, interests: List<String>): ReviewWriter? =
			if (ageGroup == null && gender == null && interests.isEmpty()) null else ReviewWriter(ageGroup, gender, interests)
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
	/** 이 한줄평이 묶인 방문(도착 인증) 시각. */
	val visitedAt: LocalDateTime,
	val createdAt: LocalDateTime,
	val updatedAt: LocalDateTime,
	/** 보는 사람이 쓴 한줄평이면 true(앱이 수정, 삭제 버튼을 보이고 신고 버튼을 숨긴다). */
	val isMine: Boolean,
	/** 신고가 쌓여 다른 사람에게 숨겨졌으면 true. 숨긴 한줄평은 쓴 사람의 목록에만 나오므로 true는 isMine일 때만 온다. */
	val hidden: Boolean,
	/** 쓴 사람이 이 한줄평에 자기 정보를 함께 보이기로 했으면 true(한줄평마다 고른다, 기본 false). */
	val shareProfile: Boolean,
	/**
	 * 쓴 사람 정보. shareProfile이 true이고 쓴 사람이 탈퇴하지 않았을 때만 있고, 보일 것이 하나도 없으면 null이다.
	 * 내 한줄평도 같은 규칙이다(남에게 보이는 대로 보여 준다).
	 */
	val writer: ReviewWriter?,
	/** writer.interests 중 보는 사람의 관심 카테고리와 겹치는 코드(쓴 사람의 온보딩 순서). writer가 null이거나 내 한줄평이면 빈 배열이다. */
	val matchedInterests: List<String>,
)

/** 한줄평을 아직 안 쓴 내 방문 하나. 앱은 completionId로 POST /completions/{completionId}/review를 부른다. */
data class WritableVisit(val completionId: Long, val visitedAt: LocalDateTime)

/** 장소에서 이 키워드를 고른 한줄평 수. group은 큰 분류 코드(MOOD 등)다. */
data class ReviewTagCountItem(val code: String, val name: String, val group: String, val count: Long)

/**
 * 장소별 한줄평 목록(최신순 커서). totalCount와 tagCounts는 쪽과 상관없이 그 장소 전체 기준이고 숨긴 한줄평은 세지 않는다.
 * 숨긴 한줄평은 쓴 사람의 items에만 hidden = true로 나온다. 내 한줄평도 items에 있다(isMine).
 * writableVisits는 한줄평을 안 쓴 내 방문(최신순)이고, canWrite는 그것이 하나라도 있으면 true다(방문 하나에 한줄평 하나).
 * similarItems는 "나와 취향이 비슷한 사람"의 한줄평이다(최대 3개, 첫 쪽에서만 채우고 그 밖에는 빈 배열).
 * 쓴 사람 정보를 공개한 남의 한줄평 중 관심 카테고리가 나와 하나 이상 겹치는 것을 쓴 사람마다 최신 하나씩 골라 비슷한 순으로 준다.
 * items와 겹칠 수 있고(같은 reviewId가 양쪽에 나온다), totalCount, tagCounts, 커서에는 영향을 주지 않는다.
 */
data class PlaceReviewPage(
	val canWrite: Boolean,
	val writableVisits: List<WritableVisit>,
	val totalCount: Long,
	val tagCounts: List<ReviewTagCountItem>,
	val items: List<PlaceReviewItem>,
	val similarItems: List<PlaceReviewItem>,
	val nextCursor: Long?,
	val hasNext: Boolean,
)

/**
 * 한줄평 쓰기, 고치기 요청. content와 tags는 둘 다 선택이지만 하나는 있어야 한다(content는 앞뒤 공백을 지우고 100자까지, tags는 키워드 코드 최대 3개).
 * 규칙 검사는 서비스가 한다(어긋나면 COMMON400의 data.errors에 content나 tags 칸이 담긴다). 고치기는 보낸 값으로 통째로 바꾼다(뺀 칸은 비운다).
 * shareProfile은 이 한줄평에 내 정보(연령대, 성별, 관심 카테고리)를 함께 보일지다. 빼거나 null이면 false(공개 안 함)이고, 고치기에서도 빼면 false로 돌아간다.
 */
data class PlaceReviewRequest(
	val content: String? = null,
	val tags: List<String>? = null,
	val shareProfile: Boolean? = null,
)

/**
 * 한줄평 신고 요청. reason은 SPAM(광고, 도배), ABUSE(욕설, 혐오), INAPPROPRIATE(부적절한 내용, 사진 포함), MISLEADING(장소와 상관없거나 사실과 다름),
 * OTHER 중 하나다. 잘못된 값이 data.errors에 필드명이 담긴 COMMON400이 되도록 enum 대신 문자열과 @Pattern으로 받는다(사용자 퀘스트 신고와 같은 방식).
 */
data class ReviewReportRequest(
	@field:NotNull(message = "reason은 필수입니다.")
	@field:Pattern(regexp = "SPAM|ABUSE|INAPPROPRIATE|MISLEADING|OTHER", message = "신고 사유 값이 올바르지 않습니다.")
	val reason: String?,
)

/** 키워드 큰 분류 하나와 그 안의 키워드(정해진 순서). */
data class ReviewTagGroupItem(val group: String, val groupName: String, val tags: List<ReviewTagItem>)

/** 키워드 목록(GET /review-tags). 고를 수 있는 키워드 수와 글자 수 한도를 함께 준다(앱이 숫자를 박아 두지 않게). */
data class ReviewTagListResponse(val maxTags: Int, val maxContentLength: Int, val groups: List<ReviewTagGroupItem>) {
	companion object {
		fun of(maxContentLength: Int) = ReviewTagListResponse(
			maxTags = ReviewTag.MAX_PER_REVIEW,
			maxContentLength = maxContentLength,
			groups = ReviewTagGroup.entries.map { group ->
				ReviewTagGroupItem(group.name, group.label, ReviewTag.entries.filter { it.group == group }.map(ReviewTagItem::of))
			},
		)
	}
}
