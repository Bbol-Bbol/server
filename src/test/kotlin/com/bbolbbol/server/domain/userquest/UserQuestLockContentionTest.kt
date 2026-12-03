package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.dto.UserQuestCreateRequest
import com.bbolbbol.server.domain.userquest.service.UserQuestCreationService
import com.bbolbbol.server.support.RowLockContention
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode

/**
 * 잠금(만들기 한도 행)이 제 일을 하는지 확인한다. 요청 둘이 우연히 겹치기를 바라지 않고 [RowLockContention]으로 겹침을 직접 만든다:
 * 첫 요청(holder)이 잠금을 잡고 커밋하지 않은 동안 두 번째 요청(contender)을 보내면, 잠금이 있을 때만 두 번째 요청이 기다렸다가(contenderWaited) 첫 요청의 결과를 보고 판단한다.
 * 기다리는지는 DB가 알려 주는 대기 세션으로 보므로 H2와 PostgreSQL 모두에서 돈다.
 * 잠금을 빼면 두 번째 요청이 기다리지 않고 끝나서 한도 초과 같은 잘못된 최종 상태가 매번 나온다.
 */
class UserQuestLockContentionTest : UserQuestTestBase() {

	@Autowired lateinit var creation: UserQuestCreationService
	@Autowired lateinit var txTemplate: TransactionTemplate

	private lateinit var contention: RowLockContention

	@BeforeEach
	fun setUpContention() {
		contention = RowLockContention(jdbc, txTemplate)
	}

	/** HTTP 응답(상태 코드와 본문). 두 번째 요청을 다른 스레드에서 보낼 때 쓴다. */
	private class Http(val status: Int, val body: JsonNode) {
		val code: String get() = body.at("/code").asString()
	}

	private fun httpPost(url: String, userId: Long, body: String? = null): Http {
		val request = post(url).header("Authorization", auth(userId))
		if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body)
		val res = mvc.perform(request).andReturn().response
		return Http(res.status, mapper.readTree(res.getContentAsString(Charsets.UTF_8)))
	}

	@Test
	@DisplayName("하루 한도: 세 번째 만들기가 커밋되기 전에 온 네 번째 만들기는 만들기 한도 잠금을 기다렸다가 세 개가 된 것을 보고 USERQUEST429가 된다(잠금을 빼면 4개가 만들어진다)")
	fun dailyCreateLimitUnderCreateLock() {
		repeat(2) { seedQuest() } // 오늘 이미 2개 만들었다
		val request = UserQuestCreateRequest(
			placeId = cafeId, kakaoPlaceId = null, placeName = null, lat = null, lng = null, title = "세 번째", description = null,
			questDate = today.plusDays(1), recruitUntil = today, capacity = 3, showCreatorProfile = null,
		)
		val r = contention.run(
			holder = { creation.create(me, request) },
			contender = { httpPost("/user-quests", me, createBody(title = "네 번째")) },
		)
		assertThat(r.holder.title).isEqualTo("세 번째")
		assertThat(r.contenderWaited).describedAs("네 번째 만들기가 만들기 한도 잠금을 기다렸다").isTrue()
		assertThat(r.contender.status).isEqualTo(429)
		assertThat(r.contender.code).isEqualTo("USERQUEST429")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).describedAs("하루 한도(3개)를 넘지 않는다").isEqualTo(3)
	}
}
