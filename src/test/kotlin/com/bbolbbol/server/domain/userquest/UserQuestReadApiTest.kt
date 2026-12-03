package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos

/** GET /user-quests/{id}, /user-quests/codes/{code}, GET /user-quests(공개 목록), GET /users/me/user-quests(내 목록). */
class UserQuestReadApiTest : UserQuestTestBase() {

	private fun detail(id: Long, viewer: Long = me): JsonNode = data(getUrl("/user-quests/$id", viewer).andExpect(status().isOk))

	private fun list(query: String = "", viewer: Long = me): JsonNode =
		data(getUrl("/user-quests" + (if (query.isEmpty()) "" else "?$query"), viewer).andExpect(status().isOk))

	private fun mine(query: String = "", viewer: Long = me): JsonNode =
		data(getUrl("/users/me/user-quests" + (if (query.isEmpty()) "" else "?$query"), viewer).andExpect(status().isOk))

	private fun titles(page: JsonNode) = page.at("/items").toList().map { it.at("/title").asString() }

	private fun ids(page: JsonNode) = page.at("/items").toList().map { it.at("/userQuestId").asLong() }

	// ---- 상세

	@Test
	@DisplayName("상세: 참여하지 않은 사람도 진행 중인 퀘스트는 본다. 내 상태는 false이고 초대 코드는 보이지만 참여자 목록은 비어 있고 인원은 memberCount로만 보인다")
	fun detailForOthers() {
		val q = created()
		val id = questId(q)
		val d = detail(id, other)
		assertThat(d.at("/title").asString()).isEqualTo("카페 같이 가요")
		assertThat(d.at("/shareCode").asString()).isEqualTo(q.at("/shareCode").asString())
		assertThat(d.at("/isCreator").asBoolean()).isFalse()
		assertThat(d.at("/isMember").asBoolean()).isFalse()
		assertThat(d.at("/verified").asBoolean()).isFalse()
		assertThat(d.at("/myRewardPoint").asInt()).isZero()
		assertThat(d.at("/memberCount").asInt()).isEqualTo(1)
		assertThat(d.at("/members").isArray).isTrue()
		assertThat(d.at("/members").size()).describedAs("참여하지 않은 사람에게는 참여자 목록(닉네임, 인증 여부, userId)을 주지 않는다").isZero()
		assertThat(d.at("/creator/nickname").asString()).describedAs("만든 사람 정보는 그대로 보인다").isEqualTo("만든이")
		assertThat(json(getUrl("/user-quests/$id", other)).toString()).doesNotContain("\"userId\":$me")
	}

	@Test
	@DisplayName("참여하지 않은 사람에게는 참여자가 여럿이고 인증한 사람이 있어도 members가 비어 있고 memberCount만 늘어난다(초대 코드로 읽어도 같다). 참여자에게는 목록이 보인다")
	fun outsiderNeverSeesMembers() {
		val q = seedQuest(shareCode = "OUT234")
		verifiedMember(q, other)
		val outsider = fx.user("지나가던이")
		val byId = detail(q.id!!, outsider)
		assertThat(byId.at("/memberCount").asInt()).isEqualTo(2)
		assertThat(byId.at("/members").size()).isZero()
		assertThat(byId.at("/isMember").asBoolean()).isFalse()
		val byCode = data(call(get("/user-quests/codes/{code}", "OUT234"), outsider).andExpect(status().isOk))
		assertThat(byCode).isEqualTo(byId)
		assertThat(detail(q.id!!, other).at("/members").size()).describedAs("참여자에게는 목록이 보인다").isEqualTo(2)
		assertThat(detail(q.id!!, me).at("/members").size()).isEqualTo(2)
	}

	@Test
	@DisplayName("상세: 참여자는 내 줄의 userId와 내 상태가 보이고, 만든 사람은 모든 참여자의 userId가 보인다")
	fun detailForMembers() {
		val q = seedQuest()
		join(q, other).also { it.verifiedAt = noon; members.save(it) }

		val asMember = detail(q.id!!, other)
		assertThat(asMember.at("/isMember").asBoolean()).isTrue()
		assertThat(asMember.at("/isCreator").asBoolean()).isFalse()
		assertThat(asMember.at("/verified").asBoolean()).isTrue()
		assertThat(asMember.at("/memberCount").asInt()).isEqualTo(2)
		assertThat(asMember.at("/members").toList().map { it.at("/userId").let { n -> if (n.isNull) null else n.asLong() } })
			.containsExactly(null, other)
		assertThat(asMember.at("/members").toList().map { it.at("/isMe").asBoolean() }).containsExactly(false, true)

		val asCreator = detail(q.id!!, me)
		assertThat(asCreator.at("/members").toList().map { it.at("/userId").asLong() }).containsExactly(me, other)
		assertThat(asCreator.at("/members").toList().map { it.at("/nickname").asString() }).containsExactly("만든이", "참여자")
		assertThat(asCreator.at("/members").toList().map { it.at("/verified").asBoolean() }).containsExactly(false, true)
		assertThat(asCreator.at("/members").toList().map { it.at("/isCreator").asBoolean() }).containsExactly(true, false)
	}

	@Test
	@DisplayName("상세의 보임 규칙: 없는 id와 삭제한 퀘스트는 USERQUEST404이고, 숨긴 퀘스트와 끝났거나 성공했거나 모집에 실패한 퀘스트는 참여자(만든 사람 포함)에게만 보인다")
	fun detailVisibility() {
		getUrl("/user-quests/987654321").expectError(404, "USERQUEST404")
		getUrl("/user-quests/-5").expectError(404, "USERQUEST404")
		getUrl("/user-quests/abc").expectError(400, "COMMON400")

		val deleted = seedQuest()
		setQuest(deleted.id!!, "deleted_at", noon)
		getUrl("/user-quests/${deleted.id}", me).expectError(404, "USERQUEST404") // 만든 사람에게도 안 보인다
		getUrl("/user-quests/${deleted.id}", other).expectError(404, "USERQUEST404")

		val hidden = seedQuest()
		join(hidden, other)
		setQuest(hidden.id!!, "hidden", true)
		val outsider = fx.user("지나가던이")
		getUrl("/user-quests/${hidden.id}", outsider).expectError(404, "USERQUEST404")
		assertThat(detail(hidden.id!!, me).at("/userQuestId").asLong()).isEqualTo(hidden.id)
		assertThat(detail(hidden.id!!, other).at("/isMember").asBoolean()).isTrue()

		// 수행일이 지난 퀘스트: 참여자가 아니면 안 보이고, 만든 사람과 참여자는 status와 함께 본다
		val ended = seedQuest(questDate = today.minusDays(1), recruitUntil = today.minusDays(5))
		join(ended, other)
		getUrl("/user-quests/${ended.id}", outsider).expectError(404, "USERQUEST404")
		assertThat(detail(ended.id!!, me).at("/status").asString()).isEqualTo("ENDED")
		assertThat(detail(ended.id!!, other).at("/status").asString()).isEqualTo("ENDED")

		// 모집 실패(마감이 지났는데 만든 사람뿐): 수행일 전이어도 참여자가 아니면 안 보인다
		val cancelled = seedQuest(questDate = today.plusDays(2), recruitUntil = today.minusDays(1))
		getUrl("/user-quests/${cancelled.id}", outsider).expectError(404, "USERQUEST404")
		val c = detail(cancelled.id!!, me)
		assertThat(c.at("/status").asString()).isEqualTo("CANCELLED")
		assertThat(c.at("/recruiting").asBoolean()).isFalse()

		// 성공한 퀘스트도 같다(참여자 닉네임과 성공 시각이 참여자가 아닌 사람에게 새지 않는다)
		val succeeded = seedQuest()
		join(succeeded, other)
		setQuest(succeeded.id!!, "succeeded_at", noon)
		getUrl("/user-quests/${succeeded.id}", outsider).expectError(404, "USERQUEST404")
		val s = detail(succeeded.id!!, other)
		assertThat(s.at("/status").asString()).isEqualTo("SUCCEEDED")
		assertThat(s.at("/succeededAt").asString()).isEqualTo("2026-11-10T12:00:00")
		assertThat(s.at("/members").size()).isEqualTo(2)
		assertThat(detail(succeeded.id!!, me).at("/status").asString()).isEqualTo("SUCCEEDED")
	}

	@Test
	@DisplayName("수행일 23:59:59까지는 TODAY라 참여자가 아닌 사람도 보고, 자정이 지나면 그 사람에게는 사라진다. 참여자에게는 계속 보인다")
	fun endedQuestBecomesPrivateAtMidnight() {
		val q = seedQuest(questDate = today, recruitUntil = today.minusDays(1))
		join(q, other)
		val outsider = fx.user("지나가던이")
		clock.setKst("2026-11-10T23:59:59")
		assertThat(detail(q.id!!, outsider).at("/status").asString()).isEqualTo("TODAY")
		clock.setKst("2026-11-11T00:00:00")
		getUrl("/user-quests/${q.id}", outsider).expectError(404, "USERQUEST404")
		assertThat(detail(q.id!!, me).at("/status").asString()).isEqualTo("ENDED")
	}

	@Test
	@DisplayName("참여를 취소한 사람은 참여자가 아니므로 성공해서 끝난 퀘스트를 더 읽을 수 없다")
	fun leavingMakesClosedQuestInvisible() {
		val q = seedQuest(questDate = today.plusDays(1), recruitUntil = today)
		join(q, other)
		assertThat(detail(q.id!!, other).at("/members").size()).isEqualTo(2)
		deleteUrl("/user-quests/${q.id}/members/me", other).andExpect(status().isOk)
		setQuest(q.id!!, "succeeded_at", noon) // 나간 뒤 남은 사람들이 성공했다
		getUrl("/user-quests/${q.id}", other).expectError(404, "USERQUEST404")
		assertThat(detail(q.id!!, me).at("/status").asString()).isEqualTo("SUCCEEDED")
	}

	@Test
	@DisplayName("status: 마감일 자정 직전까지 RECRUITING, 마감 뒤 수행일 전 CLOSED, 수행일 TODAY, 다음 날부터 ENDED, 성공하면 SUCCEEDED가 우선이다. 혼자 남은 채 마감이 지나면 CANCELLED")
	fun statusByDate() {
		// 11-11까지 모집, 11-13 수행
		val q = seedQuest(questDate = today.plusDays(3), recruitUntil = today.plusDays(1))
		join(q, other)
		val alone = seedQuest(questDate = today.plusDays(3), recruitUntil = today.plusDays(1))
		fun status(id: Long = q.id!!): String = detail(id).at("/status").asString()
		fun recruiting(): Boolean = detail(q.id!!).at("/recruiting").asBoolean()
		assertThat(status()).isEqualTo("RECRUITING")
		assertThat(recruiting()).isTrue()
		clock.setKst("2026-11-11T23:59:59")
		assertThat(status()).isEqualTo("RECRUITING")
		assertThat(status(alone.id!!)).isEqualTo("RECRUITING")
		clock.setKst("2026-11-12T00:00:00")
		assertThat(status()).isEqualTo("CLOSED")
		assertThat(recruiting()).isFalse()
		assertThat(status(alone.id!!)).describedAs("혼자 남은 채 마감이 지남").isEqualTo("CANCELLED")
		clock.setKst("2026-11-13T00:00:00")
		assertThat(status()).isEqualTo("TODAY")
		clock.setKst("2026-11-13T23:59:59")
		assertThat(status()).isEqualTo("TODAY")
		assertThat(status(alone.id!!)).isEqualTo("CANCELLED")
		clock.setKst("2026-11-14T00:00:00")
		assertThat(status()).isEqualTo("ENDED")
		assertThat(status(alone.id!!)).describedAs("모집 실패가 ENDED보다 먼저").isEqualTo("CANCELLED")
		setQuest(q.id!!, "succeeded_at", LocalDateTime.of(2026, 11, 13, 10, 0))
		assertThat(status()).isEqualTo("SUCCEEDED")
	}

	// ---- 만든 사람 정보

	@Test
	@DisplayName("만든 사람 정보: 상세에는 닉네임, 연령대, 성별, 관심 카테고리(고른 순서)가 보이고 목록에는 닉네임, 연령대, 성별만 보인다")
	fun creatorProfileShown() {
		onboard(me, "THIRTIES", "MALE", listOf("PARK", "CAFE", "LIBRARY"))
		val q = seedQuest()
		val d = detail(q.id!!, other)
		assertThat(d.at("/creator/nickname").asString()).isEqualTo("만든이")
		assertThat(d.at("/creator/ageGroup").asString()).isEqualTo("THIRTIES")
		assertThat(d.at("/creator/gender").asString()).isEqualTo("MALE")
		assertThat(d.at("/creator/interests").toList().map { it.asString() }).containsExactly("PARK", "CAFE", "LIBRARY")

		val item = list(viewer = other).at("/items/0")
		assertThat(item.at("/creator").propertyNames().toList()).containsExactlyInAnyOrder("nickname", "ageGroup", "gender")
		assertThat(item.at("/creator/ageGroup").asString()).isEqualTo("THIRTIES")
		assertThat(item.at("/creator/gender").asString()).isEqualTo("MALE")
	}

	@Test
	@DisplayName("비공개(UNDISCLOSED)로 고른 값과 입력하지 않은 값은 null이고, 관심 카테고리가 없으면 빈 배열이다. 값마다 따로 가린다")
	fun undisclosedAndMissingValuesAreHidden() {
		val q = seedQuest()
		onboard(me, "UNDISCLOSED", "FEMALE", emptyList())
		var d = detail(q.id!!, other)
		assertThat(d.at("/creator/ageGroup").isNull).isTrue()
		assertThat(d.at("/creator/gender").asString()).isEqualTo("FEMALE")
		assertThat(d.at("/creator/interests").size()).isZero()

		onboard(me, "TWENTIES", "UNDISCLOSED", listOf("CAFE"))
		d = detail(q.id!!, other)
		assertThat(d.at("/creator/ageGroup").asString()).isEqualTo("TWENTIES")
		assertThat(d.at("/creator/gender").isNull).isTrue()
		assertThat(d.at("/creator/interests").toList().map { it.asString() }).containsExactly("CAFE")

		onboard(me, null, null, emptyList()) // 아직 입력하지 않음
		d = detail(q.id!!, other)
		assertThat(d.at("/creator/ageGroup").isNull).isTrue()
		assertThat(d.at("/creator/gender").isNull).isTrue()
		assertThat(d.at("/creator/interests").size()).isZero()
		assertThat(d.at("/creator/nickname").asString()).isEqualTo("만든이") // 닉네임은 늘 보인다
	}

	@Test
	@DisplayName("퀘스트에서 내 정보 공개를 끄면 연령대, 성별, 관심 카테고리가 가려지고, 켜면 다시 보인다. 퀘스트에 복사해 두지 않고 볼 때마다 지금 값을 읽는다")
	fun showCreatorProfileSwitchAndLiveRead() {
		onboard(me, "TWENTIES", "FEMALE", listOf("CAFE"))
		val off = created(createBody(showCreatorProfile = false))
		val id = questId(off)
		assertThat(off.at("/showCreatorProfile").asBoolean()).isFalse()
		var d = detail(id, other)
		assertThat(d.at("/creator/nickname").asString()).isEqualTo("만든이")
		assertThat(d.at("/creator/ageGroup").isNull).isTrue()
		assertThat(d.at("/creator/gender").isNull).isTrue()
		assertThat(d.at("/creator/interests").size()).isZero()
		assertThat(list(viewer = other).at("/items/0/creator/ageGroup").isNull).isTrue()

		patchJson("/user-quests/$id", """{"showCreatorProfile":true}""").andExpect(status().isOk)
		d = detail(id, other)
		assertThat(d.at("/creator/ageGroup").asString()).isEqualTo("TWENTIES")
		assertThat(d.at("/creator/interests").toList().map { it.asString() }).containsExactly("CAFE")

		// 나중에 비공개로 바꾸면 바로 사라진다
		onboard(me, "UNDISCLOSED", "UNDISCLOSED", emptyList())
		d = detail(id, other)
		assertThat(d.at("/creator/ageGroup").isNull).isTrue()
		assertThat(d.at("/creator/gender").isNull).isTrue()
		assertThat(d.at("/creator/interests").size()).isZero()
	}

	@Test
	@DisplayName("참여자의 온보딩 정보는 어디에도 보이지 않고(닉네임과 인증 여부만), 만든 사람의 정보에 이메일 같은 식별 정보는 없다")
	fun noMemberProfileOrIdentity() {
		onboard(other, "FORTIES", "MALE", listOf("PARK"))
		onboard(me, "TWENTIES", "FEMALE", listOf("CAFE"))
		val q = seedQuest()
		join(q, other)
		val raw = getUrl("/user-quests/${q.id}", me).andReturn().response.getContentAsString(Charsets.UTF_8)
		assertThat(raw).doesNotContain("FORTIES", "PARK", "@example.com", "password")
		val d = mapper.readTree(raw).at("/data")
		for (member in d.at("/members").toList()) {
			assertThat(member.propertyNames().toList()).containsExactlyInAnyOrder("userId", "nickname", "isCreator", "isMe", "verified")
		}
		val listRaw = getUrl("/user-quests", me).andReturn().response.getContentAsString(Charsets.UTF_8)
		assertThat(listRaw).doesNotContain("@example.com", "FORTIES")
	}

	@Test
	@DisplayName("탈퇴한 사람이 만든 퀘스트(기록으로 남은 것)는 만든 사람이 \"탈퇴한 사용자\"로만 보이고 정보는 없다")
	fun withdrawnCreator() {
		val gone = fx.user("떠난이", withdrawn = true)
		onboard(gone, "TWENTIES", "FEMALE", listOf("CAFE"))
		val q = seedQuest(creator = gone, title = "떠난이의 퀘스트")
		join(q, me) // 성공한 퀘스트는 참여자에게만 보인다
		setQuest(q.id!!, "succeeded_at", noon)
		val d = detail(q.id!!, me)
		assertThat(d.at("/creator/nickname").asString()).isEqualTo("탈퇴한 사용자")
		assertThat(d.at("/creator/ageGroup").isNull).isTrue()
		assertThat(d.at("/creator/gender").isNull).isTrue()
		assertThat(d.at("/creator/interests").size()).isZero()
		assertThat(d.at("/members/0/nickname").asString()).isEqualTo("탈퇴한 사용자")
		assertThat(ids(mine(viewer = me))).containsExactly(q.id)
	}

	// ---- 초대 코드로 찾기

	@Test
	@DisplayName("초대 코드로 찾기: 대소문자와 앞뒤 공백을 무시하고 상세는 id로 찾은 것과 같다. 없는 코드는 USERQUEST404다")
	fun byCode() {
		val q = seedQuest(shareCode = "ABC234")
		val byId = detail(q.id!!, other)
		for (code in listOf("ABC234", "abc234", " abc234 ", "AbC234")) {
			val byCode = data(call(get("/user-quests/codes/{code}", code), other).andExpect(status().isOk))
			assertThat(byCode).`as`("코드 \"$code\"").isEqualTo(byId)
		}
		getUrl("/user-quests/codes/ZZZZZZ", other).expectError(404, "USERQUEST404")
		getUrl("/user-quests/codes/abc", other).expectError(404, "USERQUEST404")
		getUrl("/user-quests/codes/ABC2345", other).expectError(404, "USERQUEST404")
	}

	@Test
	@DisplayName("초대 코드로도 삭제한 퀘스트는 USERQUEST404이고, 숨긴 퀘스트와 끝나거나 성공한 퀘스트는 참여자에게만 열린다")
	fun byCodeVisibility() {
		val deleted = seedQuest(shareCode = "DEL234")
		setQuest(deleted.id!!, "deleted_at", noon)
		getUrl("/user-quests/codes/DEL234", me).expectError(404, "USERQUEST404")

		val hidden = seedQuest(shareCode = "HID234")
		join(hidden, other)
		setQuest(hidden.id!!, "hidden", true)
		val outsider = fx.user("지나가던이")
		getUrl("/user-quests/codes/HID234", outsider).expectError(404, "USERQUEST404")
		getUrl("/user-quests/codes/HID234", other).andExpect(status().isOk)
		getUrl("/user-quests/codes/HID234", me).andExpect(status().isOk)

		val ended = seedQuest(shareCode = "END234", questDate = today.minusDays(1), recruitUntil = today.minusDays(5))
		join(ended, other)
		getUrl("/user-quests/codes/END234", outsider).expectError(404, "USERQUEST404")
		getUrl("/user-quests/codes/END234", other).andExpect(status().isOk)
		getUrl("/user-quests/codes/END234", me).andExpect(status().isOk)

		seedQuest(shareCode = "CAN234", questDate = today.plusDays(1), recruitUntil = today.minusDays(1)) // 모집 실패
		getUrl("/user-quests/codes/CAN234", outsider).expectError(404, "USERQUEST404")
		getUrl("/user-quests/codes/CAN234", me).andExpect(status().isOk)

		val done = seedQuest(shareCode = "SUC234")
		join(done, other)
		setQuest(done.id!!, "succeeded_at", noon)
		getUrl("/user-quests/codes/SUC234", outsider).expectError(404, "USERQUEST404")
		getUrl("/user-quests/codes/SUC234", other).andExpect(status().isOk)
		getUrl("/user-quests/codes/SUC234", me).andExpect(status().isOk)
	}

	// ---- 공개 목록

	@Test
	@DisplayName("공개 목록: 없으면 빈 목록, 있으면 최신순이고 항목 키 19개, 만든 사람 키 3개, 좌표를 안 보내면 distance는 null이다")
	fun publicListShape() {
		val empty = list()
		assertThat(empty.propertyNames().toList()).containsExactlyInAnyOrder("items", "nextCursor", "hasNext")
		assertThat(empty.at("/items").size()).isZero()
		assertThat(empty.at("/nextCursor").isNull).isTrue()
		assertThat(empty.at("/hasNext").asBoolean()).isFalse()

		seedQuest(title = "첫째")
		val second = seedQuest(creator = other, title = "둘째")
		join(second, me)
		seedQuest(title = "셋째")

		val page = list()
		assertThat(titles(page)).containsExactly("셋째", "둘째", "첫째")
		val item = page.at("/items/1")
		assertThat(item.propertyNames().toList()).containsExactlyInAnyOrder(
			"userQuestId", "title", "placeName", "address", "category", "lat", "lng", "questDate", "recruitUntil", "status", "recruiting",
			"memberCount", "verifiedCount", "capacity", "distance", "creator", "isMember", "verified", "rewardPoint",
		)
		assertThat(item.at("/title").asString()).isEqualTo("둘째")
		assertThat(item.at("/status").asString()).isEqualTo("TODAY")
		assertThat(item.at("/recruiting").asBoolean()).isTrue()
		assertThat(item.at("/questDate").asString()).isEqualTo("2026-11-10")
		assertThat(item.at("/recruitUntil").asString()).isEqualTo("2026-11-10")
		assertThat(item.at("/verifiedCount").asInt()).isZero()
		assertThat(item.at("/memberCount").asInt()).isEqualTo(2)
		assertThat(item.at("/capacity").asInt()).isEqualTo(4)
		assertThat(item.at("/category").asString()).isEqualTo("CAFE")
		assertThat(item.at("/distance").isNull).isTrue()
		assertThat(item.at("/creator/nickname").asString()).isEqualTo("참여자")
		assertThat(item.at("/isMember").asBoolean()).isTrue() // 둘째에는 내가 참여했다
		assertThat(page.at("/items/0/isMember").asBoolean()).isTrue() // 셋째는 내가 만들었다
		assertThat(list(viewer = other).at("/items").toList().map { it.at("/isMember").asBoolean() }).containsExactly(false, true, false)
	}

	@Test
	@DisplayName("공개 목록은 모집 중인 퀘스트만: 삭제, 숨김, 성공, 모집 마감이 지난 것(인원이 차서 수행일을 기다려도)은 빠진다. 마감일(오늘)까지는 나온다")
	fun publicListExclusions() {
		val open = seedQuest(title = "열려있음", questDate = today.plusDays(3), recruitUntil = today.plusDays(2))
		seedQuest(title = "오늘마감", questDate = today.plusDays(2), recruitUntil = today)
		setQuest(seedQuest(title = "삭제됨").id!!, "deleted_at", noon)
		setQuest(seedQuest(title = "숨김").id!!, "hidden", true)
		setQuest(seedQuest(title = "성공함").id!!, "succeeded_at", noon)
		val closed = seedQuest(title = "마감지남", questDate = today.plusDays(1), recruitUntil = today.minusDays(1))
		join(closed, other)
		seedQuest(title = "오늘수행", questDate = today, recruitUntil = today)

		assertThat(titles(list())).containsExactly("오늘수행", "오늘마감", "열려있음")
		clock.setKst("2026-11-11T00:00:00")
		assertThat(titles(list())).containsExactly("열려있음")
		assertThat(open.id).isNotNull()
	}

	@Test
	@DisplayName("공개 목록 커서: size만큼 끊어 최신순으로 이어 받고, 마지막 쪽은 hasNext가 false이며 nextCursor는 null이다")
	fun publicListPaging() {
		val all = (1..5).map { seedQuest(title = "퀘스트$it") }
		val p1 = list("size=2")
		assertThat(titles(p1)).containsExactly("퀘스트5", "퀘스트4")
		assertThat(p1.at("/hasNext").asBoolean()).isTrue()
		assertThat(p1.at("/nextCursor").asLong()).isEqualTo(all[3].id)
		val p2 = list("size=2&cursor=${p1.at("/nextCursor").asLong()}")
		assertThat(titles(p2)).containsExactly("퀘스트3", "퀘스트2")
		assertThat(p2.at("/hasNext").asBoolean()).isTrue()
		val p3 = list("size=2&cursor=${p2.at("/nextCursor").asLong()}")
		assertThat(titles(p3)).containsExactly("퀘스트1")
		assertThat(p3.at("/hasNext").asBoolean()).isFalse()
		assertThat(p3.at("/nextCursor").isNull).isTrue()
		// 딱 맞는 크기는 다음 쪽이 없다
		val exact = list("size=5")
		assertThat(exact.at("/items").size()).isEqualTo(5)
		assertThat(exact.at("/hasNext").asBoolean()).isFalse()
		assertThat(list("size=50").at("/items").size()).isEqualTo(5)
	}

	@Test
	@DisplayName("공개 목록 입력 오류(COMMON400): size, cursor 범위, lat만 또는 lng만, 범위 밖 좌표, 좌표 없는 radius, radius 범위, 숫자가 아닌 값")
	fun publicListValidation() {
		fun fields(query: String) = errorFields(getUrl("/user-quests?$query"))
		assertThat(fields("size=0")).containsExactly("size")
		assertThat(fields("size=51")).containsExactly("size")
		assertThat(fields("cursor=0")).containsExactly("cursor")
		assertThat(fields("lat=37.5")).containsExactly("lng")
		assertThat(fields("lng=126.9")).containsExactly("lat")
		assertThat(fields("lat=91&lng=181")).containsExactlyInAnyOrder("lat", "lng")
		assertThat(fields("radius=500")).containsExactly("radius")
		assertThat(fields("lat=37.5&lng=126.9&radius=0")).containsExactly("radius")
		assertThat(fields("lat=37.5&lng=126.9&radius=20001")).containsExactly("radius")
		assertThat(fields("size=abc")).containsExactly("size")
		assertThat(fields("lat=abc&lng=126.9")).containsExactly("lat")
		list("size=1")
		list("size=50")
		list("lat=37.5&lng=126.9&radius=20000")
		list("lat=37.5&lng=126.9&radius=1")
	}

	/** 중심 (37.58, 126.98)에서 북쪽으로 north(m), 동쪽으로 east(m) 떨어진 곳에 퀘스트를 시드한다. */
	private fun seedAt(title: String, north: Double, east: Double, creator: Long = me): UserQuest {
		val lat0 = 37.58
		val lng0 = 126.98
		val dLat = north / METERS_PER_DEGREE
		val dLng = east / (METERS_PER_DEGREE * cos(Math.toRadians(lat0)))
		return seedQuest(creator = creator, title = title, lat = lat0 + dLat, lng = lng0 + dLng)
	}

	@Test
	@DisplayName("공개 목록의 반경 필터: 정확한 거리(원)로 거른다. 바운딩 박스 모서리(대각선 1.13배)는 빠지고, distance(m)가 채워진다")
	fun publicListRadiusFilter() {
		seedAt("먼곳", north = 5000.0, east = 0.0)
		seedAt("모서리", north = 800.0, east = 800.0) // 박스 안이지만 1131m
		seedAt("동쪽600", north = 0.0, east = 600.0)
		seedAt("북쪽300", north = 300.0, east = 0.0)

		val near = list("lat=37.58&lng=126.98&radius=1000")
		assertThat(titles(near)).containsExactly("북쪽300", "동쪽600")
		val distances = near.at("/items").toList().map { it.at("/distance").asLong() }
		assertThat(distances[0]).isBetween(298L, 302L)
		assertThat(distances[1]).isBetween(598L, 602L)
		assertThat(titles(list("lat=37.58&lng=126.98&radius=1200"))).containsExactly("북쪽300", "동쪽600", "모서리")
		// 기본 반경은 3000m
		assertThat(titles(list("lat=37.58&lng=126.98"))).containsExactly("북쪽300", "동쪽600", "모서리")
		assertThat(titles(list("lat=37.58&lng=126.98&radius=6000"))).containsExactly("북쪽300", "동쪽600", "모서리", "먼곳")
		// 좌표를 안 보내면 거리 필터가 없다
		assertThat(titles(list())).hasSize(4)
	}

	@Test
	@DisplayName("반경 필터와 커서: 사이에 낀 먼 퀘스트를 건너뛰며 다음 쪽을 채우고 hasNext, nextCursor가 맞다")
	fun publicListRadiusWithCursor() {
		val nearOld = seedAt("가까운 옛것", 100.0, 0.0)
		val nearMid = seedAt("가까운 중간", 200.0, 0.0)
		// 바운딩 박스 안이지만 반경 밖(1131m)인 퀘스트: SQL이 읽어 오고 정확한 거리 필터가 뺀다
		seedAt("모서리 1", 800.0, 800.0)
		seedAt("모서리 2", 800.0, 800.0)
		seedAt("모서리 3", 800.0, 800.0)
		val nearNew = seedAt("가까운 새것", 300.0, 0.0)

		val query = "lat=37.58&lng=126.98&radius=1000&size=1"
		val p1 = list(query)
		assertThat(ids(p1)).containsExactly(nearNew.id)
		assertThat(p1.at("/hasNext").asBoolean()).isTrue()
		assertThat(p1.at("/nextCursor").asLong()).isEqualTo(nearNew.id)
		val p2 = list("$query&cursor=${p1.at("/nextCursor").asLong()}")
		assertThat(ids(p2)).containsExactly(nearMid.id)
		assertThat(p2.at("/hasNext").asBoolean()).isTrue()
		val p3 = list("$query&cursor=${p2.at("/nextCursor").asLong()}")
		assertThat(ids(p3)).containsExactly(nearOld.id)
		assertThat(p3.at("/hasNext").asBoolean()).isFalse()
		assertThat(p3.at("/nextCursor").isNull).isTrue()
	}

	@Test
	@DisplayName("반경 필터가 한 번에 못 채울 만큼 먼 퀘스트가 이어지면 빈 쪽과 hasNext true, 마지막으로 읽은 행을 nextCursor로 돌려주고, 그 커서로 이어 받으면 찾는다")
	fun publicListScanLimit() {
		val near = seedAt("가까운 것", 100.0, 0.0)
		repeat(12) { seedAt("모서리 $it", 800.0, 800.0) } // 바운딩 박스 안, 반경(1000m) 밖

		val query = "lat=37.58&lng=126.98&radius=1000&size=1"
		val p1 = list(query)
		assertThat(p1.at("/items").size()).isZero()
		assertThat(p1.at("/hasNext").asBoolean()).isTrue()
		val p2 = list("$query&cursor=${p1.at("/nextCursor").asLong()}")
		assertThat(ids(p2)).containsExactly(near.id)
		assertThat(p2.at("/hasNext").asBoolean()).isFalse()
	}

	// ---- 내 목록

	@Test
	@DisplayName("내 목록: 내가 만들었거나 참여한 퀘스트를 최신순으로 주고 끝난 것, 숨긴 것도 나오며 삭제한 것과 남의 것은 빠진다. role로 가른다")
	fun myList() {
		val created = seedQuest(title = "내가 만든")
		val joined = seedQuest(creator = other, title = "참여한")
		join(joined, me)
		val ended = seedQuest(creator = other, title = "끝난", questDate = today.minusDays(2), recruitUntil = today.minusDays(5))
		join(ended, me)
		val hidden = seedQuest(creator = other, title = "숨긴")
		join(hidden, me)
		setQuest(hidden.id!!, "hidden", true)
		val deleted = seedQuest(creator = other, title = "삭제한")
		join(deleted, me)
		setQuest(deleted.id!!, "deleted_at", noon)
		seedQuest(creator = other, title = "남의 것")

		val all = mine()
		assertThat(all.propertyNames().toList()).containsExactlyInAnyOrder("items", "nextCursor", "hasNext")
		assertThat(titles(all)).containsExactly("숨긴", "끝난", "참여한", "내가 만든")
		assertThat(all.at("/items").toList().map { it.at("/isMember").asBoolean() }).containsOnly(true)
		assertThat(all.at("/items").toList().map { it.at("/status").asString() }).containsExactly("TODAY", "ENDED", "TODAY", "TODAY")
		assertThat(titles(mine("role=CREATED"))).containsExactly("내가 만든")
		assertThat(titles(mine("role=JOINED"))).containsExactly("숨긴", "끝난", "참여한")
		assertThat(titles(mine(viewer = other))).containsExactly("남의 것", "숨긴", "끝난", "참여한")
		assertThat(ids(mine("role=CREATED", viewer = other))).hasSize(4)
		assertThat(mine("role=JOINED", viewer = other).at("/items").size()).isZero()

		assertThat(ids(all)).doesNotContain(deleted.id)
		assertThat(created.id).isNotNull()
	}

	@Test
	@DisplayName("내 목록의 내 상태: 인증 여부와 받은 점수가 보이고, 커서로 이어 받는다")
	fun myListStateAndPaging() {
		val q1 = seedQuest(title = "하나")
		val q2 = seedQuest(title = "둘", creator = other)
		join(q2, me).also {
			it.verifiedAt = noon
			it.rewardPoint = 100
			it.rewardedAt = noon
			members.save(it)
		}
		seedQuest(title = "셋")
		val p1 = mine("size=2")
		assertThat(titles(p1)).containsExactly("셋", "둘")
		assertThat(p1.at("/hasNext").asBoolean()).isTrue()
		val two = p1.at("/items/1")
		assertThat(two.at("/verified").asBoolean()).isTrue()
		assertThat(two.at("/verifiedCount").asInt()).isEqualTo(1)
		assertThat(two.at("/rewardPoint").asInt()).isEqualTo(100)
		assertThat(p1.at("/items/0/verified").asBoolean()).isFalse()
		assertThat(p1.at("/items/0/rewardPoint").asInt()).isZero()
		val p2 = mine("size=2&cursor=${p1.at("/nextCursor").asLong()}")
		assertThat(titles(p2)).containsExactly("하나")
		assertThat(p2.at("/hasNext").asBoolean()).isFalse()
		assertThat(p2.at("/nextCursor").isNull).isTrue()
		assertThat(q1.id).isNotNull()
	}

	@Test
	@DisplayName("내 목록 active=true: 수행일이 오늘이거나 뒤이고 모집 실패가 아닌 것만(마감이 지났으면 참여자 2명 이상). 수행일 당일 성공한 것은 넣고 끝난 것은 뺀다. role과 함께 쓴다")
	fun myListActive() {
		seedQuest(title = "모집중", questDate = today.plusDays(3), recruitUntil = today.plusDays(2))
		val closed = seedQuest(creator = other, title = "마감됨", questDate = today.plusDays(2), recruitUntil = today.minusDays(1))
		join(closed, me)
		seedQuest(title = "모집실패", questDate = today.plusDays(2), recruitUntil = today.minusDays(1))
		val todayDone = seedQuest(creator = other, title = "오늘성공", questDate = today, recruitUntil = today)
		join(todayDone, me)
		setQuest(todayDone.id!!, "succeeded_at", noon)
		val ended = seedQuest(creator = other, title = "끝난", questDate = today.minusDays(1), recruitUntil = today.minusDays(3))
		join(ended, me)
		val deleted = seedQuest(title = "삭제한", questDate = today.plusDays(1), recruitUntil = today)
		setQuest(deleted.id!!, "deleted_at", noon)

		assertThat(titles(mine("active=true"))).containsExactly("오늘성공", "마감됨", "모집중")
		assertThat(mine("active=true").at("/items").toList().map { it.at("/status").asString() }).containsExactly("SUCCEEDED", "CLOSED", "RECRUITING")
		assertThat(titles(mine())).describedAs("기본(active=false)은 모두").containsExactly("끝난", "오늘성공", "모집실패", "마감됨", "모집중")
		assertThat(titles(mine("active=false"))).hasSize(5)
		assertThat(titles(mine("active=true&role=CREATED"))).containsExactly("모집중")
		assertThat(titles(mine("active=true&role=JOINED"))).containsExactly("오늘성공", "마감됨")
		assertThat(titles(mine("active=true&size=1"))).containsExactly("오늘성공")
		// 다음 날: 어제 수행한(성공한) 퀘스트는 빠진다
		clock.setKst("2026-11-11T00:00:00")
		assertThat(titles(mine("active=true"))).containsExactly("마감됨", "모집중")
		getUrl("/users/me/user-quests?active=abc").expectError(400, "COMMON400")
	}

	@Test
	@DisplayName("내 목록 입력 오류(COMMON400): role 값, size, cursor")
	fun myListValidation() {
		fun fields(query: String) = errorFields(getUrl("/users/me/user-quests?$query"))
		assertThat(fields("role=OWNER")).containsExactly("role")
		assertThat(fields("size=0")).containsExactly("size")
		assertThat(fields("size=51")).containsExactly("size")
		assertThat(fields("cursor=0")).containsExactly("cursor")
	}

	@Test
	@DisplayName("모든 조회는 로그인이 필요하다(토큰이 없으면 AUTH401)")
	fun authRequired() {
		for (url in listOf("/user-quests", "/user-quests/1", "/user-quests/codes/ABC234", "/user-quests/place-candidates?query=a", "/users/me/user-quests")) {
			getUrl(url, id = null).expectError(401, "AUTH401")
		}
	}

	private companion object {
		/** 지구 반지름 6,371,000m 기준 위도 1도의 길이(m). GeoDistance와 같은 값이다. */
		const val METERS_PER_DEGREE = PI * 6_371_000.0 / 180.0
	}
}
