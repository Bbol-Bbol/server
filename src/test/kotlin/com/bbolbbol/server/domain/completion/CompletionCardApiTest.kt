package com.bbolbbol.server.domain.completion

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

/** GET /completions/{completionId}/card 통합 테스트(H2). 값 계산은 [CompletionCardServiceTest]가 자세히 본다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CompletionCardApiTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var userId = 0L
	private var placeId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		userId = fx.user("카드러")
		placeId = fx.place("HERITAGE", "궁")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun auth(id: Long = userId) = "Bearer ${jwt.createAccessToken(id)}"

	@Test
	@DisplayName("내 인증 카드: 200과 카드 값(isFirstVisit 키, 장소는 구 이름까지만)")
	fun success() {
		val cid = fx.completion(userId, placeId, LocalDateTime.of(2026, 11, 10, 14, 10), point = 300)

		mvc.perform(get("/completions/$cid/card").header("Authorization", auth()))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.data.completionId").value(cid))
			.andExpect(jsonPath("$.data.photoUrl").doesNotExist())
			.andExpect(jsonPath("$.data.place.placeId").value(placeId))
			.andExpect(jsonPath("$.data.place.category").value("HERITAGE"))
			.andExpect(jsonPath("$.data.place.categoryName").value("유적지"))
			.andExpect(jsonPath("$.data.place.district").value("종로구"))
			.andExpect(jsonPath("$.data.place.address").doesNotExist())
			.andExpect(jsonPath("$.data.place.lat").doesNotExist())
			.andExpect(jsonPath("$.data.visitedAt").value("2026-11-10T14:10:00"))
			.andExpect(jsonPath("$.data.isFirstVisit").value(true))
			.andExpect(jsonPath("$.data.visitNumber").value(1))
			.andExpect(jsonPath("$.data.earnedPoint").value(300))
			.andExpect(jsonPath("$.data.nickname").value("카드러"))
			.andExpect(jsonPath("$.data.myCompletionNumber").value(1))
			.andExpect(jsonPath("$.data.myPlaceNumber").value(1))
			.andExpect(jsonPath("$.data.categoryVisitNumber").value(1))
			.andExpect(jsonPath("$.data.streakDays").value(1))
			.andExpect(jsonPath("$.data.placeVisitorNumber").value(1))
	}

	@Test
	@DisplayName("남의 인증은 403 COMPLETION403, 없는 인증은 404 COMPLETION404, 토큰이 없으면 401")
	fun errors() {
		val other = fx.user()
		val othersCompletion = fx.completion(other, placeId, LocalDateTime.of(2026, 11, 10, 10, 0))

		mvc.perform(get("/completions/$othersCompletion/card").header("Authorization", auth()))
			.andExpect(status().isForbidden)
			.andExpect(jsonPath("$.code").value("COMPLETION403"))
		mvc.perform(get("/completions/999999999/card").header("Authorization", auth()))
			.andExpect(status().isNotFound)
			.andExpect(jsonPath("$.code").value("COMPLETION404"))
		mvc.perform(get("/completions/$othersCompletion/card"))
			.andExpect(status().isUnauthorized)
			.andExpect(jsonPath("$.code").value("AUTH401"))
	}
}
