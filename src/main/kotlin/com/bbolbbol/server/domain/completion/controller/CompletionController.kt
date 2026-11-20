package com.bbolbbol.server.domain.completion.controller

import com.bbolbbol.server.domain.completion.dto.CompletionRequest
import com.bbolbbol.server.domain.completion.dto.CompletionResponse
import com.bbolbbol.server.domain.completion.service.CompletionService
import com.bbolbbol.server.global.common.ApiResponse
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** 모든 엔드포인트는 인증이 필요하다(SecurityConfig의 anyRequest().authenticated()). */
@RestController
class CompletionController(private val completionService: CompletionService) {

	@PostMapping("/places/{placeId}/completions")
	fun complete(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
		@Valid @RequestBody request: CompletionRequest,
	): ResponseEntity<ApiResponse<CompletionResponse>> {
		val result = completionService.complete(
			userId, placeId, request.lat!!, request.lng!!, request.accuracy!!, request.isMockLocation!!,
		)
		return ApiResponse.createdResponse(result, "퀘스트를 완료했습니다.")
	}
}
