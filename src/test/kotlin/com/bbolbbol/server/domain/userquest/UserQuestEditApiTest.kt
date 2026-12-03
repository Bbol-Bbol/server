package com.bbolbbol.server.domain.userquest

import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

/** PATCH /user-quests/{id}(수정), DELETE /user-quests/{id}(삭제). */
class UserQuestEditApiTest : UserQuestTestBase() {

	private fun patchQuest(id: Long, body: String, viewer: Long = me) = patchJson("/user-quests/$id", body, viewer)

	private fun detail(id: Long, viewer: Long = me) = data(getUrl("/user-quests/$id", viewer).andExpect(status().isOk))

	// ---- 수정

	@Test
	@DisplayName("수정 성공: 제목, 설명, 모집 마감일, 정원, 정보 공개를 한꺼번에 바꾸고 200과 바뀐 상세를 받는다. 장소와 수행일, 초대 코드는 그대로다")
	fun updateSuccess() {
		val q = created(createBody(questDate = today.plusDays(5), recruitUntil = today.plusDays(1), capacity = 3))
		val id = questId(q)
		clock.setKst("2026-11-10T15:30:45")
		val r = patchQuest(id, """{"title":"새 제목","description":"새 설명","recruitUntil":"${today.plusDays(5)}","capacity":6,"showCreatorProfile":false}""")
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("퀘스트를 수정했습니다."))
		val d = data(r)
		assertThat(d.at("/title").asString()).isEqualTo("새 제목")
		assertThat(d.at("/description").asString()).isEqualTo("새 설명")
		assertThat(d.at("/recruitUntil").asString()).isEqualTo("2026-11-15")
		assertThat(d.at("/capacity").asInt()).isEqualTo(6)
		assertThat(d.at("/showCreatorProfile").asBoolean()).isFalse()
		assertThat(d.at("/questDate").asString()).isEqualTo("2026-11-15")
		assertThat(d.at("/placeId").asLong()).isEqualTo(cafeId)
		assertThat(d.at("/shareCode").asString()).isEqualTo(q.at("/shareCode").asString())
		assertThat(d.propertyNames().toList()).isEqualTo(q.propertyNames().toList())
		assertThat(detail(id).at("/title").asString()).isEqualTo("새 제목")
		val row = jdbc.queryForMap("SELECT updated_at, created_at FROM user_quests WHERE id = ?", id)
		assertThat(row["updated_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T15:30:45")
		assertThat(row["created_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T12:00")
	}

	@Test
	@DisplayName("보낸 필드만 바꾼다: 제목만, 설명만(빈 문자열이면 지움), 앞뒤 공백은 자른다")
	fun partialUpdate() {
		val id = questId(created())
		assertThat(patchQuest(id, """{"title":"  바꾼 제목  "}""").andExpect(status().isOk).let { data(it) }.at("/title").asString()).isEqualTo("바꾼 제목")
		var d = detail(id)
		assertThat(d.at("/description").asString()).isEqualTo("한옥 카페 투어")
		assertThat(d.at("/capacity").asInt()).isEqualTo(3)

		patchQuest(id, """{"description":""}""").andExpect(status().isOk)
		d = detail(id)
		assertThat(d.at("/description").asString()).isEmpty()
		assertThat(d.at("/title").asString()).isEqualTo("바꾼 제목")

		patchQuest(id, """{"showCreatorProfile":false}""").andExpect(status().isOk)
		assertThat(detail(id).at("/showCreatorProfile").asBoolean()).isFalse()
	}

	@Test
	@DisplayName("모집 마감일 수정 범위: 오늘 이상, 수행일 이하(수행일 당일 마감 허용). 모집 중일 때만 고칠 수 있다")
	fun recruitUntilRules() {
		val recruiting = questId(created(createBody(questDate = today.plusDays(4), recruitUntil = today.plusDays(1))))
		fun fields(id: Long, until: String) = errorFields(patchQuest(id, """{"recruitUntil":"$until"}"""))
		assertThat(fields(recruiting, today.minusDays(1).toString())).containsExactly("recruitUntil") // 어제
		assertThat(fields(recruiting, today.plusDays(5).toString())).containsExactly("recruitUntil") // 수행일(11-14)보다 늦다
		patchQuest(recruiting, """{"recruitUntil":"${today.plusDays(4)}"}""").andExpect(status().isOk) // 수행일 당일
		assertThat(detail(recruiting).at("/recruitUntil").asString()).isEqualTo("2026-11-14")
		patchQuest(recruiting, """{"recruitUntil":"$today"}""").andExpect(status().isOk) // 오늘로 당기기
		var d = detail(recruiting)
		assertThat(d.at("/recruitUntil").asString()).isEqualTo("2026-11-10")
		assertThat(d.at("/status").asString()).isEqualTo("RECRUITING")
		assertThat(d.at("/questDate").asString()).describedAs("수행일은 그대로").isEqualTo("2026-11-14")

		// 마감이 지난 뒤에는 다시 늘려 모집할 수 없다(USERQUEST4007). 다른 칸은 고칠 수 있다(참여자 2명이라 모집 마감 상태)
		join(quests.findById(recruiting).orElseThrow(), other)
		clock.setKst("2026-11-11T09:00:00")
		d = detail(recruiting)
		assertThat(d.at("/status").asString()).isEqualTo("CLOSED")
		assertThat(d.at("/recruiting").asBoolean()).isFalse()
		patchQuest(recruiting, """{"recruitUntil":"${today.plusDays(3)}"}""").expectError(400, "USERQUEST4007")
		patchQuest(recruiting, """{"recruitUntil":"어제"}""").expectError(400, "COMMON400") // 형식 오류는 역직렬화에서 먼저 걸린다
		patchQuest(recruiting, """{"title":"마감 뒤 제목","recruitUntil":"${today.plusDays(3)}"}""").expectError(400, "USERQUEST4007")
		assertThat(detail(recruiting).at("/title").asString()).describedAs("같이 보낸 제목도 바뀌지 않는다").isEqualTo("카페 같이 가요")
		patchQuest(recruiting, """{"title":"마감 뒤 제목","capacity":5}""").andExpect(status().isOk)
		assertThat(detail(recruiting).at("/recruitUntil").asString()).isEqualTo("2026-11-10")
	}

	@Test
	@DisplayName("수행일은 바꿀 수 없다: questDate를 보내면 같은 날이든 다른 날이든 COMMON400(필드 questDate)이고 같이 보낸 칸도 바뀌지 않는다")
	fun questDateCannotChange() {
		val id = questId(created(createBody(questDate = today.plusDays(3), recruitUntil = today.plusDays(1))))
		assertThat(errorFields(patchQuest(id, """{"questDate":"${today.plusDays(5)}"}"""))).containsExactly("questDate")
		assertThat(errorFields(patchQuest(id, """{"questDate":"${today.plusDays(3)}"}"""))).containsExactly("questDate")
		assertThat(errorFields(patchQuest(id, """{"title":"새 제목","questDate":"${today.plusDays(5)}"}"""))).containsExactly("questDate")
		val d = detail(id)
		assertThat(d.at("/questDate").asString()).isEqualTo("2026-11-13")
		assertThat(d.at("/title").asString()).isEqualTo("카페 같이 가요")
	}

	@Test
	@DisplayName("수정 입력 오류(COMMON400): 바꿀 값이 하나도 없음, 제목 길이, 설명 길이, 정원 범위, 날짜와 숫자 형식")
	fun updateValidation() {
		val id = questId(created())
		assertThat(errorFields(patchQuest(id, "{}"))).containsExactly("body")
		assertThat(errorFields(patchQuest(id, """{"title":null,"description":null}"""))).containsExactly("body")
		assertThat(errorFields(patchQuest(id, """{"title":"가"}"""))).containsExactly("title")
		assertThat(errorFields(patchQuest(id, """{"title":"${"가".repeat(31)}"}"""))).containsExactly("title")
		assertThat(errorFields(patchQuest(id, """{"description":"${"가".repeat(301)}"}"""))).containsExactly("description")
		assertThat(errorFields(patchQuest(id, """{"capacity":1}"""))).containsExactly("capacity")
		assertThat(errorFields(patchQuest(id, """{"capacity":11}"""))).containsExactly("capacity")
		assertThat(errorFields(patchQuest(id, """{"title":"가","capacity":99}"""))).containsExactlyInAnyOrder("title", "capacity")
		patchQuest(id, """{"capacity":"많이"}""").expectError(400, "COMMON400")
		patchQuest(id, """{"recruitUntil":"어제"}""").expectError(400, "COMMON400")
		patchQuest(id, "not json").expectError(400, "COMMON400")
		assertThat(detail(id).at("/title").asString()).isEqualTo("카페 같이 가요") // 아무것도 바뀌지 않았다
	}

	@Test
	@DisplayName("수정의 경계값: 제목 2자와 30자는 되고 1자와 31자는 COMMON400, 설명 0자와 300자는 되고 301자는 COMMON400, 정원 2와 10은 되고 1과 11은 COMMON400이다. 앞뒤 공백은 자르고 센다. 제목에는 줄바꿈을 쓸 수 없다")
	fun updateBoundaries() {
		val id = questId(created(createBody(capacity = 3)))
		fun title(text: String) = patchQuest(id, mapper.writeValueAsString(mapOf("title" to text)))
		fun description(text: String) = patchQuest(id, mapper.writeValueAsString(mapOf("description" to text)))

		// 제목: 2~30자
		title("가".repeat(30)).andExpect(status().isOk)
		assertThat(detail(id).at("/title").asString()).isEqualTo("가".repeat(30))
		assertThat(errorFields(title("가".repeat(31)))).containsExactly("title")
		title("가나").andExpect(status().isOk)
		assertThat(detail(id).at("/title").asString()).isEqualTo("가나")
		assertThat(errorFields(title("가"))).containsExactly("title")
		title("  " + "나".repeat(30) + "  ").andExpect(status().isOk) // 공백을 자른 길이가 30이면 된다
		assertThat(detail(id).at("/title").asString()).isEqualTo("나".repeat(30))
		assertThat(errorFields(title("다".repeat(31) + "  "))).containsExactly("title") // 자른 길이가 31
		assertThat(errorFields(title("  가  "))).containsExactly("title") // 자른 길이가 1
		assertThat(errorFields(title("가나\n다라"))).containsExactly("title") // 제목에는 줄바꿈도 쓸 수 없다
		assertThat(errorFields(title("가나\u0000다라"))).containsExactly("title")
		assertThat(detail(id).at("/title").asString()).describedAs("실패한 요청은 바꾸지 않는다").isEqualTo("나".repeat(30))

		// 설명: 0~300자
		description("가".repeat(300)).andExpect(status().isOk)
		assertThat(detail(id).at("/description").asString()).hasSize(300)
		assertThat(errorFields(description("가".repeat(301)))).containsExactly("description")
		description("  " + "나".repeat(300) + "  ").andExpect(status().isOk) // 자른 길이가 300
		assertThat(detail(id).at("/description").asString()).isEqualTo("나".repeat(300))
		assertThat(errorFields(description("다".repeat(301) + "  "))).containsExactly("description") // 자른 길이가 301
		description("").andExpect(status().isOk)
		assertThat(detail(id).at("/description").asString()).isEmpty()

		// 정원: 2~10(지금 참여자는 만든 사람 1명)
		patchQuest(id, """{"capacity":2}""").andExpect(status().isOk)
		assertThat(detail(id).at("/capacity").asInt()).isEqualTo(2)
		patchQuest(id, """{"capacity":10}""").andExpect(status().isOk)
		assertThat(detail(id).at("/capacity").asInt()).isEqualTo(10)
		assertThat(errorFields(patchQuest(id, """{"capacity":1}"""))).containsExactly("capacity")
		assertThat(errorFields(patchQuest(id, """{"capacity":11}"""))).containsExactly("capacity")
		assertThat(detail(id).at("/capacity").asInt()).isEqualTo(10)
	}

	@Test
	@DisplayName("수정할 때도 설명에 줄바꿈과 탭을 뺀 제어 문자(NUL 포함)가 있으면 COMMON400(필드 description)이고 아무것도 바뀌지 않는다. 줄바꿈과 탭은 쓸 수 있다")
	fun updateDescriptionControlCharacters() {
		val id = questId(created())
		for (escaped in listOf("""a\u0000b""", """\u0001""", """a\u007Fb""", """a\u0085b""")) {
			assertThat(errorFields(patchQuest(id, """{"description":"$escaped"}"""))).describedAs(escaped).containsExactly("description")
		}
		assertThat(errorFields(patchQuest(id, """{"title":"새 제목","description":"x\u0000y"}"""))).containsExactly("description")
		val d = detail(id)
		assertThat(d.at("/description").asString()).isEqualTo("한옥 카페 투어")
		assertThat(d.at("/title").asString()).isEqualTo("카페 같이 가요")

		patchQuest(id, """{"description":"첫 줄\n둘째\r\n셋째\t줄"}""").andExpect(status().isOk)
		assertThat(detail(id).at("/description").asString()).isEqualTo("첫 줄\n둘째\r\n셋째\t줄")
	}

	@Test
	@DisplayName("수정할 때도 욕설은 USERQUEST4002이고 data.errors에 걸린 칸이 담기며 아무것도 바뀌지 않는다. 사칭 방지 낱말과 낱말 경계를 넘는 글자는 통과한다")
	fun updateForbiddenWord() {
		val id = questId(created())
		fun fields(body: String) =
			json(patchQuest(id, body).expectError(400, "USERQUEST4002")).at("/data/errors").toList().map { it.at("/field").asString() }
		assertThat(fields("""{"title":"$PROFANITY 모임"}""")).containsExactly("title")
		assertThat(fields("""{"description":"$PROFANITY 입니다","capacity":5}""")).containsExactly("description")
		val d = detail(id)
		assertThat(d.at("/title").asString()).isEqualTo("카페 같이 가요")
		assertThat(d.at("/capacity").asInt()).isEqualTo(3)

		patchQuest(id, """{"title":"관리자 모임","description":"도착하면 즉시 발도장 찍어요"}""").andExpect(status().isOk)
		assertThat(detail(id).at("/title").asString()).isEqualTo("관리자 모임")
	}

	@Test
	@DisplayName("정원은 지금 참여한 사람 수보다 적게 못 줄인다(USERQUEST4004). 같게는 줄일 수 있다")
	fun capacityBelowMembers() {
		val q = seedQuest(capacity = 5)
		join(q, other)
		join(q, fx.user("셋째"))
		patchQuest(q.id!!, """{"capacity":2}""").expectError(400, "USERQUEST4004")
		assertThat(detail(q.id!!).at("/capacity").asInt()).isEqualTo(5)
		patchQuest(q.id!!, """{"capacity":3}""").andExpect(status().isOk)
		assertThat(detail(q.id!!).at("/capacity").asInt()).isEqualTo(3)
		patchQuest(q.id!!, """{"capacity":10}""").andExpect(status().isOk)
	}

	@Test
	@DisplayName("만든 사람만 고칠 수 있다(USERQUEST403): 다른 사람, 참여자. 없는 퀘스트와 삭제한 퀘스트는 USERQUEST404이고 참여자가 아닌 사람에게 숨긴 퀘스트도 404다")
	fun updatePermissions() {
		val q = seedQuest()
		join(q, other)
		patchQuest(q.id!!, """{"title":"남의 퀘스트"}""", viewer = fx.user("지나가던이")).expectError(403, "USERQUEST403")
		patchQuest(q.id!!, """{"title":"참여자가 고침"}""", viewer = other).expectError(403, "USERQUEST403")
		assertThat(detail(q.id!!).at("/title").asString()).isEqualTo("시드 퀘스트")

		patchQuest(987654321L, """{"title":"없는 퀘스트"}""").expectError(404, "USERQUEST404")
		patchQuest(q.id!!, """{"title":"가나"}""").andExpect(status().isOk)

		val deleted = seedQuest()
		setQuest(deleted.id!!, "deleted_at", noon)
		patchQuest(deleted.id!!, """{"title":"삭제됨"}""").expectError(404, "USERQUEST404")

		val hidden = seedQuest()
		setQuest(hidden.id!!, "hidden", true)
		patchQuest(hidden.id!!, """{"title":"숨김"}""", viewer = fx.user("또다른이")).expectError(404, "USERQUEST404") // 403이 아니라 404
		patchQuest(hidden.id!!, """{"title":"숨김"}""").andExpect(status().isOk) // 만든 사람은 숨긴 퀘스트도 고친다
	}

	@Test
	@DisplayName("성공했거나 끝났거나 모집에 실패한 퀘스트는 고칠 수 없다: 성공은 USERQUEST4094, 수행일 지남과 모집 실패는 USERQUEST4008. 입력 검사보다 먼저, 권한 검사보다는 나중이다")
	fun updateNotAllowedStates() {
		val succeeded = seedQuest()
		setQuest(succeeded.id!!, "succeeded_at", LocalDateTime.of(2026, 11, 10, 11, 0))
		patchQuest(succeeded.id!!, """{"title":"성공 뒤 수정"}""").expectError(409, "USERQUEST4094")
		patchQuest(succeeded.id!!, "{}").expectError(409, "USERQUEST4094") // 입력 오류보다 먼저
		patchQuest(succeeded.id!!, """{"title":"남이 수정"}""", viewer = other).expectError(403, "USERQUEST403") // 권한이 먼저

		// 수행일이 지남(참여자 2명이라 ENDED)
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(3))
		join(ended, other)
		patchQuest(ended.id!!, """{"title":"끝난 뒤 수정"}""").expectError(400, "USERQUEST4008")
		patchQuest(ended.id!!, """{"title":"$PROFANITY 모임"}""").expectError(400, "USERQUEST4008") // 금칙어보다 먼저
		patchQuest(ended.id!!, "{}").expectError(400, "USERQUEST4008") // 입력 오류보다 먼저
		patchQuest(ended.id!!, """{"recruitUntil":"$today"}""").expectError(400, "USERQUEST4008") // 모집 끝남보다 먼저

		// 모집 실패: 마감이 지났는데 만든 사람뿐(수행일 전이어도)
		val cancelled = seedQuest(questDate = today.plusDays(2), recruitUntil = today.minusDays(1))
		getUrl("/user-quests/${cancelled.id}").andExpect(jsonPath("$.data.status").value("CANCELLED"))
		patchQuest(cancelled.id!!, """{"title":"모집 실패 뒤 수정"}""").expectError(400, "USERQUEST4008")

		// 수행일(오늘)에는 성공 전이면 아직 고칠 수 있다
		val questDay = seedQuest(questDate = today, recruitUntil = today.minusDays(2))
		join(questDay, other)
		patchQuest(questDay.id!!, """{"title":"수행일 수정"}""").andExpect(status().isOk)
		clock.setKst("2026-11-11T00:00:00")
		patchQuest(questDay.id!!, """{"title":"다음 날 수정"}""").expectError(400, "USERQUEST4008")
	}

	@Test
	@DisplayName("수정은 로그인이 필요하다")
	fun updateRequiresLogin() {
		patchJson("/user-quests/1", """{"title":"가나"}""", id = null).expectError(401, "AUTH401")
	}

	// ---- 삭제

	@Test
	@DisplayName("삭제 성공: 200과 data null. 행은 남기고 deleted_at만 채우며 상세, 초대 코드, 공개 목록, 내 목록 어디에도 안 보인다")
	fun deleteSuccess() {
		val q = created()
		val id = questId(q)
		join(quests.findById(id).orElseThrow(), other)
		clock.setKst("2026-11-10T16:00:00")
		deleteUrl("/user-quests/$id")
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("퀘스트를 삭제했습니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))

		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE id = ? AND deleted_at IS NOT NULL", id)).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ?", id)).isEqualTo(2) // 참여 기록도 남는다
		for (viewer in listOf(me, other)) {
			getUrl("/user-quests/$id", viewer).expectError(404, "USERQUEST404")
			getUrl("/user-quests/codes/${q.at("/shareCode").asString()}", viewer).expectError(404, "USERQUEST404")
			assertThat(data(getUrl("/user-quests", viewer)).at("/items").size()).isZero()
			assertThat(data(getUrl("/users/me/user-quests", viewer)).at("/items").size()).isZero()
		}
	}

	@Test
	@DisplayName("삭제는 만든 사람만(USERQUEST403)이고, 두 번째 삭제와 없는 퀘스트는 USERQUEST404다")
	fun deletePermissions() {
		val q = seedQuest()
		join(q, other)
		deleteUrl("/user-quests/${q.id}", other).expectError(403, "USERQUEST403")
		deleteUrl("/user-quests/${q.id}", fx.user("지나가던이")).expectError(403, "USERQUEST403")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE id = ? AND deleted_at IS NULL", q.id!!)).isEqualTo(1)

		deleteUrl("/user-quests/${q.id}").andExpect(status().isOk)
		deleteUrl("/user-quests/${q.id}").expectError(404, "USERQUEST404")
		deleteUrl("/user-quests/${q.id}", other).expectError(404, "USERQUEST404")
		deleteUrl("/user-quests/987654321").expectError(404, "USERQUEST404")
		deleteUrl("/user-quests/abc").expectError(400, "COMMON400")
	}

	@Test
	@DisplayName("성공했거나 끝난 퀘스트도 삭제할 수 있고, 숨긴 퀘스트는 참여자가 아닌 사람에게 404다")
	fun deleteAnyState() {
		val succeeded = seedQuest()
		setQuest(succeeded.id!!, "succeeded_at", noon)
		deleteUrl("/user-quests/${succeeded.id}").andExpect(status().isOk)
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(5))
		deleteUrl("/user-quests/${ended.id}").andExpect(status().isOk)
		val hidden = seedQuest()
		setQuest(hidden.id!!, "hidden", true)
		deleteUrl("/user-quests/${hidden.id}", fx.user("지나가던이")).expectError(404, "USERQUEST404")
		deleteUrl("/user-quests/${hidden.id}").andExpect(status().isOk)
	}

	@Test
	@DisplayName("삭제는 로그인이 필요하다")
	fun deleteRequiresLogin() {
		deleteUrl("/user-quests/1", id = null).expectError(401, "AUTH401")
	}
}
