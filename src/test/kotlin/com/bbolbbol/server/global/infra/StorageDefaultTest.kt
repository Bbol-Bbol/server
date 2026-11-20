package com.bbolbbol.server.global.infra

import com.bbolbbol.server.global.infra.storage.LocalFileStorage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.io.ClassPathResource

class StorageDefaultTest {

	@Test
	@DisplayName("storage.type 속성이 없어도 로컬 저장소 빈이 만들어진다(matchIfMissing)")
	fun missingCreatesLocalStorage() {
		ApplicationContextRunner()
			.withUserConfiguration(LocalFileStorage::class.java)
			.withPropertyValues("storage.local.base-dir=build/test-uploads")
			.run { ctx ->
				assertThat(ctx).hasNotFailed()
				assertThat(ctx).hasSingleBean(LocalFileStorage::class.java)
			}
	}

	@Test
	@DisplayName("storage.type=local이면 로컬 저장소 빈이 만들어진다")
	fun localCreatesLocalStorage() {
		ApplicationContextRunner()
			.withUserConfiguration(LocalFileStorage::class.java)
			.withPropertyValues("storage.type=local", "storage.local.base-dir=build/test-uploads")
			.run { ctx ->
				assertThat(ctx).hasNotFailed()
				assertThat(ctx).hasSingleBean(LocalFileStorage::class.java)
			}
	}

	@Test
	@DisplayName("application.yml의 storage.type 기본값 표현식은 \${STORAGE_TYPE:local}이다")
	fun yamlDefault() {
		val value = YamlPropertySourceLoader().load("application.yml", ClassPathResource("application.yml"))
			.firstNotNullOfOrNull { it.getProperty("storage.type") }
		assertThat(value.toString()).isEqualTo("\${STORAGE_TYPE:local}")
	}
}
