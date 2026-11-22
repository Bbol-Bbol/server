package com.bbolbbol.server.global.config.swagger

import io.swagger.v3.oas.annotations.media.Schema

/** Swagger 문서의 실패 응답 모양(ErrorResponse 스키마). 실제 응답은 GlobalExceptionHandler와 SecurityErrorResponder가 만든다. */
@Schema(name = ErrorResponseDoc.SCHEMA_NAME, description = "실패 응답. 모든 API가 같은 모양이다.")
data class ErrorResponseDoc(
	@field:Schema(description = "항상 false", example = "false")
	val success: Boolean,

	@field:Schema(description = "에러 코드. 같은 HTTP 상태라도 코드로 원인을 구분한다.", example = "COMMON400")
	val code: String,

	@field:Schema(description = "에러 메시지(한국어 문장)", example = "입력값을 다시 확인해 주세요.")
	val message: String,

	@field:Schema(description = "대부분 null이다. 입력값 오류(COMMON400)는 errors 목록이 오고, 몇몇 코드는 추가 값이 온다(각 API의 예시 참고).")
	val data: Any?,
) {
	companion object {
		const val SCHEMA_NAME = "ErrorResponse"
	}
}
