package com.bbolbbol.server.domain.auth.service

import com.bbolbbol.server.domain.auth.dto.LoginRequest
import com.bbolbbol.server.domain.auth.dto.SignupRequest
import com.bbolbbol.server.domain.auth.dto.TokenResponse
import com.bbolbbol.server.domain.auth.exception.AuthErrorCode
import com.bbolbbol.server.domain.user.entity.User
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.security.jwt.JwtProvider
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service

@Service
class AuthService(
	private val userService: UserService,
	private val passwordEncoder: PasswordEncoder,
	private val verificationTokenVerifier: VerificationTokenVerifier,
	private val jwtProvider: JwtProvider,
	private val refreshTokenService: RefreshTokenService,
	private val loginRateLimiter: LoginRateLimiter,
) {

	/** 존재하지 않는 이메일에도 BCrypt 비교를 한 번 수행해 응답 시간 차이로 이메일 존재를 알 수 없게 한다. */
	private val dummyHash: String = passwordEncoder.encode("dummy-password-for-timing")!!

	fun signup(request: SignupRequest): TokenResponse {
		val verificationToken = request.verificationToken!!
		val email = verificationTokenVerifier.verifySignupToken(verificationToken)
		val user = userService.createEmailUser(email, passwordEncoder.encode(request.password!!)!!, request.nickname!!)
		verificationTokenVerifier.consume(verificationToken)
		return tokens(user, isNewUser = true)
	}

	/**
	 * clientIp는 서블릿 remoteAddr다(로그인 시도 제한용, X-Forwarded-For는 믿지 않는다).
	 * 실패(AUTH4011)만 센다. 입력 검증 실패(COMMON400)는 세지 않는다.
	 */
	fun login(request: LoginRequest, clientIp: String): TokenResponse {
		loginRateLimiter.reserveAttempt(clientIp)
		val user = userService.findActiveByEmail(request.email!!)
		val hash = user?.passwordHash ?: dummyHash
		val matches = passwordEncoder.matches(request.password!!, hash)
		if (user == null || user.passwordHash == null || !matches) {
			throw BusinessException(AuthErrorCode.INVALID_CREDENTIALS)
		}
		loginRateLimiter.recordSuccess(clientIp)
		return tokens(user, isNewUser = !user.onboardingCompleted)
	}

	private fun tokens(user: User, isNewUser: Boolean): TokenResponse {
		val userId = user.id!!
		return TokenResponse(
			userId = userId,
			accessToken = jwtProvider.createAccessToken(userId),
			refreshToken = refreshTokenService.issue(userId),
			isNewUser = isNewUser,
		)
	}
}
