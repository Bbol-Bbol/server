package com.bbolbbol.server.domain.auth

import com.bbolbbol.server.domain.auth.service.WithdrawalCleanupScheduler
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.domain.user.service.UserWithdrawalService
import com.bbolbbol.server.global.infra.storage.FileStorage
import com.bbolbbol.server.support.AuthFlowTest
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.RecordingEmailConfig
import com.bbolbbol.server.support.UserQuestTestCleanup
import com.bbolbbol.server.support.WithdrawalListenersConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime

/**
 * 탈퇴 후 정리 재시도 스케줄러를 실제 빈과 DB, 파일 저장소로 확인한다.
 *
 * "DB 탈퇴는 커밋됐는데 탈퇴 이벤트가 발행되지 않은 상태"(커밋 직후 서버 종료)를 UserWithdrawalService를 직접 불러 만든다.
 * 이때 리스너는 아무것도 하지 않으므로 사진, 좌표, 퀘스트 기록이 그대로 남고, 스케줄러 한 번이 네 도메인을 모두 정리해야 한다.
 *
 * 스케줄러 빈만 켜고(bbolbbol.withdrawal-cleanup.enabled=true) 예약 실행은 꺼 둔 채(bbolbbol.scheduling.enabled=false) run()을 직접 부른다.
 */
@Import(MutableClockConfig::class, RecordingEmailConfig::class, WithdrawalListenersConfig::class)
@TestPropertySource(properties = ["bbolbbol.withdrawal-cleanup.enabled=true"])
class WithdrawalCleanupSchedulerFlowTest : AuthFlowTest() {

	@Autowired lateinit var scheduler: WithdrawalCleanupScheduler
	@Autowired lateinit var userWithdrawalService: UserWithdrawalService
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var recorder: WithdrawalListenersConfig.Recorder

	@MockitoSpyBean lateinit var storage: FileStorage

	private lateinit var fx: DbFixture
	private var placeId = 0L
	private val storageDir: Path = Path.of("build/test-uploads").toAbsolutePath()
	private val createdKeys = mutableListOf<String>()
	private val noon = LocalDateTime.of(2026, 11, 10, 12, 0)

	@BeforeEach
	fun setUp() {
		recorder.userIds.clear()
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("CAFE", "재정리카페")
	}

	@AfterEach
	fun tearDown() {
		Mockito.reset(storage)
		for (key in createdKeys) Files.deleteIfExists(file(key))
		createdKeys.clear()
		// 가입 API로 만든 사용자는 다음 테스트의 resetState가 지운다. 그 전에 FK로 묶인 기록을 먼저 지운다.
		UserQuestTestCleanup.deleteAll(jdbc)
		jdbc.update("DELETE FROM quest_acceptances")
		jdbc.update("DELETE FROM point_histories")
		jdbc.update("DELETE FROM completions")
		fx.cleanUp()
	}

	// ---- 도우미

	/** 네 도메인 모두에 지울 개인정보가 있는 사용자: 인증 사진과 좌표, 프로필 사진, 퀘스트 수락, 진행 중 사용자 퀘스트의 인증 좌표. */
	private data class Leaver(val session: Session, val completionId: Long, val photoKey: String, val profileKey: String, val userQuestId: Long)

	private fun leaverWithEverything(email: String, nickname: String, questCreator: Long): Leaver {
		val s = registerEmailUser(email, nickname)
		jdbc.update("UPDATE users SET onboarding_completed = TRUE WHERE id = ?", s.userId)

		val cid = arrive(s)
		mvc.perform(
			multipart("/completions/$cid/photo")
				.file(MockMultipartFile("photo", "a.jpg", "image/jpeg", ImageTestSupport.jpeg()))
				.header("Authorization", s.bearer),
		).andExpect(status().isCreated)
		val photoKey = photoKey(cid)!!.also(createdKeys::add)

		mvc.perform(
			multipart("/users/me/profile-image")
				.file(MockMultipartFile("photo", "me.jpg", "image/jpeg", ImageTestSupport.jpeg()))
				.header("Authorization", s.bearer),
		).andExpect(status().isCreated)
		val profileKey = profileKey(s.userId)!!.also(createdKeys::add)

		// 같은 장소를 이미 인증해서 수락 API는 409라, 수락 기록은 직접 넣는다(QuestWithdrawalTest와 같은 방식)
		fx.acceptance(s.userId, placeId, noon)

		// 오늘이 수행일인 진행 중 퀘스트에 참여해 인증까지 한 상태(좌표가 남는다)
		val questId = fx.userQuest(questCreator, title = "재정리퀘스트", at = noon)
		jdbc.update(
			"INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at, verified_at, verified_lat, verified_lng, verified_accuracy_m) " +
				"VALUES (?, ?, FALSE, ?, ?, 37.58, 126.98, 12.5)",
			questId, s.userId, noon, noon,
		)
		return Leaver(s, cid, photoKey, profileKey, questId)
	}

	private fun arrive(s: Session): Long {
		val r = mvc.perform(
			post("/places/$placeId/completions").header("Authorization", s.bearer).contentType(MediaType.APPLICATION_JSON)
				.content("""{"lat":37.58,"lng":126.98,"accuracy":10.0,"isMockLocation":false}"""),
		).andExpect(status().isCreated)
		return tree(r).at("/data/completionId").asLong()
	}

	private fun photoKey(completionId: Long): String? =
		jdbc.queryForObject("SELECT photo_key FROM completions WHERE id = ?", String::class.java, completionId)

	private fun profileKey(userId: Long): String? =
		jdbc.queryForObject("SELECT profile_image_key FROM users WHERE id = ?", String::class.java, userId)

	private fun file(key: String): Path = storageDir.resolve(key)

	private fun completionCoords(userId: Long) =
		count("SELECT COUNT(*) FROM completions WHERE user_id = $userId AND lat IS NOT NULL")

	private fun acceptances(userId: Long) = count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = $userId")

	private fun questMembership(questId: Long, userId: Long) =
		count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id = $questId AND user_id = $userId")

	/** 탈퇴의 DB 부분만 커밋하고 이벤트는 발행하지 않는다(커밋과 이벤트 발행 사이에 서버가 죽은 상황). */
	private fun withdrawWithoutEvent(userId: Long) {
		userWithdrawalService.withdraw(userId)
		assertThat(recorder.userIds).describedAs("이벤트가 발행되지 않아야 리스너가 놓친 상황이 된다").isEmpty()
	}

	// ---- 테스트

	@Test
	@DisplayName("이벤트 없이 DB 탈퇴만 된 사용자를 스케줄러 한 번이 네 도메인 모두 정리하고, 다른 사용자의 데이터는 그대로다. 다시 돌려도 결과가 같다")
	fun repairsMissedWithdrawalAcrossDomains() {
		val creator = fx.user("퀘스트주인")
		val a = leaverWithEverything("missed@example.com", "놓친탈퇴", creator)
		val stayer = registerEmailUser("stays@example.com", "남는사람")
		jdbc.update("UPDATE users SET onboarding_completed = TRUE WHERE id = ?", stayer.userId)
		arrive(stayer)

		withdrawWithoutEvent(a.session.userId)

		// 리스너가 돌지 않았으니 개인정보가 그대로 남아 있다
		assertThat(Files.exists(file(a.photoKey))).isTrue()
		assertThat(Files.exists(file(a.profileKey))).isTrue()
		assertThat(completionCoords(a.session.userId)).isEqualTo(1)
		assertThat(acceptances(a.session.userId)).isEqualTo(1)
		assertThat(questMembership(a.userQuestId, a.session.userId)).isEqualTo(1)

		scheduler.run()

		// completion: 사진 파일과 key, 좌표가 지워지고 기록 행은 남는다
		assertThat(Files.exists(file(a.photoKey))).isFalse()
		assertThat(photoKey(a.completionId)).isNull()
		assertThat(completionCoords(a.session.userId)).isZero()
		assertThat(count("SELECT COUNT(*) FROM completions WHERE user_id = ${a.session.userId}")).isEqualTo(1)
		// profile: 프로필 사진 파일과 key
		assertThat(Files.exists(file(a.profileKey))).isFalse()
		assertThat(profileKey(a.session.userId)).isNull()
		// quest: 수락 기록
		assertThat(acceptances(a.session.userId)).isZero()
		// userquest: 진행 중 퀘스트 참여는 빠진다
		assertThat(questMembership(a.userQuestId, a.session.userId)).isZero()

		// 다른 사용자는 영향이 없다
		assertThat(completionCoords(stayer.userId)).isEqualTo(1)
		assertThat(questMembership(a.userQuestId, creator)).isEqualTo(1)

		// 멱등: 다시 돌려도 바뀌는 것이 없다
		val snapshot = jdbc.queryForList("SELECT * FROM completions ORDER BY id")
		scheduler.run()
		assertThat(jdbc.queryForList("SELECT * FROM completions ORDER BY id")).isEqualTo(snapshot)
		assertThat(completionCoords(stayer.userId)).isEqualTo(1)
	}

	@Test
	@DisplayName("저장소 장애로 사진 정리가 실패해도 좌표와 퀘스트 기록은 같은 실행에서 정리되고, 장애가 풀린 다음 실행이 사진을 마저 지운다")
	fun storageFailureIsRepairedOnNextRun() {
		val creator = fx.user("퀘스트주인2")
		val a = leaverWithEverything("flaky-run@example.com", "장애탈퇴", creator)
		withdrawWithoutEvent(a.session.userId)
		Mockito.doThrow(UncheckedIOException(IOException("disk error"))).`when`(storage).delete(Mockito.anyString())

		scheduler.run()

		// 사진은 지우지 못해 파일과 key가 남는다(다음 실행이 어떤 파일인지 알 수 있다)
		assertThat(Files.exists(file(a.photoKey))).isTrue()
		assertThat(photoKey(a.completionId)).isEqualTo(a.photoKey)
		assertThat(Files.exists(file(a.profileKey))).isTrue()
		assertThat(profileKey(a.session.userId)).isEqualTo(a.profileKey)
		// 파일과 무관한 정리는 끝났다(한 도메인의 실패가 다른 정리를 막지 않는다)
		assertThat(completionCoords(a.session.userId)).isZero()
		assertThat(acceptances(a.session.userId)).isZero()
		assertThat(questMembership(a.userQuestId, a.session.userId)).isZero()

		// 저장소가 복구된 뒤의 다음 실행
		Mockito.reset(storage)
		scheduler.run()

		assertThat(Files.exists(file(a.photoKey))).isFalse()
		assertThat(photoKey(a.completionId)).isNull()
		assertThat(Files.exists(file(a.profileKey))).isFalse()
		assertThat(profileKey(a.session.userId)).isNull()
	}
}
