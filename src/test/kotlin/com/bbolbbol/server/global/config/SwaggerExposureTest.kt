package com.bbolbbol.server.global.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.core.io.ClassPathResource
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** API 문서(OpenAPI, Swagger UI)는 기본 켜짐이다(팀 원본 동작). */
class SwaggerExposureTest {

	private fun yamlValue(file: String, key: String): Any? =
		YamlPropertySourceLoader().load(file, ClassPathResource(file)).firstNotNullOfOrNull { it.getProperty(key) }

	@Test
	@DisplayName("기본 설정(application.yml)에는 springdoc enabled=false가 없다")
	fun defaults() {
		assertThat(yamlValue("application.yml", "springdoc.api-docs.enabled")).isNull()
		assertThat(yamlValue("application.yml", "springdoc.swagger-ui.enabled")).isNull()
	}

	@Nested
	@SpringBootTest
	@AutoConfigureMockMvc
	@ActiveProfiles("test")
	inner class EnabledByDefault {
		@Autowired lateinit var mvc: MockMvc

		@Test
		@DisplayName("기본 설정에서 /v3/api-docs는 200이고 /swagger-ui.html은 404가 아니다(리다이렉트 허용)")
		fun exposed() {
			mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andExpect(jsonPath("$.openapi").exists())
			assertThat(mvc.perform(get("/swagger-ui.html")).andReturn().response.status).isNotEqualTo(404)
		}
	}
}
