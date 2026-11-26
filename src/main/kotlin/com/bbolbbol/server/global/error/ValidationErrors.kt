package com.bbolbbol.server.global.error

/**
 * COMMON400 응답의 data
 * - 서비스에서 BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(...))로 던지면 됨
 */
data class ValidationErrors(val errors: List<FieldError>)

/**
 * COMMON400의 data.errors 항목
 * - 어떤 입력(field)이 왜(reason) 잘못됐는지
 */
data class FieldError(val field: String, val reason: String)