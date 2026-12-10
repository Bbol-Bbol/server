package com.bbolbbol.server.domain.place.dto

import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.entity.PlaceCategory
import com.bbolbbol.server.domain.place.service.PlaceTodayCompletion
import com.bbolbbol.server.domain.place.service.PlaceUserState
import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * 응답 DTO 모음(명세 필드명 그대로).
 * isHot, isCompleted, isAccepted는 @get:JsonProperty로 키를 명시해 고정한다(Jackson 3 + kotlin module은 없어도 isHot으로 나오는 것을 확인했지만, 계약이라 방어한다).
 * isAccepted(진행 중인 퀘스트인지: 오늘 수락했고 아직 인증하지 않음)는 명세에 없는 필드이고 값은 PlaceAcceptanceProvider(quest 도메인)가 준다.
 * availableFrom, availableUntil(기간 한정 장소가 열리는 첫날과 마지막 날, "2026-12-25" 형식, 그날 포함)과 상세의 imageUrl도 명세에 없는 필드다.
 * 일반 장소는 셋 다 null이다. 기간 밖의 장소는 응답에 나오지 않으므로(PLACE404) 응답에 담긴 기간은 늘 오늘을 포함한다.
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
	val availableFrom: LocalDate?,
	val availableUntil: LocalDate?,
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
				availableFrom = p.availableFrom,
				availableUntil = p.availableUntil,
			)
		}
	}
}

/**
 * 추천 근거 배지의 종류. 앱은 type으로 색·아이콘을 고르고 label을 그대로 보여준다.
 * EVENT는 기간 한정 장소(행사)의 종료일 배지다(label 예: "12/25까지").
 */
enum class BadgeType { AGE_GENDER_POPULAR, AGE_POPULAR, GENDER_POPULAR, INTEREST, CURATED, EVENT }

/** 추천 근거 배지. label 예: "20대 남성 인기", "카페", "뽈뽈 추천", "12/25까지" */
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
	val availableFrom: LocalDate?,
	val availableUntil: LocalDate?,
	val reason: String,
	val badges: List<Badge>,
) {
	companion object {
		fun of(s: PlaceSummary, reason: String, badges: List<Badge>) = RecommendedPlace(
			s.placeId, s.name, s.category, s.lat, s.lng, s.distance, s.radius, s.notifyRadius, s.rewardPoint,
			s.expectedPoint, s.isHot, s.hotType, s.visitedBefore, s.isCompleted, s.isAccepted,
			s.availableFrom, s.availableUntil, reason, badges,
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
	val availableFrom: LocalDate?,
	val availableUntil: LocalDate?,
	/** 대표 이미지의 외부 주소(행사 포스터). 토큰 없이 받는 주소다. 없으면 null. */
	val imageUrl: String?,
	/** 이 장소를 다녀간 사람들(방문자 수, 연령대·성별·관심사 구성, 많이 고른 키워드). */
	val visitorStats: VisitorStats,
) {
	companion object {
		fun of(
			p: Place,
			s: PlaceUserState,
			hotType: HotType?,
			accepted: Boolean,
			badges: List<Badge>,
			todayCompletion: PlaceTodayCompletion?,
			visitorStats: VisitorStats,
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
				availableFrom = p.availableFrom,
				availableUntil = p.availableUntil,
				imageUrl = p.imageUrl,
				visitorStats = visitorStats,
			)
		}
	}
}

/**
 * 장소 방문자 정보. visitorCount는 이 장소를 한 번이라도 인증한 서로 다른 활성 사용자 수로 항상 준다.
 * demographics는 visitorCount가 minVisitorsForStats 이상일 때만 주고 그보다 적으면 null이다(방문자가 적으면 누가 왔는지 짐작되므로).
 * topKeywords는 한줄평에서 고른 키워드라 방문자 수와 상관없이 준다(없으면 빈 목록).
 */
data class VisitorStats(
	val visitorCount: Long,
	val minVisitorsForStats: Int,
	val demographics: VisitorDemographics?,
	val topKeywords: List<VisitorKeyword>,
)

/**
 * 방문자 구성. ratio는 visitorCount 대비 백분율(반올림한 정수)이다.
 * 연령대·성별을 모르는 방문자는 그 목록에서 빠지므로 ageRatios, genderRatios의 합이 100보다 작을 수 있다.
 * visitorInterests는 한 사람이 관심 카테고리를 여러 개 고를 수 있어 합이 100을 넘을 수 있다.
 */
data class VisitorDemographics(
	/** 가장 많은 연령대+성별 조합. 둘 다 아는 방문자가 없으면 null이다. */
	val topGroup: VisitorGroupRatio?,
	val ageRatios: List<VisitorAgeRatio>,
	val genderRatios: List<VisitorGenderRatio>,
	val visitorInterests: List<VisitorInterestRatio>,
)

data class VisitorGroupRatio(val ageGroup: String, val gender: String, val label: String, val ratio: Int)

data class VisitorAgeRatio(val ageGroup: String, val label: String, val ratio: Int)

data class VisitorGenderRatio(val gender: String, val label: String, val ratio: Int)

data class VisitorInterestRatio(val category: String, val label: String, val ratio: Int)

data class VisitorKeyword(val code: String, val name: String, val count: Long)
