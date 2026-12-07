package com.bbolbbol.server.domain.review.service

import com.bbolbbol.server.domain.place.service.PlaceKeywordCount
import com.bbolbbol.server.domain.place.service.PlaceKeywordProvider
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.review.repository.ReviewTagCount
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** place 도메인의 PlaceKeywordProvider 구현(한줄평 키워드 집계, 숨긴 한줄평 제외). */
@Component
@Transactional(readOnly = true)
class ReviewPlaceKeywordProvider(private val reviews: PlaceReviewRepository) : PlaceKeywordProvider {

	override fun topKeywords(placeId: Long, limit: Int): List<PlaceKeywordCount> =
		reviews.countTagsByPlaceId(placeId)
			// 코드가 문자열로 저장돼 DB 정렬은 키워드 순서와 달라서 여기서 정렬한다(한줄평 목록의 tagCounts와 같은 순서)
			.sortedWith(compareByDescending<ReviewTagCount> { it.count }.thenBy { it.tag.ordinal })
			.take(limit)
			.map { PlaceKeywordCount(it.tag.name, it.tag.label, it.count) }
}
