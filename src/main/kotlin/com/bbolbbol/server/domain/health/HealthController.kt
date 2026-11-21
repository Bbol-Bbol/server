package com.bbolbbol.server.domain.health

import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.config.swagger.PublicApi
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 서버가 켜져 있는지 확인하는 공개 API
 * (프론트에서 연결 테스트할 때 쓰면 됨) */
@Tag(name = ApiTags.HEALTH)
@RestController
@RequestMapping("/health")
class HealthController {

	@Operation(
		summary = "서버 상태 확인",
		description = "서버가 켜져 있으면 `data.status`가 `UP`입니다. 로그인 없이 부를 수 있어서 앱에서 서버 연결을 확인할 때 씁니다.",
	)
	@PublicApi
	@GetMapping
	fun health(): ApiResponse<Map<String, String>> = ApiResponse.ok(mapOf("status" to "UP"))
}
