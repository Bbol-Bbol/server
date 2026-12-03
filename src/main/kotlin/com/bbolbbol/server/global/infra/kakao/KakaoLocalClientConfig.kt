package com.bbolbbol.server.global.infra.kakao

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles

/**
 * [KakaoLocalClient] 구현을 한 곳에서 고른다(@Profile로 구현마다 가르지 않는다).
 * - test 프로파일: 키가 있어도 늘 가짜([FakeKakaoLocalClient]). 테스트가 외부 호출을 하지 않게 한다.
 * - local: 키가 있으면 실제([RestKakaoLocalClient]), 없으면 가짜.
 * - 그 밖(운영): 키가 있으면 실제, 없으면 [UnavailableKakaoLocalClient](호출하면 KAKAO502).
 * 키는 환경변수 KAKAO_REST_API_KEY(카카오 디벨로퍼스의 REST API 키, 장소 수집 스크립트와 같은 이름)로만 받고, 주소는
 * KAKAO_LOCAL_API_BASE_URL(기본 https://dapi.kakao.com)이다. 키 값은 로그에 남기지 않는다.
 */
@Configuration
class KakaoLocalClientConfig {

	private val log = LoggerFactory.getLogger(javaClass)

	@Bean
	fun kakaoLocalClient(
		environment: Environment,
		@Value("\${KAKAO_REST_API_KEY:}") apiKey: String,
		@Value("\${KAKAO_LOCAL_API_BASE_URL:https://dapi.kakao.com}") baseUrl: String,
	): KakaoLocalClient {
		val client = select(
			test = environment.acceptsProfiles(Profiles.of("test")),
			local = environment.acceptsProfiles(Profiles.of("local")),
			apiKey = apiKey,
			baseUrl = baseUrl,
		)
		if (client is UnavailableKakaoLocalClient) {
			log.warn("KAKAO_REST_API_KEY가 없어 사용자 퀘스트의 장소 검색을 쓸 수 없습니다(호출하면 KAKAO502).")
		}
		return client
	}

	companion object {
		/** 프로파일과 키 유무로 구현을 고른다. 환경을 읽지 않는 순수 함수라 단위 테스트가 쉽다. */
		internal fun select(test: Boolean, local: Boolean, apiKey: String, baseUrl: String): KakaoLocalClient = when {
			test -> FakeKakaoLocalClient()
			apiKey.isNotBlank() -> RestKakaoLocalClient.create(apiKey.trim(), baseUrl.trim())
			local -> FakeKakaoLocalClient()
			else -> UnavailableKakaoLocalClient()
		}
	}
}
