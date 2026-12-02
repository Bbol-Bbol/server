package com.bbolbbol.server.domain.user.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

/** 프로필 색 형식 규칙: `#RRGGBB`(16진수 6자리, 대소문자 모두). 고를 수 있는 색 목록은 앱이 정하고 서버는 형식만 본다. */
object ProfileColorPolicy {
	const val REGEX = "^#[0-9A-Fa-f]{6}$"
	const val FORMAT_MESSAGE = "프로필 색은 #RRGGBB 형식이어야 합니다."
	private val PATTERN = Regex(REGEX)

	fun isValidFormat(color: String?): Boolean = color != null && PATTERN.matches(color)
}

/** PATCH /users/me/profile 요청. 필드를 nullable로 둬서 누락돼도 @NotBlank가 data.errors에 필드명을 담아 응답하게 함 */
data class ProfileUpdateRequest(
	@field:NotBlank(message = "프로필 색은 필수입니다.")
	@field:Pattern(regexp = ProfileColorPolicy.REGEX, message = ProfileColorPolicy.FORMAT_MESSAGE)
	val profileColor: String?,
)

/** PATCH /users/me/profile 응답(data). 저장된 값(대문자)이다. */
data class ProfileUpdateResponse(val profileColor: String)

/** POST /users/me/profile-image 응답(data). 주소는 인증 사진의 photoUrl과 같은 형식이다(`/files/...` 상대 경로, 내려받을 때 로그인 필요). */
data class ProfileImageResponse(val profileImageUrl: String)
