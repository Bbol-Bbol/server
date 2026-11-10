package com.bbolbbol.server.global.error

import com.bbolbbol.server.global.common.ApiResponse
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.resource.NoResourceFoundException

@RestControllerAdvice
class GlobalExceptionHandler {

	private val log = LoggerFactory.getLogger(javaClass)

	/** COMMON400의 data.errors 항목 */
	data class FieldError(val field: String, val reason: String)
	data class ValidationErrors(val errors: List<FieldError>)

	@ExceptionHandler(BusinessException::class)
	fun handleBusiness(e: BusinessException): ResponseEntity<ApiResponse<Any>> =
		respond(e.errorCode, e.data)

	// @Valid 요청 바디 검증 실패
	@ExceptionHandler(MethodArgumentNotValidException::class)
	fun handleInvalidBody(e: MethodArgumentNotValidException): ResponseEntity<ApiResponse<Any>> {
		val errors = e.bindingResult.fieldErrors.map {
			FieldError(it.field, it.defaultMessage ?: "올바르지 않은 값입니다.")
		}
		return respond(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
	}

	// @RequestParam, @PathVariable 등 메서드 파라미터 검증 실패
	@ExceptionHandler(HandlerMethodValidationException::class)
	fun handleInvalidParam(e: HandlerMethodValidationException): ResponseEntity<ApiResponse<Any>> {
		val errors = e.parameterValidationResults.flatMap { result ->
			result.resolvableErrors.map {
				FieldError(result.methodParameter.parameterName ?: "unknown", it.defaultMessage ?: "올바르지 않은 값입니다.")
			}
		}
		return respond(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
	}

	@ExceptionHandler(MissingServletRequestParameterException::class)
	fun handleMissingParam(e: MissingServletRequestParameterException): ResponseEntity<ApiResponse<Any>> =
		respond(CommonErrorCode.INVALID_INPUT, ValidationErrors(listOf(FieldError(e.parameterName, "필수 값입니다."))))

	@ExceptionHandler(MethodArgumentTypeMismatchException::class)
	fun handleTypeMismatch(e: MethodArgumentTypeMismatchException): ResponseEntity<ApiResponse<Any>> =
		respond(CommonErrorCode.INVALID_INPUT, ValidationErrors(listOf(FieldError(e.name, "형식이 올바르지 않습니다."))))

	// JSON 형식 오류, 필수 필드 누락(Kotlin non-null) 등
	@ExceptionHandler(HttpMessageNotReadableException::class)
	fun handleUnreadable(e: HttpMessageNotReadableException): ResponseEntity<ApiResponse<Any>> =
		respond(CommonErrorCode.INVALID_INPUT, ValidationErrors(listOf(FieldError("body", "요청 본문을 읽을 수 없습니다. 필드와 형식을 확인하세요."))))

	@ExceptionHandler(NoResourceFoundException::class)
	fun handleNotFound(e: NoResourceFoundException): ResponseEntity<ApiResponse<Any>> =
		respond(CommonErrorCode.NOT_FOUND)

	@ExceptionHandler(HttpRequestMethodNotSupportedException::class)
	fun handleMethodNotAllowed(e: HttpRequestMethodNotSupportedException): ResponseEntity<ApiResponse<Any>> =
		respond(CommonErrorCode.METHOD_NOT_ALLOWED)

	@ExceptionHandler(Exception::class)
	fun handleUnexpected(e: Exception): ResponseEntity<ApiResponse<Any>> {
		log.error("처리되지 않은 예외", e)
		return respond(CommonErrorCode.INTERNAL_SERVER_ERROR)
	}

	private fun respond(errorCode: ErrorCode, data: Any? = null): ResponseEntity<ApiResponse<Any>> =
		ResponseEntity.status(errorCode.status).body(ApiResponse.fail(errorCode, data))
}
