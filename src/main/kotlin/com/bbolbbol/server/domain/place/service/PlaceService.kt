package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.dto.CategoryItem
import com.bbolbbol.server.domain.place.dto.CategoryListResponse
import com.bbolbbol.server.domain.place.dto.PlaceDetail
import com.bbolbbol.server.domain.place.dto.PlaceListResponse
import com.bbolbbol.server.domain.place.dto.PlaceSummary
import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

@Service
@Transactional(readOnly = true)
class PlaceService(
	private val placeRepository: PlaceRepository,
	private val categoryRepository: PlaceCategoryRepository,
	private val userStateProvider: PlaceUserStateProvider,
	private val acceptanceProvider: PlaceAcceptanceProvider,
	private val recommendationContextFactory: RecommendationContextFactory,
	private val visitorStatsFactory: VisitorStatsFactory,
	private val clock: Clock,
) {

	private data class Hit(val place: Place, val distance: Double)

	fun listCategories(): CategoryListResponse =
		CategoryListResponse(categoryRepository.findAllByOrderByIdAsc().map(CategoryItem::from))

	/** 검증된 카테고리 코드 집합(요청 검증용). */
	fun categoryCodes(): Set<String> = categoryRepository.findAll().map { it.code }.toSet()

	/**
	 * 반경 안의 지금 열린 장소(활성이고 오늘이 기간 안)를 거리순(같으면 id순)으로 최대 size개.
	 * DB 조회 1회 + 상태 일괄 조회 1회 + 수락 일괄 조회 1회.
	 */
	fun search(userId: Long, c: PlaceSearchCondition): PlaceListResponse {
		val box = GeoDistance.boundingBox(c.lat, c.lng, c.radius.toDouble())
		val all = c.categories.isEmpty()
		// 빈 컬렉션 IN 절을 피하려고 전체 조회일 때는 더미 값을 넘긴다.
		val codes = if (all) setOf("") else c.categories
		val candidates = placeRepository.findInBox(box.minLat, box.maxLat, box.minLng, box.maxLng, all, codes, LocalDate.now(clock))

		val hits = candidates
			.map { Hit(it, GeoDistance.haversineMeters(c.lat, c.lng, it.lat, it.lng)) }
			.filter { it.distance <= c.radius }
			.sortedWith(compareBy<Hit> { it.distance }.thenBy { it.place.id })

		val states = userStateProvider.statesFor(userId, hits.map { it.place.id!! })
		val page = hits
			.filter { !(c.excludeCompletedToday && states.getValue(it.place.id!!).completedToday) }
			.take(c.size)
		// 수락 여부는 응답에 담을 장소만 한 번에 묻는다
		val accepted = acceptanceProvider.inProgressPlaceIds(userId, page.map { it.place.id!! })
		val places = page.map {
			val state = states.getValue(it.place.id!!)
			PlaceSummary.of(it.place, it.distance, state, hotTypeOf(it.place, state), it.place.id!! in accepted)
		}
		return PlaceListResponse(places)
	}

	/** 지금 열린 장소의 상세. 없거나 비활성이거나 오늘이 기간 밖(행사 전이나 끝난 뒤)이면 PLACE404. */
	fun detail(userId: Long, placeId: Long): PlaceDetail {
		val place = placeRepository.findOpenById(placeId, LocalDate.now(clock))
			.orElseThrow { BusinessException(PlaceErrorCode.PLACE_NOT_FOUND) }
		val state = userStateProvider.statesFor(userId, listOf(placeId)).getValue(placeId)
		val accepted = placeId in acceptanceProvider.inProgressPlaceIds(userId, listOf(placeId))
		// 추천 목록과 같은 근거 배지(인기 집계 쿼리가 최대 3번 더 나간다)
		val badges = recommendationContextFactory.create(userId).badgesOf(place)
		// 오늘 인증했을 때만 한 번 더 읽는다(인증 뒤 의뢰서를 다시 열어도 사진 올리기와 인증 카드에 쓸 completionId를 알 수 있게)
		val today = if (state.completedToday) userStateProvider.todayCompletion(userId, placeId) else null
		// 다녀간 사람들(방문자 구성 쿼리, 키워드 쿼리, 방문자가 많으면 관심사 쿼리)
		val visitorStats = visitorStatsFactory.create(placeId)
		return PlaceDetail.of(place, state, hotTypeOf(place, state), accepted, badges, today, visitorStats)
	}

	companion object {
		/** 둘 다 해당하면 POPULAR가 우선한다(명세). */
		internal fun hotTypeOf(place: Place, state: PlaceUserState): HotType? =
			if (state.popular) HotType.POPULAR else place.hotType
	}
}
