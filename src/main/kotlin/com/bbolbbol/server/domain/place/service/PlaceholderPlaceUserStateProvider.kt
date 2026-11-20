package com.bbolbbol.server.domain.place.service

import org.springframework.stereotype.Component

/**
 * 임시 구현. 도착 인증(completion) 도메인이 들어오기 전까지 장소 API가 기동되도록 기본값을 준다.
 * 모든 장소를 "방문 전, 오늘 인증 안 함, 인증 0회, 인기 아님"으로 돌려준다. 인증 기록이 하나도 없을 때
 * completion 도메인의 CompletionPlaceUserStateProvider가 돌려주는 값과 같다.
 * CompletionPlaceUserStateProvider(@Primary)를 추가하는 도착 인증 PR(이슈 #7)에서 이 파일을 지운다.
 */
@Component
class PlaceholderPlaceUserStateProvider : PlaceUserStateProvider {

	override fun statesFor(userId: Long, placeIds: Collection<Long>): Map<Long, PlaceUserState> =
		placeIds.toSet().associateWith { NOT_VISITED }

	private companion object {
		val NOT_VISITED = PlaceUserState(
			visitedBefore = false,
			completedToday = false,
			completedCount = 0L,
			myLastCompletedAt = null,
			popular = false,
		)
	}
}
