package com.bbolbbol.server.global.error

/**
 * 서비스 로직에서 예상된 실패를 알릴 때 던지는 예외
 * GlobalExceptionHandler가 잡아서 공통 응답 형식으로 바꿔 줌
 *
 * ex) throw BusinessException(UserErrorCode.USER_NOT_FOUND)
 *     throw BusinessException(UserErrorCode.NICKNAME_CHANGE_LIMIT, mapOf("nextChangeableAt" to date))
 *
 * @param data 에러 응답의 data에 함께 내려줄 값 (ex. remainingAttempts, nextChangeableAt)
 * @param cause 원래 예외. 외부 연동 실패처럼 catch해서 다시 던질 때 넘기면 5xx 로그에 원인이 남음 (ex. cause = e)
 */
class BusinessException(
	val errorCode: ErrorCode,
	val data: Any? = null,
	cause: Throwable? = null,
) : RuntimeException(errorCode.message, cause)
