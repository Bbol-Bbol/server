package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.userquest.service.FranchiseCafePolicy
import com.bbolbbol.server.domain.userquest.service.PlaceCandidateService
import com.bbolbbol.server.domain.userquest.service.UserQuestRateLimiter
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.ValidationErrors
import com.bbolbbol.server.global.infra.kakao.KakaoLocalClient
import com.bbolbbol.server.global.infra.kakao.KakaoPlaceDoc
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate

/**
 * 장소 고르기 서비스(가짜 카카오 + 실제 DB). 가짜 카카오의 고정 데이터는 FakeKakaoLocalClient.DOCS다.
 * 이미 있는 장소(places)는 이 테스트가 만들고 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
class PlaceCandidateServiceTest {

	@Autowired lateinit var service: PlaceCandidateService
	@Autowired lateinit var placeQueryService: PlaceQueryService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var rateLimiter: UserQuestRateLimiter
	@Autowired lateinit var franchiseCafePolicy: FranchiseCafePolicy

	private val created = mutableListOf<Long>()

	private companion object {
		/** 검색하는 사용자 id(호출 제한을 세는 키). 다른 테스트의 사용자와 겹치지 않게 큰 값을 쓴다. */
		const val USER = 9_000_001L
	}

	@AfterEach
	fun cleanUp() {
		created.forEach { jdbc.update("DELETE FROM places WHERE id = ?", it) }
		created.clear()
	}

	private fun savePlace(
		kakaoId: String, name: String, category: String, radius: Int, lat: Double, lng: Double, active: Boolean = true,
		from: LocalDate? = null, until: LocalDate? = null,
	): Long {
		val place = places.saveAndFlush(
			Place(
				category = categories.findAll().first { it.code == category }, name = name, address = "서울 종로구 DB주소 1", roadAddress = null,
				phone = null, lat = lat, lng = lng, radiusM = radius, notifyRadiusM = radius + 100, rewardPoint = null,
				kakaoPlaceId = kakaoId, kakaoPlaceUrl = "https://example.com/$kakaoId", hotType = null, active = active,
				availableFrom = from, availableUntil = until,
			),
		)
		return place.id!!.also { created += it }
	}

	private fun errorCode(block: () -> Unit): String {
		var code = ""
		assertThatThrownBy { block() }.isInstanceOfSatisfying(BusinessException::class.java) { code = it.errorCode.code }
		return code
	}

	private fun errorFields(block: () -> Unit): List<String> {
		var fields = emptyList<String>()
		assertThatThrownBy { block() }.isInstanceOfSatisfying(BusinessException::class.java) {
			assertThat(it.errorCode.code).isEqualTo("COMMON400")
			fields = (it.data as ValidationErrors).errors.map { e -> e.field }
		}
		return fields
	}

	// ---- 카카오 장소 확인(resolveKakao)

	@Test
	@DisplayName("시드에 없는 서울 장소는 새 장소다: placeId 없음, 카카오 값, 카테고리 매핑, 기본 반경 100m")
	fun newPlace() {
		val p = service.resolveKakao("FAKE-1001", "뽈뽈 테스트 카페", 37.5725, 126.9765)
		assertThat(p.placeId).isNull()
		assertThat(p.kakaoPlaceId).isEqualTo("FAKE-1001")
		assertThat(p.name).isEqualTo("뽈뽈 테스트 카페 광화문점")
		assertThat(p.address).isEqualTo("서울 종로구 세종로 100") // 지번 주소
		assertThat(p.lat).isEqualTo(37.5725)
		assertThat(p.lng).isEqualTo(126.9765)
		assertThat(p.categoryCode).isEqualTo("CAFE")
		assertThat(p.radiusM).isEqualTo(100)
	}

	@Test
	@DisplayName("공원은 새 장소의 인증 반경이 300m이고, 편의점은 카테고리 없이 100m다")
	fun newPlaceRadiusAndCategory() {
		val park = service.resolveKakao("FAKE-1003", "서울숲", 37.5444, 127.0374)
		assertThat(park.categoryCode).isEqualTo("PARK")
		assertThat(park.radiusM).isEqualTo(300)

		val shop = service.resolveKakao("FAKE-1002", "편의점", 37.5702, 126.9830)
		assertThat(shop.categoryCode).isNull()
		assertThat(shop.radiusM).isEqualTo(100)

		val study = service.resolveKakao("FAKE-1006", "스터디카페", 37.5700, 126.9850)
		assertThat(study.categoryCode).isEqualTo("STUDY_CAFE")
	}

	@Test
	@DisplayName("places에 같은 kakao_place_id의 활성 장소가 있으면 그 장소의 이름, 좌표, 반경, 카테고리를 쓰고 placeId로 잇는다")
	fun existingPlaceWins() {
		val id = savePlace("13028509", "뽈뽈 정독도서관", "LIBRARY", radius = 150, lat = 37.5812, lng = 126.9848)
		val p = service.resolveKakao("13028509", "정독도서관", 37.5811, 126.9847)
		assertThat(p.placeId).isEqualTo(id)
		assertThat(p.name).isEqualTo("뽈뽈 정독도서관")
		assertThat(p.address).isEqualTo("서울 종로구 DB주소 1")
		assertThat(p.lat).isEqualTo(37.5812)
		assertThat(p.lng).isEqualTo(126.9848)
		assertThat(p.radiusM).isEqualTo(150)
		assertThat(p.categoryCode).isEqualTo("LIBRARY")
	}

	@Test
	@DisplayName("places의 같은 장소가 운영하지 않는(비활성) 장소면 연결하지 않고 새 장소로 본다")
	fun inactiveExistingPlaceIsIgnored() {
		savePlace("10353868", "폐업한 마로니에", "PARK", radius = 50, lat = 37.0, lng = 126.0, active = false)
		val p = service.resolveKakao("10353868", "마로니에", 37.5802887643268, 127.002825745303)
		assertThat(p.placeId).isNull()
		assertThat(p.name).isEqualTo("마로니에공원(대학로)")
		assertThat(p.lat).isEqualTo(37.5802887643268)
		assertThat(p.radiusM).isEqualTo(300) // 공원
	}

	@Test
	@DisplayName("확인에 실패하면 USERQUEST4003: 서울 밖 장소, 이름 힌트로 못 찾는 id, 좌표 힌트에서 2km 밖, 없는 id")
	fun notVerified() {
		assertThat(errorCode { service.resolveKakao("FAKE-1004", "해운대", 35.1587, 129.1604) }).isEqualTo("USERQUEST4003")
		assertThat(errorCode { service.resolveKakao("FAKE-1007", "광명", 37.4772, 126.8646) }).isEqualTo("USERQUEST4003")
		assertThat(errorCode { service.resolveKakao("FAKE-1001", "경복궁", 37.5725, 126.9765) }).isEqualTo("USERQUEST4003")
		assertThat(errorCode { service.resolveKakao("FAKE-1001", "카페", 37.40, 126.60) }).isEqualTo("USERQUEST4003")
		assertThat(errorCode { service.resolveKakao("NO-SUCH-ID", "카페", 37.5725, 126.9765) }).isEqualTo("USERQUEST4003")
	}

	@Test
	@DisplayName("카카오에서 확인한 장소가 대형 프랜차이즈 카페면 USERQUEST4009다. 같은 분류의 다른 카페와 스터디카페는 그대로 고를 수 있다")
	fun franchiseCafeRejected() {
		assertThat(errorCode { service.resolveKakao("1746397370", "스타벅스 중앙대점", 37.5069760639586, 126.958134851629) })
			.isEqualTo("USERQUEST4009")
		assertThat(service.resolveKakao("FAKE-1001", "뽈뽈 테스트 카페", 37.5725, 126.9765).categoryCode).isEqualTo("CAFE")
		assertThat(service.resolveKakao("FAKE-1006", "스터디카페", 37.5700, 126.9850).categoryCode).isEqualTo("STUDY_CAFE")
	}

	/** 받은 검색 인자를 기록하고 정해 둔 문서를 돌려주는 카카오 클라이언트. */
	private class RecordingClient(private val docs: List<KakaoPlaceDoc>) : KakaoLocalClient {
		var query: String? = null
		var lat: Double? = null
		var lng: Double? = null
		var radiusM: Int? = null
		var size: Int? = null
		var sortByDistance: Boolean? = null
		override fun searchKeyword(query: String, lat: Double?, lng: Double?, radiusM: Int?, size: Int, sortByDistance: Boolean): List<KakaoPlaceDoc> {
			this.query = query
			this.lat = lat
			this.lng = lng
			this.radiusM = radiusM
			this.size = size
			this.sortByDistance = sortByDistance
			return docs
		}
	}

	private fun doc(id: String) = KakaoPlaceDoc(id, "긴 이름의 장소", "음식점 > 카페", "CE7", "서울 종로구 세종로 1", "", 37.57, 126.97)

	@Test
	@DisplayName("재검색 검색어는 이름 힌트의 앞 50자만 쓰고(검색어 한도), 반경 2000m, 15개로 검색한다. 100자 이름 힌트도 장소를 확인한다")
	fun searchQueryUsesFirstFiftyCharacters() {
		val client = RecordingClient(listOf(doc("LONG-1")))
		val recording = PlaceCandidateService(client, placeQueryService, rateLimiter, franchiseCafePolicy)
		val hint = "가".repeat(40) + "나".repeat(60) // 100자
		val p = recording.resolveKakao("LONG-1", hint, 37.57, 126.97)
		assertThat(p.kakaoPlaceId).isEqualTo("LONG-1")
		assertThat(client.query).isEqualTo("가".repeat(40) + "나".repeat(10))
		assertThat(client.query!!.length).isEqualTo(50)
		assertThat(client.radiusM).isEqualTo(2000)
		assertThat(client.size).isEqualTo(15)
	}

	@Test
	@DisplayName("재검색 검색어를 자를 때 서로게이트 쌍(이모지)의 중간에서 끊지 않고, 앞뒤 공백은 뺀다")
	fun searchQueryDoesNotSplitSurrogatePairs() {
		val client = RecordingClient(listOf(doc("EMOJI-1")))
		val recording = PlaceCandidateService(client, placeQueryService, rateLimiter, franchiseCafePolicy)
		val smile = "\uD83D\uDE00" // 한 글자처럼 보이지만 UTF-16으로는 두 칸
		recording.resolveKakao("EMOJI-1", "가".repeat(49) + smile + "나", 37.57, 126.97)
		assertThat(client.query).isEqualTo("가".repeat(49)) // 50번째 칸이 서로게이트 쌍의 앞 절반이라 그 앞에서 끊는다
		recording.resolveKakao("EMOJI-1", "가".repeat(49) + " " + "나나", 37.57, 126.97)
		assertThat(client.query).isEqualTo("가".repeat(49)) // 잘라낸 뒤 끝의 공백은 뺀다
		recording.resolveKakao("EMOJI-1", "짧은 이름", 37.57, 126.97)
		assertThat(client.query).isEqualTo("짧은 이름")
	}

	// ---- 후보 검색의 범위(G3)

	@Test
	@DisplayName("위치 없이 검색하면 카카오에 서울시청 좌표와 반경 20000m를 주고 거리순 정렬은 하지 않는다. distance는 null이다")
	fun searchWithoutLocationIsNarrowedToSeoul() {
		val client = RecordingClient(listOf(doc("SEOUL-1")))
		val result = PlaceCandidateService(client, placeQueryService, rateLimiter, franchiseCafePolicy).search(USER, "카페", null, null)
		assertThat(client.lat).isEqualTo(37.5665)
		assertThat(client.lng).isEqualTo(126.9780)
		assertThat(client.radiusM).isEqualTo(20_000)
		assertThat(client.sortByDistance).isFalse()
		assertThat(client.size).isEqualTo(15)
		assertThat(result.candidates.single().distance).isNull()
	}

	@Test
	@DisplayName("위치가 서울시청에서 30km 밖이면(부산) 서울시청 중심 20000m로 찾고, distance는 내 위치 기준으로 채운다")
	fun searchFarFromSeoulIsNarrowedToSeoul() {
		val client = RecordingClient(listOf(doc("SEOUL-1")))
		val result = PlaceCandidateService(client, placeQueryService, rateLimiter, franchiseCafePolicy).search(USER, "카페", 35.1587, 129.1604)
		assertThat(client.lat).isEqualTo(37.5665)
		assertThat(client.lng).isEqualTo(126.9780)
		assertThat(client.radiusM).isEqualTo(20_000)
		assertThat(client.sortByDistance).isFalse()
		// 부산에서 종로(37.57, 126.97)까지 약 325km
		assertThat(result.candidates.single().distance).isBetween(300_000L, 350_000L)
	}

	@Test
	@DisplayName("위치가 서울 근처(서울시청에서 30km 안)면 지금처럼 내 위치에서 가까운 순으로 찾는다(반경 없음)")
	fun searchNearSeoulSortsByDistance() {
		val client = RecordingClient(listOf(doc("SEOUL-1")))
		val recording = PlaceCandidateService(client, placeQueryService, rateLimiter, franchiseCafePolicy)
		// 흑석동(동작구)과 서울시청에서 약 29km인 지점(서울시청 위도에서 경도만 동쪽으로)
		for ((lat, lng) in listOf(37.5050 to 126.9570, 37.5665 to 127.3050)) {
			val result = recording.search(USER, "카페", lat, lng)
			assertThat(client.lat).isEqualTo(lat)
			assertThat(client.lng).isEqualTo(lng)
			assertThat(client.radiusM).isNull()
			assertThat(client.sortByDistance).isTrue()
			assertThat(result.candidates.single().distance).isNotNull()
		}
		// 약 31km 동쪽은 서울 근처가 아니다
		recording.search(USER, "카페", 37.5665, 127.3300)
		assertThat(client.lat).isEqualTo(37.5665)
		assertThat(client.lng).isEqualTo(126.9780)
		assertThat(client.sortByDistance).isFalse()
	}

	@Test
	@DisplayName("서울만 남기는 주소 필터는 그대로다: 서울시청 중심으로 찾아도 서울 밖 주소는 빠진다")
	fun seoulAddressFilterStays() {
		val gyeonggi = KakaoPlaceDoc("GG-1", "광명 카페", "음식점 > 카페", "CE7", "경기 광명시 철산동 1", "경기 광명시 철산로 1", 37.4772, 126.8646)
		val client = RecordingClient(listOf(gyeonggi, doc("SEOUL-1")))
		val result = PlaceCandidateService(client, placeQueryService, rateLimiter, franchiseCafePolicy).search(USER, "카페", null, null)
		assertThat(result.candidates.map { it.kakaoPlaceId }).containsExactly("SEOUL-1")
	}

	@Test
	@DisplayName("카카오 호출이 실패하면 KAKAO502다")
	fun kakaoDown() {
		assertThat(errorCode { service.resolveKakao("FAKE-1001", "DEV-KAKAO-DOWN", 37.5725, 126.9765) }).isEqualTo("KAKAO502")
		assertThat(errorCode { service.search(USER, "DEV-KAKAO-DOWN", null, null) }).isEqualTo("KAKAO502")
	}

	// ---- 이미 있는 장소(resolveExisting)

	@Test
	@DisplayName("placeId로 고르면 장소의 값을 그대로 쓰고, 없거나 비활성이면 PLACE404다")
	fun resolveExisting() {
		val questDate = LocalDate.of(2026, 12, 18)
		val id = savePlace("fx-existing-1", "기존카페", "CAFE", radius = 120, lat = 37.58, lng = 126.98)
		val p = service.resolveExisting(id, questDate)
		assertThat(p.placeId).isEqualTo(id)
		assertThat(p.kakaoPlaceId).isEqualTo("fx-existing-1")
		assertThat(p.name).isEqualTo("기존카페")
		assertThat(p.radiusM).isEqualTo(120)
		assertThat(p.categoryCode).isEqualTo("CAFE")

		val inactive = savePlace("fx-existing-2", "폐업카페", "CAFE", radius = 120, lat = 37.58, lng = 126.98, active = false)
		assertThat(errorCode { service.resolveExisting(inactive, questDate) }).isEqualTo("PLACE404")
		assertThat(errorCode { service.resolveExisting(987654321L, questDate) }).isEqualTo("PLACE404")
	}

	@Test
	@DisplayName("기간 한정 장소(행사)는 수행일이 기간 안일 때만 고를 수 있다: 시작일과 종료일 당일은 되고, 그 밖의 날은 PLACE404다")
	fun resolveExistingEventPeriod() {
		val from = LocalDate.of(2026, 12, 12)
		val until = LocalDate.of(2026, 12, 25)
		val id = savePlace("fx-event-1", "겨울축제", "EVENT", radius = 300, lat = 37.58, lng = 126.98, from = from, until = until)

		for (date in listOf(from, from.plusDays(3), until)) {
			val p = service.resolveExisting(id, date)
			assertThat(p.placeId).isEqualTo(id)
			assertThat(p.radiusM).isEqualTo(300)
			assertThat(p.categoryCode).isEqualTo("EVENT")
		}
		assertThat(errorCode { service.resolveExisting(id, from.minusDays(1)) }).isEqualTo("PLACE404")
		assertThat(errorCode { service.resolveExisting(id, until.plusDays(1)) }).isEqualTo("PLACE404")

		// 비활성이면 기간 안이어도 PLACE404다
		val closed = savePlace("fx-event-2", "취소된축제", "EVENT", radius = 300, lat = 37.58, lng = 126.98, active = false, from = from, until = until)
		assertThat(errorCode { service.resolveExisting(closed, from) }).isEqualTo("PLACE404")
	}

	// ---- 후보 검색(search) 입력 검증

	@Test
	@DisplayName("검색 입력 검증(COMMON400): 검색어 누락, 공백뿐, 51자, lat만 또는 lng만, 범위 밖 좌표")
	fun searchValidation() {
		assertThat(errorFields { service.search(USER, null, null, null) }).containsExactly("query")
		assertThat(errorFields { service.search(USER, "   ", null, null) }).containsExactly("query")
		assertThat(errorFields { service.search(USER, "가".repeat(51), null, null) }).containsExactly("query")
		assertThat(errorFields { service.search(USER, "경복궁", 37.5, null) }).containsExactly("lng")
		assertThat(errorFields { service.search(USER, "경복궁", null, 126.9) }).containsExactly("lat")
		assertThat(errorFields { service.search(USER, "경복궁", 91.0, 181.0) }).containsExactlyInAnyOrder("lat", "lng")
		assertThat(errorFields { service.search(USER, "경복궁", Double.NaN, 126.9) }).containsExactly("lat")
		// 50자는 된다
		assertThat(service.search(USER, "가".repeat(50), null, null).candidates).isEmpty()
	}

	@Test
	@DisplayName("검색어 앞뒤 공백은 잘라서 찾는다")
	fun searchTrimsQuery() {
		assertThat(service.search(USER, "  경복궁  ", null, null).candidates.map { it.kakaoPlaceId }).containsExactly("18619553")
	}
}
