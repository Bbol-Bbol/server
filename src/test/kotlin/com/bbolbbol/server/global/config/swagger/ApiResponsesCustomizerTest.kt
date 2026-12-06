package com.bbolbbol.server.global.config.swagger

import com.bbolbbol.server.domain.auth.exception.AuthErrorCode
import com.bbolbbol.server.domain.auth.exception.EmailErrorCode
import com.bbolbbol.server.domain.auth.exception.KakaoErrorCode
import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.quest.exception.QuestErrorCode
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.user.exception.UserErrorCode
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FileErrorCode
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.responses.ApiResponses
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.web.method.HandlerMethod

class ApiResponsesCustomizerTest {

	private val catalog = ErrorCodeCatalog()
	private val customizer = ApiResponsesCustomizer(catalog)

	@Suppress("unused")
	class FakeController {
		@ApiCreated
		@ApiErrorCodes("COMMON400", "COMPLETION409", "COMPLETION4091")
		fun create() {}

		@PublicApi
		@ApiErrorCodes("COMMON400")
		fun publicApi() {}

		fun plain() {}

		@ApiErrorCodes("EMAIL4002", data = [ErrorData("EMAIL4002", """{"remainingAttempts": 4}""")])
		fun withData() {}

		@ApiErrorCodes("NOPE999")
		fun unknownCode() {}

		@ApiErrorCodes("COMMON400", data = [ErrorData("PLACE404", "null")])
		fun dataForUndeclaredCode() {}

		@ApiErrorCodes("COMMON400", data = [ErrorData("COMMON400", "{not json")])
		fun brokenJson() {}
	}

	private fun customize(method: String): Operation =
		customizer.customize(
			Operation().responses(ApiResponses().addApiResponse("200", ApiResponse().description("OK"))),
			HandlerMethod(FakeController(), FakeController::class.java.getMethod(method)),
		)

	@Suppress("UNCHECKED_CAST")
	private fun exampleValue(operation: Operation, status: String, code: String): Map<String, Any?> =
		operation.responses[status]!!.content["application/json"]!!.examples[code]!!.value as Map<String, Any?>

	@Suppress("UNCHECKED_CAST")
	private fun exampleData(operation: Operation, status: String, code: String): Map<String, Any?> =
		exampleValue(operation, status, code)["data"] as Map<String, Any?>

	@Test
	@DisplayName("프로젝트의 ErrorCode enum을 모두 찾는다")
	fun catalogFindsAllEnums() {
		val expected = listOf(
			CommonErrorCode.entries, FileErrorCode.entries, AuthErrorCode.entries, EmailErrorCode.entries,
			KakaoErrorCode.entries, UserErrorCode.entries, PlaceErrorCode.entries, CompletionErrorCode.entries,
			QuestErrorCode.entries, UserQuestErrorCode.entries, ReviewErrorCode.entries,
		).flatten().map { it.code }
		assertThat(catalog.codes.keys).containsAll(expected)
	}

	@Test
	@DisplayName("테스트 코드 안의 예시용 enum은 찾지 않는다(같은 코드가 있어도 실제 enum의 문구를 쓴다)")
	fun catalogIgnoresTestEnums() {
		assertThat(catalog.find("USER4092").message).isEqualTo(UserErrorCode.NICKNAME_DUPLICATED.message)
		assertThat(catalog.codes).doesNotContainKey("SAMPLE4092")
	}

	@Test
	@DisplayName("@ApiCreated는 성공 응답을 201로 옮기고, 에러는 상태 코드 순서로 묶어 enum 문구로 예시를 만든다")
	fun createdAndGroupedErrors() {
		val operation = customize("create")

		assertThat(operation.responses.keys).containsExactly("201", "400", "401", "409")
		assertThat(operation.responses["201"]!!.description).isEqualTo("성공")

		val conflict = operation.responses["409"]!!
		assertThat(conflict.content["application/json"]!!.examples.keys).containsExactly("COMPLETION409", "COMPLETION4091")
		assertThat(conflict.content["application/json"]!!.schema.`$ref`).isEqualTo("#/components/schemas/ErrorResponse")
		assertThat(conflict.description).contains("`COMPLETION409` ${CompletionErrorCode.ALREADY_COMPLETED_TODAY.message}")
		assertThat(exampleValue(operation, "409", "COMPLETION4091"))
			.containsEntry("success", false)
			.containsEntry("code", "COMPLETION4091")
			.containsEntry("message", CompletionErrorCode.PHOTO_ALREADY_UPLOADED.message)
			.containsEntry("data", null)

		assertThat(exampleData(operation, "400", "COMMON400")).containsKey("errors")
	}

	@Test
	@DisplayName("@PublicApi는 자물쇠를 없애고 AUTH401을 붙이지 않는다")
	fun publicApi() {
		val operation = customize("publicApi")

		assertThat(operation.security).isEmpty()
		assertThat(operation.responses.keys).containsExactly("200", "400")
	}

	@Test
	@DisplayName("로그인이 필요한 API에는 표시가 없어도 AUTH401이 붙는다")
	fun unauthorizedByDefault() {
		val operation = customize("plain")

		assertThat(operation.responses.keys).containsExactly("200", "401")
		assertThat(exampleValue(operation, "401", "AUTH401")).containsEntry("message", CommonErrorCode.UNAUTHORIZED.message)
	}

	@Test
	@DisplayName("ErrorData의 JSON이 그 코드 예시의 data가 된다")
	fun exampleData() {
		val operation = customize("withData")

		assertThat(exampleData(operation, "400", "EMAIL4002")).containsEntry("remainingAttempts", 4)
	}

	@Test
	@DisplayName("enum에 없는 코드, 목록에 없는 코드의 data, JSON이 아닌 data는 문서를 만들 때 실패한다")
	fun invalidDeclarations() {
		assertThatThrownBy { customize("unknownCode") }
			.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("NOPE999")
		assertThatThrownBy { customize("dataForUndeclaredCode") }
			.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("PLACE404")
		assertThatThrownBy { customize("brokenJson") }
			.isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("COMMON400")
	}
}
