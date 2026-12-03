package com.bbolbbol.server.domain.userquest

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * 카카오 호출 제한(USERQUEST4291, HTTP 429): 장소 검색 분당 30회, 카카오 장소로 만들기 분당 10회(사용자별 1분 창).
 * 시계는 MutableClock이라 창이 끝나는 것을 시계를 움직여 확인한다. 사용자는 테스트마다 새로 만들어서 다른 테스트의 횟수와 섞이지 않는다.
 */
class UserQuestRateLimitApiTest : UserQuestTestBase() {

	private fun search(viewer: Long, query: String = "카페") = getUrl("/user-quests/place-candidates?query=$query", viewer)

	/** 서울 밖이라 카카오 확인에서 USERQUEST4003으로 끝나는 만들기(하루 한도를 쓰지 않는다). */
	private fun abroadBody() = createBody(
		placeId = null,
		extra = mapOf("kakaoPlaceId" to "FAKE-1004", "placeName" to "해운대 해수욕장", "lat" to 35.1587, "lng" to 129.1604),
	)

	private fun kakaoBody() = createBody(
		placeId = null,
		extra = mapOf("kakaoPlaceId" to "FAKE-1001", "placeName" to "뽈뽈 테스트 카페 광화문점", "lat" to 37.5725, "lng" to 126.9765),
	)

	@Test
	@DisplayName("장소 검색: 1분에 30번까지는 되고 31번째는 429 USERQUEST4291이다. 다른 사용자는 영향이 없고 1분이 지나면 다시 된다")
	fun placeSearchLimit() {
		repeat(30) { search(me).andExpect(status().isOk) }
		search(me).expectError(429, "USERQUEST4291")
			.andExpect(jsonPath("$.message").value("잠시 후 다시 시도해 주세요. 요청이 너무 많아요."))
			.andExpect(jsonPath("$.data").doesNotExist())
		// 넘은 뒤에는 카카오를 부르지 않는다: 카카오 장애 검색어도 KAKAO502가 아니라 429다
		search(me, "DEV-KAKAO-DOWN").expectError(429, "USERQUEST4291")
		search(other).andExpect(status().isOk)

		clock.setKst("2026-11-10T12:00:59")
		search(me).expectError(429, "USERQUEST4291")
		clock.setKst("2026-11-10T12:01:00")
		search(me).andExpect(status().isOk)
	}

	@Test
	@DisplayName("장소 검색의 입력 오류(COMMON400)는 카카오를 부르지 않아 세지 않는다")
	fun invalidSearchesAreNotCounted() {
		repeat(40) { getUrl("/user-quests/place-candidates?query=", me).expectError(400, "COMMON400") }
		repeat(30) { search(me).andExpect(status().isOk) }
		search(me).expectError(429, "USERQUEST4291")
	}

	@Test
	@DisplayName("카카오 장소로 만들기: 1분에 10번까지 카카오로 확인하고(실패한 확인도 센다) 11번째는 429 USERQUEST4291이며 퀘스트가 생기지 않는다")
	fun kakaoCreateLimit() {
		repeat(10) { createQuest(abroadBody()).expectError(400, "USERQUEST4003") }
		createQuest(kakaoBody()).expectError(429, "USERQUEST4291")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
		// 다른 사용자는 영향이 없다
		createQuest(kakaoBody(), other).andExpect(status().isCreated)
		// 1분이 지나면 다시 된다
		clock.setKst("2026-11-10T12:01:00")
		createQuest(kakaoBody()).andExpect(status().isCreated)
	}

	@Test
	@DisplayName("뽈뽈 장소(placeId)로 만들기는 카카오를 부르지 않아 세지 않고, 카카오 제한에 걸려도 만들 수 있다. 장소 검색과 만들기는 따로 센다")
	fun placeIdCreateIsNotCounted() {
		repeat(10) { createQuest(abroadBody()).expectError(400, "USERQUEST4003") }
		createQuest(abroadBody()).expectError(429, "USERQUEST4291")
		createQuest(createBody(placeId = cafeId)).andExpect(status().isCreated)
		search(me).andExpect(status().isOk)
	}

	@Test
	@DisplayName("입력 오류(COMMON400)로 끝난 만들기는 카카오 확인 전이라 세지 않는다: 그 뒤에도 같은 1분 안에 카카오 확인 10번이 그대로 남아 있다")
	fun invalidCreatesAreNotCounted() {
		repeat(12) { createQuest(createBody(placeId = null, title = null, extra = mapOf("kakaoPlaceId" to "FAKE-1001"))).expectError(400, "COMMON400") }
		repeat(10) { createQuest(abroadBody()).expectError(400, "USERQUEST4003") }
		createQuest(abroadBody()).expectError(429, "USERQUEST4291")
	}

	@Test
	@DisplayName("하루 한도(USERQUEST429)가 카카오 호출 제한보다 먼저다: 한도를 채운 사용자는 카카오 장소로 만들어도 USERQUEST429다")
	fun dailyLimitComesFirst() {
		repeat(3) { createQuest(createBody(placeId = cafeId)).andExpect(status().isCreated) }
		repeat(12) { createQuest(kakaoBody()).expectError(429, "USERQUEST429") }
	}
}
