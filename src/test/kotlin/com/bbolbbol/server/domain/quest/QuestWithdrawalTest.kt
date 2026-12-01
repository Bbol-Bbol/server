package com.bbolbbol.server.domain.quest

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.quest.service.QuestService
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
	@Autowired lateinit var questService: QuestService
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

	@Test
	@DisplayName("재정리: 리스너가 놓친 탈퇴 사용자의 수락 기록(탈퇴 뒤 SQL로 넣은 것)을 지우고 활성 사용자의 기록은 남기며, 다시 부르면 0이다")
	fun cleanupWithdrawnUsersRemovesLeftovers() {
		val leaver = registerEmailUser("quest-ghost@example.com", "수락유령")
		val stayer = registerEmailUser("quest-keeper@example.com", "수락지킴")
		val seeded = fx.user(withdrawn = true) // 탈퇴 처리만 되고 정리는 받지 못한 사용자
		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk)
		// 탈퇴와 동시에 들어온 수락처럼, 정리가 끝난 뒤에 수락 기록이 생긴 상태를 SQL로 만든다(오늘 것과 지난 것)
		fx.acceptance(leaver.userId, placeId, LocalDateTime.of(2026, 11, 10, 11, 0))
		fx.acceptance(leaver.userId, otherPlaceId, LocalDateTime.of(2026, 11, 8, 10, 0))
		fx.acceptance(seeded, placeId, LocalDateTime.of(2026, 11, 10, 9, 0))
		accept(stayer, placeId)
		accept(stayer, otherPlaceId)
		assertThat(rows(leaver.userId)).isEqualTo(2)
		assertThat(rows(seeded)).isEqualTo(1)

		assertThat(questService.cleanupWithdrawnUsers()).isEqualTo(3)

		assertThat(rows(leaver.userId)).isZero()
		assertThat(rows(seeded)).isZero()
		assertThat(rows(stayer.userId)).isEqualTo(2)
		getAuth("/users/me/quests", stayer.bearer).andExpect(status().isOk)
			.andExpect(jsonPath("$.data.quests.length()").value(2))
		// 정리가 끝난 뒤에는 할 일이 없다
		assertThat(questService.cleanupWithdrawnUsers()).isZero()
		assertThat(rows(stayer.userId)).isEqualTo(2)
	}

	@Test
	@DisplayName("재정리는 탈퇴한 사용자를 500명씩 나눠 지우고 합계를 돌려준다(501명이면 두 번에 나눠 지운다)")
	fun cleanupWithdrawnUsersInChunks() {
		val at = LocalDateTime.of(2026, 11, 10, 9, 0)
		repeat(501) { fx.acceptance(fx.user(withdrawn = true), placeId, at) }
		val active = fx.user()
		fx.acceptance(active, placeId, at)
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances")).isEqualTo(502)

		assertThat(questService.cleanupWithdrawnUsers()).isEqualTo(501)

		assertThat(count("SELECT COUNT(*) FROM quest_acceptances")).isEqualTo(1)
		assertThat(rows(active)).isEqualTo(1)
		assertThat(questService.cleanupWithdrawnUsers()).isZero()
	}

	@Test
	@DisplayName("안전장치: 탈퇴하지 않은 사용자(활성, 없는 사용자)의 정리 요청은 아무것도 지우지 않고 0을 돌려준다. 탈퇴 처리되면 지운다")
	fun deleteAllByUserIgnoresUsersWhoHaveNotWithdrawn() {
		val active = fx.user()
		fx.acceptance(active, placeId, LocalDateTime.of(2026, 11, 10, 9, 0))
		fx.acceptance(active, otherPlaceId, LocalDateTime.of(2026, 11, 9, 9, 0))

		assertThat(questService.deleteAllByUser(active)).isZero()
		assertThat(questService.deleteAllByUser(987654321L)).isZero()
		assertThat(rows(active)).isEqualTo(2)

		// 같은 사용자가 탈퇴 처리되면 정리가 지운다(여러 번 불러도 같다)
		jdbc.update("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP WHERE id = ?", active)
		assertThat(questService.deleteAllByUser(active)).isEqualTo(2)
		assertThat(rows(active)).isZero()
		assertThat(questService.deleteAllByUser(active)).isZero()
	}
}
