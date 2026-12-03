package com.bbolbbol.server.domain.place.service

import java.time.LocalDateTime

/**
 * 추천에 쓰는 사용자 정보. 연령대·성별은 enum 이름(`TWENTIES`, `MALE`)이고, 모르거나 비공개(UNDISCLOSED)면 null이다.
 * interests는 온보딩에서 고른 카테고리 코드(고른 순서).
 */
data class RecommendationProfile(
	val ageGroup: String?,
	val gender: String?,
	val interests: List<String>,
)

/** 추천용 사용자 정보 공급원. 구현은 user 도메인의 UserRecommendationProfileProvider다. */
interface RecommendationProfileProvider {

	fun profileOf(userId: Long): RecommendationProfile
}

/**
 * 그룹별 인기 장소 공급원. 구현은 completion 도메인의 CompletionPlacePopularityProvider다.
 * ageGroup, gender가 null이면 그 조건으로 거르지 않는다.
 */
interface PlacePopularityProvider {

	/** since 이후 인증한 서로 다른 사용자 수가 minUsers 이상인 장소: placeId -> 사용자 수 */
	fun popularPlaces(ageGroup: String?, gender: String?, since: LocalDateTime, minUsers: Int): Map<Long, Long>
}
