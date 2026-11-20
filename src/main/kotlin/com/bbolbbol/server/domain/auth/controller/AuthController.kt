package com.bbolbbol.server.domain.auth.controller

import com.bbolbbol.server.domain.auth.dto.EmailConfirmRequest
import com.bbolbbol.server.domain.auth.dto.EmailConfirmResponse
import com.bbolbbol.server.domain.auth.dto.EmailSendRequest
import com.bbolbbol.server.domain.auth.dto.EmailSendResponse
import com.bbolbbol.server.domain.auth.service.EmailVerificationService
import com.bbolbbol.server.domain.auth.service.VerificationPurpose
import com.bbolbbol.server.global.common.ApiResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/auth")
class AuthController(
	private val emailVerificationService: EmailVerificationService,
) {

	@PostMapping("/email-verifications")
	fun sendEmailCode(@Valid @RequestBody request: EmailSendRequest): ApiResponse<EmailSendResponse> =
		ApiResponse(
			true, "COMMON200", "인증 코드를 보냈습니다.",
			emailVerificationService.send(request.email!!, VerificationPurpose.valueOf(request.purpose!!)),
		)

	@PostMapping("/email-verifications/confirm")
	fun confirmEmailCode(@Valid @RequestBody request: EmailConfirmRequest, http: HttpServletRequest): ApiResponse<EmailConfirmResponse> =
		ApiResponse(
			true, "COMMON200", "이메일 인증이 완료되었습니다.",
			emailVerificationService.confirm(request.email!!, VerificationPurpose.valueOf(request.purpose!!), request.code!!, http.remoteAddr),
		)
}
