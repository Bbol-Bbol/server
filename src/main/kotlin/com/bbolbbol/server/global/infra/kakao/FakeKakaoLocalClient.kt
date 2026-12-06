package com.bbolbbol.server.global.infra.kakao

import com.bbolbbol.server.domain.auth.exception.KakaoErrorCode
import com.bbolbbol.server.global.error.BusinessException
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * !!! DEV ONLY !!! 카카오 키 없이 장소 검색 흐름을 확인하려는 가짜 카카오 로컬 검색. test는 늘 이것을 쓰고, local은 키가 없을 때 쓴다
 * ([KakaoLocalClientConfig]). 데이터는 이 파일에 고정돼 있다(DB나 place 도메인을 읽지 않는다).
 *
 * 검색: 장소 이름이나 카테고리 경로에 검색어가 들어 있으면 찾는다(공백, 대소문자 무시). 좌표를 주면 가까운 순이고(sortByDistance가 false이면
 * 고정 데이터 순서 그대로) 반경을 주면 그 안만 돌려준다.
 * 특수 검색어 `DEV-KAKAO-DOWN`은 카카오 장애(KAKAO502)를 일으킨다.
 *
 * 고정 데이터([DOCS]):
 * - 종로 장소 일부: kakao_place_id, 주소, 좌표가 local 시드(V900, 12단계에서 카카오 실제 값으로 보정)와 같아서 "이미 있는 장소"(placeId 연결) 시연에 쓴다.
 *   V900을 다시 보정하면 여기도 같이 바꾼다(`LocalSeedTest`가 id 일치를 검사한다)
 * - 동작구 테스트 지역 일부: kakao_place_id가 V902의 실제 값과 같다
 * - 시드에 없는 서울 장소(`FAKE-NNNN`): 퀘스트를 만들면 새 장소가 된다. 편의점(카테고리 없음), 스터디카페, 서울 밖(부산, 경기) 장소도 하나씩 있다
 */
class FakeKakaoLocalClient : KakaoLocalClient {

	override fun searchKeyword(query: String, lat: Double?, lng: Double?, radiusM: Int?, size: Int, sortByDistance: Boolean): List<KakaoPlaceDoc> {
		if (query.trim() == DOWN_QUERY) throw BusinessException(KakaoErrorCode.KAKAO_SERVER_ERROR)
		val needle = normalize(query)
		if (needle.isEmpty()) return emptyList()
		val hits = DOCS.filter { normalize(it.name).contains(needle) || normalize(it.categoryName).contains(needle) }
		val found = if (lat != null && lng != null) {
			val within = hits.map { it to distanceMeters(lat, lng, it.lat, it.lng) }
				.filter { (_, meters) -> radiusM == null || meters <= radiusM }
			// 거리순이 아니면 고정 데이터 순서(정확도 순 흉내)를 그대로 둔다
			(if (sortByDistance) within.sortedBy { (_, meters) -> meters } else within).map { it.first }
		} else {
			hits
		}
		return found.take(size.coerceIn(1, KakaoLocalClient.MAX_SIZE))
	}

	companion object {
		/** 이 검색어를 보내면 카카오 장애(KAKAO502)가 난다(실패 처리 확인용). */
		const val DOWN_QUERY = "DEV-KAKAO-DOWN"

		val DOCS: List<KakaoPlaceDoc> = listOf(
			// 종로 장소(V900과 같은 kakao_place_id, 이름, 주소, 좌표)
			doc("18619553", "경복궁", "여행 > 관광,명소 > 고궁", "", "서울 종로구 세종로 1-1", "서울 종로구 사직로 161", 37.577613288258206, 126.97689786832184),
			doc("781129546", "북촌한옥마을", "여행 > 관광,명소 > 문화유적 > 한옥마을", "", "서울 종로구 가회동 30-2", "서울 종로구 북촌로 53", 37.581768153833444, 126.98481245064092),
			doc("10353868", "마로니에공원(대학로)", "여행 > 공원 > 도시근린공원", "", "서울 종로구 동숭동 1-124", "서울 종로구 대학로 104", 37.5802887643268, 127.002825745303),
			doc("13028509", "정독도서관", "교육,학문 > 도서관 > 공공도서관", "", "서울 종로구 화동 2", "서울 종로구 북촌로5길 48", 37.5814300334622, 126.982995455867),
			doc("853028118", "어니언 안국(한옥 카페)", "음식점 > 카페 > 커피전문점", "CE7", "서울 종로구 계동 146-1", "서울 종로구 계동길 5", 37.57763190416756, 126.98657365849033),
			// 동작구 테스트 지역(V902와 같은 실제 kakao_place_id)
			doc(
				"10797399", "중앙대학교 서울캠퍼스 중앙도서관", "교육,학문 > 도서관 > 대학도서관", "", "서울 동작구 흑석동 221", "서울 동작구 흑석로 84",
				37.5047847636142, 126.957977739725,
			),
			// 대형 프랜차이즈 카페: 사용자 퀘스트 후보에서 빠지고, 이 id로 퀘스트를 만들면 USERQUEST4009다(V902에서는 비활성)
			doc(
				"1746397370", "스타벅스 중앙대점", "음식점 > 카페 > 커피전문점 > 스타벅스", "CE7", "서울 동작구 흑석동 205-5", "서울 동작구 흑석로 75-1",
				37.5069760639586, 126.958134851629,
			),
			doc("24040434", "사육신공원", "여행 > 공원 > 도시근린공원", "", "서울 동작구 노량진동 152-3", "서울 동작구 노량진로 191", 37.5140792161189, 126.94812736041355),
			// 시드에 없는 서울 장소: 퀘스트를 만들면 새 장소가 된다
			doc("FAKE-1001", "뽈뽈 테스트 카페 광화문점", "음식점 > 카페 > 커피전문점", "CE7", "서울 종로구 세종로 100", "서울 종로구 세종대로 100", 37.5725, 126.9765),
			doc("FAKE-1002", "뽈뽈 편의점 종각점", "가정,생활 > 편의점", "CS2", "서울 종로구 종로1가 10", "서울 종로구 종로 10", 37.5702, 126.9830),
			doc("FAKE-1003", "서울숲", "여행 > 공원 > 도시근린공원", "", "서울 성동구 성수동1가 685", "서울 성동구 뚝섬로 273", 37.5444, 127.0374),
			doc("FAKE-1005", "뽈뽈 스터디카페 안국점", "서비스,산업 > 스터디카페", "", "서울 종로구 안국동 50", "서울 종로구 율곡로 50", 37.5760, 126.9850),
			doc("FAKE-1006", "카공 테스트 스터디카페", "음식점 > 카페 > 스터디카페", "CE7", "서울 종로구 관철동 20", "서울 종로구 종로 20", 37.5700, 126.9850),
			// 서울 밖: 후보에서 빠지고, 이 id로 퀘스트를 만들면 USERQUEST4003이다
			doc("FAKE-1004", "해운대 해수욕장", "여행 > 관광,명소 > 해수욕장", "", "부산 해운대구 우동", "부산 해운대구 해운대해변로 264", 35.1587, 129.1604),
			doc("FAKE-1007", "광명 테스트 카페", "음식점 > 카페 > 커피전문점", "CE7", "경기 광명시 철산동 1", "경기 광명시 철산로 1", 37.4772, 126.8646),
		)

		private fun doc(
			id: String, name: String, categoryName: String, groupCode: String, address: String, roadAddress: String, lat: Double, lng: Double,
		) = KakaoPlaceDoc(id, name, categoryName, groupCode, address, roadAddress, lat, lng)

		private fun normalize(text: String): String = text.lowercase(Locale.ROOT).filterNot { it.isWhitespace() }

		/** haversine 거리(m). global은 domain에 기대지 않으므로 place 도메인의 GeoDistance를 쓰지 않고 따로 둔다. */
		private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
			val p1 = Math.toRadians(lat1)
			val p2 = Math.toRadians(lat2)
			val dLat = p2 - p1
			val dLng = Math.toRadians(lng2 - lng1)
			val a = sin(dLat / 2) * sin(dLat / 2) + cos(p1) * cos(p2) * sin(dLng / 2) * sin(dLng / 2)
			return 2 * 6_371_000.0 * asin(min(1.0, sqrt(a)))
		}
	}
}
