package com.bbolbbol.server.domain.quest

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.AuthFlowTest
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.RecordingEmailConfig
import com.bbolbbol.server.support.WithdrawalListenersConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

/**
 * 탈퇴 후 quest 도메인 정리를 실제 가입·탈퇴 흐름으로 확인한다: 가입 -> 퀘스트 수락 -> DELETE /users/me.
 * WithdrawalListenersConfig의 Thrower가 탈퇴 이벤트마다 예외를 던지는 조건에서도 수락 기록이 지워져야 한다.
 */
@Import(MutableClockConfig::class, RecordingEmailConfig::class, WithdrawalListenersConfig::class)
class QuestWithdrawalTest : AuthFlowTest() {

	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var recorder: WithdrawalListenersConfig.Recorder

	private lateinit var fx: DbFixture
	private var placeId = 0L
	private var otherPlaceId = 0L

	@BeforeEach
	fun setUp() {
		recorder.userIds.clear()
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("CAFE", "탈퇴수락카페")
		otherPlaceId = fx.place("PARK", "탈퇴수락공원")
	}

	@AfterEach
	fun tearDown() {
		// 가입 API로 만든 사용자는 다음 테스트의 resetState가 지운다. 그 전에 수락 기록(FK)을 먼저 지운다.
		jdbc.update("DELETE FROM quest_acceptances")
		fx.cleanUp()
	}

	private fun accept(s: Session, place: Long) =
		mvc.perform(post("/places/$place/quest").header("Authorization", s.bearer)).andExpect(status().isCreated)

	private fun rows(userId: Long) = count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = $userId")

	@Test
	@DisplayName("탈퇴: 다른 리스너가 예외를 던져도 응답은 200이고 탈퇴자의 수락 기록(오늘 것과 지난 것)이 모두 지워지며 다른 사용자의 기록은 그대로다")
	fun withdrawalDeletesAcceptances() {
		val leaver = registerEmailUser("quest-leaver@example.com", "수락떠남")
		val stayer = registerEmailUser("quest-stayer@example.com", "수락남음")
		accept(leaver, placeId)
		accept(leaver, otherPlaceId)
		fx.acceptance(leaver.userId, placeId, LocalDateTime.of(2026, 11, 7, 10, 0)) // 지난 날짜에 수락한 기록
		accept(stayer, placeId)
		assertThat(rows(leaver.userId)).isEqualTo(3)

		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk).andExpect(jsonPath("$.code").value("COMMON200"))

		assertThat(recorder.userIds).containsExactly(leaver.userId)
		assertThat(rows(leaver.userId)).isZero()
		assertThat(rows(stayer.userId)).isEqualTo(1)
		getAuth("/users/me/quests", stayer.bearer).andExpect(status().isOk)
			.andExpect(jsonPath("$.data.quests.length()").value(1))
			.andExpect(jsonPath("$.data.quests[0].placeId").value(placeId))
		// 탈퇴한 사용자의 토큰으로는 더 이상 수락할 수 없다
		mvc.perform(post("/places/$placeId/quest").header("Authorization", leaver.bearer))
			.andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
	}

	@Test
	@DisplayName("수락 기록이 없는 사용자의 탈퇴도 문제없다")
	fun withdrawalWithoutAcceptances() {
		val nobody = registerEmailUser("quest-none@example.com", "수락없음")
		deleteAuth("/users/me", nobody.bearer).andExpect(status().isOk)
		assertThat(rows(nobody.userId)).isZero()
	}
}
