package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.dto.BadgeType
import com.bbolbbol.server.domain.place.dto.RecommendationListResponse
import com.bbolbbol.server.domain.place.dto.SectionType
import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.entity.PlaceCategory
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.test.util.ReflectionTestUtils
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceRecommendationServiceTest {

	private val cafe = PlaceCategory("CAFE", "카페", 100)
	private val park = PlaceCategory("PARK", "공원", 100)

	private fun place(
		id: Long, dLat: Double, hot: HotType? = HotType.CURATED, reward: Int? = null, category: PlaceCategory = cafe,
		from: LocalDate? = null, until: LocalDate? = null,
	) = Place(
		category = category, name = "p$id", address = "a", roadAddress = null, phone = null,
		lat = 37.5 + dLat, lng = 127.0, radiusM = 100, notifyRadiusM = 200, rewardPoint = reward,
		kakaoPlaceId = "k$id", kakaoPlaceUrl = "https://place.map.kakao.com/$id", hotType = hot, active = true,
		availableFrom = from, availableUntil = until,
	).also { ReflectionTestUtils.setField(it, "id", id) }

	private fun state(visited: Boolean = false, today: Boolean = false, popular: Boolean = false) =
		PlaceUserState(visited, today, 0, null, popular)

	private val noProfile = RecommendationProfile(null, null, emptyList())
	private val now = LocalDateTime.of(2026, 12, 1, 12, 0)
	private val clock = Clock.fixed(now.atZone(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"))

	/** 수락 공급원이 불릴 때마다 받은 장소 id 묶음을 기록한다(장소마다가 아니라 한 번에 묻는지 확인용). */
	private val acceptanceCalls = mutableListOf<Set<Long>>()

	/** 인기 공급원 호출 기록: (ageGroup, gender, since, minUsers) */
	private val popularityCalls = mutableListOf<List<Any?>>()

	/** findInBox 호출 기록: (minLat, maxLat, minLng, maxLng) */
	private val boxCalls = mutableListOf<List<Double>>()

	/**
	 * findInBox만 흉내 낸다: 바운딩 박스 안의 그날 열린 장소를 돌려준다(추천은 카테고리로 거르지 않으므로 카테고리 인자는 무시).
	 * 마지막 인자(today)는 Clock의 오늘이어야 한다.
	 */
	private fun repo(places: List<Place>) = Proxy.newProxyInstance(
		PlaceRepository::class.java.classLoader, arrayOf(PlaceRepository::class.java),
	) { _, m, args ->
		if (m.name != "findInBox") throw UnsupportedOperationException(m.name)
		val (minLat, maxLat, minLng, maxLng) = args.take(4).map { it as Double }
		assertEquals(true, args[4])
		val today = args[6] as LocalDate
		assertEquals(now.toLocalDate(), today)
		boxCalls += listOf(minLat, maxLat, minLng, maxLng)
		places.filter { it.isOpenOn(today) && it.lat in minLat..maxLat && it.lng in minLng..maxLng }
	} as PlaceRepository

	private fun service(
		places: List<Place>,
		states: Map<Long, PlaceUserState> = emptyMap(),
		accepted: Set<Long> = emptySet(),
		profile: RecommendationProfile = noProfile,
		popular: Map<Pair<String?, String?>, Map<Long, Long>> = emptyMap(),
		properties: RecommendationProperties = RecommendationProperties(),
	) = PlaceRecommendationService(
		repo(places),
		RecommendationContextFactory(
			object : RecommendationProfileProvider {
				override fun profileOf(userId: Long) = profile
			},
			object : PlacePopularityProvider {
				override fun popularPlaces(ageGroup: String?, gender: String?, since: LocalDateTime, minUsers: Int): Map<Long, Long> {
					popularityCalls += listOf(ageGroup, gender, since, minUsers)
					return popular[ageGroup to gender] ?: emptyMap()
				}
			},
			clock,
		),
		object : PlaceUserStateProvider {
			override fun statesFor(userId: Long, placeIds: Collection<Long>) =
				placeIds.associateWith { states[it] ?: state() }

			override fun todayCompletion(userId: Long, placeId: Long) = null
		},
		object : PlaceAcceptanceProvider {
			override fun inProgressPlaceIds(userId: Long, placeIds: Collection<Long>): Set<Long> {
				acceptanceCalls += placeIds.toSet()
				return accepted intersect placeIds.toSet()
			}
		},
		properties,
		clock,
	)

	private val cond = RecommendationCondition(37.5, 127.0, 5)

	private fun RecommendationListResponse.section(type: SectionType) = sections.single { it.type == type }
	private fun RecommendationListResponse.ids(type: SectionType) = section(type).places.map { it.placeId }

	@Test
	@DisplayName("조건 기본값 size 3, 경계 1과 10 허용")
	fun conditionDefaults() {
		assertEquals(3, RecommendationCondition.validated(37.5, 127.0, null).size)
		assertEquals(1, RecommendationCondition.validated(37.5, 127.0, 1).size)
		assertEquals(10, RecommendationCondition.validated(37.5, 127.0, 10).size)
	}

	@Test
	@DisplayName("조건 오류: lat/lng 누락, 범위, size 범위는 COMMON400")
	fun conditionErrors() {
		listOf(
			Triple(null, 127.0, 5), Triple(37.5, null, 5), Triple(37.5, 127.0, 0),
			Triple(37.5, 127.0, 11), Triple(91.0, 127.0, null),
		).forEach { (a, b, c) ->
			val e = assertThrows<BusinessException> { RecommendationCondition.validated(a, b, c) }
			assertEquals(CommonErrorCode.INVALID_INPUT, e.errorCode)
		}
	}

	@Test
	@DisplayName("온보딩 정보가 없으면 뽈뽈 추천 구역만 나오고 인기 집계도 묻지 않는다")
	fun noProfileOnlyCurated() {
		val r = service(listOf(place(1, 0.001), place(2, 0.002, hot = null))).recommend(1, cond)
		assertEquals(listOf(SectionType.CURATED), r.sections.map { it.type })
		assertEquals("뽈뽈 추천", r.section(SectionType.CURATED).title)
		assertNull(r.section(SectionType.CURATED).category)
		assertEquals(listOf(1L), r.ids(SectionType.CURATED))
		assertTrue(popularityCalls.isEmpty())
	}

	@Test
	@DisplayName("뽈뽈 추천: 거리순, 같으면 id순")
	fun byDistanceThenId() {
		val r = service(listOf(place(3, 0.0045), place(1, 0.0009), place(2, 0.0009))).recommend(1, cond)
		assertEquals(listOf(1L, 2L, 3L), r.ids(SectionType.CURATED))
		assertEquals(listOf(100L, 100L, 500L), r.section(SectionType.CURATED).places.map { it.distance })
	}

	@Test
	@DisplayName("뽈뽈 추천: 안 가본 곳이 가까운 가본 곳보다 먼저, 오늘 인증한 곳은 맨 뒤")
	fun unvisitedFirstCompletedLast() {
		val ps = listOf(place(1, 0.0009), place(2, 0.0045), place(3, 0.0001))
		val states = mapOf(1L to state(visited = true), 3L to state(visited = true, today = true))
		val places = service(ps, states).recommend(1, cond).section(SectionType.CURATED).places
		assertEquals(listOf(2L, 1L, 3L), places.map { it.placeId })
		assertTrue(places.last().isCompleted)
		assertTrue(places.last().reason.contains("오늘"))
	}

	@Test
	@DisplayName("구역마다 size만큼 자르고, 장소가 없는 구역은 빠진다(후보가 없으면 빈 sections)")
	fun sizeAndEmpty() {
		val ps = (1L..4L).map { place(it, it * 0.001) }
		assertEquals(2, service(ps).recommend(1, RecommendationCondition(37.5, 127.0, 2)).ids(SectionType.CURATED).size)
		assertTrue(service(emptyList()).recommend(1, cond).sections.isEmpty())
	}

	@Test
	@DisplayName("구역 순서: 연령대+성별 → 관심 카테고리(고른 순서) → 연령대 → 성별 → 뽈뽈 추천, 제목과 category")
	fun sectionOrderAndTitles() {
		val ps = listOf(place(1, 0.001), place(2, 0.002, hot = null, category = park), place(3, 0.003, hot = null))
		val r = service(
			ps,
			profile = RecommendationProfile("TWENTIES", "MALE", listOf("PARK", "CAFE")),
			popular = mapOf(("TWENTIES" to "MALE") to mapOf(3L to 3L), ("TWENTIES" to null) to mapOf(3L to 5L), (null to "MALE") to mapOf(2L to 4L)),
		).recommend(1, cond)
		assertEquals(
			listOf(SectionType.AGE_GENDER, SectionType.INTEREST, SectionType.INTEREST, SectionType.AGE, SectionType.GENDER, SectionType.CURATED),
			r.sections.map { it.type },
		)
		assertEquals(
			listOf("20대 남성에게 인기", "공원 추천", "카페 추천", "20대에게 인기", "남성에게 인기", "뽈뽈 추천"),
			r.sections.map { it.title },
		)
		assertEquals(listOf(null, "PARK", "CAFE", null, null, null), r.sections.map { it.category })
		assertEquals(listOf(1L, 3L), r.sections[2].places.map { it.placeId }) // 카페 구역: 거리순
		assertEquals("20대 남성이 많이 방문했어요", r.section(SectionType.AGE_GENDER).places.single().reason)
		assertEquals("20대가 많이 방문했어요", r.section(SectionType.AGE).places.single().reason)
		assertEquals("남성이 많이 방문했어요", r.section(SectionType.GENDER).places.single().reason)
		assertEquals("관심 있는 공원 장소예요", r.sections[1].places.single().reason)
	}

	@Test
	@DisplayName("인기 집계는 최근 30일, 최소 3명으로 아는 그룹만 묻는다")
	fun popularityQuery() {
		service(listOf(place(1, 0.001)), profile = RecommendationProfile("THIRTIES", "FEMALE", emptyList())).recommend(1, cond)
		val since = now.minusDays(30)
		assertEquals<List<List<Any?>>>(
			listOf(listOf("THIRTIES", "FEMALE", since, 3), listOf("THIRTIES", null, since, 3), listOf(null, "FEMALE", since, 3)),
			popularityCalls,
		)
	}

	@Test
	@DisplayName("인기 구역 순서: 오늘 인증한 곳은 뒤로 → 인증한 사용자가 많은 순 → 가까운 순")
	fun popularOrder() {
		val ps = listOf(place(1, 0.001), place(2, 0.002), place(3, 0.003), place(4, 0.004))
		val r = service(
			ps,
			states = mapOf(1L to state(visited = true, today = true)),
			profile = RecommendationProfile("TWENTIES", null, emptyList()),
			popular = mapOf(("TWENTIES" to null) to mapOf(1L to 9L, 2L to 3L, 3L to 5L, 4L to 3L)),
		).recommend(1, cond)
		assertEquals(listOf(3L, 2L, 4L, 1L), r.ids(SectionType.AGE))
		assertEquals("오늘 이미 다녀온 곳이에요", r.section(SectionType.AGE).places.last().reason)
		// 성별을 모르면 성별 구역과 연령대+성별 구역이 없다
		assertEquals(listOf(SectionType.AGE, SectionType.CURATED), r.sections.map { it.type })
	}

	@Test
	@DisplayName("비공개(UNDISCLOSED)나 모르는 값은 인기 구역에서 뺀다")
	fun undisclosedSkipsDemographics() {
		val r = service(
			listOf(place(1, 0.001)),
			profile = RecommendationProfile("UNDISCLOSED", "UNDISCLOSED", listOf("CAFE")),
		).recommend(1, cond)
		assertEquals(listOf(SectionType.INTEREST, SectionType.CURATED), r.sections.map { it.type })
		assertTrue(popularityCalls.isEmpty())
	}

	@Test
	@DisplayName("배지: 해당하는 근거 전부, 정해진 순서, 어느 구역에서나 같다")
	fun badges() {
		val r = service(
			listOf(place(1, 0.001)),
			profile = RecommendationProfile("FIFTIES_PLUS", "FEMALE", listOf("CAFE")),
			popular = mapOf(("FIFTIES_PLUS" to "FEMALE") to mapOf(1L to 3L), ("FIFTIES_PLUS" to null) to mapOf(1L to 3L), (null to "FEMALE") to mapOf(1L to 3L)),
		).recommend(1, cond)
		val expected = listOf(
			BadgeType.AGE_GENDER_POPULAR to "50대 이상 여성 인기",
			BadgeType.AGE_POPULAR to "50대 이상 인기",
			BadgeType.GENDER_POPULAR to "여성 인기",
			BadgeType.INTEREST to "카페",
			BadgeType.CURATED to "뽈뽈 추천",
		)
		assertEquals(5, r.sections.size)
		r.sections.forEach { s -> assertEquals(expected, s.places.single().badges.map { it.type to it.label }) }
		assertEquals("50대 이상이 많이 방문했어요", r.section(SectionType.AGE).places.single().reason)
	}

	@Test
	@DisplayName("점수와 hotType 매핑: 장소 점수 우선, POPULAR 우선, 재방문 50%")
	fun mapping() {
		val places = service(
			listOf(place(1, 0.001, reward = 300), place(2, 0.002)),
			mapOf(1L to state(visited = true), 2L to state(popular = true)),
		).recommend(1, cond).section(SectionType.CURATED).places
		val popular = places[0] // 안 가본 곳이 먼저
		val visited = places[1]
		assertEquals(300, visited.rewardPoint)
		assertEquals(150, visited.expectedPoint)
		assertEquals(HotType.CURATED, visited.hotType)
		assertEquals(HotType.POPULAR, popular.hotType)
		assertTrue(popular.isHot)
	}

	@Test
	@DisplayName("isAccepted는 수락 공급원이 준 장소만 true이고 추천 순서를 바꾸지 않는다")
	fun acceptedFlag() {
		val ps = listOf(place(1, 0.001), place(2, 0.002), place(3, 0.003))
		val places = service(ps, accepted = setOf(2L, 3L)).recommend(1, cond).section(SectionType.CURATED).places
		assertEquals(listOf(1L, 2L, 3L), places.map { it.placeId })
		assertEquals(listOf(false, true, true), places.map { it.isAccepted })
	}

	@Test
	@DisplayName("수락 여부는 응답에 담을 장소만 모든 구역을 묶어 한 번에 묻는다")
	fun acceptanceAskedOnce() {
		val ps = (1L..4L).map { place(it, it * 0.001) }
		service(ps, profile = RecommendationProfile(null, null, listOf("CAFE"))).recommend(1, RecommendationCondition(37.5, 127.0, 2))
		assertEquals(listOf(setOf(1L, 2L)), acceptanceCalls)
	}

	// ---- 후보 반경(기본 2km, 못 채운 구역만 3km)
	// 위도 0.009도는 약 1km다(경도는 그대로).

	@Test
	@DisplayName("반경: 2km 안에서 size개를 채우면 2km 밖 장소는 안 가본 곳이어도 고르지 않는다")
	fun radiusLimitsCandidates() {
		// 1은 1.5km 가본 곳, 2는 2.5km 안 가본 곳. 반경이 없으면 안 가본 2가 먼저 나온다.
		val ps = listOf(place(1, 0.0135), place(2, 0.0225))
		val r = service(ps, states = mapOf(1L to state(visited = true))).recommend(1, RecommendationCondition(37.5, 127.0, 1))
		assertEquals(listOf(1L), r.ids(SectionType.CURATED))
		assertEquals(1501L, r.section(SectionType.CURATED).places.single().distance)
	}

	@Test
	@DisplayName("반경: 2km 안에서 size개를 못 채운 구역만 3km 안 후보로 다시 고르고, 구역 안 순서 규칙은 그대로다")
	fun fallbackOnlyForShortSection() {
		// 카페 1(0.5km, 일반), 카페 2(1.9km, 가본 곳), 공원 3(2.5km, 일반), 카페 4(2.9km), 카페 5(3.5km, 3km 밖). 일반이 아닌 곳은 뽈뽈 추천
		val ps = listOf(
			place(1, 0.0045, hot = null), place(2, 0.0171), place(3, 0.0225, hot = null, category = park),
			place(4, 0.0261), place(5, 0.0315),
		)
		val r = service(
			ps,
			states = mapOf(2L to state(visited = true)),
			profile = RecommendationProfile(null, null, listOf("CAFE", "PARK")),
		).recommend(1, RecommendationCondition(37.5, 127.0, 2))
		// 카페 구역은 2km 안 1, 2로 2개를 채워서 2.9km의 4는 안 나온다
		assertEquals(listOf(1L, 2L), r.sections.single { it.category == "CAFE" }.places.map { it.placeId })
		// 공원 구역은 2km 안에 없어 3km 안의 3을 쓴다
		assertEquals(listOf(3L), r.sections.single { it.category == "PARK" }.places.map { it.placeId })
		// 뽈뽈 추천은 2km 안이 2 하나뿐이라 3km 안에서 다시 고른다: 안 가본 4가 가본 2보다 먼저(순서 규칙 그대로), 3.5km의 5는 없다
		assertEquals(listOf(4L, 2L), r.ids(SectionType.CURATED))
	}

	@Test
	@DisplayName("반경: 인기 구역도 2km 안에서 못 채우면 3km 안에서 사용자 수 순으로 다시 고른다")
	fun popularFallback() {
		val ps = listOf(place(1, 0.0090), place(2, 0.0225), place(3, 0.0315))
		val r = service(
			ps,
			profile = RecommendationProfile("TWENTIES", null, emptyList()),
			popular = mapOf(("TWENTIES" to null) to mapOf(1L to 3L, 2L to 7L, 3L to 9L)),
		).recommend(1, RecommendationCondition(37.5, 127.0, 3))
		// 3.5km의 3은 사용자가 가장 많아도 후보가 아니다. 2.5km의 2가 1km의 1보다 많아서 먼저다.
		assertEquals(listOf(2L, 1L), r.ids(SectionType.AGE))
	}

	@Test
	@DisplayName("반경: 3km 안에도 후보가 없는 구역은 빠진다(인기 집계에 있어도 3km 밖이면 후보가 아니다)")
	fun farSectionsDropped() {
		// 카페 1만 3km 안(1km). 공원 2와 인기 장소 3은 3.5km.
		val ps = listOf(place(1, 0.0090, hot = null), place(2, 0.0315, category = park), place(3, 0.0315))
		val r = service(
			ps,
			profile = RecommendationProfile("TWENTIES", "MALE", listOf("PARK", "CAFE")),
			popular = mapOf(("TWENTIES" to "MALE") to mapOf(3L to 5L), ("TWENTIES" to null) to mapOf(3L to 5L), (null to "MALE") to mapOf(3L to 5L)),
		).recommend(1, cond)
		assertEquals(listOf(SectionType.INTEREST), r.sections.map { it.type })
		assertEquals("CAFE", r.sections.single().category)
		assertTrue(service(listOf(place(9, 0.0315))).recommend(1, cond).sections.isEmpty())
	}

	@Test
	@DisplayName("기간 한정 장소(행사): 오늘(Clock)이 기간 안인 것만 후보이고, 카드에 기간이 담기며 EVENT 배지(종료일)가 맨 앞에 붙는다")
	fun eventPlaces() {
		val event = PlaceCategory("EVENT", "행사", 500)
		val today = now.toLocalDate() // 2026-12-01
		val ps = listOf(
			place(1, 0.001),
			place(2, 0.002, category = event, from = today, until = LocalDate.of(2026, 12, 25)), // 오늘 시작
			place(3, 0.003, category = event, from = today.plusDays(1), until = LocalDate.of(2026, 12, 10)), // 내일 시작
			place(4, 0.004, category = event, from = LocalDate.of(2026, 11, 1), until = today.minusDays(1)), // 어제 끝남
			place(5, 0.005, category = event, from = LocalDate.of(2026, 11, 20), until = today), // 오늘 끝남
			place(6, 0.006, category = event, from = LocalDate.of(2026, 11, 20)), // 종료일 없음
		)
		val cards = service(ps, profile = RecommendationProfile(null, null, listOf("EVENT"))).recommend(1, RecommendationCondition(37.5, 127.0, 10))
		assertEquals(listOf(SectionType.INTEREST, SectionType.CURATED), cards.sections.map { it.type })
		assertEquals("행사 추천", cards.section(SectionType.INTEREST).title)
		assertEquals(listOf(2L, 5L, 6L), cards.ids(SectionType.INTEREST))
		assertEquals(listOf(1L, 2L, 5L, 6L), cards.ids(SectionType.CURATED))

		val curated = cards.section(SectionType.CURATED).places.associateBy { it.placeId }
		assertEquals(listOf(BadgeType.CURATED to "뽈뽈 추천"), curated.getValue(1).badges.map { it.type to it.label })
		assertNull(curated.getValue(1).availableFrom)
		assertNull(curated.getValue(1).availableUntil)
		assertEquals(
			listOf(BadgeType.EVENT to "12/25까지", BadgeType.INTEREST to "행사", BadgeType.CURATED to "뽈뽈 추천"),
			curated.getValue(2).badges.map { it.type to it.label },
		)
		assertEquals(today, curated.getValue(2).availableFrom)
		assertEquals(LocalDate.of(2026, 12, 25), curated.getValue(2).availableUntil)
		assertEquals(500, curated.getValue(2).rewardPoint)
		assertEquals(BadgeType.EVENT to "12/1까지", curated.getValue(5).badges.first().let { it.type to it.label })
		// 종료일이 없으면 EVENT 배지가 없다
		assertEquals(listOf(BadgeType.INTEREST, BadgeType.CURATED), curated.getValue(6).badges.map { it.type })
		assertNull(curated.getValue(6).availableUntil)
	}

	@Test
	@DisplayName("반경: 설정값을 따른다(기본 2km/3km 대신 0.5km/1km), DB 조회는 보충 반경의 바운딩 박스 한 번")
	fun radiusFromProperties() {
		val ps = listOf(place(1, 0.0036), place(2, 0.0072), place(3, 0.0135))
		val props = RecommendationProperties(radiusM = 500, fallbackRadiusM = 1000)
		// 0.5km 안은 1(0.4km) 하나라 size 2를 못 채워 1km 안에서 다시 고른다. 1.5km의 3은 기본값이면 나오지만 여기서는 빠진다.
		val r = service(ps, properties = props).recommend(1, RecommendationCondition(37.5, 127.0, 2))
		assertEquals(listOf(1L, 2L), r.ids(SectionType.CURATED))
		val box = GeoDistance.boundingBox(37.5, 127.0, 1000.0)
		assertEquals(listOf(listOf(box.minLat, box.maxLat, box.minLng, box.maxLng)), boxCalls)
		// size 1이면 0.5km 안에서 채운다
		assertEquals(listOf(1L), service(ps, properties = props).recommend(1, RecommendationCondition(37.5, 127.0, 1)).ids(SectionType.CURATED))
	}

	@Test
	@DisplayName("반경 설정 검증: 기본 반경은 0보다 크고 보충 반경은 기본 반경 이상이어야 한다")
	fun propertiesValidation() {
		assertEquals(RecommendationProperties(2000, 3000), RecommendationProperties())
		RecommendationProperties(2000, 2000) // 같으면 보충 없이 2km만 쓴다
		assertThrows<IllegalArgumentException> { RecommendationProperties(0, 3000) }
		assertThrows<IllegalArgumentException> { RecommendationProperties(2000, 1000) }
	}
}
