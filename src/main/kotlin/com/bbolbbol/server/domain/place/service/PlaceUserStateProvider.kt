package com.bbolbbol.server.domain.place.service

import java.time.LocalDateTime

/**
 * 사용자별 방문/인증 상태와 인증 집계 기반 값(POPULAR, completedCount)의 공급원.
 * 여러 장소를 한 번에 조회해 N+1을 피한다. 구현은 completion 도메인의 CompletionPlaceUserStateProvider다.
 */
interface PlaceUserStateProvider {

	fun statesFor(userId: Long, placeIds: Collection<Long>): Map<Long, PlaceUserState>

	/** 오늘(한국 시간) 이 장소에서 한 내 인증. 없으면 null. 장소 상세에서만 쓴다(장소 하나라 N+1 걱정이 없다). */
	fun todayCompletion(userId: Long, placeId: Long): PlaceTodayCompletion?
}

/**
 * 오늘 이 장소에서 한 인증. 인증한 뒤 장소 상세를 다시 열어도 앱이 사진 올리기와 인증 카드에 쓸 completionId를 알 수 있다.
 * photoDeadline은 사진 보너스 마감(첫 방문 인증 + 1시간)이고 재방문이면 null이다(재방문은 마감도 보너스도 없다).
 */
data class PlaceTodayCompletion(
	val completionId: Long,
	val completedAt: LocalDateTime,
	val photoUploaded: Boolean,
	val photoDeadline: LocalDateTime?,
)
