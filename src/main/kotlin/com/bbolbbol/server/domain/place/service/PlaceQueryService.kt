package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceLookupRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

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

/**
 * (ranking 추가) 장소 랭킹 표시용. rewardPoint는 RewardPolicy 적용 후 값.
 * openToday는 "지금 열린 장소"(활성이고 오늘이 기간 안, [Place.isOpenOn])인지다. 인기 장소 랭킹은 지금 갈 수 있는 곳의 목록이라
 * openToday=false(폐업했거나, 끝났거나 아직 열지 않은 행사)면 뺀다. active는 기간을 보지 않은 활성 여부다.
 */
data class PlaceRankingBrief(
	val placeId: Long,
	val name: String,
	val categoryCode: String,
	val address: String,
	val rewardPoint: Int,
	val active: Boolean,
	val openToday: Boolean,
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
 * completion, point, ranking, quest, review, userquest 도메인이 장소 정보를 읽는 공개 진입점. 다른 도메인은 PlaceRepository 대신 이 서비스를 쓴다.
 *
 * 조회는 세 가지로 나뉜다.
 * - 지금 열린 장소(활성이고 오늘이 기간 available_from~available_until 안): 도착 인증, 퀘스트 수락, 진행 중 퀘스트([findCompletionTarget], [completionTargets]),
 *   카카오 id로 찾기([findSnapshotsByKakaoIds]). 기간이 지난 행사는 없는 장소처럼 빠진다. 사용자 퀘스트는 오늘이 아니라 수행일로 본다([findSnapshotOpenOn]).
 * - 활성 장소(기간을 보지 않음): 한줄평 목록([findSnapshot]). 끝난 행사의 한줄평도 내 기록에서 열 수 있어야 한다.
 * - 모든 장소(비활성 포함): 과거 기록의 표시 정보([briefs]). 지난 행사의 인증 기록과 이름은 계속 보인다.
 *   [rankingBriefs]도 모든 장소를 돌려주되 지금 열린 장소인지(openToday)를 같이 준다. 인기 장소 랭킹은 그것으로 지금 못 가는 곳을 뺀다.
 */
@Service
@Transactional(readOnly = true)
class PlaceQueryService(
	private val lookup: PlaceLookupRepository,
	private val clock: Clock,
) {

	/** 지금 열린 장소만. 없거나 비활성이거나 오늘이 기간 밖이면 null. */
	fun findCompletionTarget(placeId: Long): PlaceCompletionTarget? =
		lookup.findOpenWithCategory(placeId, today()).orElse(null)?.let(::completionTargetOf)

	/**
	 * (quest 추가) 여러 장소의 인증 대상 값을 한 번에. [findCompletionTarget]처럼 지금 열린 장소만 돌려준다
	 * (없는 id, 비활성 장소, 기간이 지난 행사는 결과에 없다).
	 */
	fun completionTargets(placeIds: Collection<Long>): Map<Long, PlaceCompletionTarget> {
		if (placeIds.isEmpty()) return emptyMap()
		val today = today()
		return lookup.findAllWithCategory(placeIds.toSet()).filter { it.isOpenOn(today) }.associate { it.id!! to completionTargetOf(it) }
	}

	/** 여러 장소의 표시 정보를 한 번에(비활성 포함). 없는 id는 결과에 없다. */
	fun briefs(placeIds: Collection<Long>): Map<Long, PlaceBrief> {
		if (placeIds.isEmpty()) return emptyMap()
		return lookup.findAllWithCategory(placeIds.toSet()).associate {
			it.id!! to PlaceBrief(it.id!!, it.name, it.category.code, it.address, it.category.name)
		}
	}

	/**
	 * (ranking 추가) 장소 랭킹 표시 정보(비활성, 기간 밖 장소 포함). 없는 id는 결과에 없다.
	 * 지금 열린 장소인지는 openToday로 알려 주고 거르는 것은 랭킹이 한다.
	 */
	fun rankingBriefs(placeIds: Collection<Long>): Map<Long, PlaceRankingBrief> {
		if (placeIds.isEmpty()) return emptyMap()
		val today = today()
		return lookup.findAllWithCategory(placeIds.toSet()).associate {
			it.id!! to PlaceRankingBrief(
				it.id!!, it.name, it.category.code, it.address, it.effectiveRewardPoint(), it.active, it.isOpenOn(today),
			)
		}
	}

	/**
	 * 활성 장소 하나의 스냅숏. 없거나 비활성이면 null. 기간은 보지 않는다(끝난 행사도 나온다).
	 * 한줄평 목록처럼 지난 방문을 다시 보는 조회에 쓴다. 새로 인증하거나 퀘스트를 만드는 흐름에는 쓰지 않는다([findSnapshotOpenOn]).
	 */
	fun findSnapshot(placeId: Long): PlaceSnapshot? =
		lookup.findActiveWithCategory(placeId).orElse(null)?.let(::snapshotOf)

	/**
	 * (userquest 추가) date에 열린 장소 하나의 스냅숏. 없거나 비활성이거나 date가 기간 밖이면 null.
	 * 사용자 퀘스트는 만든 뒤 스냅숏 좌표로 인증하므로, 만들 때 수행일(date)이 행사 기간 안인지 여기서 거른다.
	 */
	fun findSnapshotOpenOn(placeId: Long, date: LocalDate): PlaceSnapshot? =
		lookup.findOpenWithCategory(placeId, date).orElse(null)?.let(::snapshotOf)

	/**
	 * (userquest 추가) 카카오 장소 id로 지금 열린 장소를 찾는다(결과는 kakao_place_id -> 스냅숏). 없는 id, 비활성 장소, 오늘이 기간 밖인 장소는 결과에 없다.
	 * kakao_place_id는 DB 유니크라 id마다 장소는 하나다.
	 */
	fun findSnapshotsByKakaoIds(kakaoPlaceIds: Collection<String>): Map<String, PlaceSnapshot> {
		if (kakaoPlaceIds.isEmpty()) return emptyMap()
		return lookup.findOpenByKakaoPlaceIds(kakaoPlaceIds.toSet(), today()).associate { it.kakaoPlaceId to snapshotOf(it) }
	}

	fun isKnownCategory(code: String): Boolean = lookup.existsCategoryCode(code)

	fun placeIdsByCategory(code: String): List<Long> = lookup.findIdsByCategoryCode(code)

	private fun today(): LocalDate = LocalDate.now(clock)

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
