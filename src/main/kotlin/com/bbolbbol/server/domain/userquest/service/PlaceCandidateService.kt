package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.place.service.PlaceSnapshot
import com.bbolbbol.server.domain.userquest.dto.PlaceCandidate
import com.bbolbbol.server.domain.userquest.dto.PlaceCandidateResponse
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import com.bbolbbol.server.global.infra.kakao.KakaoLocalClient
import com.bbolbbol.server.global.infra.kakao.KakaoPlaceDoc
import org.springframework.stereotype.Service
import java.time.LocalDate

/** 퀘스트가 스냅숏으로 저장할 장소. placeId는 places의 장소일 때만 값이 있다. */
data class ResolvedPlace(
	val placeId: Long?,
	val kakaoPlaceId: String,
	val name: String,
	val address: String,
	val lat: Double,
	val lng: Double,
	val radiusM: Int,
	val categoryCode: String?,
) {
	companion object {
		fun of(place: PlaceSnapshot) = ResolvedPlace(
			placeId = place.placeId,
			kakaoPlaceId = place.kakaoPlaceId,
			name = place.name,
			address = place.address,
			lat = place.lat,
			lng = place.lng,
			radiusM = place.radiusM,
			categoryCode = place.categoryCode,
		)
	}
}

/**
 * 사용자 퀘스트의 장소 고르기. 카카오 로컬 검색(서울 안만)으로 후보를 찾고, 퀘스트를 만들 때는 카카오에 다시 검색해 클라이언트가 보낸 장소가
 * 진짜인지 확인한 뒤 이름, 주소, 좌표는 클라이언트 값이 아니라 카카오 응답 값을 쓴다.
 * places에 같은 kakao_place_id의 활성 장소가 있으면 그 장소의 값(좌표, 반경, 이름)을 쓰고 placeId로 잇는다. 없으면 새 장소(placeId 없음)다.
 * 대형 프랜차이즈 카페([FranchiseCafePolicy])는 퀘스트 장소가 아니다: 후보 검색에서 빼고, 카카오 장소로 만들 때도 USERQUEST4009로 거절한다.
 * 이 서비스는 DB에 아무것도 쓰지 않는다(검색한 장소를 일반 장소로 올리지 않는다). 카카오 호출 실패는 KAKAO502다.
 * 검색어와 좌표는 로그에 남기지 않는다.
 */
@Service
class PlaceCandidateService(
	private val kakaoLocalClient: KakaoLocalClient,
	private val placeQueryService: PlaceQueryService,
	private val rateLimiter: UserQuestRateLimiter,
	private val franchiseCafePolicy: FranchiseCafePolicy,
) {

	/**
	 * 후보 검색. query는 1~50자(앞뒤 공백은 뺀다), lat과 lng는 함께 주거나 함께 빼야 하고 주면 distance(m)가 채워진다.
	 * 좌표가 서울 근처([UserQuestPolicy.isNearSeoul])면 그 좌표에서 가까운 순이다. 좌표가 없거나 서울에서 멀면 전국 정확도 순 15개에서 서울만 남기면
	 * 결과가 비거나 적을 수 있어서, 카카오에 서울 중심 좌표와 반경 20km(카카오 최대)를 주어 서울 근처로 좁히고 정렬은 카카오의 정확도 순 그대로 둔다.
	 * 결과는 서울 안의 장소만(주소가 "서울"로 시작) 최대 15곳이고 대형 프랜차이즈 카페는 뺀다(그만큼 15곳보다 적을 수 있다).
	 * 이미 places에 있는 장소는 placeId가 채워진다.
	 * 입력이 맞으면 카카오를 부르기 전에 사용자별 호출 제한(분당 30회, 넘으면 USERQUEST4291)을 센다.
	 */
	fun search(userId: Long, query: String?, lat: Double?, lng: Double?): PlaceCandidateResponse {
		val keyword = validated(query, lat, lng)
		rateLimiter.reservePlaceSearch(userId)
		val docs = if (lat != null && lng != null && UserQuestPolicy.isNearSeoul(lat, lng)) {
			kakaoLocalClient.searchKeyword(keyword, lat, lng, radiusM = null, size = KakaoLocalClient.MAX_SIZE)
		} else {
			kakaoLocalClient.searchKeyword(
				keyword, UserQuestPolicy.SEOUL_CENTER_LAT, UserQuestPolicy.SEOUL_CENTER_LNG, radiusM = UserQuestPolicy.SEOUL_SEARCH_RADIUS_M,
				size = KakaoLocalClient.MAX_SIZE, sortByDistance = false,
			)
		}
		val allowed = docs.filter { UserQuestPolicy.isInSeoul(it.address, it.roadAddress) && !franchiseCafePolicy.isFranchiseCafe(it) }
		val existing = placeQueryService.findSnapshotsByKakaoIds(allowed.map { it.id })
		return PlaceCandidateResponse(
			allowed.map { doc ->
				PlaceCandidate(
					kakaoPlaceId = doc.id,
					name = doc.name,
					address = displayAddress(doc),
					lat = doc.lat,
					lng = doc.lng,
					category = KakaoCategoryMapper.map(doc.categoryName, doc.categoryGroupCode),
					kakaoCategory = doc.categoryName,
					placeId = existing[doc.id]?.placeId,
					distance = if (lat != null && lng != null) Math.round(GeoDistance.haversineMeters(lat, lng, doc.lat, doc.lng)) else null,
				)
			},
		)
	}

	/**
	 * 카카오 장소로 퀘스트를 만들 때의 확인. nameHint(최대 [UserQuestPolicy.MAX_PLACE_NAME_HINT]자)의 앞 [MAX_QUERY_LENGTH]자를 검색어로, (lat, lng)를
	 * 좌표 힌트로 [UserQuestPolicy.VERIFY_RADIUS_M] 안을 가까운 순으로 검색해 kakaoPlaceId가 같은 장소를 찾는다.
	 * 못 찾거나 서울 밖이면 USERQUEST4003, 대형 프랜차이즈 카페면 USERQUEST4009, 카카오 호출이 실패하면 KAKAO502다.
	 * 프랜차이즈 판정은 이미 places에 있는 장소로 잇기 전에 한다(카카오가 알려 준 이름과 분류로 본다).
	 */
	fun resolveKakao(kakaoPlaceId: String, nameHint: String, lat: Double, lng: Double): ResolvedPlace {
		val docs = kakaoLocalClient.searchKeyword(
			searchQuery(nameHint), lat, lng, radiusM = UserQuestPolicy.VERIFY_RADIUS_M, size = KakaoLocalClient.MAX_SIZE,
		)
		val doc = docs.firstOrNull { it.id == kakaoPlaceId } ?: throw BusinessException(UserQuestErrorCode.PLACE_NOT_VERIFIED)
		if (!UserQuestPolicy.isInSeoul(doc.address, doc.roadAddress)) throw BusinessException(UserQuestErrorCode.PLACE_NOT_VERIFIED)
		if (franchiseCafePolicy.isFranchiseCafe(doc)) throw BusinessException(UserQuestErrorCode.FRANCHISE_CAFE_NOT_ALLOWED)

		placeQueryService.findSnapshotsByKakaoIds(listOf(doc.id))[doc.id]?.let { return ResolvedPlace.of(it) }
		val category = KakaoCategoryMapper.map(doc.categoryName, doc.categoryGroupCode)
		return ResolvedPlace(
			placeId = null,
			kakaoPlaceId = doc.id,
			name = doc.name.take(MAX_NAME_LENGTH),
			address = displayAddress(doc).take(MAX_ADDRESS_LENGTH),
			lat = doc.lat,
			lng = doc.lng,
			radiusM = UserQuestPolicy.newPlaceRadius(category),
			categoryCode = category,
		)
	}

	/** 재검색 검색어: 이름 힌트의 앞 [MAX_QUERY_LENGTH]자(서로게이트 쌍의 중간에서 끊지 않는다). 검색어 한도와 같게 맞춘다. */
	private fun searchQuery(nameHint: String): String {
		val cut = nameHint.take(MAX_QUERY_LENGTH)
		return (if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut.dropLast(1) else cut).trim()
	}

	/**
	 * 이미 있는 장소(places)로 퀘스트를 만들 때. 없거나 운영하지 않는(비활성) 장소면 PLACE404다.
	 * 기간 한정 장소(행사)는 수행일(questDate)이 그 기간 안이어야 한다. 밖이면 없는 장소와 같이 PLACE404다
	 * (만든 뒤에는 스냅숏 좌표로 인증하므로 여기서 막지 않으면 끝난 행사 자리에서 인증하게 된다).
	 */
	fun resolveExisting(placeId: Long, questDate: LocalDate): ResolvedPlace {
		val place = placeQueryService.findSnapshotOpenOn(placeId, questDate) ?: throw BusinessException(PlaceErrorCode.PLACE_NOT_FOUND)
		return ResolvedPlace.of(place)
	}

	/** 지번 주소(places.address와 같은 기준)를 보이고, 없으면 도로명 주소를 보인다. */
	private fun displayAddress(doc: KakaoPlaceDoc): String = doc.address.ifBlank { doc.roadAddress }

	private fun validated(query: String?, lat: Double?, lng: Double?): String {
		val errors = mutableListOf<FieldError>()
		val keyword = query?.trim()
		when {
			query == null -> errors += FieldError("query", "필수 값입니다.")
			keyword.isNullOrEmpty() -> errors += FieldError("query", "검색어를 입력해 주세요.")
			keyword.length > MAX_QUERY_LENGTH -> errors += FieldError("query", "검색어는 1자 이상 ${MAX_QUERY_LENGTH}자 이하여야 합니다.")
		}
		UserQuestPolicy.validateOptionalLatLng(lat, lng, errors)
		if (errors.isNotEmpty()) throw BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
		return keyword!!
	}

	companion object {
		const val MAX_QUERY_LENGTH = 50
		private const val MAX_NAME_LENGTH = 100
		private const val MAX_ADDRESS_LENGTH = 255
	}
}
