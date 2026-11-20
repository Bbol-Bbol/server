package com.bbolbbol.server.domain.auth.dto

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

private const val EMAIL_REQUIRED = "이메일은 필수입니다."
private const val EMAIL_INVALID = "이메일 형식이 올바르지 않습니다."
private const val PURPOSE_PATTERN = "SIGNUP|PASSWORD_RESET"
private const val PURPOSE_INVALID = "purpose는 SIGNUP 또는 PASSWORD_RESET이어야 합니다."

data class EmailSendRequest(
	@field:NotBlank(message = EMAIL_REQUIRED)
	@field:Email(message = EMAIL_INVALID)
	val email: String?,

	@field:NotBlank(message = "purpose는 필수입니다.")
	@field:Pattern(regexp = PURPOSE_PATTERN, message = PURPOSE_INVALID)
	val purpose: String?,
)

data class EmailSendResponse(val expiresIn: Long, val resendAvailableIn: Long)

data class EmailConfirmRequest(
	@field:NotBlank(message = EMAIL_REQUIRED)
	@field:Email(message = EMAIL_INVALID)
	val email: String?,

	@field:NotBlank(message = "purpose는 필수입니다.")
	@field:Pattern(regexp = PURPOSE_PATTERN, message = PURPOSE_INVALID)
	val purpose: String?,

	@field:NotBlank(message = "코드는 필수입니다.")
	@field:Pattern(regexp = "^[0-9]{6}$", message = "코드는 6자리 숫자여야 합니다.")
	val code: String?,
)

data class EmailConfirmResponse(val verificationToken: String, val expiresIn: Long)
