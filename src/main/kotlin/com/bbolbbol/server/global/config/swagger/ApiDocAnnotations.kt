package com.bbolbbol.server.global.config.swagger

/**
 * 이 API가 돌려줄 수 있는 에러 코드를 Swagger 문서에 적는다(ApiResponsesCustomizer가 읽는다).
 *
 * - 값은 ErrorCode enum의 code 문자열이다(ex. "COMPLETION409"). enum에 없는 코드를 적으면 문서를 만들 때 실패한다.
 * - 같은 HTTP 상태의 코드는 한 응답 아래 예시로 묶이고, 문구는 enum의 message를 그대로 쓴다.
 * - 로그인이 필요한 API에는 AUTH401이 자동으로 붙으니 적지 않는다.
 * - 에러 응답의 data에 값이 오는 코드는 [data]에 예시를 적는다(COMMON400은 기본 예시가 있다).
 *
 * ex) @ApiErrorCodes("PLACE404", "COMPLETION409")
 *     @ApiErrorCodes("EMAIL4002", data = [ErrorData("EMAIL4002", """{"remainingAttempts": 4}""")])
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class ApiErrorCodes(
	vararg val value: String,
	val data: Array<ErrorData> = [],
)

/** [ApiErrorCodes]의 data 예시. json은 에러 응답의 data에 들어갈 JSON이다. */
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class ErrorData(val code: String, val json: String)

/**
 * 실제로 HTTP 201을 돌려주는 API(ApiResponse.createdResponse)에 붙인다.
 * Swagger는 반환 타입만 보고 성공을 200으로 적기 때문에, 문서의 성공 응답을 201로 옮긴다.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class ApiCreated

/**
 * 로그인 없이 부를 수 있는 API에 붙인다. Swagger 화면에서 자물쇠를 없애고 AUTH401을 붙이지 않는다.
 * 실제로 공개할지는 SecurityConfig의 PUBLIC_PATHS가 정하므로, 그쪽을 바꾸면 이 표시도 같이 바꾼다.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
annotation class PublicApi
