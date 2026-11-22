package com.bbolbbol.server.global.config.swagger

import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.ErrorCode
import io.swagger.v3.core.util.Json
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.examples.Example
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.responses.ApiResponses
import org.springdoc.core.customizers.OperationCustomizer
import org.springframework.web.method.HandlerMethod

/**
 * API마다 Swagger의 응답 목록을 정리한다.
 * - [PublicApi]: 자물쇠(security)를 없앤다.
 * - [ApiCreated]: 성공 응답을 200에서 201로 옮긴다.
 * - 로그인이 필요한 API에는 AUTH401을 붙인다.
 * - [ApiErrorCodes]: 적은 에러 코드를 HTTP 상태별 응답으로 묶고, 코드마다 실제 응답 모양의 예시를 붙인다.
 */
class ApiResponsesCustomizer(private val catalog: ErrorCodeCatalog) : OperationCustomizer {

	override fun customize(operation: Operation, handlerMethod: HandlerMethod): Operation {
		if (handlerMethod.hasMethodAnnotation(PublicApi::class.java)) operation.security = mutableListOf()

		val responses = operation.responses ?: ApiResponses()
		if (handlerMethod.hasMethodAnnotation(ApiCreated::class.java)) {
			responses.remove("200")?.let { responses.addApiResponse("201", it) }
		}
		responses.filterKeys { it.startsWith("2") }.values
			.filter { it.description in DEFAULT_SUCCESS_DESCRIPTIONS }
			.forEach { it.description = SUCCESS_DESCRIPTION }

		val declared = handlerMethod.getMethodAnnotation(ApiErrorCodes::class.java)
		val errors = buildList {
			if (requiresLogin(operation)) add(CommonErrorCode.UNAUTHORIZED.code)
			declared?.value?.let { addAll(it) }
		}.distinct().map { catalog.find(it) }

		val data = declared?.data.orEmpty().associate { it.code to parseJson(it, handlerMethod) }
		val unknown = data.keys - errors.map { it.code }.toSet()
		require(unknown.isEmpty()) {
			"Swagger 문서: @ApiErrorCodes의 data에 적은 코드가 에러 코드 목록에 없습니다: $unknown (${handlerMethod.shortLogMessage})"
		}

		val sorted = ApiResponses()
		responses.filterKeys { it.startsWith("2") }.toSortedMap().forEach { (status, response) -> sorted.addApiResponse(status, response) }
		errors.groupBy { it.status.value() }.toSortedMap().forEach { (status, group) ->
			sorted.addApiResponse(status.toString(), errorResponse(group, data))
		}
		responses.filterKeys { it !in sorted }.forEach { (status, response) -> sorted.addApiResponse(status, response) }
		operation.responses = sorted
		return operation
	}

	/** [PublicApi]나 @SecurityRequirements()로 security가 빈 목록이면 공개 API다. null이면 전역 bearer 요구가 적용된다. */
	private fun requiresLogin(operation: Operation): Boolean = operation.security?.isEmpty() != true

	private fun errorResponse(group: List<ErrorCode>, data: Map<String, Any?>): ApiResponse {
		val examples = group.associate { error ->
			error.code to Example()
				.summary("${error.code} ${error.message}")
				.value(
					linkedMapOf(
						"success" to false,
						"code" to error.code,
						"message" to error.message,
						"data" to (data[error.code] ?: defaultData(error)),
					),
				)
		}
		return ApiResponse()
			.description(group.joinToString("\n") { "- `${it.code}` ${it.message}" })
			.content(
				Content().addMediaType(
					JSON,
					MediaType().schema(Schema<Any>().`$ref`(ERROR_SCHEMA_REF)).examples(examples),
				),
			)
	}

	/** 입력값 오류(COMMON400)는 GlobalExceptionHandler가 data.errors에 필드별 사유를 담는다. */
	private fun defaultData(error: ErrorCode): Any? =
		if (error == CommonErrorCode.INVALID_INPUT) {
			mapOf("errors" to listOf(mapOf("field" to "필드 이름", "reason" to "검증 메시지")))
		} else {
			null
		}

	private fun parseJson(data: ErrorData, handlerMethod: HandlerMethod): Any? =
		try {
			Json.mapper().readValue(data.json, Any::class.java)
		} catch (e: Exception) {
			throw IllegalArgumentException("Swagger 문서: ${data.code}의 data 예시가 JSON이 아닙니다 (${handlerMethod.shortLogMessage})", e)
		}

	private companion object {
		const val JSON = "application/json"
		const val ERROR_SCHEMA_REF = "#/components/schemas/${ErrorResponseDoc.SCHEMA_NAME}"
		const val SUCCESS_DESCRIPTION = "성공"
		val DEFAULT_SUCCESS_DESCRIPTIONS = setOf("OK", "Created", "default response")
	}
}
