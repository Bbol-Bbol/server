package com.bbolbbol.server.domain.completion

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.place.service.PlaceUserStateProvider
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
import java.time.LocalDateTime

/**
 * 장소 상세의 "오늘 이 장소에서 한 인증"(PlaceUserStateProvider.todayCompletion, 구현은 completion 도메인).
 * 인증한 뒤 의뢰서를 다시 열어도 앱이 사진 올리기와 카드 공유에 쓸 인증 번호, 사진 여부, 사진 보너스 마감을 알 수 있게 한다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class TodayCompletionProviderTest {

	@Autowired lateinit var provider: PlaceUserStateProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var clock: MutableClock

	private lateinit var fx: DbFixture
	private var me = 0L
	private var placeId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst("2026-11-10T14:30:00")
		me = fx.user()
		placeId = fx.place("HERITAGE", "궁")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun at(text: String): LocalDateTime = LocalDateTime.parse(text)

	@Test
	@DisplayName("오늘 인증하지 않았으면 null이다(어제 인증이나 남의 오늘 인증은 보지 않는다)")
	fun nullWhenNotToday() {
		val other = fx.user()
		fx.completion(me, placeId, at("2026-11-09T14:00:00"))
		fx.completion(other, placeId, at("2026-11-10T13:00:00"))

		assertThat(provider.todayCompletion(me, placeId)).isNull()
	}

	@Test
	@DisplayName("오늘 첫 방문: 인증 번호, 인증 시각, 사진 없음, 마감은 인증 + 1시간")
	fun firstVisitToday() {
		val cid = fx.completion(me, placeId, at("2026-11-10T14:10:00"))

		val today = provider.todayCompletion(me, placeId)!!

		assertThat(today.completionId).isEqualTo(cid)
		assertThat(today.completedAt).isEqualTo(at("2026-11-10T14:10:00"))
		assertThat(today.photoUploaded).isFalse()
		assertThat(today.photoDeadline).isEqualTo(at("2026-11-10T15:10:00"))
	}

	@Test
	@DisplayName("사진을 올렸으면 photoUploaded가 true다")
	fun photoUploaded() {
		val cid = fx.completion(me, placeId, at("2026-11-10T14:10:00"))
		jdbc.update("UPDATE completions SET photo_key = 'completions/today.jpg', photo_uploaded_at = ? WHERE id = ?", at("2026-11-10T14:20:00"), cid)

		assertThat(provider.todayCompletion(me, placeId)!!.photoUploaded).isTrue()
	}

	@Test
	@DisplayName("재방문은 사진 마감이 없어서 photoDeadline이 null이다")
	fun revisitHasNoDeadline() {
		fx.completion(me, placeId, at("2026-11-08T10:00:00"))
		val cid = fx.completion(me, placeId, at("2026-11-10T09:00:00"), point = 150, firstVisit = false)

		val today = provider.todayCompletion(me, placeId)!!

		assertThat(today.completionId).isEqualTo(cid)
		assertThat(today.photoDeadline).isNull()
	}

	@Test
	@DisplayName("마감이 지나도 오늘 인증이면 그대로 돌려준다(마감 지남은 앱이 photoDeadline으로 판단)")
	fun afterDeadlineStillReturned() {
		val cid = fx.completion(me, placeId, at("2026-11-10T09:00:00"))

		val today = provider.todayCompletion(me, placeId)!!

		assertThat(today.completionId).isEqualTo(cid)
		assertThat(today.photoDeadline).isEqualTo(at("2026-11-10T10:00:00"))
	}
}
