package com.bbolbbol.server.domain.completion.service

import com.bbolbbol.server.domain.completion.repository.CompletionRepository
import com.bbolbbol.server.domain.place.service.PlaceVisitorProvider
import com.bbolbbol.server.domain.place.service.VisitorGroupCount
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** place 도메인의 PlaceVisitorProvider 구현(인증 기록 + 인증한 사용자의 온보딩 정보). */
@Component
@Transactional(readOnly = true)
class CompletionPlaceVisitorProvider(private val completions: CompletionRepository) : PlaceVisitorProvider {

	override fun visitorGroups(placeId: Long): List<VisitorGroupCount> =
		completions.countVisitorGroups(placeId).map { VisitorGroupCount(it.ageGroup?.name, it.gender?.name, it.users) }

	override fun visitorInterests(placeId: Long): Map<String, Long> =
		completions.countVisitorInterests(placeId).associate { it.categoryCode to it.users }
}
