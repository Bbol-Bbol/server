package com.bbolbbol.server.global.infra.kakao

/**
 * 카카오 로컬 키워드 검색이 돌려준 장소 한 곳(우리가 쓰는 필드만). 값이 없는 문자열은 빈 문자열이다.
 * categoryName은 카카오의 카테고리 경로(예: `음식점 > 카페`)이고, categoryGroupCode는 카카오의 카테고리 그룹 코드(카페는 `CE7`)다.
 * address는 지번 주소, roadAddress는 도로명 주소다.
 */
data class KakaoPlaceDoc(
	val id: String,
	val name: String,
	val categoryName: String,
	val categoryGroupCode: String,
	val address: String,
	val roadAddress: String,
	val lat: Double,
	val lng: Double,
)

/**
 * 카카오 로컬 API 키워드 검색 포트(사용자 퀘스트의 장소 고르기). 구현은 실패(키 오류, 호출 한도, 네트워크, 응답 형식)를
 * BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR, 코드 KAKAO502)로 던진다.
 *
 * 어느 구현을 쓸지는 [KakaoLocalClientConfig]가 정한다: test는 늘 가짜, local은 키(KAKAO_REST_API_KEY)가 있으면 실제 없으면 가짜,
 * 그 밖은 키가 있으면 실제 없으면 [UnavailableKakaoLocalClient]. 키, 검색어, 좌표는 로그에 남기지 않는다.
 */
interface KakaoLocalClient {

	/**
	 * 키워드로 장소를 찾는다. lat, lng를 함께 주면 그 좌표에서 가까운 순으로, radiusM(m)까지 주면 그 반경 안에서만 찾는다.
	 * 좌표를 주지 않으면 카카오의 정확도 순이다. size는 1~[MAX_SIZE]다.
	 * sortByDistance가 false이면 좌표와 반경은 검색 범위로만 쓰고 정렬은 카카오의 정확도 순이다(좌표가 없으면 무시된다).
	 */
	fun searchKeyword(
		query: String,
		lat: Double? = null,
		lng: Double? = null,
		radiusM: Int? = null,
		size: Int = MAX_SIZE,
		sortByDistance: Boolean = true,
	): List<KakaoPlaceDoc>

	companion object {
		/** 카카오 키워드 검색의 한 쪽 최대 개수. */
		const val MAX_SIZE = 15

		/** 카카오 키워드 검색의 radius 최댓값(m). */
		const val MAX_RADIUS_M = 20_000
	}
}
