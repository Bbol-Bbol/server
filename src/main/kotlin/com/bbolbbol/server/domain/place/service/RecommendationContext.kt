package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.dto.Badge
import com.bbolbbol.server.domain.place.dto.BadgeType
import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime

/**
 * 한 사용자 기준으로 계산한 추천 근거. 요청마다 한 번 만들어서 추천 구역과 배지에 같이 쓴다.
 * 인기 맵은 placeId -> 최근 [RecommendationContextFactory.POPULAR_WINDOW_DAYS]일 동안 인증한 서로 다른 사용자 수.
 * 해당 그룹을 모르면(연령대나 성별이 null) 빈 맵이다.
 */
class RecommendationContext(
	val profile: RecommendationProfile,
	val ageGenderPopular: Map<Long, Long>,
	val agePopular: Map<Long, Long>,
	val genderPopular: Map<Long, Long>,
) {
	val ageLabel: String? = profile.ageGroup?.let { AGE_LABELS[it] }
	val genderLabel: String? = profile.gender?.let { GENDER_LABELS[it] }

	/**
	 * 장소가 해당하는 추천 근거 전부. 순서: 기간 한정(행사 종료일) → 연령대+성별 인기 → 연령대 인기 → 성별 인기 → 관심 카테고리 → 뽈뽈 추천.
	 * 종료일이 있는 장소에는 "12/25까지" 배지를 맨 앞에 단다(앱의 홈 카드는 첫 배지만 그린다).
	 */
	fun badgesOf(place: Place): List<Badge> {
		val id = place.id!!
		return buildList {
			place.availableUntil?.let { add(Badge(BadgeType.EVENT, "${it.monthValue}/${it.dayOfMonth}까지")) }
			if (id in ageGenderPopular) add(Badge(BadgeType.AGE_GENDER_POPULAR, "$ageLabel $genderLabel 인기"))
			if (id in agePopular) add(Badge(BadgeType.AGE_POPULAR, "$ageLabel 인기"))
			if (id in genderPopular) add(Badge(BadgeType.GENDER_POPULAR, "$genderLabel 인기"))
			if (place.category.code in profile.interests) add(Badge(BadgeType.INTEREST, place.category.name))
			if (place.hotType == HotType.CURATED) add(Badge(BadgeType.CURATED, "뽈뽈 추천"))
		}
	}

	companion object {
		val AGE_LABELS = mapOf(
			"TEENS" to "10대", "TWENTIES" to "20대", "THIRTIES" to "30대", "FORTIES" to "40대", "FIFTIES_PLUS" to "50대 이상",
		)
		val GENDER_LABELS = mapOf("MALE" to "남성", "FEMALE" to "여성")
	}
}

@Component
class RecommendationContextFactory(
	private val profileProvider: RecommendationProfileProvider,
	private val popularityProvider: PlacePopularityProvider,
	private val clock: Clock,
) {

	/** 인기 집계 쿼리는 아는 그룹만, 최대 3번 */
	fun create(userId: Long): RecommendationContext {
		val raw = profileProvider.profileOf(userId)
		// 라벨을 모르는 값(UNDISCLOSED 등)은 모르는 것으로 본다
		val profile = raw.copy(
			ageGroup = raw.ageGroup?.takeIf { it in RecommendationContext.AGE_LABELS },
			gender = raw.gender?.takeIf { it in RecommendationContext.GENDER_LABELS },
		)
		val since = LocalDateTime.now(clock).minusDays(POPULAR_WINDOW_DAYS)
		fun popular(age: String?, gender: String?) = popularityProvider.popularPlaces(age, gender, since, MIN_POPULAR_USERS)
		val age = profile.ageGroup
		val gender = profile.gender
		return RecommendationContext(
			profile = profile,
			ageGenderPopular = if (age != null && gender != null) popular(age, gender) else emptyMap(),
			agePopular = if (age != null) popular(age, null) else emptyMap(),
			genderPopular = if (gender != null) popular(null, gender) else emptyMap(),
		)
	}

	companion object {
		/** 인기 집계 기간(일). 장소 수와 사용자 수가 적은 초기라 7일이 아니라 30일로 넉넉히 본다. */
		const val POPULAR_WINDOW_DAYS = 30L

		/** 이만큼 서로 다른 사용자가 인증해야 인기로 친다. 표본이 적어 순위가 흔들리거나 개인이 드러나는 것을 막는다. */
		const val MIN_POPULAR_USERS = 3
	}
}
