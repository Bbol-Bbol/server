package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceLookupRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 도착 인증에 필요한 장소 값. 점수는 RewardPolicy 적용 후(장소 값 > 카테고리 기본 값). */
data class PlaceCompletionTarget(
	val placeId: Long,
	val name: String,
	val lat: Double,
	val lng: Double,
	val radiusM: Int,
	val rewardPoint: Int,
	val categoryCode: String,
)

/** 내역/일지/인증 카드 표시용 장소 정보. categoryName은 카테고리 표시 이름(예: 유적지)이다. */
data class PlaceBrief(
	val placeId: Long,
	val name: String,
	val categoryCode: String,
	val address: String,
	val categoryName: String,
)

/** (ranking 추가) 장소 랭킹 표시용. active=false(폐업)면 랭킹에서 뺀다. rewardPoint는 RewardPolicy 적용 후 값. */
data class PlaceRankingBrief(
	val placeId: Long,
	val name: String,
	val categoryCode: String,
	val address: String,
	val rewardPoint: Int,
	val active: Boolean,
)

/**
 * (userquest 추가) 사용자 퀘스트가 장소를 스냅숏으로 저장할 때 쓰는 값. 이름, 주소, 좌표, 인증 반경, 카테고리 코드를 한 번에 준다.
 * kakaoPlaceId는 카카오 장소 id(places.kakao_place_id)다.
 */
data class PlaceSnapshot(
	val placeId: Long,
	val kakaoPlaceId: String,
	val name: String,
	val address: String,
	val lat: Double,
	val lng: Double,
	val radiusM: Int,
	val categoryCode: String,
)

/**
 * completion, point, ranking, quest, userquest 도메인이 장소 정보를 읽는 공개 진입점. 다른 도메인은 PlaceRepository 대신 이 서비스를 쓴다.
 */
@Service
@Transactional(readOnly = true)
class PlaceQueryService(private val lookup: PlaceLookupRepository) {

	/** 활성 장소만. 없거나 비활성이면 null. */
	fun findCompletionTarget(placeId: Long): PlaceCompletionTarget? =
		lookup.findActiveWithCategory(placeId).orElse(null)?.let(::completionTargetOf)

	/** (quest 추가) 여러 장소의 인증 대상 값을 한 번에. [findCompletionTarget]처럼 활성 장소만 돌려준다(없는 id와 비활성 장소는 결과에 없다). */
	fun completionTargets(placeIds: Collection<Long>): Map<Long, PlaceCompletionTarget> {
		if (placeIds.isEmpty()) return emptyMap()
		return lookup.findAllWithCategory(placeIds.toSet()).filter { it.active }.associate { it.id!! to completionTargetOf(it) }
	}

	/** 여러 장소의 표시 정보를 한 번에(비활성 포함). 없는 id는 결과에 없다. */
	fun briefs(placeIds: Collection<Long>): Map<Long, PlaceBrief> {
		if (placeIds.isEmpty()) return emptyMap()
		return lookup.findAllWithCategory(placeIds.toSet()).associate {
			it.id!! to PlaceBrief(it.id!!, it.name, it.category.code, it.address, it.category.name)
		}
	}

	/** (ranking 추가) 장소 랭킹 표시 정보. 없는 id는 결과에 없다. */
	fun rankingBriefs(placeIds: Collection<Long>): Map<Long, PlaceRankingBrief> {
		if (placeIds.isEmpty()) return emptyMap()
		return lookup.findAllWithCategory(placeIds.toSet()).associate {
			it.id!! to PlaceRankingBrief(it.id!!, it.name, it.category.code, it.address, it.effectiveRewardPoint(), it.active)
		}
	}

	/** (userquest 추가) 활성 장소 하나의 스냅숏. 없거나 비활성이면 null. */
	fun findSnapshot(placeId: Long): PlaceSnapshot? =
		lookup.findActiveWithCategory(placeId).orElse(null)?.let(::snapshotOf)

	/**
	 * (userquest 추가) 카카오 장소 id로 활성 장소를 찾는다(결과는 kakao_place_id -> 스냅숏). 없는 id와 비활성 장소는 결과에 없다.
	 * kakao_place_id는 DB 유니크라 id마다 장소는 하나다.
	 */
	fun findSnapshotsByKakaoIds(kakaoPlaceIds: Collection<String>): Map<String, PlaceSnapshot> {
		if (kakaoPlaceIds.isEmpty()) return emptyMap()
		return lookup.findActiveByKakaoPlaceIds(kakaoPlaceIds.toSet()).associate { it.kakaoPlaceId to snapshotOf(it) }
	}

	fun isKnownCategory(code: String): Boolean = lookup.existsCategoryCode(code)

	fun placeIdsByCategory(code: String): List<Long> = lookup.findIdsByCategoryCode(code)

	private fun snapshotOf(place: Place) = PlaceSnapshot(
		placeId = place.id!!,
		kakaoPlaceId = place.kakaoPlaceId,
		name = place.name,
		address = place.address,
		lat = place.lat,
		lng = place.lng,
		radiusM = place.radiusM,
		categoryCode = place.category.code,
	)

	private fun completionTargetOf(place: Place) = PlaceCompletionTarget(
		placeId = place.id!!,
		name = place.name,
		lat = place.lat,
		lng = place.lng,
		radiusM = place.radiusM,
		rewardPoint = place.effectiveRewardPoint(),
		categoryCode = place.category.code,
	)
}
