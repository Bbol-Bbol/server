package com.bbolbbol.server.domain.completion.service

import com.bbolbbol.server.domain.completion.repository.CompletionRepository
import com.bbolbbol.server.domain.place.service.PlacePopularityProvider
import com.bbolbbol.server.domain.user.entity.AgeGroup
import com.bbolbbol.server.domain.user.entity.Gender
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/** place 도메인의 PlacePopularityProvider 구현(인증 기록 + 인증한 사용자의 온보딩 정보). */
@Component
@Transactional(readOnly = true)
class CompletionPlacePopularityProvider(private val completions: CompletionRepository) : PlacePopularityProvider {

	override fun popularPlaces(ageGroup: String?, gender: String?, since: LocalDateTime, minUsers: Int): Map<Long, Long> =
		completions.countUsersByPlaceInGroup(
			since = since,
			anyAge = ageGroup == null,
			// 거르지 않을 때도 null 대신 아무 값이나 넘긴다(PostgreSQL이 null 파라미터의 타입을 못 정하는 문제 회피)
			ageGroup = ageGroup?.let { AgeGroup.valueOf(it) } ?: AgeGroup.UNDISCLOSED,
			anyGender = gender == null,
			gender = gender?.let { Gender.valueOf(it) } ?: Gender.UNDISCLOSED,
			minUsers = minUsers.toLong(),
		).associate { it.placeId to it.users }
}
