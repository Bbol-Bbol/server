package com.bbolbbol.server.domain.place.controller

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

/**
 * GET /places/{placeId}의 todayCompletion(오늘 이 장소에서 한 내 인증). 인증한 뒤 의뢰서를 다시 열어도
 * 사진 올리기와 인증 카드에 쓸 completionId, 사진 여부, 사진 보너스 마감을 알 수 있다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceDetailTodayCompletionApiTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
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

	private fun detail(): ResultActions =
		mvc.perform(get("/places/$placeId").header("Authorization", "Bearer ${jwt.createAccessToken(me)}"))

	@Test
	@DisplayName("오늘 인증했으면 todayCompletion에 인증 번호, 시각, 사진 여부, 마감이 담긴다")
	fun todayCompletionFilled() {
		val cid = fx.completion(me, placeId, LocalDateTime.of(2026, 11, 10, 14, 10))

		detail()
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.isCompleted").value(true))
			.andExpect(jsonPath("$.data.todayCompletion.completionId").value(cid))
			.andExpect(jsonPath("$.data.todayCompletion.completedAt").value("2026-11-10T14:10:00"))
			.andExpect(jsonPath("$.data.todayCompletion.photoUploaded").value(false))
			.andExpect(jsonPath("$.data.todayCompletion.photoDeadline").value("2026-11-10T15:10:00"))
	}

	@Test
	@DisplayName("사진을 올렸으면 photoUploaded가 true다")
	fun photoUploaded() {
		val cid = fx.completion(me, placeId, LocalDateTime.of(2026, 11, 10, 14, 10))
		jdbc.update("UPDATE completions SET photo_key = 'completions/detail.jpg', photo_uploaded_at = ? WHERE id = ?", LocalDateTime.of(2026, 11, 10, 14, 20), cid)

		detail().andExpect(jsonPath("$.data.todayCompletion.photoUploaded").value(true))
	}

	@Test
	@DisplayName("날짜가 바뀌면(어제 인증만 있으면) todayCompletion은 null이다")
	fun nullNextDay() {
		fx.completion(me, placeId, LocalDateTime.of(2026, 11, 10, 14, 10))
		clock.setKst("2026-11-11T09:00:00")

		detail()
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.isCompleted").value(false))
			.andExpect(jsonPath("$.data.todayCompletion").value(null as Any?))
	}
}
