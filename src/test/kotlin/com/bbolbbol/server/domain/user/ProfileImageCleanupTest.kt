package com.bbolbbol.server.domain.user

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.bbolbbol.server.domain.user.repository.UserRepository
import com.bbolbbol.server.domain.user.service.UserProfileService
import com.bbolbbol.server.domain.user.service.UserProfileService.CleanupSummary
import com.bbolbbol.server.domain.user.service.UserWithdrawalService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.infra.storage.BytesMultipartFile
import com.bbolbbol.server.global.infra.storage.FileStorage
import com.bbolbbol.server.support.AuthFlowTest
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.RecordingEmailConfig
import com.bbolbbol.server.support.RowLockContention
import com.bbolbbol.server.support.WithdrawalListenersConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * 탈퇴 후 프로필 사진 정리와 저장소 장애를 실제 엔드포인트로 확인한다: 가입 -> 색·사진 저장 -> DELETE /users/me.
 * WithdrawalListenersConfig의 Thrower가 탈퇴 이벤트마다 예외를 던지는 조건에서도 사진이 지워져야 한다.
 * 저장소 장애는 FileStorage를 감싼 spy로 만든다. 테스트가 만든 파일은 끝날 때 지운다.
 */
@Import(MutableClockConfig::class, RecordingEmailConfig::class, WithdrawalListenersConfig::class)
class ProfileImageCleanupTest : AuthFlowTest() {

	@Autowired lateinit var userProfileService: UserProfileService
	@Autowired lateinit var userWithdrawalService: UserWithdrawalService
	@Autowired lateinit var tx: TransactionTemplate
	@Autowired lateinit var recorder: WithdrawalListenersConfig.Recorder

	// UserRepository가 internal이라 공개 프로퍼티로 둘 수 없다
	@Autowired private lateinit var users: UserRepository

	@MockitoSpyBean lateinit var storage: FileStorage

	private val storageDir: Path = Path.of("build/test-uploads/profiles").toAbsolutePath()
	private lateinit var contention: RowLockContention
	private lateinit var leftovers: Set<String>

	private val appender = ListAppender<ILoggingEvent>()
	private val rootLogger = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger

	@BeforeEach
	fun setUp() {
		contention = RowLockContention(jdbc, tx)
		leftovers = storedFiles()
		recorder.userIds.clear()
		appender.list.clear()
		appender.start()
		rootLogger.addAppender(appender)
	}

	@AfterEach
	fun tearDown() {
		rootLogger.detachAppender(appender)
		appender.stop()
		Mockito.reset(storage)
		for (name in newFiles()) Files.deleteIfExists(storageDir.resolve(name))
	}

	// ---- 도우미

	private fun upload(bearer: String): ResultActions =
		mvc.perform(
			multipart("/users/me/profile-image")
				.file(MockMultipartFile("photo", "me.jpg", "image/jpeg", ImageTestSupport.jpeg()))
				.header("Authorization", bearer),
		)

	/** 가입해서 프로필 색을 고르고 사진을 올린 사용자. 세션과 사진 key를 돌려준다. */
	private fun userWithPhoto(email: String, nickname: String): Pair<Session, String> {
		val s = registerEmailUser(email, nickname)
		patchJson("/users/me/profile", mapOf("profileColor" to "#DCEAFF"), s.bearer).andExpect(status().isOk)
		upload(s.bearer).andExpect(status().isCreated)
		return s to imageKey(s.userId)!!
	}

	private fun profileRow(userId: Long): Map<String, Any?> =
		jdbc.queryForMap("SELECT status, profile_color, profile_image_key FROM users WHERE id = ?", userId)

	private fun imageKey(userId: Long): String? = profileRow(userId)["profile_image_key"] as String?

	private fun storedFiles(): Set<String> =
		if (Files.isDirectory(storageDir)) Files.list(storageDir).use { s -> s.map { it.fileName.toString() }.toList().toSet() } else emptySet()

	private fun newFiles(): Set<String> = storedFiles() - leftovers

	private fun fileOf(key: String): Path = storageDir.resolve(key.substringAfter('/'))

	private fun fileName(key: String): String = key.substringAfter('/')

	/** 저장소가 던지는 예외. 실제 저장소 예외처럼 메시지에 파일 경로(key)가 들어 있다. */
	private fun storageError(key: String) = UncheckedIOException(IOException("C:/uploads/$key: 다른 프로세스가 파일을 사용 중입니다"))

	/** 저장소의 파일 삭제가 모두 실패하게 한다. 예외 메시지에는 지우려던 그 파일의 경로(key)가 들어 있다. */
	private fun failEveryDelete() {
		Mockito.doAnswer { throw storageError(it.getArgument(0)) }.`when`(storage).delete(Mockito.anyString())
	}

	/** INFO 이상으로 남은 로그 전체(메시지와 붙은 예외의 메시지). */
	private fun visibleLogs(): String =
		appender.list.toList().filter { it.level.isGreaterOrEqual(Level.INFO) }
			.joinToString("\n") { it.formattedMessage + " " + (it.throwableProxy?.message ?: "") }

	/** 로그에 파일 key(폴더 포함, UUID만)가 남지 않았는지 확인한다. */
	private fun assertKeyNotLogged(key: String) {
		assertThat(visibleLogs()).doesNotContain(key).doesNotContain(fileName(key).removeSuffix(".jpg"))
	}

	/** Mockito의 any()는 null을 돌려줘서 Kotlin의 non-null 인자에 쓸 수 없다. 매처를 등록하고 빈 파일을 대신 넘긴다. */
	private fun anyFile(): MultipartFile {
		Mockito.any(MultipartFile::class.java)
		return MockMultipartFile("photo", ByteArray(0))
	}

	// ---- 탈퇴 정리

	@Test
	@DisplayName("탈퇴: 프로필 사진 파일과 key, 프로필 색이 지워지고 다른 사용자는 그대로다(다른 리스너가 예외를 던져도 200)")
	fun withdrawalDeletesPhotoAndColor() {
		val (leaver, leaverKey) = userWithPhoto("pleaver@example.com", "사진떠남")
		val (stayer, stayerKey) = userWithPhoto("pstayer@example.com", "사진남음")
		assertThat(Files.exists(fileOf(leaverKey))).isTrue()

		// WithdrawalListenersConfig의 Thrower가 항상 예외를 던지지만 응답은 200이고, 프로필 리스너는 그보다 먼저 실행된다
		deleteAuth("/users/me", leaver.bearer).andExpect(status().isOk).andExpect(jsonPath("$.code").value("COMMON200"))

		val gone = profileRow(leaver.userId)
		assertThat(gone["status"]).isEqualTo("WITHDRAWN")
		assertThat(gone["profile_color"]).isNull()
		assertThat(gone["profile_image_key"]).isNull()
		assertThat(Files.exists(fileOf(leaverKey))).isFalse()

		// 다른 사용자는 영향이 없다
		val kept = profileRow(stayer.userId)
		assertThat(kept["status"]).isEqualTo("ACTIVE")
		assertThat(kept["profile_color"]).isEqualTo("#DCEAFF")
		assertThat(kept["profile_image_key"]).isEqualTo(stayerKey)
		assertThat(newFiles()).containsExactly(fileName(stayerKey))
		getAuth("/users/me", stayer.bearer).andExpect(status().isOk)
			.andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))
			.andExpect(jsonPath("$.data.profileImageUrl").value("/files/$stayerKey"))
		mvc.perform(get("/files/$stayerKey").header("Authorization", stayer.bearer)).andExpect(status().isOk)
		// 탈퇴자의 옛 주소는 더 이상 없다
		mvc.perform(get("/files/$leaverKey").header("Authorization", stayer.bearer)).andExpect(status().isNotFound)
	}

	@Test
	@DisplayName("파일 삭제가 실패해도 탈퇴는 200이고 색은 지워진다. 사진 key는 DB에 남아 재정리(cleanupWithdrawnUsers)가 이어서 끝내며, 로그에 key가 남지 않는다")
	fun fileDeleteFailureKeepsKeyAndIsRepaired() {
		val (s, key) = userWithPhoto("pflaky@example.com", "사진삭제실패")
		Mockito.doThrow(storageError(key)).`when`(storage).delete(Mockito.anyString())

		deleteAuth("/users/me", s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.code").value("COMMON200"))

		// 실패한 파일은 그대로이고 key도 남아서 다음 정리가 어떤 파일인지 알 수 있다. 색은 탈퇴 트랜잭션이 이미 지웠다
		val row = profileRow(s.userId)
		assertThat(row["status"]).isEqualTo("WITHDRAWN")
		assertThat(row["profile_color"]).isNull()
		assertThat(row["profile_image_key"]).isEqualTo(key)
		assertThat(Files.exists(fileOf(key))).isTrue()

		// 재정리: 아직 실패하는 동안에는 미완료로 보고하고 상태는 그대로다
		assertThat(userProfileService.cleanupWithdrawnUsers()).isEqualTo(CleanupSummary(checked = 1, cleaned = 0, incomplete = 1))
		assertThat(imageKey(s.userId)).isEqualTo(key)
		assertThat(Files.exists(fileOf(key))).isTrue()

		// 실패 로그에는 사용자 id와 예외 종류만 있고 파일 key는 없다
		assertThat(visibleLogs()).contains("userId=${s.userId}").contains("UncheckedIOException")
		assertKeyNotLogged(key)

		// 저장소가 복구되면 재정리가 이어서 끝낸다
		Mockito.reset(storage)
		assertThat(userProfileService.cleanupWithdrawnUsers()).isEqualTo(CleanupSummary(checked = 1, cleaned = 1, incomplete = 0))
		assertThat(imageKey(s.userId)).isNull()
		assertThat(Files.exists(fileOf(key))).isFalse()
		// 정리가 끝난 사용자는 다음 점검 대상이 아니다
		assertThat(userProfileService.cleanupWithdrawnUsers()).isEqualTo(CleanupSummary(checked = 0, cleaned = 0, incomplete = 0))
	}

	@Test
	@DisplayName("프로필 사진 정리가 실패해도 뒤 순서의 탈퇴 리스너는 실행된다(프로필 리스너가 예외를 밖으로 던지면 그 뒤의 리스너가 불리지 않는다)")
	fun cleanupFailureDoesNotStopLaterListeners() {
		val (s, key) = userWithPhoto("plistener@example.com", "사진리스너")
		failEveryDelete()

		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)

		// 프로필 리스너의 정리는 실패했다(key가 남았다). 그래도 그보다 뒤 순서인 Recorder(@Order(1))가 이벤트를 받았다
		assertThat(imageKey(s.userId)).isEqualTo(key)
		assertThat(recorder.userIds).containsExactly(s.userId)
	}

	@Test
	@DisplayName("재정리는 한 사용자의 파일 삭제가 실패해도 나머지 사용자를 계속 정리하고, 대상·완료·미완료 수를 맞게 돌려준다")
	fun cleanupContinuesAfterOneFailure() {
		val (first, firstKey) = userWithPhoto("ppart1@example.com", "사진부분하나")
		val (second, secondKey) = userWithPhoto("ppart2@example.com", "사진부분둘")
		val (third, thirdKey) = userWithPhoto("ppart3@example.com", "사진부분셋")
		// 탈퇴할 때는 파일 삭제가 모두 실패해서 세 사람의 사진(key와 파일)이 그대로 남는다
		failEveryDelete()
		for (s in listOf(first, second, third)) deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		assertThat(listOf(first, second, third).map { imageKey(it.userId) }).containsExactly(firstKey, secondKey, thirdKey)

		// 재정리 때는 가장 먼저 처리되는(id가 가장 작은) 사용자의 파일 삭제만 실패한다
		Mockito.reset(storage)
		Mockito.doThrow(storageError(firstKey)).`when`(storage).delete(firstKey)

		assertThat(userProfileService.cleanupWithdrawnUsers()).isEqualTo(CleanupSummary(checked = 3, cleaned = 2, incomplete = 1))
		assertThat(listOf(first, second, third).map { imageKey(it.userId) }).containsExactly(firstKey, null, null)
		assertThat(newFiles()).containsExactly(fileName(firstKey))
		for (key in listOf(firstKey, secondKey, thirdKey)) assertKeyNotLogged(key)

		// 저장소가 복구되면 남은 한 사람도 정리된다
		Mockito.reset(storage)
		assertThat(userProfileService.cleanupWithdrawnUsers()).isEqualTo(CleanupSummary(checked = 1, cleaned = 1, incomplete = 0))
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("다시 정리해도 같다: 정리가 끝난 탈퇴 사용자를 또 정리해도 true이고 바뀌는 것이 없다")
	fun cleanupIsIdempotent() {
		val (s, key) = userWithPhoto("ptwice@example.com", "사진두번정리")
		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		val snapshot = jdbc.queryForMap("SELECT * FROM users WHERE id = ?", s.userId)
		assertThat(snapshot["profile_image_key"]).isNull()

		assertThat(userProfileService.cleanupWithdrawn(s.userId)).isTrue()
		assertThat(userProfileService.cleanupWithdrawn(s.userId)).isTrue()
		assertThat(jdbc.queryForMap("SELECT * FROM users WHERE id = ?", s.userId)).isEqualTo(snapshot)
		assertThat(Files.exists(fileOf(key))).isFalse()
		assertThat(userProfileService.cleanupWithdrawnUsers().checked).isZero()
	}

	@Test
	@DisplayName("파일이 이미 없어도 정상 처리되고 key는 비워진다")
	fun fileAlreadyMissing() {
		val (s, key) = userWithPhoto("pgone@example.com", "사진파일없음")
		Files.delete(fileOf(key))
		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		assertThat(imageKey(s.userId)).isNull()
	}

	@Test
	@DisplayName("안전장치: 탈퇴하지 않은 사용자(없는 사용자 포함)의 정리 요청은 건너뛰고 아무것도 지우지 않는다. 재정리도 활성 사용자를 대상으로 삼지 않는다")
	fun activeUserIsNeverCleaned() {
		val (s, key) = userWithPhoto("pactive@example.com", "사진활동중")

		assertThat(userProfileService.cleanupWithdrawn(s.userId)).isFalse()
		assertThat(userProfileService.cleanupWithdrawn(987654321L)).isFalse()
		assertThat(userProfileService.cleanupWithdrawnUsers()).isEqualTo(CleanupSummary(checked = 0, cleaned = 0, incomplete = 0))

		val row = profileRow(s.userId)
		assertThat(row["status"]).isEqualTo("ACTIVE")
		assertThat(row["profile_color"]).isEqualTo("#DCEAFF")
		assertThat(row["profile_image_key"]).isEqualTo(key)
		assertThat(Files.exists(fileOf(key))).isTrue()
		getAuth("/users/me", s.bearer).andExpect(jsonPath("$.data.profileImageUrl").value("/files/$key"))
	}

	// ---- 탈퇴와 올리기가 겹칠 때

	@Test
	@DisplayName("올리는 중에 탈퇴하면 USER404(404)이고 새 파일이 남지 않는다: 탈퇴가 커밋되기 전에 온 올리기는 사용자 행 잠금을 기다렸다가 탈퇴한 것을 본다")
	fun uploadDuringWithdrawalIsUser404() {
		val (s, oldKey) = userWithPhoto("prace1@example.com", "사진탈퇴경합")
		val r = contention.run(
			// 탈퇴의 DB 트랜잭션이 사용자 행을 고치고 아직 커밋하지 않았다. 토큰 검사는 커밋 전이라 통과한다
			holder = { userWithdrawalService.withdraw(s.userId) },
			contender = {
				val res = upload(s.bearer).andReturn().response
				res.status to json.readTree(res.contentAsString).get("code").asString()
			},
		)
		assertThat(r.contenderWaited).describedAs("올리기가 사용자 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender).isEqualTo(404 to "USER404")

		// 올리기가 먼저 저장한 새 파일은 지워졌고, 탈퇴 전 사진만 남아 있다(탈퇴 이벤트의 정리가 아직 돌지 않은 상태)
		assertThat(profileRow(s.userId)["status"]).isEqualTo("WITHDRAWN")
		assertThat(imageKey(s.userId)).isEqualTo(oldKey)
		assertThat(newFiles()).containsExactly(fileName(oldKey))

		// 탈퇴 이벤트의 정리가 탈퇴 전 사진을 지운다
		assertThat(userProfileService.cleanupWithdrawn(s.userId)).isTrue()
		assertThat(imageKey(s.userId)).isNull()
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("탈퇴 직전에 끝난 올리기의 사진도 지워진다: 올리기가 커밋되기 전에 온 탈퇴는 행 잠금을 기다렸다가 진행하고, 정리는 그 올리기가 넣은 사진을 읽어 지운다")
	fun withdrawalAfterInFlightUploadCleansItsPhoto() {
		val (s, _) = userWithPhoto("prace2@example.com", "사진탈퇴직전")
		// 올리기가 행을 잠그고 사진을 second로 바꾼 뒤 아직 커밋하지 않았다(서비스의 key 변경 루틴과 같은 일을 직접 한다)
		val second = storage.upload(BytesMultipartFile(ImageTestSupport.jpeg(), "photo.jpg", "image/jpeg"), "profiles")
		val r = contention.run(
			holder = {
				val old = users.findByIdForUpdate(s.userId)!!.profileImageKey!!
				users.updateProfileImageKey(s.userId, second)
				storage.delete(old)
			},
			contender = { deleteAuth("/users/me", s.bearer).andReturn().response.status },
		)
		assertThat(r.contenderWaited).describedAs("탈퇴가 사용자 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender).isEqualTo(200)

		// 탈퇴는 읽어 둔(옛 key의) 엔티티로 행을 다시 썼지만 key 컬럼은 쓰지 않으므로, 정리가 최신 key(second)를 읽어 지웠다
		val row = profileRow(s.userId)
		assertThat(row["status"]).isEqualTo("WITHDRAWN")
		assertThat(row["profile_color"]).isNull()
		assertThat(row["profile_image_key"]).isNull()
		assertThat(Files.exists(fileOf(second))).isFalse()
		assertThat(newFiles()).isEmpty()
	}

	// ---- 저장소 장애(올리기, 지우기)

	@Test
	@DisplayName("바꾸다가 옛 파일 삭제가 실패하면 500(COMMON500)이고 아무것도 바뀌지 않는다: key는 옛 사진 그대로, 새 파일은 지워지고, 복구되면 다시 바꿀 수 있다")
	fun replaceFailureRollsBack() {
		val (s, oldKey) = userWithPhoto("pfail1@example.com", "사진교체실패")
		// 옛 파일 삭제만 실패한다(새 파일을 치우는 삭제는 된다)
		Mockito.doThrow(storageError(oldKey)).`when`(storage).delete(oldKey)

		upload(s.bearer).andExpect(status().isInternalServerError).andExpect(jsonPath("$.code").value("COMMON500"))

		assertThat(imageKey(s.userId)).isEqualTo(oldKey)
		assertThat(newFiles()).containsExactly(fileName(oldKey))
		getAuth("/users/me", s.bearer).andExpect(jsonPath("$.data.profileImageUrl").value("/files/$oldKey"))
		assertKeyNotLogged(oldKey)

		Mockito.reset(storage)
		upload(s.bearer).andExpect(status().isCreated)
		val newKey = imageKey(s.userId)!!
		assertThat(newKey).isNotEqualTo(oldKey)
		assertThat(newFiles()).containsExactly(fileName(newKey))
	}

	@Test
	@DisplayName("지우다가 파일 삭제가 실패하면 500(COMMON500)이고 사진이 그대로 남는다(key와 파일). 복구되면 다시 지울 수 있다")
	fun deleteFailureKeepsPhoto() {
		val (s, key) = userWithPhoto("pfail2@example.com", "사진삭제장애")
		Mockito.doThrow(storageError(key)).`when`(storage).delete(Mockito.anyString())

		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isInternalServerError).andExpect(jsonPath("$.code").value("COMMON500"))

		assertThat(imageKey(s.userId)).isEqualTo(key)
		assertThat(Files.exists(fileOf(key))).isTrue()
		getAuth("/users/me", s.bearer).andExpect(jsonPath("$.data.profileImageUrl").value("/files/$key"))
		assertKeyNotLogged(key)

		Mockito.reset(storage)
		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isOk)
		assertThat(imageKey(s.userId)).isNull()
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("새 파일 저장이 실패하면 500(COMMON500)이고 기존 사진은 그대로다")
	fun storeFailureKeepsExistingPhoto() {
		val (s, key) = userWithPhoto("pfail3@example.com", "사진저장장애")
		Mockito.doThrow(storageError("profiles/new-file.jpg")).`when`(storage).upload(anyFile(), Mockito.anyString())

		upload(s.bearer).andExpect(status().isInternalServerError).andExpect(jsonPath("$.code").value("COMMON500"))

		assertThat(imageKey(s.userId)).isEqualTo(key)
		assertThat(newFiles()).containsExactly(fileName(key))
		assertThat(visibleLogs()).doesNotContain("new-file")
	}

	@Test
	@DisplayName("옛 파일은 key를 바꾼 뒤에 지운다: 바꾸다가 key 변경(DB)이 실패하면 500(COMMON500)이고 옛 사진이 key와 파일 모두 그대로다(파일을 먼저 지웠다면 key가 없는 파일을 가리킨다)")
	fun keyUpdateFailureKeepsOldFile() {
		val (s, oldKey) = userWithPhoto("pfail4@example.com", "사진키실패")
		// key를 바꾸는 UPDATE가 실패하게 한다: 저장소가 다른 사용자에게 이미 붙어 있는 key를 돌려줘서 유니크 제약에 걸린다
		val other = registerEmailUser("pfail4b@example.com", "사진키주인")
		jdbc.update("UPDATE users SET profile_image_key = ? WHERE id = ?", TAKEN_KEY, other.userId)
		Mockito.doReturn(TAKEN_KEY).`when`(storage).upload(anyFile(), Mockito.anyString())

		upload(s.bearer).andExpect(status().isInternalServerError).andExpect(jsonPath("$.code").value("COMMON500"))

		assertThat(imageKey(s.userId)).isEqualTo(oldKey)
		assertThat(Files.exists(fileOf(oldKey))).describedAs("key 변경이 되돌려졌으니 옛 파일도 남아 있어야 한다").isTrue()
		assertThat(newFiles()).containsExactly(fileName(oldKey))
		assertThat(imageKey(other.userId)).isEqualTo(TAKEN_KEY)
		mvc.perform(get("/files/$oldKey").header("Authorization", s.bearer)).andExpect(status().isOk)
	}

	@Test
	@DisplayName("올리기가 실패한 뒤 새 파일을 치우는 삭제까지 실패해도 원래 오류(USER404)가 그대로 나온다. 남은 파일은 로그로 알리되 사용자 id와 예외 종류만 남기고 파일 key는 남기지 않는다")
	fun compensationFailureKeepsOriginalError() {
		val s = registerEmailUser("pfail5@example.com", "사진보상실패")
		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		appender.list.clear()
		failEveryDelete()

		// 탈퇴한 사용자의 올리기는 USER404다(HTTP로는 토큰 단계에서 AUTH401이 먼저라 서비스를 직접 부른다)
		val e = assertThrows<BusinessException> {
			userProfileService.uploadImage(s.userId, MockMultipartFile("photo", "me.jpg", "image/jpeg", ImageTestSupport.jpeg()))
		}
		assertThat(e.errorCode.code).isEqualTo("USER404")

		// 새 파일은 지우지 못해 남았고(이 테스트가 끝날 때 지운다) key는 붙지 않았다
		val orphan = newFiles().single()
		assertThat(imageKey(s.userId)).isNull()
		assertThat(visibleLogs()).contains("userId=${s.userId}").contains("UncheckedIOException")
		assertKeyNotLogged("profiles/$orphan")
	}

	private companion object {
		/** 다른 사용자에게 이미 붙어 있는 key 흉내(파일은 없다). */
		const val TAKEN_KEY = "profiles/00000000-0000-4000-8000-000000000000.jpg"
	}
}
