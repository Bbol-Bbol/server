package com.bbolbbol.server.domain.auth.controller

import com.bbolbbol.server.domain.auth.dto.EmailConfirmRequest
import com.bbolbbol.server.domain.auth.dto.EmailConfirmResponse
import com.bbolbbol.server.domain.auth.dto.EmailSendRequest
import com.bbolbbol.server.domain.auth.dto.EmailSendResponse
import com.bbolbbol.server.domain.auth.dto.KakaoLoginRequest
import com.bbolbbol.server.domain.auth.dto.KakaoLoginResponse
import com.bbolbbol.server.domain.auth.dto.LoginRequest
import com.bbolbbol.server.domain.auth.dto.PasswordResetRequest
import com.bbolbbol.server.domain.auth.dto.ReissueRequest
import com.bbolbbol.server.domain.auth.dto.ReissueResponse
import com.bbolbbol.server.domain.auth.dto.SignupRequest
import com.bbolbbol.server.domain.auth.dto.TokenResponse
import com.bbolbbol.server.domain.auth.service.AuthService
import com.bbolbbol.server.domain.auth.service.EmailVerificationService
import com.bbolbbol.server.domain.auth.service.KakaoAuthService
import com.bbolbbol.server.domain.auth.service.VerificationPurpose
import com.bbolbbol.server.domain.user.dto.AvailabilityResult
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiCreated
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.config.swagger.ErrorData
import com.bbolbbol.server.global.config.swagger.PublicApi
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = ApiTags.AUTH)
@RestController
@RequestMapping("/auth")
class AuthController(
	private val authService: AuthService,
	private val userService: UserService,
	private val emailVerificationService: EmailVerificationService,
	private val kakaoAuthService: KakaoAuthService,
) {

	@Operation(
		summary = "이메일 회원가입",
		description = "이메일 인증(`POST /auth/email-verifications/confirm`, `purpose`=`SIGNUP`)에서 받은 `verificationToken`으로 가입하고 바로 로그인 토큰을 돌려줍니다. " +
			"응답의 `isNewUser`는 항상 true이고, 다음 단계는 온보딩(`PATCH /users/me/onboarding`)입니다.\n\n" +
			"- `password`: 8~20자, 영문·숫자·특수문자를 각각 1개 이상(공백 없는 ASCII 문자)\n" +
			"- `nickname`: 2~10자 한글·영문·숫자. 금칙어와 이미 쓰는 닉네임(대소문자 무시)은 안 됩니다.\n" +
			"- `verificationToken`은 30분 동안 한 번만 쓸 수 있습니다.\n" +
			"- local 프로파일에서는 이메일 인증 없이 쓸 수 있는 개발용 토큰도 받습니다(`docs/local-demo.md`).",
	)
	@ApiCreated
	@PublicApi
	@ApiErrorCodes("COMMON400", "EMAIL4003", "USER4001", "USER409", "USER4092")
	@PostMapping("/signup")
	fun signup(@Valid @RequestBody request: SignupRequest): ResponseEntity<ApiResponse<TokenResponse>> =
		ApiResponse.createdResponse(authService.signup(request), "회원가입에 성공했습니다.")

	/** 로그인 시도 제한은 remoteAddr만 쓴다. X-Forwarded-For 같은 헤더는 클라이언트가 위조할 수 있어서 읽지 않는다. */
	@Operation(
		summary = "이메일 로그인",
		description = "이메일과 비밀번호로 로그인하고 access token과 refresh token을 돌려줍니다. `isNewUser`가 true면 온보딩을 아직 마치지 않은 사용자입니다.\n\n" +
			"- 이메일이 없거나 비밀번호가 틀리면 `AUTH4011`입니다. 탈퇴한 계정과 카카오로만 가입한 계정도 같은 코드입니다(가입 여부를 알 수 없게).\n" +
			"- 같은 IP에서 1분 안에 10번 넘게 시도하면 그 1분이 끝날 때까지 `AUTH429`입니다(기본 설정). 로그인에 성공하면 횟수가 초기화됩니다.\n\n" +
			"**Notion과 다른 점**: 로그인 시도 제한(`AUTH429`)은 Notion 명세에 없습니다.",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400", "AUTH429", "AUTH4011")
	@PostMapping("/login")
	fun login(@Valid @RequestBody request: LoginRequest, http: HttpServletRequest): ApiResponse<TokenResponse> =
		ApiResponse(true, "COMMON200", "로그인에 성공했습니다.", authService.login(request, http.remoteAddr))

	@Operation(
		summary = "카카오 로그인(자동 가입)",
		description = "앱이 카카오 SDK로 받은 카카오 access token으로 로그인합니다. 처음이면 자동으로 가입시키고, 닉네임 없이 온보딩 전 상태로 만듭니다.\n\n" +
			"- `isNewUser`가 true면 온보딩을 아직 마치지 않은 사용자입니다. 카카오 가입자는 첫 온보딩에서 닉네임을 정합니다.\n" +
			"- `suggestedNickname`: 닉네임이 없을 때 카카오 닉네임을 규칙(2~10자 한글·영문·숫자)에 맞게 다듬은 추천값입니다. 쓸 수 없으면 null입니다.\n" +
			"- 카카오 이메일이 이미 이메일 가입 계정이면 `USER4093`입니다(두 계정을 자동으로 합치지 않습니다). 이메일 제공에 동의하지 않았으면 이메일 없이 가입합니다.\n" +
			"- local 프로파일에서는 실제 카카오 대신 개발용 토큰을 받습니다(`docs/local-demo.md`).",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400", "KAKAO401", "KAKAO502", "USER4093")
	@PostMapping("/kakao")
	fun kakao(@Valid @RequestBody request: KakaoLoginRequest): ApiResponse<KakaoLoginResponse> =
		ApiResponse(true, "COMMON200", "로그인에 성공했습니다.", kakaoAuthService.login(request.kakaoAccessToken!!))

	@Operation(
		summary = "이메일 인증 코드 발송",
		description = "6자리 인증 코드를 이메일로 보냅니다. `purpose`는 `SIGNUP`(회원가입) 또는 `PASSWORD_RESET`(비밀번호 재설정)입니다.\n\n" +
			"- 응답의 `expiresIn`은 코드 유효 시간(600초), `resendAvailableIn`은 다시 보낼 수 있을 때까지 남은 시간(60초)입니다.\n" +
			"- 같은 이메일로는 1분에 1번, 하루 5번까지 보낼 수 있고, 넘으면 `EMAIL429`입니다.\n" +
			"- `SIGNUP`: 이미 가입된 이메일(카카오 가입 포함)이면 `USER409`입니다.\n" +
			"- `PASSWORD_RESET`: 가입 여부를 알 수 없게, 가입하지 않은 이메일이나 카카오로만 가입한 이메일에도 같은 응답을 줍니다(인증 코드 메일은 가지 않습니다).\n" +
			"- local 프로파일에서는 메일 대신 서버 로그의 `[LOCAL MAIL]` 줄에 코드가 찍힙니다.",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400", "USER409", "EMAIL429", "EMAIL502")
	@PostMapping("/email-verifications")
	fun sendEmailCode(@Valid @RequestBody request: EmailSendRequest): ApiResponse<EmailSendResponse> =
		ApiResponse(
			true, "COMMON200", "인증 코드를 보냈습니다.",
			emailVerificationService.send(request.email!!, VerificationPurpose.valueOf(request.purpose!!)),
		)

	@Operation(
		summary = "이메일 인증 코드 확인",
		description = "받은 6자리 코드를 확인하고, 가입(`POST /auth/signup`)이나 비밀번호 재설정(`POST /auth/password-reset`)에 쓸 `verificationToken`을 돌려줍니다. " +
			"토큰은 30분(`expiresIn` 1800초) 동안 한 번만, 요청한 `purpose`에만 쓸 수 있습니다.\n\n" +
			"- 코드가 틀리면 `EMAIL4001`이고 `data.remainingAttempts`에 남은 횟수가 옵니다.\n" +
			"- 5번째도 틀리거나 코드가 만료됐으면 `EMAIL4002`이고, 코드를 다시 받아야 합니다.\n" +
			"- 같은 IP에서 10분 동안 30번 넘게 확인하면 `EMAIL429`입니다.\n\n" +
			"**Notion과 다른 점**: `verificationToken`은 이메일에서 만든 값이 아니라 무작위 값입니다(Notion은 예시만 다름). 코드 확인에도 IP 제한으로 `EMAIL429`를 씁니다(응답만으로는 재발송 제한과 구분되지 않습니다).",
	)
	@PublicApi
	@ApiErrorCodes(
		"COMMON400", "EMAIL4001", "EMAIL4002", "EMAIL429",
		data = [ErrorData("EMAIL4001", """{"remainingAttempts": 4}""")],
	)
	@PostMapping("/email-verifications/confirm")
	fun confirmEmailCode(@Valid @RequestBody request: EmailConfirmRequest, http: HttpServletRequest): ApiResponse<EmailConfirmResponse> =
		ApiResponse(
			true, "COMMON200", "이메일 인증이 완료되었습니다.",
			emailVerificationService.confirm(request.email!!, VerificationPurpose.valueOf(request.purpose!!), request.code!!, http.remoteAddr),
		)

	@Operation(
		summary = "비밀번호 재설정",
		description = "이메일 인증(`purpose`=`PASSWORD_RESET`)에서 받은 `verificationToken`으로 비밀번호를 바꿉니다. " +
			"성공하면 이 사용자의 refresh token이 지워져 모든 기기에서 다시 로그인해야 합니다(이미 발급된 access token은 만료될 때까지 쓸 수 있습니다).\n\n" +
			"- `newPassword`: 8~20자, 영문·숫자·특수문자를 각각 1개 이상\n" +
			"- 토큰이 없거나 만료됐거나 다른 용도의 토큰이면 `EMAIL4003`입니다. 이메일로 가입한 사용자만 바꿀 수 있습니다.",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400", "EMAIL4003")
	@PostMapping("/password-reset")
	fun resetPassword(@Valid @RequestBody request: PasswordResetRequest): ApiResponse<Unit> {
		authService.resetPassword(request)
		return ApiResponse(true, "COMMON200", "비밀번호가 변경되었습니다.", null)
	}

	@Operation(
		summary = "토큰 재발급",
		description = "refresh token으로 새 access token과 새 refresh token을 받습니다. 응답의 새 refresh token으로 바꿔 저장해야 합니다.\n\n" +
			"- 만료됐거나 위조됐거나 이미 쓴 토큰, 다른 기기에서 다시 로그인해 바뀐 토큰, 탈퇴한 사용자의 토큰이면 모두 `AUTH4012`이고 다시 로그인해야 합니다.\n\n" +
			"**Notion과 다른 점**: 동시 요청이나 응답 유실에 대비해 직전 refresh token을 약 20초 동안 한 번 더 받아 줍니다. 그 뒤에는 `AUTH4012`입니다.",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400", "AUTH4012")
	@PostMapping("/reissue")
	fun reissue(@Valid @RequestBody request: ReissueRequest): ApiResponse<ReissueResponse> =
		ApiResponse(true, "COMMON200", "토큰이 재발급되었습니다.", authService.reissue(request.refreshToken!!))

	/** 인증이 필요한 유일한 auth 경로다(SecurityConfig에서 예외 처리). */
	@Operation(
		summary = "로그아웃",
		description = "이 사용자의 refresh token을 지웁니다. 이미 발급된 access token은 만료될 때까지 유효하므로 앱에 저장한 토큰도 지워야 합니다. " +
			"`/auth` 경로 중 로그인이 필요한 유일한 API입니다.",
	)
	@PostMapping("/logout")
	fun logout(@AuthenticationPrincipal userId: Long): ApiResponse<Unit> {
		authService.logout(userId)
		return ApiResponse(true, "COMMON200", "로그아웃되었습니다.", null)
	}

	@Operation(
		summary = "이메일 중복 확인",
		description = "가입할 수 있는 이메일인지 확인합니다. `available`이 false면 `reason`이 옵니다. 이메일은 앞뒤 공백을 지우고 소문자로 바꿔 비교합니다.\n\n" +
			"- `DUPLICATED_EMAIL`: 이메일로 가입한 계정이 있음\n" +
			"- `REGISTERED_WITH_KAKAO`: 카카오로 가입한 계정이 있음",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400")
	@GetMapping("/email-availability")
	fun emailAvailability(
		@RequestParam
		@NotBlank(message = "이메일은 필수입니다.")
		@Email(message = "이메일 형식이 올바르지 않습니다.")
		email: String,
	): ApiResponse<AvailabilityResult> = ApiResponse.ok(userService.checkEmailAvailability(email))

	@Operation(
		summary = "닉네임 중복 확인",
		description = "쓸 수 있는 닉네임인지 확인합니다. `available`이 false면 `reason`이 옵니다.\n\n" +
			"- `INVALID_FORMAT`: 2~10자 한글·영문·숫자가 아님\n" +
			"- `FORBIDDEN_WORD`: 금칙어가 들어 있음\n" +
			"- `DUPLICATED`: 이미 쓰는 닉네임(대소문자 무시)",
	)
	@PublicApi
	@ApiErrorCodes("COMMON400")
	@GetMapping("/nickname-availability")
	fun nicknameAvailability(
		@RequestParam
		@NotBlank(message = "닉네임은 필수입니다.")
		nickname: String,
	): ApiResponse<AvailabilityResult> = ApiResponse.ok(userService.checkNicknameAvailability(nickname))
}
