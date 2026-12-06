package com.bbolbbol.server.domain.place.dto

import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.entity.PlaceCategory
import com.bbolbbol.server.domain.place.service.PlaceTodayCompletion
import com.bbolbbol.server.domain.place.service.PlaceUserState
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDateTime

/*
 * 응답 DTO 모음(명세 필드명 그대로).
 * isHot, isCompleted, isAccepted는 @get:JsonProperty로 키를 명시해 고정한다(Jackson 3 + kotlin module은 없어도 isHot으로 나오는 것을 확인했지만, 계약이라 방어한다).
 * isAccepted(진행 중인 퀘스트인지: 오늘 수락했고 아직 인증하지 않음)는 명세에 없는 필드이고 값은 PlaceAcceptanceProvider(quest 도메인)가 준다.
 */

data class CategoryItem(val code: String, val name: String, val rewardPoint: Int) {
	companion object {
		fun from(c: PlaceCategory) = CategoryItem(c.code, c.name, c.rewardPoint)
	}
}

data class CategoryListResponse(val categories: List<CategoryItem>)

data class PlaceSummary(
	val placeId: Long,
	val name: String,
	val category: String,
	val lat: Double,
	val lng: Double,
	val distance: Long,
	val radius: Int,
	val notifyRadius: Int,
	val rewardPoint: Int,
	val expectedPoint: Int,
	@get:JsonProperty("isHot") val isHot: Boolean,
	val hotType: HotType?,
	val visitedBefore: Boolean,
	@get:JsonProperty("isCompleted") val isCompleted: Boolean,
	@get:JsonProperty("isAccepted") val isAccepted: Boolean,
) {
	companion object {
		fun of(p: Place, distanceM: Double, s: PlaceUserState, hotType: HotType?, accepted: Boolean): PlaceSummary {
			val reward = p.effectiveRewardPoint()
			return PlaceSummary(
				placeId = p.id!!,
				name = p.name,
				category = p.category.code,
				lat = p.lat,
				lng = p.lng,
				distance = Math.round(distanceM),
				radius = p.radiusM,
				notifyRadius = p.notifyRadiusM,
				rewardPoint = reward,
				expectedPoint = s.expectedPoint(reward),
				isHot = hotType != null,
				hotType = hotType,
				visitedBefore = s.visitedBefore,
				isCompleted = s.completedToday,
				isAccepted = accepted,
			)
		}
	}
}

/** 추천 근거 배지의 종류. 앱은 type으로 색·아이콘을 고르고 label을 그대로 보여준다. */
enum class BadgeType { AGE_GENDER_POPULAR, AGE_POPULAR, GENDER_POPULAR, INTEREST, CURATED }

/** 추천 근거 배지. label 예: "20대 남성 인기", "카페", "뽈뽈 추천" */
data class Badge(val type: BadgeType, val label: String)

/** 추천 구역의 종류. 응답에는 이 순서로, 장소가 있는 구역만 담는다. */
enum class SectionType { AGE_GENDER, INTEREST, AGE, GENDER, CURATED }

/** 추천 구역 하나. category는 INTEREST 구역의 카테고리 코드이고 다른 구역은 null. */
data class RecommendationSection(
	val type: SectionType,
	val title: String,
	val category: String?,
	val places: List<RecommendedPlace>,
)

/** 추천 카드. 명세 예시에 없는 radius/expectedPoint/hotType 등 "나머지 필드는 주변 장소 조회와 같다"를 따라 PlaceSummary 필드 + reason + badges. */
data class RecommendedPlace(
	val placeId: Long,
	val name: String,
	val category: String,
	val lat: Double,
	val lng: Double,
	val distance: Long,
	val radius: Int,
	val notifyRadius: Int,
	val rewardPoint: Int,
	val expectedPoint: Int,
	@get:JsonProperty("isHot") val isHot: Boolean,
	val hotType: HotType?,
	val visitedBefore: Boolean,
	@get:JsonProperty("isCompleted") val isCompleted: Boolean,
	@get:JsonProperty("isAccepted") val isAccepted: Boolean,
	val reason: String,
	val badges: List<Badge>,
) {
	companion object {
		fun of(s: PlaceSummary, reason: String, badges: List<Badge>) = RecommendedPlace(
			s.placeId, s.name, s.category, s.lat, s.lng, s.distance, s.radius, s.notifyRadius, s.rewardPoint,
			s.expectedPoint, s.isHot, s.hotType, s.visitedBefore, s.isCompleted, s.isAccepted, reason, badges,
		)
	}
}

data class RecommendationListResponse(val sections: List<RecommendationSection>)

data class PlaceListResponse(val places: List<PlaceSummary>)

data class PlaceDetail(
	val placeId: Long,
	val name: String,
	val category: String,
	val categoryName: String,
	val address: String,
	val roadAddress: String?,
	val phone: String?,
	val lat: Double,
	val lng: Double,
	val radius: Int,
	val notifyRadius: Int,
	val kakaoPlaceUrl: String,
	val rewardPoint: Int,
	val expectedPoint: Int,
	val photoBonusAvailable: Boolean,
	@get:JsonProperty("isHot") val isHot: Boolean,
	val hotType: HotType?,
	val completedCount: Long,
	val visitedBefore: Boolean,
	@get:JsonProperty("isCompleted") val isCompleted: Boolean,
	@get:JsonProperty("isAccepted") val isAccepted: Boolean,
	val myLastCompletedAt: LocalDateTime?,
	/** 오늘 이 장소에서 한 내 인증(인증 번호, 시각, 사진 여부, 사진 보너스 마감). 오늘 인증하지 않았으면 null. */
	val todayCompletion: PlaceTodayCompletion?,
	val badges: List<Badge>,
) {
	companion object {
		fun of(
			p: Place,
			s: PlaceUserState,
			hotType: HotType?,
			accepted: Boolean,
			badges: List<Badge>,
			todayCompletion: PlaceTodayCompletion?,
		): PlaceDetail {
			val reward = p.effectiveRewardPoint()
			return PlaceDetail(
				placeId = p.id!!,
				name = p.name,
				category = p.category.code,
				categoryName = p.category.name,
				address = p.address,
				roadAddress = p.roadAddress,
				phone = p.phone,
				lat = p.lat,
				lng = p.lng,
				radius = p.radiusM,
				notifyRadius = p.notifyRadiusM,
				kakaoPlaceUrl = p.kakaoPlaceUrl,
				rewardPoint = reward,
				expectedPoint = s.expectedPoint(reward),
				photoBonusAvailable = s.photoBonusAvailable(),
				isHot = hotType != null,
				hotType = hotType,
				completedCount = s.completedCount,
				visitedBefore = s.visitedBefore,
				isCompleted = s.completedToday,
				isAccepted = accepted,
				myLastCompletedAt = s.myLastCompletedAt,
				todayCompletion = todayCompletion,
				badges = badges,
			)
		}
	}
}
