package com.bbolbbol.server.domain.user

import com.bbolbbol.server.domain.user.service.UserProfileService
import com.bbolbbol.server.domain.user.service.UserWithdrawalService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.support.AuthFlowTest
import com.bbolbbol.server.support.RowLockContention
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * PATCH /users/me/profile(프로필 색 변경)과 GET /users/me의 profileColor를 실제 가입 흐름으로 확인한다(H2).
 * 탈퇴와 겹치는 경우를 직접 만들어 보므로(행 잠금 대기) 테스트 트랜잭션을 쓰지 않는다.
 */
class ProfileColorApiTest : AuthFlowTest() {

	@Autowired lateinit var userProfileService: UserProfileService
	@Autowired lateinit var userWithdrawalService: UserWithdrawalService
	@Autowired lateinit var tx: TransactionTemplate

	private lateinit var contention: RowLockContention

	@BeforeEach
	fun setUp() {
		contention = RowLockContention(jdbc, tx)
	}

	private fun changeColor(color: String?, bearer: String?): ResultActions =
		patchJson("/users/me/profile", mapOf("profileColor" to color), bearer)

	/** 본문을 문자열 그대로 보낸다(키 누락, 깨진 JSON). */
	private fun changeColorRaw(body: String, bearer: String, contentType: MediaType = MediaType.APPLICATION_JSON): ResultActions =
		mvc.perform(patch("/users/me/profile").contentType(contentType).content(body).header("Authorization", bearer))

	private fun storedColor(userId: Long): String? =
		jdbc.queryForMap("SELECT profile_color FROM users WHERE id = ?", userId)["profile_color"] as String?

	private fun storedStatus(userId: Long): String? =
		jdbc.queryForMap("SELECT status FROM users WHERE id = ?", userId)["status"] as String?

	/** 프로필 색과 수정 시각을 뺀 사용자 행. 색 변경이 다른 컬럼을 건드리지 않는지 볼 때 쓴다. */
	private fun rowWithoutColor(userId: Long): Map<String, Any?> = jdbc.queryForMap(
		"SELECT email, nickname, password_hash, login_type, kakao_id, nickname_changed_at, status, onboarding_completed, " +
			"withdrawn_at, age_group, gender, profile_image_key, created_at FROM users WHERE id = ?",
		userId,
	)

	@Test
	@DisplayName("처음에는 profileColor가 null이다(키는 있다)")
	fun initiallyNull() {
		val s = registerEmailUser("color0@example.com", "색없음")
		val res = getAuth("/users/me", s.bearer)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.profileColor").value(nullValue()))
		assertThat(keysOf(tree(res).get("data"))).contains("profileColor")
		assertThat(storedColor(s.userId)).isNull()
	}

	@Test
	@DisplayName("색 변경: 200, 응답 키는 profileColor 하나, 소문자를 보내도 대문자로 저장하고 GET /users/me에 반영된다")
	fun changeStoresUppercase() {
		val s = registerEmailUser("color1@example.com", "색바꿈")
		val res = changeColor("#dceaff", s.bearer)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("프로필 색이 변경되었습니다."))
			.andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))
		assertThat(keysOf(tree(res).get("data"))).containsExactly("profileColor")
		assertThat(storedColor(s.userId)).isEqualTo("#DCEAFF")
		getAuth("/users/me", s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))

		// 대소문자가 섞여도, 숫자만 있어도 된다
		changeColor("#aBc09F", s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.data.profileColor").value("#ABC09F"))
		changeColor("#012345", s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.data.profileColor").value("#012345"))
		assertThat(storedColor(s.userId)).isEqualTo("#012345")
	}

	@Test
	@DisplayName("다시 바꾸는 데 제한이 없다: 연달아 바꾸면 마지막 값이 남고, 같은 값을 다시 보내도 200이다")
	fun changeAgainWithoutLimit() {
		val s = registerEmailUser("color2@example.com", "색연타")
		for (color in listOf("#DCEAFF", "#FFE4B5", "#C8F7C5", "#C8F7C5")) {
			changeColor(color, s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.data.profileColor").value(color))
		}
		assertThat(storedColor(s.userId)).isEqualTo("#C8F7C5")
		getAuth("/users/me", s.bearer).andExpect(jsonPath("$.data.profileColor").value("#C8F7C5"))
	}

	@Test
	@DisplayName("COMMON400: 누락, null, 빈 값, 자릿수 오류, # 없음, 16진수 아님. data.errors의 field는 profileColor이고 저장된 색은 그대로다")
	fun validation() {
		val s = registerEmailUser("color3@example.com", "색검증")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)

		fun expect400(r: ResultActions, what: String) {
			r.andExpect(status().isBadRequest)
				.andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.code").value("COMMON400"))
				.andExpect(jsonPath("$.data.errors[0].field").value("profileColor"))
			assertThat(storedColor(s.userId)).describedAs(what).isEqualTo("#DCEAFF")
		}

		expect400(changeColorRaw("{}", s.bearer), "키 누락")
		expect400(changeColor(null, s.bearer), "null")
		expect400(changeColor("", s.bearer), "빈 값")
		expect400(changeColor("   ", s.bearer), "공백만")
		expect400(changeColor("#FFF", s.bearer), "3자리")
		expect400(changeColor("#DCEAF", s.bearer), "5자리")
		expect400(changeColor("#DCEAFF0", s.bearer), "7자리")
		expect400(changeColor("DCEAFF", s.bearer), "# 없음")
		expect400(changeColor("#GGGGGG", s.bearer), "16진수 아님")
		expect400(changeColor("#DCEAF-", s.bearer), "기호 포함")
		expect400(changeColor("red", s.bearer), "색 이름")
		expect400(changeColor(" #DCEAFF", s.bearer), "앞 공백")
		expect400(changeColor("#DCEAFF ", s.bearer), "뒤 공백")
		expect400(changeColor("#DCEAFF\n", s.bearer), "줄바꿈")

		// 깨진 본문은 필드를 알 수 없어 field가 body다
		changeColorRaw("not json", s.bearer).andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.code").value("COMMON400"))
			.andExpect(jsonPath("$.data.errors[0].field").value("body"))
		// JSON이 아닌 Content-Type
		changeColorRaw("profileColor=#FFE4B5", s.bearer, MediaType.TEXT_PLAIN).andExpect(status().isUnsupportedMediaType)
			.andExpect(jsonPath("$.code").value("COMMON415"))
		assertThat(storedColor(s.userId)).isEqualTo("#DCEAFF")
	}

	@Test
	@DisplayName("AUTH401: 토큰 없음, 잘못된 토큰, 탈퇴한 사용자의 토큰")
	fun authRequired() {
		val s = registerEmailUser("color4@example.com", "색인증")
		changeColor("#DCEAFF", null).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		changeColor("#DCEAFF", "Bearer bad.token.value").andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		assertThat(storedColor(s.userId)).isNull()

		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		changeColor("#DCEAFF", s.bearer).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		assertThat(storedColor(s.userId)).isNull()
	}

	@Test
	@DisplayName("USER404: 탈퇴했거나 없는 사용자의 색 변경(서비스 직접 호출. HTTP로는 토큰 단계에서 AUTH401이 먼저다)")
	fun withdrawnOrMissingUser() {
		val s = registerEmailUser("color5@example.com", "색탈퇴")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)
		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		// 탈퇴하면서 색이 지워졌고, 탈퇴한 뒤에는 다시 넣을 수 없다
		assertThat(storedColor(s.userId)).isNull()

		val withdrawn = assertThrows<BusinessException> { userProfileService.changeColor(s.userId, "#FFE4B5") }
		assertThat(withdrawn.errorCode.code).isEqualTo("USER404")
		assertThat(withdrawn.errorCode.status.value()).isEqualTo(404)
		assertThat(storedColor(s.userId)).isNull()
		val missing = assertThrows<BusinessException> { userProfileService.changeColor(987654321L, "#FFE4B5") }
		assertThat(missing.errorCode.code).isEqualTo("USER404")
	}

	@Test
	@DisplayName("색을 바꾸는 중에 탈퇴하면 USER404(404)이고 색이 남지 않는다: 탈퇴가 커밋되기 전에 온 색 변경은 사용자 행 잠금을 기다렸다가 탈퇴한 것을 보고 아무것도 바꾸지 않는다")
	fun colorChangeDuringWithdrawalIsUser404() {
		val s = registerEmailUser("color9@example.com", "색탈퇴경합")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)
		val r = contention.run(
			// 탈퇴의 DB 트랜잭션이 사용자 행을 고치고 아직 커밋하지 않았다. 토큰 검사는 커밋 전이라 통과한다
			holder = { userWithdrawalService.withdraw(s.userId) },
			contender = {
				val res = changeColor("#FFE4B5", s.bearer).andReturn().response
				res.status to json.readTree(res.contentAsString).get("code").asString()
			},
		)
		assertThat(r.contenderWaited).describedAs("색 변경이 사용자 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender).isEqualTo(404 to "USER404")
		assertThat(storedStatus(s.userId)).isEqualTo("WITHDRAWN")
		assertThat(storedColor(s.userId)).isNull()
	}

	@Test
	@DisplayName("탈퇴 직전에 끝난 색 변경도 지워진다: 색 변경이 커밋되기 전에 온 탈퇴는 사용자 행 잠금을 기다렸다가 진행하고, 탈퇴한 뒤 색은 NULL이다")
	fun withdrawalAfterInFlightColorChangeClearsColor() {
		val s = registerEmailUser("color10@example.com", "색탈퇴직전")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)
		val r = contention.run(
			// 색 변경이 사용자 행을 고치고 아직 커밋하지 않았다. 탈퇴는 그 전에 읽어 둔 엔티티를 저장한 뒤 색을 지운다
			holder = { userProfileService.changeColor(s.userId, "#FFE4B5") },
			contender = { deleteAuth("/users/me", s.bearer).andReturn().response.status },
		)
		assertThat(r.holder).isEqualTo("#FFE4B5")
		assertThat(r.contenderWaited).describedAs("탈퇴가 사용자 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender).isEqualTo(200)
		assertThat(storedStatus(s.userId)).isEqualTo("WITHDRAWN")
		assertThat(storedColor(s.userId)).isNull()
	}

	@Test
	@DisplayName("서비스를 직접 불러도 형식이 아닌 값은 저장되지 않는다: IllegalArgumentException이고 메시지에 값이 없으며 저장된 색은 그대로다")
	fun serviceRejectsInvalidFormat() {
		val s = registerEmailUser("color8@example.com", "색직접호출")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)

		// 요청 검증(@Pattern)을 거치지 않는 호출: 7자 이하라 컬럼에 들어가는 값, 8자 이상이라 DB 오류가 나던 값 모두 막는다
		for (bad in listOf("red", "#FFF", "DCEAFF", "#GGGGGG", "#DCEAF ", "", "#DCEAFF0", "#DCEAFF\n", "rgb(220, 234, 255)")) {
			val e = assertThrows<IllegalArgumentException>("값: [$bad]") { userProfileService.changeColor(s.userId, bad) }
			if (bad.isNotBlank()) assertThat(e.message).doesNotContain(bad.trim())
			assertThat(storedColor(s.userId)).describedAs("값: [$bad]").isEqualTo("#DCEAFF")
		}

		// 형식이 맞으면 서비스 직접 호출도 되고 대문자로 저장한다
		assertThat(userProfileService.changeColor(s.userId, "#ffe4b5")).isEqualTo("#FFE4B5")
		assertThat(storedColor(s.userId)).isEqualTo("#FFE4B5")
	}

	@Test
	@DisplayName("색 변경은 그 사용자의 색만 바꾼다: 다른 컬럼과 다른 사용자는 그대로다")
	fun onlyColorOfThatUserChanges() {
		val a = registerEmailUser("color6a@example.com", "색주인")
		val b = registerEmailUser("color6b@example.com", "색이웃")
		patchJson("/users/me/onboarding", mapOf("ageGroup" to "TWENTIES", "gender" to "FEMALE"), a.bearer).andExpect(status().isOk)
		changeColor("#FFE4B5", b.bearer).andExpect(status().isOk)
		val aBefore = rowWithoutColor(a.userId)
		val bBefore = rowWithoutColor(b.userId)

		changeColor("#DCEAFF", a.bearer).andExpect(status().isOk)

		assertThat(storedColor(a.userId)).isEqualTo("#DCEAFF")
		assertThat(rowWithoutColor(a.userId)).isEqualTo(aBefore)
		assertThat(storedColor(b.userId)).isEqualTo("#FFE4B5")
		assertThat(rowWithoutColor(b.userId)).isEqualTo(bBefore)
		getAuth("/users/me", b.bearer).andExpect(jsonPath("$.data.profileColor").value("#FFE4B5"))
	}

	@Test
	@DisplayName("닉네임 변경과 온보딩 저장 뒤에도 색이 남는다(둘 다 사용자 행을 다시 쓰지만 색은 건드리지 않는다)")
	fun colorSurvivesNicknameChangeAndOnboarding() {
		val s = registerEmailUser("color7@example.com", "색유지")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)

		patchJson("/users/me", mapOf("nickname" to "색유지둘"), s.bearer).andExpect(status().isOk)
		assertThat(storedColor(s.userId)).isEqualTo("#DCEAFF")
		patchJson("/users/me/onboarding", mapOf("ageGroup" to "THIRTIES", "gender" to "MALE", "interests" to listOf("CAFE")), s.bearer)
			.andExpect(status().isOk)
		assertThat(storedColor(s.userId)).isEqualTo("#DCEAFF")

		getAuth("/users/me", s.bearer)
			.andExpect(jsonPath("$.data.nickname").value("색유지둘"))
			.andExpect(jsonPath("$.data.onboardingCompleted").value(true))
			.andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))
	}

	@Test
	@DisplayName("닉네임 변경이나 온보딩 저장이 색 변경과 겹쳐도 색이 남는다: 색 변경이 커밋되기 전에 사용자 행을 읽은 요청이 그 뒤에 저장해도, 방금 바꾼 색이 읽어 둔 옛 값으로 되돌아가지 않는다")
	fun overlappingUserSaveKeepsNewColor() {
		val s = registerEmailUser("color11@example.com", "색겹침")
		changeColor("#DCEAFF", s.bearer).andExpect(status().isOk)
		val saves = listOf<Triple<String, String, () -> ResultActions>>(
			Triple("닉네임 변경", "#FFE4B5") { patchJson("/users/me", mapOf("nickname" to "색겹침둘"), s.bearer) },
			Triple("온보딩 저장", "#C8F7C5") { patchJson("/users/me/onboarding", mapOf("ageGroup" to "TWENTIES", "gender" to "FEMALE"), s.bearer) },
		)
		for ((what, newColor, save) in saves) {
			val r = contention.run(
				// 색 변경이 사용자 행을 고치고 아직 커밋하지 않았다. 겹친 요청은 옛 색이 든 행을 읽고, 저장할 때 행 잠금을 기다린다
				holder = { userProfileService.changeColor(s.userId, newColor) },
				contender = { save().andReturn().response.status },
			)
			assertThat(r.contenderWaited).describedAs("$what: 저장이 사용자 행 잠금을 기다렸다").isTrue()
			assertThat(r.contender).describedAs(what).isEqualTo(200)
			assertThat(storedColor(s.userId)).describedAs("$what 뒤의 색").isEqualTo(newColor)
		}
		getAuth("/users/me", s.bearer)
			.andExpect(jsonPath("$.data.nickname").value("색겹침둘"))
			.andExpect(jsonPath("$.data.onboardingCompleted").value(true))
			.andExpect(jsonPath("$.data.profileColor").value("#C8F7C5"))
	}
}
