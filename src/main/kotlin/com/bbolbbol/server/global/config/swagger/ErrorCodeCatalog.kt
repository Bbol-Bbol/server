package com.bbolbbol.server.global.config.swagger

import com.bbolbbol.server.global.error.ErrorCode
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.type.filter.AssignableTypeFilter
import org.springframework.util.ClassUtils

/**
 * 프로젝트 안의 ErrorCode enum을 모두 찾아 code 문자열로 찾게 한다(Swagger 문서용).
 * global 패키지가 도메인의 ErrorCode enum을 직접 import하지 않도록 클래스 경로에서 찾는다.
 * 문서를 처음 만들 때 한 번만 찾는다.
 *
 * ErrorCode 설명의 위치 규칙대로 domain/{도메인}/exception과 global/error 패키지의 최상위 enum만 본다.
 * 테스트 코드 안에 예시로 만든 enum(클래스 안에 들어 있음)은 실제 코드가 아니므로 제외된다.
 */
class ErrorCodeCatalog(private val basePackage: String = BASE_PACKAGE) {

	val codes: Map<String, ErrorCode> by lazy { scan() }

	fun find(code: String): ErrorCode =
		codes[code] ?: throw IllegalArgumentException("Swagger 문서: ErrorCode enum에 없는 에러 코드입니다: $code")

	private fun scan(): Map<String, ErrorCode> {
		val scanner = ClassPathScanningCandidateComponentProvider(false).apply {
			addIncludeFilter(AssignableTypeFilter(ErrorCode::class.java))
		}
		val all = scanner.findCandidateComponents(basePackage)
			.mapNotNull { it.beanClassName }
			.map { ClassUtils.resolveClassName(it, ErrorCode::class.java.classLoader) }
			.filter { it.isEnum && it.enclosingClass == null && it.packageName.substringAfterLast('.') in ERROR_PACKAGES }
			.flatMap { type -> type.enumConstants.map { it as ErrorCode } }
		val duplicated = all.groupBy { it.code }.filterValues { it.size > 1 }.keys
		check(duplicated.isEmpty()) { "에러 코드가 여러 enum에 중복돼 있습니다: $duplicated" }
		return all.associateBy { it.code }
	}

	companion object {
		const val BASE_PACKAGE = "com.bbolbbol.server"
		private val ERROR_PACKAGES = setOf("exception", "error")
	}
}
