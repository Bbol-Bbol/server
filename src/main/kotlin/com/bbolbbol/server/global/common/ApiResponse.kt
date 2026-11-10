package com.bbolbbol.server.global.common

import com.bbolbbol.server.global.error.ErrorCode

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
	val success: Boolean,
	val code: String,
	val message: String,
	val data: T?,
) {
	companion object {
		fun <T> ok(data: T? = null): ApiResponse<T> =
			ApiResponse(true, "COMMON200", "요청 성공", data)

		fun <T> created(data: T? = null): ApiResponse<T> =
			ApiResponse(true, "COMMON201", "생성 성공", data)

		fun <T> fail(errorCode: ErrorCode, data: T? = null): ApiResponse<T> =
			ApiResponse(false, errorCode.code, errorCode.message, data)
	}
}
