package com.bbolbbol.server.global.common

import com.bbolbbol.server.global.error.ErrorCode
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity

/**
 * 모든 API의 공통 응답 형식
 *
 * {
 *     "success": true,
 *     "code": "COMMON200",
 *     "message": "요청 성공",
 *     "data": { ... }
 * }
 */
data class ApiResponse<T>(
	@field:Schema(description = "성공 여부", example = "true")
	val success: Boolean,

	@field:Schema(description = "결과 코드. 성공은 COMMON200, 생성(HTTP 201)은 COMMON201, 실패는 에러 코드", example = "COMMON200")
	val code: String,

	@field:Schema(description = "결과 메시지", example = "요청 성공")
	val message: String,

	@field:Schema(description = "응답 데이터. API마다 다르다.")
	val data: T?,
) {
	companion object {
		fun <T> ok(data: T? = null, message: String = "요청 성공"): ApiResponse<T> =
			ApiResponse(true, "COMMON200", message, data)

		fun <T> created(data: T? = null, message: String = "생성 성공"): ResponseEntity<ApiResponse<T>> =
			ResponseEntity.status(HttpStatus.CREATED)
				.body(ApiResponse(true, "COMMON201", message, data))

		fun <T> fail(errorCode: ErrorCode, data: T? = null): ApiResponse<T> =
			ApiResponse(false, errorCode.code, errorCode.message, data)
	}
}
