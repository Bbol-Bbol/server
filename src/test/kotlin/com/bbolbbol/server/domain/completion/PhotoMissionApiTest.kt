package com.bbolbbol.server.domain.completion

import com.bbolbbol.server.domain.completion.service.CompletionService
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import com.bbolbbol.server.support.arr
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.mock.web.MockPart
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 장소 임무(사진과 함께 보내는 폼 필드 missionCode, missionPassed)와 임무 보너스 통합 테스트(H2).
 * 시계는 2026-11-10(화) 12:00 KST. 동시성 테스트가 있어 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 정리한다.
 * 임무 필드는 앱이 보내는 모양대로 파일 이름이 없는 multipart 파트(평문)로 보낸다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PhotoMissionApiTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var clock: MutableClock
	@Autowired lateinit var completionService: CompletionService
	@Autowired lateinit var entityManagerFactory: EntityManagerFactory

	private lateinit var fx: DbFixture
	private val mapper = JsonMapper.builder().build()
	private val storageDir: Path = Path.of("build/test-uploads/completions").toAbsolutePath()
	private val noon: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)

	private var userId = 0L
	private var placeId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst("2026-11-10T12:00:00")
		userId = fx.user("임무러")
		placeId = fx.place("CAFE", "임무카페")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	// ---- 도우미

	private fun auth(id: Long = userId) = "Bearer ${jwt.createAccessToken(id)}"

	/** 사진 업로드. code, passed가 null이면 그 폼 필드를 보내지 않는다(둘 다 null이면 옛 앱과 같은 요청). */
	private fun upload(completionId: Long, code: String? = null, passed: String? = null): ResultActions {
		val req = multipart("/completions/$completionId/photo")
		req.file(MockMultipartFile("photo", "quest.jpg", "image/jpeg", ImageTestSupport.jpeg()))
		if (code != null) req.part(MockPart("missionCode", code.toByteArray()))
		if (passed != null) req.part(MockPart("missionPassed", passed.toByteArray()))
		req.header("Authorization", auth())
		return mvc.perform(req)
	}

	private fun json(r: ResultActions): JsonNode = mapper.readTree(r.andReturn().response.getContentAsString(Charsets.UTF_8))

	private fun getData(url: String): JsonNode =
		json(mvc.perform(get(url).header("Authorization", auth())).andExpect(status().isOk)).at("/data")

	private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

	private fun rows(completionId: Long, type: String) =
		count("SELECT COUNT(*) FROM point_histories WHERE completion_id = ? AND type = ?", completionId, type)

	private fun totalPoint(): Int = count("SELECT COALESCE(SUM(point), 0) FROM point_histories WHERE user_id = ?", userId)

	private fun row(completionId: Long): Map<String, Any?> = jdbc.queryForMap("SELECT * FROM completions WHERE id = ?", completionId)

	private fun storedFiles(): Set<String> =
		if (Files.isDirectory(storageDir)) Files.list(storageDir).use { s -> s.map { it.fileName.toString() }.toList().toSet() } else emptySet()

	/** 첫 방문 완료 기록 한 건(점수 100). */
	private fun firstVisit(at: LocalDateTime = noon, place: Long = placeId): Long = fx.completion(userId, place, at)

	/** 재방문 완료 기록 한 건(점수 50, 사진 보너스와 사진 마감 없음). */
	private fun revisit(at: LocalDateTime = noon, place: Long = placeId): Long =
		fx.completion(userId, place, at, point = 50, firstVisit = false)

	private fun expect400(r: ResultActions, vararg fields: String) {
		r.andExpect(status().isBadRequest)
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.code").value("COMMON400"))
		val errors = json(r).at("/data/errors").arr()
		assertThat(errors.map { it.at("/field").asText() }).containsExactlyInAnyOrder(*fields)
		assertThat(errors.map { it.at("/reason").asText() }).allMatch { it.isNotBlank() }
		assertThat(errors.map { it.propertyNames().toList().sorted() }).allMatch { it == listOf("field", "reason") }
	}

	// ---- 임무 보너스

	@Test
	@DisplayName("첫 방문 + 임무 통과: 사진 보너스 50과 임무 보너스 30을 따로 받고, 응답 키는 5개, 코드·결과와 MISSION_BONUS 내역이 DB에 남는다")
	fun firstVisitPassed() {
		val cid = firstVisit()
		val r = upload(cid, "CAFE_DRINK", "true")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.data.completionId").value(cid))
			.andExpect(jsonPath("$.data.bonusPoint").value(50))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			.andExpect(jsonPath("$.data.totalPoint").value(180))
		assertThat(json(r).at("/data").propertyNames().toList())
			.containsExactlyInAnyOrder("completionId", "photoUrl", "bonusPoint", "missionBonusPoint", "totalPoint")

		assertThat(row(cid)["mission_code"]).isEqualTo("CAFE_DRINK")
		assertThat(row(cid)["mission_passed"]).isEqualTo(true)
		assertThat(row(cid)["photo_key"]).isNotNull()
		assertThat(rows(cid, "PHOTO_BONUS")).isEqualTo(1)
		val bonus = jdbc.queryForMap("SELECT * FROM point_histories WHERE completion_id = ? AND type = 'MISSION_BONUS'", cid)
		assertThat((bonus["point"] as Number).toInt()).isEqualTo(30)
		assertThat((bonus["user_id"] as Number).toLong()).isEqualTo(userId)
		assertThat((bonus["place_id"] as Number).toLong()).isEqualTo(placeId)
		assertThat(bonus["user_quest_id"]).isNull()
		// 적립 시각은 업로드 시각(Clock)이다
		assertThat(bonus["earned_at"].toString()).startsWith("2026-11-10 12:00")
	}

	@Test
	@DisplayName("재방문 + 임무 통과: 사진 보너스는 0이지만 임무 보너스 30은 받는다")
	fun revisitPassed() {
		val cid = revisit(at = LocalDateTime.of(2026, 11, 10, 11, 30))
		upload(cid, "PARK_TREE", "true")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(0))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			.andExpect(jsonPath("$.data.totalPoint").value(80))
		assertThat(rows(cid, "PHOTO_BONUS")).isZero()
		assertThat(rows(cid, "MISSION_BONUS")).isEqualTo(1)
		assertThat(row(cid)["mission_code"]).isEqualTo("PARK_TREE")
		assertThat(row(cid)["mission_passed"]).isEqualTo(true)
		assertThat(totalPoint()).isEqualTo(80)
	}

	@Test
	@DisplayName("마감 경계: 인증 + 1시간 정각(13:00:00)이면 30점, 1초 지나면(13:00:01) 사진은 올라가고 0점이며 코드와 결과는 남는다")
	fun deadlineBoundary() {
		val exact = revisit(noon)
		val late = revisit(noon, fx.place("CAFE", "늦은카페"))

		clock.setKst("2026-11-10T13:00:00")
		upload(exact, "CAFE_DRINK", "true").andExpect(status().isCreated).andExpect(jsonPath("$.data.missionBonusPoint").value(30))
		assertThat(rows(exact, "MISSION_BONUS")).isEqualTo(1)

		clock.setKst("2026-11-10T13:00:01")
		upload(late, "CAFE_DRINK", "true")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(0))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(0))
			.andExpect(jsonPath("$.data.totalPoint").value(130)) // 50 + 50 + 정각에 받은 30
		assertThat(rows(late, "MISSION_BONUS")).isZero()
		assertThat(row(late)["photo_key"]).isNotNull()
		assertThat(row(late)["mission_code"]).isEqualTo("CAFE_DRINK")
		assertThat(row(late)["mission_passed"]).isEqualTo(true)
	}

	@Test
	@DisplayName("첫 방문은 정각(13:00:00)에 사진 보너스와 임무 보너스를 모두 받고, 1초 지나면 임무와 상관없이 COMPLETION4004이며 아무것도 남지 않는다")
	fun firstVisitDeadlineComesFirst() {
		val exact = firstVisit(noon)
		val late = firstVisit(noon, fx.place("CAFE", "마감카페"))

		clock.setKst("2026-11-10T13:00:00")
		upload(exact, "CAFE_DRINK", "true").andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(50))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))

		clock.setKst("2026-11-10T13:00:01")
		val before = storedFiles()
		upload(late, "CAFE_DRINK", "true").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("COMPLETION4004"))
		assertThat(row(late)["photo_key"]).isNull()
		assertThat(row(late)["mission_code"]).isNull()
		assertThat(row(late)["mission_passed"]).isNull()
		assertThat(rows(late, "MISSION_BONUS")).isZero()
		assertThat(rows(late, "PHOTO_BONUS")).isZero()
		assertThat(storedFiles()).isEqualTo(before)
	}

	@Test
	@DisplayName("재방문은 하루가 지나도 사진을 올릴 수 있지만 임무 보너스는 없고 코드와 결과만 남는다")
	fun revisitLongAfterDeadline() {
		val cid = revisit(at = LocalDateTime.of(2026, 11, 9, 9, 0))
		upload(cid, "CAFE_DRINK", "true")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.missionBonusPoint").value(0))
			.andExpect(jsonPath("$.data.totalPoint").value(50))
		assertThat(rows(cid, "MISSION_BONUS")).isZero()
		assertThat(row(cid)["mission_code"]).isEqualTo("CAFE_DRINK")
		assertThat(row(cid)["mission_passed"]).isEqualTo(true)
	}

	@Test
	@DisplayName("임무 실패(false): 임무 보너스 0점이고 내역이 없지만 코드와 결과(false)는 기록하고, 사진 보너스는 그대로 받는다")
	fun notPassed() {
		val cid = firstVisit()
		upload(cid, "CAFE_DRINK", "false")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(50))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(0))
			.andExpect(jsonPath("$.data.totalPoint").value(150))
		assertThat(rows(cid, "MISSION_BONUS")).isZero()
		assertThat(rows(cid, "PHOTO_BONUS")).isEqualTo(1)
		assertThat(row(cid)["mission_code"]).isEqualTo("CAFE_DRINK")
		assertThat(row(cid)["mission_passed"]).isEqualTo(false)
	}

	@Test
	@DisplayName("임무 필드 없이 올리기(옛 앱): 전과 같이 동작하고 missionBonusPoint는 0, 임무 칸은 null, 임무 내역은 없다")
	fun withoutMissionFields() {
		val first = firstVisit()
		upload(first)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(50))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(0))
			.andExpect(jsonPath("$.data.totalPoint").value(150))
		assertThat(row(first)["photo_key"]).isNotNull()
		assertThat(row(first)["mission_code"]).isNull()
		assertThat(row(first)["mission_passed"]).isNull()
		assertThat(rows(first, "MISSION_BONUS")).isZero()

		val again = revisit(noon, fx.place("CAFE", "옛앱카페"))
		upload(again)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(0))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(0))
			.andExpect(jsonPath("$.data.totalPoint").value(200))
		assertThat(row(again)["mission_code"]).isNull()
		assertThat(row(again)["mission_passed"]).isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_id = ? AND type = 'MISSION_BONUS'", userId)).isZero()
	}

	@Test
	@DisplayName("임무 코드 형식 경계: 40자, 숫자, 밑줄은 받는다. 서버는 코드가 실제 임무인지 확인하지 않는다")
	fun acceptedCodes() {
		val codes = listOf("A", "X".repeat(40), "MUSEUM_2_EXHIBIT", "_", "0123456789")
		codes.forEach { code ->
			val cid = revisit(noon, fx.place("CAFE", "형식"))
			upload(cid, code, "true").andExpect(status().isCreated).andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			assertThat(row(cid)["mission_code"]).isEqualTo(code)
		}
	}

	// ---- 검증 오류

	@Test
	@DisplayName("임무 필드가 하나만 있으면 COMMON400이고 빠진 필드 이름이 data.errors에 담기며 사진은 붙지 않는다")
	fun onlyOneField() {
		val cid = firstVisit()
		val before = storedFiles()

		expect400(upload(cid, code = "CAFE_DRINK"), "missionPassed")
		expect400(upload(cid, passed = "true"), "missionCode")
		expect400(upload(cid, passed = "false"), "missionCode")

		assertThat(row(cid)["photo_key"]).isNull()
		assertThat(row(cid)["mission_code"]).isNull()
		assertThat(row(cid)["mission_passed"]).isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE completion_id = ?", cid)).isEqualTo(1) // 도착 인증 기본 점수뿐
		assertThat(storedFiles()).isEqualTo(before)
	}

	@Test
	@DisplayName("missionPassed는 정확히 true/false만: maybe, 1, yes, on, TRUE, 빈 값, 따옴표 붙은 값은 COMMON400")
	fun invalidPassed() {
		val cid = firstVisit()
		val before = storedFiles()
		// Spring의 Boolean 변환은 1, yes, on도 true로 받는다. 문자열로 받아 직접 보므로 모두 거절한다.
		listOf("maybe", "1", "0", "yes", "on", "TRUE", "True", "False", "", " true", "true ", "\"true\"", "null").forEach { passed ->
			expect400(upload(cid, "CAFE_DRINK", passed), "missionPassed")
		}
		assertThat(row(cid)["photo_key"]).isNull()
		assertThat(row(cid)["mission_code"]).isNull()
		assertThat(rows(cid, "MISSION_BONUS")).isZero()
		assertThat(storedFiles()).isEqualTo(before)
	}

	@Test
	@DisplayName("missionCode 형식이 틀리면 COMMON400: 소문자, 41자, 빈 값, 공백, 하이픈, 한글, 따옴표 붙은 값(JSON으로 보낸 문자열)")
	fun invalidCode() {
		val cid = firstVisit()
		val before = storedFiles()
		listOf("cafe_drink", "Cafe_Drink", "X".repeat(41), "", " ", "CAFE DRINK", "CAFE-DRINK", "카페", "\"CAFE_DRINK\"", "CAFE_DRINK\n").forEach { code ->
			expect400(upload(cid, code, "true"), "missionCode")
		}
		// 둘 다 틀리면 두 필드가 모두 담긴다
		expect400(upload(cid, "cafe", "maybe"), "missionCode", "missionPassed")

		assertThat(row(cid)["photo_key"]).isNull()
		assertThat(row(cid)["mission_code"]).isNull()
		assertThat(rows(cid, "MISSION_BONUS")).isZero()
		assertThat(storedFiles()).isEqualTo(before)
	}

	@Test
	@DisplayName("형식 검사는 인증 기록 검사보다 먼저다: 없는 인증에 틀린 임무 필드를 보내면 COMPLETION404가 아니라 COMMON400")
	fun validationComesBeforeCompletionChecks() {
		expect400(upload(987654321L, "cafe", "true"), "missionCode")
		upload(987654321L, "CAFE_DRINK", "true").andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("COMPLETION404"))
	}

	@Test
	@DisplayName("임무 필드 때문에 COMMON400을 받은 뒤 임무 없이 다시 올리면 사진과 사진 보너스는 그대로 받는다(앱의 안전장치)")
	fun retryWithoutMissionAfter400() {
		val cid = firstVisit()
		expect400(upload(cid, "\"CAFE_DRINK\"", "\"true\""), "missionCode", "missionPassed")
		upload(cid)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(50))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(0))
			.andExpect(jsonPath("$.data.totalPoint").value(150))
		assertThat(row(cid)["mission_code"]).isNull()
	}

	@Test
	@DisplayName("남의 인증에 임무 통과로 올리면 COMPLETION403이고 임무 칸, 사진, 보너스 모두 남지 않는다")
	fun othersCompletionWithMission() {
		val cid = firstVisit()
		val other = fx.user("남의사람")
		val before = storedFiles()
		val req = multipart("/completions/$cid/photo")
		req.file(MockMultipartFile("photo", "quest.jpg", "image/jpeg", ImageTestSupport.jpeg()))
		req.part(MockPart("missionCode", "CAFE_DRINK".toByteArray()))
		req.part(MockPart("missionPassed", "true".toByteArray()))
		req.header("Authorization", auth(other))
		mvc.perform(req).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("COMPLETION403"))

		assertThat(row(cid)["photo_key"]).isNull()
		assertThat(row(cid)["mission_code"]).isNull()
		assertThat(row(cid)["mission_passed"]).isNull()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE type = 'MISSION_BONUS'")).isZero()
		assertThat(count("SELECT COALESCE(SUM(point), 0) FROM point_histories WHERE user_id = ?", other)).isZero()
		assertThat(storedFiles()).isEqualTo(before)
	}

	@Test
	@DisplayName("임무 필드는 맞지만 사진이 이미지가 아니면 FILE4001이고 임무 칸과 보너스는 남지 않으며, 이어서 제대로 올리면 임무 보너스를 받는다")
	fun invalidPhotoWithMission() {
		val cid = firstVisit()
		val before = storedFiles()
		val req = multipart("/completions/$cid/photo")
		req.file(MockMultipartFile("photo", "quest.jpg", "image/jpeg", "not an image".toByteArray()))
		req.part(MockPart("missionCode", "CAFE_DRINK".toByteArray()))
		req.part(MockPart("missionPassed", "true".toByteArray()))
		req.header("Authorization", auth())
		mvc.perform(req).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("FILE4001"))

		assertThat(row(cid)["photo_key"]).isNull()
		assertThat(row(cid)["mission_code"]).isNull()
		assertThat(row(cid)["mission_passed"]).isNull()
		assertThat(rows(cid, "MISSION_BONUS")).isZero()
		assertThat(rows(cid, "PHOTO_BONUS")).isZero()
		assertThat(storedFiles()).isEqualTo(before)

		upload(cid, "CAFE_DRINK", "true")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			.andExpect(jsonPath("$.data.totalPoint").value(180))
	}

	// ---- 한 번만

	@Test
	@DisplayName("사진을 이미 올린 인증에 임무를 붙여 다시 올리면 COMPLETION4091이고 임무 칸과 보너스는 바뀌지 않는다")
	fun secondUploadDoesNotChangeMission() {
		val plain = firstVisit()
		upload(plain).andExpect(status().isCreated)
		upload(plain, "CAFE_DRINK", "true").andExpect(status().isConflict).andExpect(jsonPath("$.code").value("COMPLETION4091"))
		assertThat(row(plain)["mission_code"]).isNull()
		assertThat(row(plain)["mission_passed"]).isNull()
		assertThat(rows(plain, "MISSION_BONUS")).isZero()

		val failed = firstVisit(noon, fx.place("CAFE", "다시카페"))
		upload(failed, "CAFE_DRINK", "false").andExpect(status().isCreated)
		val files = storedFiles()
		// 실패로 올린 뒤 통과로 바꿔 다시 보내도 보너스를 받을 수 없다
		upload(failed, "CAFE_DRINK", "true").andExpect(status().isConflict).andExpect(jsonPath("$.code").value("COMPLETION4091"))
		assertThat(row(failed)["mission_passed"]).isEqualTo(false)
		assertThat(rows(failed, "MISSION_BONUS")).isZero()
		assertThat(storedFiles()).isEqualTo(files)

		val passed = firstVisit(noon, fx.place("CAFE", "통과카페"))
		upload(passed, "CAFE_DRINK", "true").andExpect(status().isCreated)
		upload(passed, "OTHER_MISSION", "true").andExpect(status().isConflict).andExpect(jsonPath("$.code").value("COMPLETION4091"))
		assertThat(row(passed)["mission_code"]).isEqualTo("CAFE_DRINK")
		assertThat(rows(passed, "MISSION_BONUS")).isEqualTo(1)
		assertThat(totalPoint()).isEqualTo(150 + 150 + 180)
	}

	@Test
	@DisplayName("같은 인증에 임무 통과 사진을 동시에 올리면 한 건만 201이고 임무 보너스와 사진 보너스는 한 번씩만 적립된다")
	fun concurrentUploadGivesMissionBonusOnce() {
		repeat(5) { round ->
			val cid = firstVisit(noon, fx.place("CAFE", "경쟁$round"))
			val before = storedFiles()
			val threads = 4
			val pool = Executors.newFixedThreadPool(threads)
			val ready = CountDownLatch(threads)
			val go = CountDownLatch(1)
			try {
				val futures = (1..threads).map {
					pool.submit<Int> {
						ready.countDown()
						go.await()
						upload(cid, "CAFE_DRINK", "true").andReturn().response.status
					}
				}
				assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
				go.countDown()
				val statuses = futures.map { it.get(60, TimeUnit.SECONDS) }
				assertThat(statuses.count { it == 201 }).describedAs("round $round $statuses").isEqualTo(1)
				assertThat(statuses.count { it == 409 }).describedAs("round $round $statuses").isEqualTo(threads - 1)
			} finally {
				pool.shutdownNow()
			}
			assertThat(rows(cid, "MISSION_BONUS")).isEqualTo(1)
			assertThat(rows(cid, "PHOTO_BONUS")).isEqualTo(1)
			assertThat(row(cid)["mission_code"]).isEqualTo("CAFE_DRINK")
			assertThat(storedFiles() - before).hasSize(1)
		}
		assertThat(totalPoint()).isEqualTo(5 * 180)
	}

	// ---- 다른 화면에 반영

	@Test
	@DisplayName("임무 보너스는 내 포인트, 활동 일지 earnedPoint, 인증 카드, 포인트 내역(type=MISSION_BONUS), 주간 통계, 주간 랭킹에 들어간다")
	fun reflectedEverywhere() {
		val cid = firstVisit()
		upload(cid, "CAFE_DRINK", "true").andExpect(status().isCreated).andExpect(jsonPath("$.data.totalPoint").value(180))

		val points = getData("/users/me/points")
		assertThat(points.at("/totalPoint").asInt()).isEqualTo(180)
		assertThat(points.at("/todayPoint").asInt()).isEqualTo(180)
		assertThat(points.at("/completionCount").asInt()).isEqualTo(1)

		assertThat(getData("/users/me/completions").at("/completions/0/earnedPoint").asInt()).isEqualTo(180)
		assertThat(getData("/completions/$cid/card").at("/earnedPoint").asInt()).isEqualTo(180)

		val all = getData("/users/me/point-histories").at("/histories").arr()
		assertThat(all.map { it.at("/type").asText() }).containsExactlyInAnyOrder("QUEST_COMPLETE", "PHOTO_BONUS", "MISSION_BONUS")
		val mission = getData("/users/me/point-histories?type=MISSION_BONUS").at("/histories").arr()
		assertThat(mission).hasSize(1)
		assertThat(mission[0].at("/point").asInt()).isEqualTo(30)
		assertThat(mission[0].at("/completionId").asLong()).isEqualTo(cid)
		assertThat(mission[0].at("/placeId").asLong()).isEqualTo(placeId)
		assertThat(mission[0].at("/placeName").asText()).startsWith("임무카페")
		assertThat(mission[0].at("/category").asText()).isEqualTo("CAFE")
		assertThat(mission[0].at("/userQuestId").isNull).isTrue()
		assertThat(mission[0].at("/createdAt").asText()).isEqualTo("2026-11-10T12:00:00")

		// 통계와 랭킹: 점수에는 들어가고 도착 인증 횟수에는 들어가지 않는다
		val stats = getData("/users/me/stats?period=WEEK")
		assertThat(stats.at("/totalPoint").asInt()).isEqualTo(180)
		assertThat(stats.at("/completionCount").asInt()).isEqualTo(1)
		assertThat(stats.at("/categories/0/category").asText()).isEqualTo("CAFE")
		assertThat(stats.at("/categories/0/count").asInt()).isEqualTo(1)
		assertThat(stats.at("/categories/0/point").asInt()).isEqualTo(180)

		val ranking = getData("/rankings/users?period=WEEK")
		assertThat(ranking.at("/me/point").asInt()).isEqualTo(180)
		assertThat(ranking.at("/me/completionCount").asInt()).isEqualTo(1)
		val mine = ranking.at("/rankings").arr().single { it.at("/isMe").asBoolean() }
		assertThat(mine.at("/point").asInt()).isEqualTo(180)
	}

	// ---- 활동 일지의 임무 칸(missionCode, missionPassed, missionBonusPoint)

	/** 줄의 임무 칸 세 개를 JSON 글자 그대로 읽는다(예: "CAFE_DRINK", true, 30). 타입까지 같이 본다. 키가 없으면 빈 문자열이라 null과 구별된다. */
	private fun mission(line: JsonNode): List<String> =
		listOf("missionCode", "missionPassed", "missionBonusPoint").map { line.at("/$it").toString() }

	private fun logLines(page: JsonNode): Map<Long, JsonNode> = page.at("/completions").arr().associateBy { it.at("/completionId").asLong() }

	@Test
	@DisplayName("활동 일지의 임무 칸: 통과 +30은 코드/true/30, 통과했지만 1시간 지남은 코드/true/0, 실패는 코드/false/0, 임무 없이 올림과 사진 없음은 null/null/0")
	fun logShowsMissionResult() {
		val passed = firstVisit()
		val revisitPassed = revisit(noon, fx.place("CAFE", "일지재방문"))
		val late = revisit(noon, fx.place("CAFE", "일지늦음"))
		val failed = firstVisit(noon, fx.place("CAFE", "일지실패"))
		val plain = firstVisit(noon, fx.place("CAFE", "일지옛앱"))
		val noPhoto = firstVisit(noon, fx.place("CAFE", "일지사진없음"))

		upload(passed, "CAFE_DRINK", "true").andExpect(status().isCreated)
		upload(revisitPassed, "PARK_TREE", "true").andExpect(status().isCreated)
		upload(failed, "CAFE_DRINK", "false").andExpect(status().isCreated)
		upload(plain).andExpect(status().isCreated)
		clock.setKst("2026-11-10T13:00:01")
		upload(late, "CAFE_SEAT", "true").andExpect(status().isCreated).andExpect(jsonPath("$.data.missionBonusPoint").value(0))

		val lines = logLines(getData("/users/me/completions"))
		assertThat(lines.keys).containsExactlyInAnyOrder(passed, revisitPassed, late, failed, plain, noPhoto)
		assertThat(mission(lines.getValue(passed))).containsExactly("\"CAFE_DRINK\"", "true", "30")
		assertThat(mission(lines.getValue(revisitPassed))).containsExactly("\"PARK_TREE\"", "true", "30")
		// 판정은 통과(true)로 남지만 보너스는 받지 못했다: missionBonusPoint는 판정이 아니라 적립 내역(point_histories)에서 온다
		assertThat(mission(lines.getValue(late))).containsExactly("\"CAFE_SEAT\"", "true", "0")
		assertThat(mission(lines.getValue(failed))).containsExactly("\"CAFE_DRINK\"", "false", "0")
		assertThat(mission(lines.getValue(plain))).containsExactly("null", "null", "0")
		assertThat(mission(lines.getValue(noPhoto))).containsExactly("null", "null", "0")

		// earnedPoint(전체 합)는 전과 같고, missionBonusPoint는 그 가운데 임무 보너스만이다(사진 보너스 50은 세지 않는다)
		assertThat(lines.mapValues { it.value.at("/earnedPoint").asInt() }).isEqualTo(
			mapOf(passed to 180, revisitPassed to 80, late to 50, failed to 150, plain to 150, noPhoto to 100),
		)
		assertThat(lines.getValue(plain).at("/photoUrl").isNull).isFalse()
		assertThat(lines.getValue(noPhoto).at("/photoUrl").isNull).isTrue()
		// 줄의 키: 기존 8개 + 임무 칸 3개. 값이 null이어도 키는 있다
		lines.values.forEach {
			assertThat(it.propertyNames().toList()).containsExactlyInAnyOrder(
				"completionId", "placeId", "placeName", "category", "address", "earnedPoint", "photoUrl", "completedAt",
				"missionCode", "missionPassed", "missionBonusPoint",
			)
		}

		// 쪽을 나눠 받아도(size=2) 줄마다 값이 같다: 임무 보너스는 그 쪽에 있는 인증만 묶어 읽는다
		val paged = mutableMapOf<Long, JsonNode>()
		var cursor: Long? = null
		do {
			val page = getData("/users/me/completions?size=2" + (cursor?.let { "&cursor=$it" } ?: ""))
			assertThat(page.at("/completions").arr().size).isLessThanOrEqualTo(2)
			paged += logLines(page)
			cursor = page.at("/nextCursor").takeUnless { it.isNull }?.asLong()
		} while (cursor != null)
		assertThat(paged.mapValues { mission(it.value) }).isEqualTo(lines.mapValues { mission(it.value) })
	}

	@Test
	@DisplayName("활동 일지의 임무 칸은 내 인증의 것만이다: 다른 사람이 같은 장소에서 받은 임무 보너스는 내 줄에 섞이지 않는다")
	fun logMissionIsPerCompletion() {
		val mine = firstVisit()
		val other = fx.user("다른임무러")
		val theirs = fx.completion(other, placeId, noon)
		val req = multipart("/completions/$theirs/photo")
		req.file(MockMultipartFile("photo", "quest.jpg", "image/jpeg", ImageTestSupport.jpeg()))
		req.part(MockPart("missionCode", "CAFE_DRINK".toByteArray()))
		req.part(MockPart("missionPassed", "true".toByteArray()))
		req.header("Authorization", auth(other))
		mvc.perform(req).andExpect(status().isCreated).andExpect(jsonPath("$.data.missionBonusPoint").value(30))

		val lines = logLines(getData("/users/me/completions"))
		assertThat(lines.keys).containsExactly(mine)
		assertThat(mission(lines.getValue(mine))).containsExactly("null", "null", "0")
		assertThat(lines.getValue(mine).at("/earnedPoint").asInt()).isEqualTo(100)

		val othersLines = logLines(json(mvc.perform(get("/users/me/completions").header("Authorization", auth(other))).andExpect(status().isOk)).at("/data"))
		assertThat(othersLines.keys).containsExactly(theirs)
		assertThat(mission(othersLines.getValue(theirs))).containsExactly("\"CAFE_DRINK\"", "true", "30")
	}

	@Test
	@DisplayName("활동 일지 한 쪽에 쓰는 쿼리 수는 줄과 임무 보너스가 늘어도 같다(임무 보너스를 쪽마다 한 번에 묶어 읽는다, N+1 없음)")
	fun logQueryCountDoesNotGrow() {
		fun passedVisit(name: String): Long =
			revisit(noon, fx.place("CAFE", name)).also { upload(it, "CAFE_DRINK", "true").andExpect(status().isCreated) }
		fun readLog() = completionService.log(userId, null, null, null, null, null)

		passedVisit("쿼리적음")
		firstVisit()
		readLog() // 처음 한 번에만 드는 쿼리가 있어도 비교에 섞이지 않게 먼저 한 번 부른다
		val few = statementsOf { readLog() }

		repeat(6) { passedVisit("쿼리많음$it") }
		val many = statementsOf { readLog() }

		val page = readLog().completions
		assertThat(page).hasSize(8)
		assertThat(page.count { it.missionBonusPoint == 30 && it.missionCode == "CAFE_DRINK" && it.missionPassed == true }).isEqualTo(7)
		assertThat(page.count { it.missionBonusPoint == 0 && it.missionCode == null && it.missionPassed == null }).isEqualTo(1)
		assertThat(few).isPositive()
		assertThat(many).isEqualTo(few)
	}

	/** block이 DB에 보낸 SQL 문 수(Hibernate 통계). */
	private fun statementsOf(block: () -> Unit): Long {
		val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
		statistics.isStatisticsEnabled = true
		try {
			statistics.clear()
			block()
			return statistics.prepareStatementCount
		} finally {
			statistics.isStatisticsEnabled = false
		}
	}

	// ---- 도착 인증 응답

	@Test
	@DisplayName("도착 인증 응답: missionBonusPoint는 30, missionDeadline은 인증 + 1시간이고 재방문에도 있다. 이어서 임무 사진을 올리면 누적이 맞는다")
	fun arrivalResponseHasMissionFields() {
		fun arrive(): ResultActions = mvc.perform(
			post("/places/$placeId/completions").header("Authorization", auth()).contentType(MediaType.APPLICATION_JSON)
				.content("""{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""),
		).andExpect(status().isCreated)

		arrive()
			.andExpect(jsonPath("$.data.isFirstVisit").value(true))
			.andExpect(jsonPath("$.data.photoBonusPoint").value(50))
			.andExpect(jsonPath("$.data.photoDeadline").value("2026-11-10T13:00:00"))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			.andExpect(jsonPath("$.data.missionDeadline").value("2026-11-10T13:00:00"))

		clock.setKst("2026-11-11T23:30:15")
		val again = arrive()
			.andExpect(jsonPath("$.data.isFirstVisit").value(false))
			.andExpect(jsonPath("$.data.earnedPoint").value(50))
			.andExpect(jsonPath("$.data.photoBonusPoint").value(0))
			.andExpect(jsonPath("$.data.photoDeadline").value(null))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			.andExpect(jsonPath("$.data.missionDeadline").value("2026-11-12T00:30:15"))
		val cid = json(again).at("/data/completionId").asLong()

		// 마감 정각(다음 날 00:30:15)에 올려도 받는다. 날짜가 바뀌어도 시각 기준이다.
		clock.setKst("2026-11-12T00:30:15")
		upload(cid, "CAFE_DRINK", "true")
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.data.bonusPoint").value(0))
			.andExpect(jsonPath("$.data.missionBonusPoint").value(30))
			.andExpect(jsonPath("$.data.totalPoint").value(180)) // 100 + 50 + 30
	}
}
