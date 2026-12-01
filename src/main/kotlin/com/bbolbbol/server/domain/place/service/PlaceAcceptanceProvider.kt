package com.bbolbbol.server.domain.place.service

/**
 * 사용자가 지금 진행 중인 퀘스트(오늘 수락했고 아직 인증하지 않음)의 공급원. 장소 응답의 isAccepted가 이 값이다.
 * place 도메인은 수락 기록을 직접 읽지 않고 이 인터페이스로만 받는다. 여러 장소를 한 번에 조회해 N+1을 피한다.
 * 구현은 quest 도메인의 QuestPlaceAcceptanceProvider다.
 */
interface PlaceAcceptanceProvider {

	/** placeIds 가운데 진행 중인 퀘스트(오늘 수락했고 아직 인증하지 않음)의 장소 id. */
	fun inProgressPlaceIds(userId: Long, placeIds: Collection<Long>): Set<Long>
}
