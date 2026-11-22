package com.bbolbbol.server.global.config.swagger

import com.bbolbbol.server.global.error.CommonErrorCode
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** 실제로 만들어진 Swagger 문서(/v3/api-docs)를 읽어 공통 장치가 적용됐는지 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiDocsTest {

	@Autowired
	lateinit var mvc: MockMvc

	private val docs: String by lazy {
		mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)
	}

	private fun <T> read(path: String): T = JsonPath.read(docs, path)

	@Test
	@DisplayName("API 묶음은 정한 순서로 나오고 설명이 있다")
	fun tags() {
		val names: List<String> = read("$.tags[*].name")
		assertThat(names).startsWith(
			ApiTags.AUTH, ApiTags.USER, ApiTags.PLACE, ApiTags.COMPLETION, ApiTags.POINT, ApiTags.RANKING, ApiTags.HEALTH,
		)
		assertThat(read<List<String>>("$.tags[0:7].description")).hasSize(7).allMatch { it.isNotBlank() }
	}

	@Test
	@DisplayName("상태 확인 API는 공개 API로 문서화된다")
	fun health() {
		assertThat(read<List<String>>("$.paths['/health'].get.tags")).containsExactly(ApiTags.HEALTH)
		assertThat(read<String>("$.paths['/health'].get.summary")).isEqualTo("서버 상태 확인")
		assertThat(read<List<Any>>("$.paths['/health'].get.security")).isEmpty()
		assertThat(read<Map<String, Any>>("$.paths['/health'].get.responses").keys).containsExactly("200")
	}

	@Test
	@DisplayName("로그인이 필요한 API에는 AUTH401 예시가 붙는다")
	fun unauthorized() {
		val example: Map<String, Any?> =
			read("$.paths['/users/me'].get.responses['401'].content['application/json'].examples['AUTH401'].value")
		assertThat(example)
			.containsEntry("success", false)
			.containsEntry("code", "AUTH401")
			.containsEntry("message", CommonErrorCode.UNAUTHORIZED.message)
	}

	@Test
	@DisplayName("에러 응답 스키마가 있고 공통 응답 필드에 설명이 붙는다")
	fun schemas() {
		assertThat(read<Map<String, Any>>("$.components.schemas.ErrorResponse.properties").keys)
			.contains("success", "code", "message", "data")
		assertThat(read<String>("$.components.schemas.ApiResponseMeResponse.properties.success.description")).isEqualTo("성공 여부")
	}

	@Test
	@DisplayName("응답의 Content-Type은 application/json으로 적힌다")
	fun contentType() {
		assertThat(read<Map<String, Any>>("$.paths['/users/me'].get.responses['200'].content").keys)
			.containsExactly("application/json")
	}
}
