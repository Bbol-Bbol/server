package com.bbolbbol.server.global

import com.bbolbbol.server.domain.health.HealthController
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.ClockConfig
import com.bbolbbol.server.global.config.SecurityConfig
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.ErrorCode
import com.bbolbbol.server.global.error.GlobalExceptionHandler
import com.bbolbbol.server.global.security.SecurityErrorResponder
import com.bbolbbol.server.global.security.jwt.JwtProperties
import com.bbolbbol.server.global.security.jwt.JwtProvider
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 공통 뼈대(보안 설정, JWT 필터, 공통 응답, 에러 처리)가 노션 API 명세서대로 동작하는지 확인
 * DB나 Redis 없이 웹 계층만 띄워서 테스트함
 */
@WebMvcTest(controllers = [HealthController::class, SecurityAndErrorResponseTest.SampleController::class])
@Import(
	SecurityConfig::class,
	SecurityErrorResponder::class,
	JwtProvider::class,
	ClockConfig::class,
	GlobalExceptionHandler::class,
	SecurityAndErrorResponseTest.SampleController::class,
)
@EnableConfigurationProperties(JwtProperties::class)
@TestPropertySource(properties = ["jwt.secret=test-secret-key-for-web-tests-0123456789abcdef"])
class SecurityAndErrorResponseTest {

	@Autowired
	lateinit var mockMvc: MockMvc

	@Autowired
	lateinit var jwtProvider: JwtProvider

	@Test
	fun `health는 토큰 없이 호출할 수 있다`() {
		mockMvc.get("/health").andExpect {
			status { isOk() }
			jsonPath("$.success") { value(true) }
			jsonPath("$.code") { value("COMMON200") }
			jsonPath("$.data.status") { value("UP") }
		}
	}

	@Test
	fun `보호된 API를 토큰 없이 호출하면 AUTH401`() {
		mockMvc.get("/sample/me").andExpect {
			status { isUnauthorized() }
			jsonPath("$.success") { value(false) }
			jsonPath("$.code") { value("AUTH401") }
		}
	}

	@Test
	fun `잘못된 토큰이나 refresh token으로 호출하면 AUTH401`() {
		mockMvc.get("/sample/me") { header("Authorization", "Bearer broken.token.value") }
			.andExpect { jsonPath("$.code") { value("AUTH401") } }

		mockMvc.get("/sample/me") { header("Authorization", "Bearer ${jwtProvider.createRefreshToken(7L)}") }
			.andExpect { jsonPath("$.code") { value("AUTH401") } }
	}

	@Test
	fun `logout은 auth 경로지만 인증이 필요하다`() {
		mockMvc.post("/auth/logout").andExpect {
			status { isUnauthorized() }
			jsonPath("$.code") { value("AUTH401") }
		}
	}

	@Test
	fun `유효한 access token이면 컨트롤러에서 userId를 받을 수 있다`() {
		mockMvc.get("/sample/me") { header("Authorization", "Bearer ${jwtProvider.createAccessToken(7L)}") }
			.andExpect {
				status { isOk() }
				jsonPath("$.data.userId") { value(7) }
			}
	}

	@Test
	fun `요청 값 검증에 실패하면 COMMON400과 필드별 오류`() {
		mockMvc.post("/sample/nickname") {
			header("Authorization", "Bearer ${jwtProvider.createAccessToken(7L)}")
			contentType = MediaType.APPLICATION_JSON
			content = """{"nickname": ""}"""
		}.andExpect {
			status { isBadRequest() }
			jsonPath("$.code") { value("COMMON400") }
			jsonPath("$.data.errors[0].field") { value("nickname") }
			jsonPath("$.data.errors[0].reason") { value("닉네임을 입력하세요.") }
		}
	}

	@Test
	fun `BusinessException은 해당 에러 코드와 data로 응답한다`() {
		mockMvc.get("/sample/business-error") { header("Authorization", "Bearer ${jwtProvider.createAccessToken(7L)}") }
			.andExpect {
				status { isConflict() }
				jsonPath("$.success") { value(false) }
				jsonPath("$.code") { value("USER4092") }
				jsonPath("$.data.hint") { value("다른 닉네임을 써 주세요") }
			}
	}

	@Test
	fun `없는 경로는 로그인한 상태에서 COMMON404`() {
		mockMvc.get("/no-such-path") { header("Authorization", "Bearer ${jwtProvider.createAccessToken(7L)}") }
			.andExpect {
				status { isNotFound() }
				jsonPath("$.code") { value("COMMON404") }
			}
	}

	/** 테스트 전용 컨트롤러 */
	@RestController
	class SampleController {
		data class NicknameRequest(@field:NotBlank(message = "닉네임을 입력하세요.") val nickname: String)

		enum class SampleErrorCode(
			override val status: HttpStatus,
			override val code: String,
			override val message: String,
		) : ErrorCode {
			DUPLICATE_NICKNAME(HttpStatus.CONFLICT, "USER4092", "이미 사용 중인 닉네임입니다."),
		}

		@GetMapping("/sample/me")
		fun me(@AuthenticationPrincipal userId: Long) = ApiResponse.ok(mapOf("userId" to userId))

		@PostMapping("/sample/nickname")
		fun nickname(@Valid @RequestBody request: NicknameRequest) = ApiResponse.ok(request)

		@GetMapping("/sample/business-error")
		fun businessError(): ApiResponse<Unit> =
			throw BusinessException(SampleErrorCode.DUPLICATE_NICKNAME, mapOf("hint" to "다른 닉네임을 써 주세요"))
	}
}
