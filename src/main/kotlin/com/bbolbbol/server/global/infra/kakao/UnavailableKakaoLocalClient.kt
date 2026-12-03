package com.bbolbbol.server.global.infra.kakao

import com.bbolbbol.server.domain.auth.exception.KakaoErrorCode
import com.bbolbbol.server.global.error.BusinessException

/**
 * 카카오 REST API 키(KAKAO_REST_API_KEY)가 없는 운영 환경용. 호출하면 늘 KAKAO502(카카오 서버 응답 실패)를 던진다.
 * 기동은 되고(키가 없어도 서버의 다른 기능은 그대로 쓴다) 장소 검색과 카카오 장소로 퀘스트 만들기만 실패한다.
 * 이미 있는 장소(placeId)로 만드는 퀘스트는 카카오를 쓰지 않으므로 된다.
 */
class UnavailableKakaoLocalClient : KakaoLocalClient {

	override fun searchKeyword(query: String, lat: Double?, lng: Double?, radiusM: Int?, size: Int, sortByDistance: Boolean): List<KakaoPlaceDoc> =
		throw BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR)
}
