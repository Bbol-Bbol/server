package com.bbolbbol.server.domain.user.service

import com.bbolbbol.server.domain.place.service.RecommendationProfile
import com.bbolbbol.server.domain.place.service.RecommendationProfileProvider
import com.bbolbbol.server.domain.user.entity.AgeGroup
import com.bbolbbol.server.domain.user.entity.Gender
import com.bbolbbol.server.domain.user.repository.UserInterestRepository
import com.bbolbbol.server.domain.user.repository.UserRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** place 도메인의 RecommendationProfileProvider 구현(온보딩 정보). 비공개(UNDISCLOSED)와 없는 사용자는 null로 준다. */
@Component
@Transactional(readOnly = true)
internal class UserRecommendationProfileProvider(
	private val userRepository: UserRepository,
	private val interestRepository: UserInterestRepository,
) : RecommendationProfileProvider {

	override fun profileOf(userId: Long): RecommendationProfile {
		val user = userRepository.findById(userId).orElse(null)
		return RecommendationProfile(
			ageGroup = user?.ageGroup?.takeIf { it != AgeGroup.UNDISCLOSED }?.name,
			gender = user?.gender?.takeIf { it != Gender.UNDISCLOSED }?.name,
			interests = interestRepository.findByUserIdOrderBySortOrderAsc(userId).map { it.categoryCode },
		)
	}
}
