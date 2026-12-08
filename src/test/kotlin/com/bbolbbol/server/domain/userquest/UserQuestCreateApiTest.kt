package com.bbolbbol.server.domain.userquest

import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** POST /user-quests(퀘스트 만들기). 가짜 카카오를 쓴다(FakeKakaoLocalClient.DOCS). */
class UserQuestCreateApiTest : UserQuestTestBase() {

	private val codePattern = Regex("^[A-HJ-NP-Z2-9]{6}$")

	private fun kakaoBody(
		kakaoPlaceId: String = "FAKE-1001",
		placeName: String? = "뽈뽈 테스트 카페",
		lat: Double? = 37.5725,
		lng: Double? = 126.9765,
	) = createBody(placeId = null, extra = mapOf("kakaoPlaceId" to kakaoPlaceId, "placeName" to placeName, "lat" to lat, "lng" to lng))

	private fun placeName(placeId: Long) = jdbc.queryForObject("SELECT name FROM places WHERE id = ?", String::class.java, placeId)!!

	// ---- 성공

	@Test
	@DisplayName("만들기 성공: 201과 상세(키 27개), 만든 사람은 첫 참여자, 장소 스냅숏, 초대 코드(헷갈리는 글자 없는 6자리), 한국 시간 생성 시각")
	fun createSuccess() {
		onboard(me, "TWENTIES", "FEMALE", listOf("CAFE", "PARK"))
		val r = createQuest()
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.message").value("퀘스트를 만들었습니다."))
		val d = data(r)

		assertThat(d.propertyNames().toList()).containsExactlyInAnyOrder(
			"userQuestId", "title", "description", "placeName", "address", "lat", "lng", "radius", "category", "placeId", "questDate", "recruitUntil",
			"capacity", "memberCount", "verifiedCount", "status", "recruiting", "succeededAt", "shareCode", "showCreatorProfile", "creator", "members", "isCreator", "isMember",
			"verified", "myRewardPoint", "createdAt",
		)
		assertThat(d.at("/title").asString()).isEqualTo("카페 같이 가요")
		assertThat(d.at("/description").asString()).isEqualTo("한옥 카페 투어")
		assertThat(d.at("/placeName").asString()).isEqualTo(placeName(cafeId))
		assertThat(d.at("/address").asString()).startsWith("서울 종로구 퀘스트카페")
		assertThat(d.at("/lat").asDouble()).isEqualTo(37.58)
		assertThat(d.at("/lng").asDouble()).isEqualTo(126.98)
		assertThat(d.at("/radius").asInt()).isEqualTo(100)
		assertThat(d.at("/category").asString()).isEqualTo("CAFE")
		assertThat(d.at("/placeId").asLong()).isEqualTo(cafeId)
		assertThat(d.at("/questDate").asString()).isEqualTo("2026-11-10")
		assertThat(d.at("/recruitUntil").asString()).isEqualTo("2026-11-10")
		assertThat(d.at("/capacity").asInt()).isEqualTo(3)
		assertThat(d.at("/memberCount").asInt()).isEqualTo(1)
		assertThat(d.at("/verifiedCount").asInt()).isZero()
		assertThat(d.at("/status").asString()).describedAs("오늘 수행, 오늘 마감").isEqualTo("TODAY")
		assertThat(d.at("/recruiting").asBoolean()).isTrue()
		assertThat(d.at("/succeededAt").isNull).isTrue()
		assertThat(d.at("/shareCode").asString()).matches(codePattern.toPattern())
		assertThat(d.at("/showCreatorProfile").asBoolean()).isTrue()
		assertThat(d.at("/createdAt").asString()).isEqualTo("2026-11-10T12:00:00")
		assertThat(d.at("/isCreator").asBoolean()).isTrue()
		assertThat(d.at("/isMember").asBoolean()).isTrue()
		assertThat(d.at("/verified").asBoolean()).isFalse()
		assertThat(d.at("/myRewardPoint").asInt()).isZero()

		assertThat(d.at("/creator").propertyNames().toList()).containsExactlyInAnyOrder("nickname", "ageGroup", "gender", "interests")
		assertThat(d.at("/creator/nickname").asString()).isEqualTo("만든이")
		assertThat(d.at("/creator/ageGroup").asString()).isEqualTo("TWENTIES")
		assertThat(d.at("/creator/gender").asString()).isEqualTo("FEMALE")
		assertThat(d.at("/creator/interests").toList().map { it.asString() }).containsExactly("CAFE", "PARK")

		val member = d.at("/members").toList().single()
		assertThat(member.propertyNames().toList()).containsExactlyInAnyOrder("userId", "nickname", "isCreator", "isMe", "verified")
		assertThat(member.at("/userId").asLong()).isEqualTo(me)
		assertThat(member.at("/nickname").asString()).isEqualTo("만든이")
		assertThat(member.at("/isCreator").asBoolean()).isTrue()
		assertThat(member.at("/isMe").asBoolean()).isTrue()
		assertThat(member.at("/verified").asBoolean()).isFalse()

		val id = questId(d)
		val row = jdbc.queryForMap("SELECT * FROM user_quests WHERE id = ?", id)
		assertThat((row["creator_id"] as Number).toLong()).isEqualTo(me)
		assertThat(row["share_code"]).isEqualTo(d.at("/shareCode").asString())
		assertThat(row["kakao_place_id"]).isEqualTo(jdbc.queryForObject("SELECT kakao_place_id FROM places WHERE id = ?", String::class.java, cafeId))
		assertThat(row["created_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T12:00")
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ? AND user_id = ? AND is_creator = TRUE", id, me)).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = ?", id)).isEqualTo(1)
	}

	@Test
	@DisplayName("수행일이 내일 이후면 RECRUITING이고, 설명과 showCreatorProfile은 선택이다(설명은 빈 문자열, 정보 공개는 기본 켜짐)")
	fun optionalFieldsAndRecruiting() {
		val d = created(createBody(description = null, questDate = today.plusDays(4), recruitUntil = today.plusDays(3), capacity = 2))
		assertThat(d.at("/status").asString()).isEqualTo("RECRUITING")
		assertThat(d.at("/recruiting").asBoolean()).isTrue()
		assertThat(d.at("/questDate").asString()).isEqualTo("2026-11-14")
		assertThat(d.at("/recruitUntil").asString()).isEqualTo("2026-11-13")
		assertThat(d.at("/description").asString()).isEmpty()
		assertThat(d.at("/showCreatorProfile").asBoolean()).isTrue()
		assertThat(d.at("/capacity").asInt()).isEqualTo(2)
	}

	@Test
	@DisplayName("경계값은 허용한다: 수행일 오늘과 오늘+14일, 마감 오늘과 수행일 당일, 정원 2와 10, 제목 2자와 30자, 설명 300자, 앞뒤 공백은 잘라서 센다")
	fun boundaries() {
		created(createBody(questDate = today, recruitUntil = today, capacity = 2, title = "가나", description = "가".repeat(300)))
		created(createBody(questDate = today.plusDays(14), recruitUntil = today.plusDays(14), capacity = 10, title = "가".repeat(30)))
		val trimmed = created(createBody(title = "  가나다  ", description = "  설명  "))
		assertThat(trimmed.at("/title").asString()).isEqualTo("가나다")
		assertThat(trimmed.at("/description").asString()).isEqualTo("설명")
	}

	@Test
	@DisplayName("온보딩을 마치지 않은 사용자도 만들 수 있다(만들기, 참여는 온보딩을 검사하지 않는다)")
	fun onboardingNotRequired() {
		val newbie = fx.user("새내기", onboarded = false)
		created(id = newbie)
	}

	@Test
	@DisplayName("만든 퀘스트마다 초대 코드가 다르다")
	fun shareCodesAreDistinct() {
		val codes = (1..3).map { created().at("/shareCode").asString() }
		assertThat(codes).doesNotHaveDuplicates()
	}

	// ---- 장소

	@Test
	@DisplayName("카카오 장소(시드에 없음): 카카오 응답 값(이름, 주소, 좌표)을 쓰고 클라이언트가 보낸 힌트는 쓰지 않으며, 새 장소는 places에 올라가지 않는다")
	fun kakaoNewPlace() {
		val d = created(kakaoBody(placeName = "뽈뽈 테스트 카페", lat = 37.5726, lng = 126.9766))
		assertThat(d.at("/placeId").isNull).isTrue()
		assertThat(d.at("/placeName").asString()).isEqualTo("뽈뽈 테스트 카페 광화문점")
		assertThat(d.at("/address").asString()).isEqualTo("서울 종로구 세종로 100")
		assertThat(d.at("/lat").asDouble()).isEqualTo(37.5725)
		assertThat(d.at("/lng").asDouble()).isEqualTo(126.9765)
		assertThat(d.at("/radius").asInt()).isEqualTo(100)
		assertThat(d.at("/category").asString()).isEqualTo("CAFE")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE id = ? AND place_id IS NULL AND kakao_place_id = 'FAKE-1001'", questId(d))).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM places WHERE kakao_place_id = 'FAKE-1001'")).isZero()
	}

	@Test
	@DisplayName("새 장소의 인증 반경: 공원은 300m, 편의점은 카테고리 없이 100m")
	fun kakaoRadiusAndCategory() {
		val park = created(kakaoBody("FAKE-1003", "서울숲", 37.5444, 127.0374))
		assertThat(park.at("/category").asString()).isEqualTo("PARK")
		assertThat(park.at("/radius").asInt()).isEqualTo(300)
		val shop = created(kakaoBody("FAKE-1002", "편의점", 37.5702, 126.9830))
		assertThat(shop.at("/category").isNull).isTrue()
		assertThat(shop.at("/radius").asInt()).isEqualTo(100)
	}

	@Test
	@DisplayName("카카오 장소가 이미 places에 있으면(같은 kakao_place_id의 활성 장소) 그 장소의 값을 쓰고 placeId로 잇는다")
	fun kakaoExistingPlace() {
		val existing = placeAt(37.5812, 126.9848, category = "LIBRARY", radius = 150, kakaoId = "13028509")
		val d = created(kakaoBody("13028509", "정독도서관", 37.5811, 126.9847))
		assertThat(d.at("/placeId").asLong()).isEqualTo(existing)
		assertThat(d.at("/lat").asDouble()).isEqualTo(37.5812)
		assertThat(d.at("/radius").asInt()).isEqualTo(150)
		assertThat(d.at("/category").asString()).isEqualTo("LIBRARY")
	}

	@Test
	@DisplayName("placeId로 만들 때 없는 장소, 비활성 장소는 PLACE404이고 퀘스트가 남지 않는다")
	fun placeIdErrors() {
		createQuest(createBody(placeId = 987654321L)).expectError(404, "PLACE404")
		val inactive = fx.place("CAFE", "폐업카페", active = false)
		createQuest(createBody(placeId = inactive)).expectError(404, "PLACE404")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("기간 한정 장소(행사)로는 수행일이 행사 기간 안일 때만 만들 수 있다: 기간 밖이면 PLACE404이고 퀘스트가 남지 않으며, 시작일과 종료일 당일은 된다")
	fun eventPlacePeriod() {
		// 오늘(11-10)은 행사 전이다. 행사는 11-12 ~ 11-14
		val from = today.plusDays(2)
		val until = today.plusDays(4)
		val event = fx.place("EVENT", "가을축제", availableFrom = from, availableUntil = until)

		createQuest(createBody(placeId = event, questDate = today)).expectError(404, "PLACE404")
		createQuest(createBody(placeId = event, questDate = from.minusDays(1))).expectError(404, "PLACE404")
		createQuest(createBody(placeId = event, questDate = until.plusDays(1))).expectError(404, "PLACE404")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()

		val first = created(createBody(placeId = event, questDate = from))
		assertThat(first.at("/placeId").asLong()).isEqualTo(event)
		assertThat(first.at("/category").asString()).isEqualTo("EVENT")
		assertThat(first.at("/questDate").asString()).isEqualTo(from.toString())
		created(createBody(placeId = event, questDate = until))
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ? AND place_id = ?", me, event)).isEqualTo(2)
	}

	@Test
	@DisplayName("카카오 장소를 확인하지 못하면 USERQUEST4003: 서울 밖, 모르는 id, 이름 힌트로 못 찾음, 좌표 힌트에서 2km 밖")
	fun kakaoNotVerified() {
		createQuest(kakaoBody("FAKE-1004", "해운대", 35.1587, 129.1604)).expectError(400, "USERQUEST4003")
		createQuest(kakaoBody("FAKE-1007", "광명", 37.4772, 126.8646)).expectError(400, "USERQUEST4003")
		createQuest(kakaoBody("NO-SUCH", "카페", 37.5725, 126.9765)).expectError(400, "USERQUEST4003")
		createQuest(kakaoBody("FAKE-1001", "경복궁", 37.5725, 126.9765)).expectError(400, "USERQUEST4003")
		createQuest(kakaoBody("FAKE-1001", "카페", 37.40, 126.60)).expectError(400, "USERQUEST4003")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("대형 프랜차이즈 카페로는 만들 수 없다: USERQUEST4009이고 퀘스트가 남지 않는다(후보 검색을 거치지 않고 id를 직접 보내도 막는다)")
	fun franchiseCafeRejected() {
		createQuest(kakaoBody("1746397370", "스타벅스 중앙대점", 37.5069760639586, 126.958134851629)).expectError(400, "USERQUEST4009")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("카카오가 장애면 KAKAO502(502)이고 퀘스트가 남지 않는다")
	fun kakaoDown() {
		createQuest(kakaoBody("FAKE-1001", "DEV-KAKAO-DOWN")).expectError(502, "KAKAO502")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	// ---- 입력 검증

	private fun fieldsOf(body: String): List<String> = errorFields(createQuest(body))

	@Test
	@DisplayName("입력 오류는 COMMON400이고 data.errors에 필드가 담긴다: 제목, 설명, 정원, 날짜 규칙")
	fun validation() {
		assertThat(fieldsOf(createBody(title = null))).containsExactly("title")
		assertThat(fieldsOf(createBody(title = "가"))).containsExactly("title")
		assertThat(fieldsOf(createBody(title = "  가  "))).containsExactly("title")
		assertThat(fieldsOf(createBody(title = "   "))).containsExactly("title")
		assertThat(fieldsOf(createBody(title = "가".repeat(31)))).containsExactly("title")
		assertThat(fieldsOf(createBody(title = "가나\n다라"))).containsExactly("title")
		assertThat(fieldsOf(createBody(description = "가".repeat(301)))).containsExactly("description")
		assertThat(fieldsOf(createBody(capacity = null))).containsExactly("capacity")
		assertThat(fieldsOf(createBody(capacity = 1))).containsExactly("capacity")
		assertThat(fieldsOf(createBody(capacity = 11))).containsExactly("capacity")
		assertThat(fieldsOf(createBody(questDate = null))).containsExactly("questDate")
		assertThat(fieldsOf(createBody(recruitUntil = null))).containsExactly("recruitUntil")
		assertThat(fieldsOf(createBody(questDate = today.minusDays(1), recruitUntil = today.minusDays(1)))).containsExactly("questDate", "recruitUntil")
		assertThat(fieldsOf(createBody(questDate = today.plusDays(15), recruitUntil = today.plusDays(15)))).containsExactly("questDate")
		assertThat(fieldsOf(createBody(questDate = today.plusDays(2), recruitUntil = today.plusDays(3)))).describedAs("마감이 수행일보다 늦음").containsExactly("recruitUntil")
		assertThat(fieldsOf(createBody(questDate = today.plusDays(2), recruitUntil = today.minusDays(1)))).describedAs("마감이 어제").containsExactly("recruitUntil")
		// 옛 칸(startDate, endDate)만 보내면 새 칸이 없어서 COMMON400이다
		assertThat(
			fieldsOf(createBody(questDate = null, recruitUntil = null, extra = mapOf("startDate" to today.toString(), "endDate" to today.plusDays(1).toString()))),
		).containsExactly("questDate", "recruitUntil")
		// 오류는 한꺼번에 모아서 돌려준다
		assertThat(fieldsOf(createBody(title = "가", capacity = 99, recruitUntil = null))).containsExactlyInAnyOrder("title", "capacity", "recruitUntil")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("장소 입력 오류: placeId와 kakaoPlaceId 둘 다 없음, 둘 다 있음, 카카오 장소의 이름, 좌표 힌트 누락과 범위 오류")
	fun placeValidation() {
		assertThat(fieldsOf(createBody(placeId = null))).containsExactly("placeId")
		assertThat(fieldsOf(createBody(extra = mapOf("kakaoPlaceId" to "FAKE-1001")))).containsExactly("kakaoPlaceId")
		assertThat(fieldsOf(kakaoBody(placeName = null))).containsExactly("placeName")
		assertThat(fieldsOf(kakaoBody(placeName = "   "))).containsExactly("placeName")
		assertThat(fieldsOf(kakaoBody(placeName = "가".repeat(101)))).containsExactly("placeName")
		assertThat(fieldsOf(kakaoBody(lat = null))).containsExactly("lat")
		assertThat(fieldsOf(kakaoBody(lng = null))).containsExactly("lng")
		assertThat(fieldsOf(kakaoBody(lat = 91.0, lng = 181.0))).containsExactlyInAnyOrder("lat", "lng")
		assertThat(fieldsOf(kakaoBody(kakaoPlaceId = "x".repeat(31)))).containsExactly("kakaoPlaceId")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("장소 이름 힌트는 검색 결과의 이름(100자)까지 받는다: 100자는 입력 검증을 통과하고(이름이 안 맞아 장소 확인에서 USERQUEST4003) 101자는 COMMON400이다")
	fun placeNameHintBoundary() {
		for (length in listOf(1, 50, 51, 100)) {
			createQuest(kakaoBody(placeName = "가".repeat(length))).expectError(400, "USERQUEST4003") // 입력 검증은 통과하고 장소 확인에서 걸린다
		}
		assertThat(errorFields(createQuest(kakaoBody(placeName = "가".repeat(101))))).containsExactly("placeName")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	// ---- 설명의 제어 문자

	@Test
	@DisplayName("설명에 줄바꿈과 탭을 뺀 제어 문자(NUL 포함)가 있으면 COMMON400(필드 description)이고 아무것도 만들어지지 않는다. 줄바꿈과 탭은 쓸 수 있다")
	fun descriptionControlCharacters() {
		for (bad in listOf("a\u0000b", "\u0000", "a\u0001b", "a\u001Fb", "a\u007Fb", "a\u0085b", "끝에 NUL\u0000")) {
			assertThat(errorFields(createQuest(createBody(description = bad)))).describedAs("설명 ".plus(bad.map { it.code })).containsExactly("description")
		}
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()

		val text = "첫 줄\n둘째 줄\r\n셋째\t줄"
		val d = created(createBody(description = text))
		assertThat(d.at("/description").asString()).isEqualTo(text)
		assertThat(jdbc.queryForObject("SELECT description FROM user_quests WHERE id = ?", String::class.java, questId(d))).isEqualTo(text)
	}

	@Test
	@DisplayName("본문이 JSON이 아니거나 타입이 틀리거나 없으면 COMMON400이다")
	fun malformedBody() {
		for (body in listOf("not json", """{"capacity":"많이"}""", """{"questDate":"어제"}""", """{"placeId":"abc"}""", "")) {
			createQuest(body).expectError(400, "COMMON400")
		}
		call(post("/user-quests").contentType(MediaType.APPLICATION_JSON), me).expectError(400, "COMMON400")
	}

	// ---- 금칙어

	@Test
	@DisplayName("제목이나 설명에 욕설이 있으면 USERQUEST4002이고 data.errors에 걸린 칸(어느 낱말인지는 없음)이 담기며 아무것도 만들어지지 않는다. 낱말 안의 기호로 우회해도 막는다")
	fun forbiddenWords() {
		fun fields(body: String) = json(createQuest(body).expectError(400, "USERQUEST4002")).at("/data/errors").toList()
		val title = fields(createBody(title = "$PROFANITY 모임"))
		assertThat(title.map { it.at("/field").asString() }).containsExactly("title")
		assertThat(title.single().at("/reason").asString()).isEqualTo("제목에 사용할 수 없는 단어가 들어 있습니다.").doesNotContain(PROFANITY)
		val masked = PROFANITY.first() + "*" + PROFANITY.drop(1) // 낱말 안의 기호는 지우고 비교한다
		assertThat(fields(createBody(title = "$masked 모임")).map { it.at("/field").asString() }).containsExactly("title")
		assertThat(fields(createBody(description = "오늘 $PROFANITY 같이 가요")).map { it.at("/field").asString() }).containsExactly("description")
		assertThat(fields(createBody(title = "$PROFANITY 모임", description = PROFANITY)).map { it.at("/field").asString() })
			.containsExactly("title", "description")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("일반적인 제목과 설명은 금칙어로 막히지 않는다: 낱말 경계를 넘는 글자, 닉네임 전용(사칭 방지) 낱말, 영어 낱말 속 글자")
	fun ordinaryTextsPass() {
		val texts = listOf(
			"한옥 카페 탐방" to "도착하면 즉시 발도장 찍어요",
			"도서관 같이 가요" to "공원 관리자분께 허락받았어요",
			"Badminton 같이 쳐요" to "다시 발견한 골목",
			"운영자 모집 아님" to "Admin 계정 없이도 돼요",
		)
		for ((title, description) in texts) {
			created(createBody(title = title, description = description), id = fx.user())
		}
	}

	@Test
	@DisplayName("알려진 한계: 공백 없이 다른 낱말 안에 욕설 글자가 이어져 있으면 막힌다(낱말 안에서는 포함 여부로 비교)")
	fun forbiddenWordFalsePositive() {
		createQuest(createBody(title = "종로 ${PROFANITY}점 탐방")).expectError(400, "USERQUEST4002")
	}

	// ---- 하루 한도

	@Test
	@DisplayName("하루에 3개까지 만들 수 있고 4번째는 USERQUEST429다. 삭제한 퀘스트도 세고, 다른 사람과 다음 날은 따로 센다")
	fun dailyLimit() {
		val first = created()
		created()
		created()
		createQuest().expectError(429, "USERQUEST429")

		deleteUrl("/user-quests/${questId(first)}").andExpect(status().isOk)
		createQuest().expectError(429, "USERQUEST429") // 삭제해도 센다

		created(id = other) // 다른 사람은 따로 센다

		clock.setKst("2026-11-10T23:59:59")
		createQuest(createBody(questDate = today, recruitUntil = today)).expectError(429, "USERQUEST429")
		clock.setKst("2026-11-11T00:00:00")
		created(createBody(questDate = today.plusDays(1), recruitUntil = today.plusDays(1)))
	}

	@Test
	@DisplayName("같은 사람이 만들기 요청을 동시에 여럿 보내도 하루 한도(3개)를 넘지 않는다: 4개를 동시에 보내면 3개만 만들어지고 하나는 USERQUEST429다")
	fun concurrentCreatesRespectDailyLimit() {
		val token = auth(me)
		val body = createBody()
		val threads = 4
		val statuses = Collections.synchronizedList(mutableListOf<Int>())
		val codes = Collections.synchronizedList(mutableListOf<String>())
		val pool = Executors.newFixedThreadPool(threads)
		val ready = CountDownLatch(threads)
		val go = CountDownLatch(1)
		repeat(threads) {
			pool.submit {
				ready.countDown()
				go.await()
				val res = mvc.perform(
					post("/user-quests").header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body),
				).andReturn().response
				statuses += res.status
				codes += mapper.readTree(res.getContentAsString(Charsets.UTF_8)).at("/code").asString()
			}
		}
		ready.await()
		go.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue()
		assertThat(statuses).doesNotContain(500)
		assertThat(statuses.count { it == 201 }).describedAs("만들어진 수").isEqualTo(3)
		assertThat(codes.filter { it != "COMMON201" }).containsExactly("USERQUEST429")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isEqualTo(3)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_id = ? AND is_creator = TRUE", me)).isEqualTo(3)
		created(id = other) // 다른 사람의 한도는 따로 센다
	}

	@Test
	@DisplayName("실패한 요청은 하루 한도를 쓰지 않는다")
	fun failuresDoNotConsumeLimit() {
		createQuest(createBody(title = "$PROFANITY 모임")).expectError(400, "USERQUEST4002")
		createQuest(createBody(placeId = 987654321L)).expectError(404, "PLACE404")
		createQuest(createBody(title = "가")).expectError(400, "COMMON400")
		repeat(3) { created() }
		createQuest().expectError(429, "USERQUEST429")
	}

	@Test
	@DisplayName("검사 순서: 입력 오류가 금칙어보다, 금칙어가 한도보다, 한도가 장소 확인보다 먼저다")
	fun checkOrder() {
		repeat(3) { created() }
		// 한도에 걸린 상태: 입력 오류와 금칙어가 먼저 나오고, 없는 장소(PLACE404)보다 한도(429)가 먼저 나온다
		createQuest(createBody(title = "가")).expectError(400, "COMMON400")
		createQuest(createBody(title = "$PROFANITY 모임")).expectError(400, "USERQUEST4002")
		createQuest(createBody(placeId = 987654321L)).expectError(429, "USERQUEST429")
		// 한도가 남은 사용자는 입력이 맞아야 장소를 확인한다
		createQuest(createBody(title = "$PROFANITY 모임", placeId = 987654321L), other).expectError(400, "USERQUEST4002")
		createQuest(createBody(placeId = 987654321L), other).expectError(404, "PLACE404")
	}

	// ---- 인증

	@Test
	@DisplayName("토큰이 없거나 잘못됐거나 탈퇴한 사용자면 AUTH401이고 퀘스트가 만들어지지 않는다")
	fun authErrors() {
		postJson("/user-quests", createBody(), id = null).expectError(401, "AUTH401")
		call(post("/user-quests").header("Authorization", "Bearer bad.token.value").contentType(MediaType.APPLICATION_JSON).content(createBody()), null)
			.expectError(401, "AUTH401")
		jdbc.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", me)
		createQuest().expectError(401, "AUTH401")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE creator_id = ?", me)).isZero()
	}

	@Test
	@DisplayName("만든 날짜는 시계의 한국 시간이다: 날짜가 바뀌면 수행일, 모집 마감일 규칙의 기준 날짜도 바뀐다")
	fun usesKoreanDate() {
		clock.setKst("2026-11-10T23:59:59")
		created(createBody(questDate = LocalDate.of(2026, 11, 10), recruitUntil = LocalDate.of(2026, 11, 10)))
		created(createBody(questDate = LocalDate.of(2026, 11, 24), recruitUntil = LocalDate.of(2026, 11, 10))) // 오늘+14일
		clock.setKst("2026-11-11T00:00:00")
		// 어제(11-10)는 이제 과거다
		assertThat(fieldsOf(createBody(questDate = LocalDate.of(2026, 11, 10), recruitUntil = LocalDate.of(2026, 11, 10))))
			.containsExactly("questDate", "recruitUntil")
		val d = created(createBody(questDate = LocalDate.of(2026, 11, 11), recruitUntil = LocalDate.of(2026, 11, 11)))
		assertThat(d.at("/status").asString()).isEqualTo("TODAY")
		assertThat(d.at("/createdAt").asString()).isEqualTo("2026-11-11T00:00:00")
		assertThat(d.at("/succeededAt").isNull).isTrue()
	}

	@Test
	@DisplayName("201 응답의 data는 null이 아니다(실패 응답과 구별)")
	fun responseHasData() {
		createQuest().andExpect(status().isCreated).andExpect(jsonPath("$.data").exists()).andExpect(jsonPath("$.data.userQuestId").isNumber)
		createQuest(createBody(title = "가")).andExpect(jsonPath("$.data.errors").isArray)
		createQuest(createBody(placeId = 987654321L)).andExpect(jsonPath("$.data").value(nullValue()))
	}
}
