package com.bbolbbol.server.domain.quest.service

import com.bbolbbol.server.domain.place.service.PlaceAcceptanceProvider
import org.springframework.stereotype.Component

/**
 * place 도메인의 PlaceAcceptanceProvider 구현(quest 도메인의 수락 기록 기반).
 * "진행 중"의 판단은 [QuestService]에 있고 여기서는 넘겨주기만 한다.
 */
@Component
class QuestPlaceAcceptanceProvider(private val questService: QuestService) : PlaceAcceptanceProvider {

	override fun inProgressPlaceIds(userId: Long, placeIds: Collection<Long>): Set<Long> =
		questService.inProgressPlaceIds(userId, placeIds)
}
