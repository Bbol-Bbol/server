package com.bbolbbol.server.support

import com.bbolbbol.server.global.common.ApiResponse
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 테스트 전용 컨트롤러. src/test에만 있어서 운영 클래스패스에는 포함되지 않음 */
@RestController
@RequestMapping("/test-support")
class TestSupportController {

	@GetMapping("/whoami")
	fun whoami(): ApiResponse<Any> = ApiResponse.ok(SecurityContextHolder.getContext().authentication?.principal)

	@GetMapping("/principal-type")
	fun principalType(): ApiResponse<String> =
		ApiResponse.ok(SecurityContextHolder.getContext().authentication?.principal?.javaClass?.name)
}
