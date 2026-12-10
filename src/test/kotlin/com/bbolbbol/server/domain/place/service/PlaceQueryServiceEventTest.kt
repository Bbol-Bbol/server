package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate

/**
 * 다른 도메인이 쓰는 장소 조회([PlaceQueryService])가 기간 한정 장소(행사)를 조회 종류마다 맞게 다루는지 본다(H2).
 * 행사는 2026-12-12 ~ 2026-12-25. 지금 열린 장소 조회는 기간 밖에서 비고, 활성 장소 조회(한줄평용)와 기록용 조회는 끝난 행사도 돌려준다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceQueryServiceEventTest {

	@Autowired lateinit var service: PlaceQueryService
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var clock: MutableClock

	private lateinit var fx: DbFixture
	private val from: LocalDate = LocalDate.of(2026, 12, 12)
	private val until: LocalDate = LocalDate.of(2026, 12, 25)

	private var eventId = 0L
	private var parkId = 0L
	private var inactiveId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		eventId = fx.place("EVENT", "겨울축제", availableFrom = from, availableUntil = until)
		parkId = fx.place("PARK", "늘열린공원")
		inactiveId = fx.place("CAFE", "폐업카페", active = false)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun kakaoIdOf(placeId: Long): String =
		jdbc.queryForObject("SELECT kakao_place_id FROM places WHERE id = ?", String::class.java, placeId)!!

	@Test
	@DisplayName("인증 대상(findCompletionTarget, completionTargets)과 카카오 id 조회는 오늘이 기간 안일 때만 행사를 돌려준다(시작일, 종료일 당일 포함)")
	fun openNowLookups() {
		val ids = listOf(eventId, parkId, inactiveId)
		val kakaoIds = ids.map(::kakaoIdOf)
		for ((at, open) in listOf(
			"2026-12-11T23:59:59" to false, "2026-12-12T00:00:00" to true, "2026-12-18T12:00:00" to true,
			"2026-12-25T23:59:59" to true, "2026-12-26T00:00:00" to false,
		)) {
			clock.setKst(at)
			val expected = if (open) setOf(eventId, parkId) else setOf(parkId)
			assertThat(service.findCompletionTarget(eventId) != null).describedAs("findCompletionTarget $at").isEqualTo(open)
			assertThat(service.completionTargets(ids).keys).describedAs("completionTargets $at").isEqualTo(expected)
			assertThat(service.findSnapshotsByKakaoIds(kakaoIds).values.map { it.placeId }.toSet())
				.describedAs("findSnapshotsByKakaoIds $at").isEqualTo(expected)
			// 랭킹용 조회는 모든 장소를 돌려주고 지금 열린 곳만 openToday로 표시한다
			val ranking = service.rankingBriefs(ids)
			assertThat(ranking.keys).describedAs("rankingBriefs $at").containsExactlyInAnyOrderElementsOf(ids)
			assertThat(ranking.filterValues { it.openToday }.keys).describedAs("rankingBriefs openToday $at").isEqualTo(expected)
			// 기간이 없는 장소와 비활성 장소는 날짜와 상관없다
			assertThat(service.findCompletionTarget(parkId)).isNotNull()
			assertThat(service.findCompletionTarget(inactiveId)).isNull()
		}
		clock.setKst("2026-12-18T12:00:00")
		val target = service.findCompletionTarget(eventId)!!
		assertThat(target.rewardPoint).isEqualTo(500)
		assertThat(target.categoryCode).isEqualTo("EVENT")
	}

	@Test
	@DisplayName("findSnapshotOpenOn은 오늘이 아니라 준 날짜로 본다: 그 날짜가 기간 안이면 행사 시작 전에도 돌려주고, 기간 밖이면 행사 중에도 null이다")
	fun snapshotOpenOnGivenDate() {
		clock.setKst("2026-12-01T12:00:00") // 행사 전
		assertThat(service.findSnapshotOpenOn(eventId, from)?.placeId).isEqualTo(eventId)
		assertThat(service.findSnapshotOpenOn(eventId, until)?.placeId).isEqualTo(eventId)
		assertThat(service.findSnapshotOpenOn(eventId, from.minusDays(1))).isNull()

		clock.setKst("2026-12-18T12:00:00") // 행사 중
		assertThat(service.findSnapshotOpenOn(eventId, until.plusDays(1))).isNull()
		assertThat(service.findSnapshotOpenOn(parkId, until.plusDays(1))?.placeId).isEqualTo(parkId)
		assertThat(service.findSnapshotOpenOn(inactiveId, from)).isNull()
	}

	@Test
	@DisplayName("끝난 행사도 활성 장소 조회(findSnapshot, 한줄평용)와 기록용 조회(briefs, rankingBriefs)에는 그대로 나온다. rankingBriefs는 지금 열리지 않았다고 표시한다")
	fun endedEventStaysInRecordLookups() {
		clock.setKst("2026-12-26T00:00:00")
		assertThat(service.findCompletionTarget(eventId)).isNull()

		assertThat(service.findSnapshot(eventId)?.placeId).isEqualTo(eventId)
		assertThat(service.findSnapshot(inactiveId)).isNull()

		val briefs = service.briefs(listOf(eventId, parkId, inactiveId))
		assertThat(briefs.keys).containsExactlyInAnyOrder(eventId, parkId, inactiveId)
		assertThat(briefs.getValue(eventId).name).startsWith("겨울축제")
		assertThat(briefs.getValue(eventId).categoryCode).isEqualTo("EVENT")
		assertThat(briefs.getValue(eventId).categoryName).isEqualTo("행사")

		val ranking = service.rankingBriefs(listOf(eventId, inactiveId))
		assertThat(ranking.getValue(eventId).active).isTrue()
		assertThat(ranking.getValue(eventId).openToday).isFalse()
		assertThat(ranking.getValue(eventId).rewardPoint).isEqualTo(500)
		assertThat(ranking.getValue(inactiveId).active).isFalse()
		assertThat(ranking.getValue(inactiveId).openToday).isFalse()
	}

	@Test
	@DisplayName("EVENT는 아는 카테고리다(V705)")
	fun eventCategoryExists() {
		assertThat(service.isKnownCategory("EVENT")).isTrue()
		assertThat(service.placeIdsByCategory("EVENT")).contains(eventId)
	}
}
