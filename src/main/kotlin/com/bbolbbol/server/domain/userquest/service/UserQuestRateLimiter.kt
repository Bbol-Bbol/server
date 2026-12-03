package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.domain.userquest.repository.UserQuestRateLimitStore
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * NOT IN SPEC: 사용자 퀘스트의 카카오 호출 제한(USERQUEST4291, HTTP 429). 장소 검색과 만들기의 카카오 장소 확인은 요청마다 카카오를 한 번 부르고,
 * 카카오 키의 쿼터는 장소 수집 스크립트와 같이 쓴다. 한 사용자가 반복해서 쿼터를 다 쓰면 모두에게 KAKAO502가 나므로 사용자별 1분 창으로 막는다.
 * - 장소 검색(GET /user-quests/place-candidates): 분당 bbolbbol.user-quest.place-search-per-minute(기본 30)회
 * - 만들기에서 카카오로 장소 확인(kakaoPlaceId로 만들기): 분당 bbolbbol.user-quest.place-verify-per-minute(기본 10)회.
 *   뽈뽈 장소(placeId)로 만드는 것처럼 카카오를 부르지 않는 길은 세지 않는다.
 * 카카오를 부르기 "전에" 1회를 원자적으로 센다(확인 후 기록 방식은 동시 요청이 모두 통과한다). 넘은 요청도 세므로 창이 끝날 때까지 계속 막힌다.
 */
@Component
class UserQuestRateLimiter(
	private val store: UserQuestRateLimitStore,
	@Value("\${bbolbbol.user-quest.place-search-per-minute:30}") private val placeSearchPerMinute: Int,
	@Value("\${bbolbbol.user-quest.place-verify-per-minute:10}") private val placeVerifyPerMinute: Int,
) {

	/** 장소 검색 1회를 센다. 한도를 넘으면 USERQUEST4291. */
	fun reservePlaceSearch(userId: Long) = reserve("place-search:$userId", placeSearchPerMinute)

	/** 만들기의 카카오 장소 확인 1회를 센다. 한도를 넘으면 USERQUEST4291. */
	fun reservePlaceVerify(userId: Long) = reserve("place-verify:$userId", placeVerifyPerMinute)

	private fun reserve(key: String, limit: Int) {
		if (store.increment(key, WINDOW) > limit) throw BusinessException(UserQuestErrorCode.TOO_MANY_REQUESTS)
	}

	companion object {
		val WINDOW: Duration = Duration.ofMinutes(1)
	}
}
