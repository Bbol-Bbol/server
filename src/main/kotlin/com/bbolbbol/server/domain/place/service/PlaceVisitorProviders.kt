package com.bbolbbol.server.domain.place.service

/**
 * 장소를 인증한 활성 사용자 수를 연령대·성별 조합별로 센 한 줄. 연령대·성별은 enum 이름(`TWENTIES`, `MALE`)이고 없으면 null이다.
 * 한 사람은 한 조합에만 들어가므로 모든 줄의 users를 더하면 서로 다른 방문자 수다.
 */
data class VisitorGroupCount(
	val ageGroup: String?,
	val gender: String?,
	val users: Long,
)

/** 장소 방문자 정보 공급원. 구현은 completion 도메인의 CompletionPlaceVisitorProvider다. */
interface PlaceVisitorProvider {

	/** 이 장소를 한 번이라도 인증한 활성 사용자를 연령대·성별 조합별로 센다. */
	fun visitorGroups(placeId: Long): List<VisitorGroupCount>

	/** 이 장소를 인증한 활성 사용자의 온보딩 관심 카테고리: 카테고리 코드 -> 그 카테고리를 고른 방문자 수 */
	fun visitorInterests(placeId: Long): Map<String, Long>
}

/** 장소 한줄평에서 고른 키워드 하나와 그 키워드를 고른 한줄평 수. */
data class PlaceKeywordCount(
	val code: String,
	val name: String,
	val count: Long,
)

/** 장소 한줄평 키워드 공급원. 구현은 review 도메인의 ReviewPlaceKeywordProvider다. */
interface PlaceKeywordProvider {

	/** 많이 고른 키워드(숨긴 한줄평 제외) 최대 limit개. 많은 순이고 같으면 키워드 선언 순서다. */
	fun topKeywords(placeId: Long, limit: Int): List<PlaceKeywordCount>
}
