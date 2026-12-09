package com.bbolbbol.server.domain.user

import com.bbolbbol.server.domain.user.repository.UserRepository
import com.bbolbbol.server.domain.user.service.UserProfileService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.infra.storage.BytesMultipartFile
import com.bbolbbol.server.global.infra.storage.FileStorage
import com.bbolbbol.server.global.infra.storage.PhotoSanitizer
import com.bbolbbol.server.support.AuthFlowTest
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.RowLockContention
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.mock.web.MockPart
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/**
 * POST·DELETE /users/me/profile-image와 GET /users/me의 profileImageUrl을 실제 가입 흐름으로 확인한다(H2).
 * 동시성 테스트가 있어 테스트 트랜잭션을 쓰지 않는다. 저장 파일은 build/test-uploads/profiles(application-test.yml)에 생기고,
 * 테스트가 만든 파일은 끝날 때 지운다. 탈퇴 정리와 저장소 장애는 [ProfileImageCleanupTest]가 본다.
 */
class ProfileImageApiTest : AuthFlowTest() {

	@Autowired lateinit var userProfileService: UserProfileService
	@Autowired lateinit var storage: FileStorage
	@Autowired lateinit var tx: TransactionTemplate

	// UserRepository가 internal이라 공개 프로퍼티로 둘 수 없다
	@Autowired private lateinit var users: UserRepository

	private val storageDir: Path = Path.of("build/test-uploads/profiles").toAbsolutePath()
	private lateinit var contention: RowLockContention

	/** 테스트를 시작할 때 이미 있던 파일(다른 테스트나 지난 실행이 남긴 것). 새로 생긴 파일만 보려고 뺀다. */
	private lateinit var leftovers: Set<String>

	@BeforeEach
	fun setUp() {
		contention = RowLockContention(jdbc, tx)
		leftovers = storedFiles()
	}

	@AfterEach
	fun deleteNewFiles() {
		for (name in newFiles()) Files.deleteIfExists(storageDir.resolve(name))
	}

	// ---- 도우미

	private fun upload(
		bearer: String?,
		bytes: ByteArray? = ImageTestSupport.jpeg(),
		type: String = "image/jpeg",
		name: String = "me.jpg",
		part: String = "photo",
	): ResultActions {
		val req = multipart("/users/me/profile-image")
		if (bytes != null) req.file(MockMultipartFile(part, name, type, bytes))
		if (bearer != null) req.header("Authorization", bearer)
		return mvc.perform(req)
	}

	/** 올리고 응답의 profileImageUrl을 돌려준다. */
	private fun uploadOk(s: Session, bytes: ByteArray = ImageTestSupport.jpeg(), type: String = "image/jpeg"): String =
		tree(upload(s.bearer, bytes, type).andExpect(status().isCreated)).at("/data/profileImageUrl").asString()

	private fun imageKey(userId: Long): String? =
		jdbc.queryForMap("SELECT profile_image_key FROM users WHERE id = ?", userId)["profile_image_key"] as String?

	private fun storedFiles(): Set<String> =
		if (Files.isDirectory(storageDir)) Files.list(storageDir).use { s -> s.map { it.fileName.toString() }.toList().toSet() } else emptySet()

	private fun newFiles(): Set<String> = storedFiles() - leftovers

	private fun fileOf(key: String): Path = storageDir.resolve(key.substringAfter('/'))

	private fun fileName(key: String): String = key.substringAfter('/')

	/** GET /users/me의 profileImageUrl(없으면 null). */
	private fun meImageUrl(s: Session): String? {
		val node = tree(getAuth("/users/me", s.bearer).andExpect(status().isOk)).at("/data/profileImageUrl")
		return if (node.isNull) null else node.asString()
	}

	/** 서비스를 거치지 않고 저장소에 사진 파일 하나를 만든다(다른 요청이 올린 사진을 흉내 낼 때 쓴다). */
	private fun storeFile(): String = storage.upload(BytesMultipartFile(ImageTestSupport.jpeg(), "photo.jpg", "image/jpeg"), "profiles")

	// ---- 올리기

	@Test
	@DisplayName("올리기: 201, 응답 키는 profileImageUrl 하나, 주소는 /files/profiles/{난수 UUID}.jpg이고 DB key와 GET /users/me에 반영된다")
	fun uploadSuccess() {
		val s = registerEmailUser("image1@example.com", "사진올림")
		assertThat(meImageUrl(s)).isNull()

		val res = upload(s.bearer)
			.andExpect(status().isCreated)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON201"))
			.andExpect(jsonPath("$.message").value("프로필 사진이 등록되었습니다."))
		val data = tree(res).get("data")
		assertThat(keysOf(data)).containsExactly("profileImageUrl")
		val url = data.get("profileImageUrl").asString()
		assertThat(url).matches("^/files/profiles/[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\\.jpg$")

		val key = imageKey(s.userId)
		assertThat(key).isNotNull()
		assertThat(url).isEqualTo("/files/$key")
		assertThat(meImageUrl(s)).isEqualTo(url)
		assertThat(Files.exists(fileOf(key!!))).isTrue()
		assertThat(newFiles()).containsExactly(fileName(key))
	}

	@Test
	@DisplayName("저장된 파일에는 EXIF(GPS, 설명 문자열)가 없고 2000x1000은 512x256으로 줄어든다. EXIF 회전 6이 있으면 256x512(세로)로 저장된다")
	fun storedFileIsSanitizedAndDownscaled() {
		val s = registerEmailUser("image2@example.com", "사진정제")
		val input = ImageTestSupport.jpegWithExif(2000, 1000, orientation = 1)
		assertThat(ImageTestSupport.contains(input, ImageTestSupport.SECRET)).isTrue()

		uploadOk(s, input)
		val bytes = Files.readAllBytes(fileOf(imageKey(s.userId)!!))
		assertThat(ImageTestSupport.hasApp1(bytes)).isFalse()
		assertThat(ImageTestSupport.contains(bytes, ImageTestSupport.SECRET)).isFalse()
		assertThat(ImageTestSupport.contains(bytes, "Exif")).isFalse()
		val img = ImageIO.read(bytes.inputStream())
		assertThat(img.width).isEqualTo(512)
		assertThat(img.height).isEqualTo(256)

		// 회전 6(시계방향 90도): 세로 사진이 된다
		uploadOk(s, ImageTestSupport.jpegWithExif(2000, 1000, orientation = 6))
		val rotated = ImageIO.read(Files.readAllBytes(fileOf(imageKey(s.userId)!!)).inputStream())
		assertThat(rotated.width).isEqualTo(256)
		assertThat(rotated.height).isEqualTo(512)
	}

	@Test
	@DisplayName("PNG도 받고 JPEG로 저장한다. 512px보다 작은 사진은 키우지 않는다. 클라이언트 파일 이름은 저장 경로에 영향을 주지 않는다")
	fun pngBecomesJpegAndSmallIsKept() {
		val s = registerEmailUser("image3@example.com", "사진피엔지")
		upload(s.bearer, ImageTestSupport.png(300, 200), "image/png", name = "../../evil.php").andExpect(status().isCreated)
		val key = imageKey(s.userId)!!
		assertThat(key).matches("^profiles/[0-9a-f-]{36}\\.jpg$")
		val bytes = Files.readAllBytes(fileOf(key))
		assertThat(bytes[0]).isEqualTo(0xFF.toByte())
		assertThat(bytes[1]).isEqualTo(0xD8.toByte())
		val img = ImageIO.read(bytes.inputStream())
		assertThat(img.width).isEqualTo(300)
		assertThat(img.height).isEqualTo(200)
	}

	@Test
	@DisplayName("바꾸기: 다시 올리면 주소가 바뀌고 옛 파일은 지워진다. 옛 주소는 404다")
	fun replaceChangesUrlAndDeletesOldFile() {
		val s = registerEmailUser("image4@example.com", "사진바꿈")
		val firstUrl = uploadOk(s)
		val firstKey = imageKey(s.userId)!!

		val secondUrl = uploadOk(s, ImageTestSupport.png(), "image/png")
		val secondKey = imageKey(s.userId)!!
		assertThat(secondUrl).isNotEqualTo(firstUrl)
		assertThat(secondUrl).isEqualTo("/files/$secondKey")
		assertThat(Files.exists(fileOf(firstKey))).isFalse()
		assertThat(Files.exists(fileOf(secondKey))).isTrue()
		assertThat(newFiles()).containsExactly(fileName(secondKey))
		assertThat(meImageUrl(s)).isEqualTo(secondUrl)
		mvc.perform(get(firstUrl).header("Authorization", s.bearer)).andExpect(status().isNotFound)
		mvc.perform(get(secondUrl).header("Authorization", s.bearer)).andExpect(status().isOk)
	}

	@Test
	@DisplayName("내려받기: 로그인하면 저장된 이미지(image/jpeg)를 받고, 로그인하지 않으면 AUTH401이다")
	fun download() {
		val s = registerEmailUser("image5@example.com", "사진받기")
		val other = registerEmailUser("image5b@example.com", "사진구경")
		val url = uploadOk(s)
		val expected = Files.readAllBytes(fileOf(imageKey(s.userId)!!))

		val res = mvc.perform(get(url).header("Authorization", s.bearer))
			.andExpect(status().isOk)
			.andExpect(content().contentType(MediaType.IMAGE_JPEG))
			.andReturn().response
		assertThat(res.contentAsByteArray).isEqualTo(expected)
		assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff")

		mvc.perform(get(url)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		// 인증 사진과 같은 규칙: 로그인한 사용자가 주소(난수 key)를 알면 받을 수 있다
		mvc.perform(get(url).header("Authorization", other.bearer)).andExpect(status().isOk)
		mvc.perform(get("/files/profiles/00000000-0000-4000-8000-000000000000.jpg").header("Authorization", s.bearer))
			.andExpect(status().isNotFound)
	}

	// ---- 지우기

	@Test
	@DisplayName("지우기: 200, data null, 파일과 key가 지워지고 profileImageUrl은 null. 사진이 없어도 200이고 프로필 색은 그대로다")
	fun deleteImage() {
		val s = registerEmailUser("image6@example.com", "사진지움")
		patchJson("/users/me/profile", mapOf("profileColor" to "#DCEAFF"), s.bearer).andExpect(status().isOk)
		// 사진이 없을 때 지워도 200
		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.code").value("COMMON200"))

		val url = uploadOk(s)
		val key = imageKey(s.userId)!!
		deleteAuth("/users/me/profile-image", s.bearer)
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.success").value(true))
			.andExpect(jsonPath("$.code").value("COMMON200"))
			.andExpect(jsonPath("$.message").value("프로필 사진이 삭제되었습니다."))
			.andExpect(jsonPath("$.data").value(nullValue()))
		assertThat(imageKey(s.userId)).isNull()
		assertThat(Files.exists(fileOf(key))).isFalse()
		assertThat(newFiles()).isEmpty()
		assertThat(meImageUrl(s)).isNull()
		mvc.perform(get(url).header("Authorization", s.bearer)).andExpect(status().isNotFound)

		// 한 번 더 지워도 200이고, 다시 올릴 수 있다
		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isOk)
		getAuth("/users/me", s.bearer).andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))
		assertThat(uploadOk(s)).isNotEqualTo(url)
	}

	@Test
	@DisplayName("key는 있는데 파일이 없어도(파일을 지운 뒤 커밋이 실패한 경우) 올리기는 201이고 파일이 하나만 남으며, 지우기는 200이고 key가 비워진다")
	fun missingFileIsRepairedByUploadAndDelete() {
		val s = registerEmailUser("image19@example.com", "사진복구")
		val lostUrl = uploadOk(s)
		Files.delete(fileOf(imageKey(s.userId)!!))
		mvc.perform(get(lostUrl).header("Authorization", s.bearer)).andExpect(status().isNotFound)

		// 올리기: 없는 옛 파일을 지우는 것은 성공으로 보고 새 사진으로 바꾼다
		val url = uploadOk(s)
		val key = imageKey(s.userId)!!
		assertThat(url).isNotEqualTo(lostUrl)
		assertThat(newFiles()).containsExactly(fileName(key))
		mvc.perform(get(url).header("Authorization", s.bearer)).andExpect(status().isOk)

		// 지우기도 같다
		Files.delete(fileOf(key))
		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isOk).andExpect(jsonPath("$.code").value("COMMON200"))
		assertThat(imageKey(s.userId)).isNull()
		assertThat(meImageUrl(s)).isNull()
		assertThat(newFiles()).isEmpty()
	}

	// ---- 에러

	@Test
	@DisplayName("FILE4001·FILE413·COMMON415: 파트 누락, 다른 파트 이름, 이미지가 아님, heic, gif, 빈 파일, 10MB 초과, multipart 아님 - 기존 사진은 그대로다")
	fun invalidUploadsKeepExistingPhoto() {
		val s = registerEmailUser("image7@example.com", "사진오류")
		val url = uploadOk(s)
		val key = imageKey(s.userId)!!

		fun unchanged(what: String) {
			assertThat(imageKey(s.userId)).describedAs(what).isEqualTo(key)
			assertThat(newFiles()).describedAs(what).containsExactly(fileName(key))
		}
		fun expect4001(r: ResultActions, what: String) {
			r.andExpect(status().isBadRequest).andExpect(jsonPath("$.success").value(false)).andExpect(jsonPath("$.code").value("FILE4001"))
			unchanged(what)
		}

		expect4001(upload(s.bearer, bytes = null), "파트 누락")
		expect4001(upload(s.bearer, part = "file"), "다른 파트 이름") // 파트 이름은 photo다
		expect4001(upload(s.bearer, "plain text".toByteArray()), "이미지가 아닌 내용")
		expect4001(upload(s.bearer, ImageTestSupport.jpeg(), "text/plain", "a.txt"), "이미지가 아닌 타입")
		expect4001(upload(s.bearer, ImageTestSupport.jpeg(), "image/heic", "a.heic"), "heic")
		expect4001(upload(s.bearer, ImageTestSupport.encode(ImageTestSupport.image(8, 8), "gif"), "image/gif", "a.gif"), "gif")
		expect4001(upload(s.bearer, ByteArray(0)), "빈 파일")
		// 파일 이름(filename)이 없는 파트는 파일이 아니라 폼 필드로 온다. 내용이 사진이어도 photo 파일이 없는 것이다
		expect4001(
			mvc.perform(
				multipart("/users/me/profile-image")
					.part(MockPart("photo", null, ImageTestSupport.jpeg(), MediaType.IMAGE_JPEG))
					.header("Authorization", s.bearer),
			),
			"파일 이름 없는 파트(폼 필드)",
		)

		upload(s.bearer, ByteArray(10 * 1024 * 1024 + 1)).andExpect(status().isContentTooLarge).andExpect(jsonPath("$.code").value("FILE413"))
		unchanged("10MB 초과")

		mvc.perform(post("/users/me/profile-image").header("Authorization", s.bearer).contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnsupportedMediaType).andExpect(jsonPath("$.code").value("COMMON415"))
		unchanged("multipart 아님")

		assertThat(meImageUrl(s)).isEqualTo(url)
		mvc.perform(get(url).header("Authorization", s.bearer)).andExpect(status().isOk)
	}

	@Test
	@DisplayName("FILE4001: 한 변이 16,384px을 넘는 사진은 가로든 세로든 화소 수가 적어도 거절하고 기존 사진은 그대로다. 한도와 같은 변은 받는다")
	fun tooLongSideKeepsExistingPhoto() {
		val s = registerEmailUser("image17@example.com", "사진긴변")
		val url = uploadOk(s)
		val key = imageKey(s.userId)!!

		for ((width, height) in listOf(16_385 to 1, 1 to 16_385)) {
			upload(s.bearer, ImageTestSupport.png(width, height), "image/png", "long.png")
				.andExpect(status().isBadRequest)
				.andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.code").value("FILE4001"))
			assertThat(imageKey(s.userId)).describedAs("${width}x$height").isEqualTo(key)
			assertThat(newFiles()).describedAs("${width}x$height").containsExactly(fileName(key))
		}
		assertThat(meImageUrl(s)).isEqualTo(url)

		upload(s.bearer, ImageTestSupport.png(16_384, 1), "image/png", "edge.png").andExpect(status().isCreated)
		assertThat(imageKey(s.userId)).isNotEqualTo(key)
	}

	@Test
	@DisplayName("FILE503: 사진 처리 요청이 몰리면(디코딩 한도가 모두 찼으면) 503이고 기존 사진은 그대로다. 한도가 풀리면 다시 올릴 수 있다")
	fun busyIsFile503() {
		val s = registerEmailUser("image8@example.com", "사진혼잡")
		uploadOk(s)
		val key = imageKey(s.userId)!!

		val permits = PhotoSanitizer.MAX_CONCURRENT_DECODES
		assertThat(PhotoSanitizer.decodePermits.tryAcquire(permits)).isTrue()
		val old = PhotoSanitizer.acquireTimeoutMillis
		PhotoSanitizer.acquireTimeoutMillis = 20
		try {
			upload(s.bearer)
				.andExpect(status().isServiceUnavailable)
				.andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.code").value("FILE503"))
				.andExpect(jsonPath("$.message").value("사진 처리 요청이 많습니다. 잠시 후 다시 시도해주세요."))
			assertThat(imageKey(s.userId)).isEqualTo(key)
			assertThat(newFiles()).containsExactly(fileName(key))
		} finally {
			PhotoSanitizer.acquireTimeoutMillis = old
			PhotoSanitizer.decodePermits.release(permits)
		}
		upload(s.bearer).andExpect(status().isCreated)
		assertThat(imageKey(s.userId)).isNotEqualTo(key)
	}

	@Test
	@DisplayName("FILE413: 10MB를 넘는 파일은 크기만 보고 거절한다(내용을 메모리로 읽지 않는다)")
	fun tooLargeIsRejectedBeforeReadingContent() {
		val s = registerEmailUser("image20@example.com", "사진큰파일")
		// 크기만 알려 주고, 내용을 읽으려 하면 실패하는 파일
		val tooLarge = object : MultipartFile by MockMultipartFile("photo", "big.jpg", "image/jpeg", ByteArray(0)) {
			override fun isEmpty(): Boolean = false
			override fun getSize(): Long = PhotoSanitizer.MAX_BYTES + 1
			override fun getBytes(): ByteArray = throw AssertionError("크기 한도를 넘는 파일의 내용을 읽었다")
			override fun getInputStream(): InputStream = throw AssertionError("크기 한도를 넘는 파일의 내용을 읽었다")
		}

		val e = assertThrows<BusinessException> { userProfileService.uploadImage(s.userId, tooLarge) }
		assertThat(e.errorCode.code).isEqualTo("FILE413")
		assertThat(e.errorCode.status.value()).isEqualTo(413)
		assertThat(imageKey(s.userId)).isNull()
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("AUTH401: 토큰 없음, 잘못된 토큰, 탈퇴한 사용자의 토큰으로는 올리거나 지울 수 없고 파일도 생기지 않는다")
	fun authRequired() {
		val s = registerEmailUser("image9@example.com", "사진인증")
		upload(null).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		upload("Bearer bad.token.value").andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		deleteAuth("/users/me/profile-image").andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))

		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		upload(s.bearer).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH401"))
		assertThat(imageKey(s.userId)).isNull()
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("USER404: 탈퇴했거나 없는 사용자의 사진 올리기와 지우기(서비스 직접 호출. HTTP로는 토큰 단계에서 AUTH401이 먼저다). 올리기가 먼저 저장한 새 파일은 남지 않는다")
	fun withdrawnOrMissingUser() {
		val s = registerEmailUser("image18@example.com", "사진탈퇴")
		uploadOk(s)
		deleteAuth("/users/me", s.bearer).andExpect(status().isOk)
		// 탈퇴하면서 사진이 지워졌고, 탈퇴한 뒤에는 다시 올릴 수 없다
		assertThat(imageKey(s.userId)).isNull()
		assertThat(newFiles()).isEmpty()
		val photo = MockMultipartFile("photo", "me.jpg", "image/jpeg", ImageTestSupport.jpeg())

		for ((who, userId) in listOf("탈퇴한 사용자" to s.userId, "없는 사용자" to 987654321L)) {
			val uploadError = assertThrows<BusinessException>("올리기: $who") { userProfileService.uploadImage(userId, photo) }
			assertThat(uploadError.errorCode.code).describedAs("올리기: $who").isEqualTo("USER404")
			assertThat(uploadError.errorCode.status.value()).isEqualTo(404)
			assertThat(newFiles()).describedAs("올리기: $who").isEmpty()

			val deleteError = assertThrows<BusinessException>("지우기: $who") { userProfileService.deleteImage(userId) }
			assertThat(deleteError.errorCode.code).describedAs("지우기: $who").isEqualTo("USER404")
			assertThat(deleteError.errorCode.status.value()).isEqualTo(404)
		}
		assertThat(imageKey(s.userId)).isNull()
	}

	// ---- 다른 값과 다른 사용자

	@Test
	@DisplayName("닉네임 변경, 온보딩 저장, 색 변경 뒤에도 사진 key가 남는다(사용자 행을 다시 쓰는 저장이 key를 건드리지 않는다)")
	fun keySurvivesOtherProfileChanges() {
		val s = registerEmailUser("image10@example.com", "사진유지")
		val url = uploadOk(s)
		val key = imageKey(s.userId)!!

		patchJson("/users/me", mapOf("nickname" to "사진유지둘"), s.bearer).andExpect(status().isOk)
		assertThat(imageKey(s.userId)).isEqualTo(key)
		patchJson("/users/me/onboarding", mapOf("ageGroup" to "TWENTIES", "gender" to "FEMALE", "interests" to listOf("CAFE")), s.bearer)
			.andExpect(status().isOk)
		assertThat(imageKey(s.userId)).isEqualTo(key)
		patchJson("/users/me/profile", mapOf("profileColor" to "#DCEAFF"), s.bearer).andExpect(status().isOk)
		assertThat(imageKey(s.userId)).isEqualTo(key)

		getAuth("/users/me", s.bearer)
			.andExpect(jsonPath("$.data.nickname").value("사진유지둘"))
			.andExpect(jsonPath("$.data.onboardingCompleted").value(true))
			.andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))
			.andExpect(jsonPath("$.data.profileImageUrl").value(url))
		assertThat(Files.exists(fileOf(key))).isTrue()
		// 사진을 바꾸거나 지워도 색은 그대로다
		uploadOk(s)
		deleteAuth("/users/me/profile-image", s.bearer).andExpect(status().isOk)
		getAuth("/users/me", s.bearer).andExpect(jsonPath("$.data.profileColor").value("#DCEAFF"))
	}

	@Test
	@DisplayName("올리기와 지우기는 그 사용자의 사진만 바꾼다: 다른 사용자의 key와 파일은 그대로다")
	fun otherUsersPhotoIsUntouched() {
		val a = registerEmailUser("image11a@example.com", "사진주인")
		val b = registerEmailUser("image11b@example.com", "사진이웃")
		val bUrl = uploadOk(b)
		val bKey = imageKey(b.userId)!!

		uploadOk(a)
		uploadOk(a)
		deleteAuth("/users/me/profile-image", a.bearer).andExpect(status().isOk)

		assertThat(imageKey(a.userId)).isNull()
		assertThat(imageKey(b.userId)).isEqualTo(bKey)
		assertThat(Files.exists(fileOf(bKey))).isTrue()
		assertThat(newFiles()).containsExactly(fileName(bKey))
		assertThat(meImageUrl(b)).isEqualTo(bUrl)
	}

	// ---- 동시성

	@Test
	@DisplayName("같은 사용자가 동시에 4개씩 올려도 모두 201이고, 새 파일은 1개만 남으며 DB key와 같다(중간 파일과 앞 사진은 지워진다)")
	fun concurrentUploadsLeaveOneFile() {
		val s = registerEmailUser("image12@example.com", "사진경쟁")
		uploadOk(s) // 바꾸는 경쟁이 되게 사진이 있는 상태에서 시작한다
		// 이 테스트는 디코딩 한도가 아니라 key 변경을 본다: 4개가 한꺼번에 디코딩해도 permit(3개)을 넉넉히 기다리게 한다
		val oldTimeout = PhotoSanitizer.acquireTimeoutMillis
		PhotoSanitizer.acquireTimeoutMillis = 30_000
		try {
			repeat(5) { round ->
				val threads = 4
				val pool = Executors.newFixedThreadPool(threads)
				val ready = CountDownLatch(threads)
				val go = CountDownLatch(1)
				try {
					val futures = (1..threads).map {
						pool.submit<Int> {
							ready.countDown()
							go.await()
							upload(s.bearer).andReturn().response.status
						}
					}
					assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
					go.countDown()
					val statuses = futures.map { it.get(60, TimeUnit.SECONDS) }
					assertThat(statuses).describedAs("round $round").containsOnly(201)
				} finally {
					pool.shutdownNow()
				}
				val key = imageKey(s.userId)
				assertThat(key).describedAs("round $round").isNotNull()
				assertThat(newFiles()).describedAs("round $round: 남은 파일은 DB key의 파일 하나").containsExactly(fileName(key!!))
			}
		} finally {
			PhotoSanitizer.acquireTimeoutMillis = oldTimeout
		}
		assertThat(meImageUrl(s)).isEqualTo("/files/${imageKey(s.userId)}")
	}

	@Test
	@DisplayName("올리기는 사용자 행을 잠근다: 다른 key 변경이 커밋되기 전에 온 올리기는 기다렸다가 그 변경이 넣은 사진을 옛 사진으로 읽고 지운다(잠금이 없으면 그 파일이 남는다)")
	fun uploadWaitsForRowLockAndReplacesCommittedPhoto() {
		val s = registerEmailUser("image13@example.com", "사진잠금")
		uploadOk(s)
		val first = imageKey(s.userId)!!
		// 앞선 요청이 행을 잠그고 사진을 second로 바꾼 뒤 아직 커밋하지 않았다(서비스의 key 변경 루틴과 같은 일을 직접 한다)
		val second = storeFile()
		val r = contention.run(
			holder = {
				val old = users.findByIdForUpdate(s.userId)!!.profileImageKey!!
				users.updateProfileImageKey(s.userId, second)
				storage.delete(old)
			},
			contender = { upload(s.bearer).andReturn().response.status },
		)
		assertThat(r.contenderWaited).describedAs("올리기가 사용자 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender).isEqualTo(201)

		val third = imageKey(s.userId)!!
		assertThat(third).isNotIn(first, second)
		assertThat(Files.exists(fileOf(second))).describedAs("기다린 올리기가 앞 요청이 커밋한 사진을 옛 사진으로 읽고 지웠다").isFalse()
		assertThat(newFiles()).containsExactly(fileName(third))
	}

	@Test
	@DisplayName("지우기도 사용자 행을 잠근다: 다른 key 변경이 커밋되기 전에 온 지우기는 기다렸다가 그 변경이 넣은 사진을 지운다")
	fun deleteWaitsForRowLockAndDeletesCommittedPhoto() {
		val s = registerEmailUser("image14@example.com", "사진잠금둘")
		uploadOk(s)
		val second = storeFile()
		val r = contention.run(
			holder = {
				val old = users.findByIdForUpdate(s.userId)!!.profileImageKey!!
				users.updateProfileImageKey(s.userId, second)
				storage.delete(old)
			},
			contender = { deleteAuth("/users/me/profile-image", s.bearer).andReturn().response.status },
		)
		assertThat(r.contenderWaited).describedAs("지우기가 사용자 행 잠금을 기다렸다").isTrue()
		assertThat(r.contender).isEqualTo(200)
		assertThat(imageKey(s.userId)).isNull()
		assertThat(Files.exists(fileOf(second))).isFalse()
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("닉네임 변경이나 온보딩 저장이 사진 바꾸기와 겹쳐도 새 사진이 남는다: key 변경이 커밋되기 전에 사용자 행을 읽은 요청이 그 뒤에 저장해도, key가 읽어 둔 옛 값(이미 지운 사진)으로 되돌아가지 않는다")
	fun overlappingUserSaveKeepsNewPhoto() {
		val s = registerEmailUser("image21@example.com", "사진겹침")
		uploadOk(s)
		val saves = listOf<Pair<String, () -> ResultActions>>(
			"닉네임 변경" to { patchJson("/users/me", mapOf("nickname" to "사진겹침둘"), s.bearer) },
			"온보딩 저장" to { patchJson("/users/me/onboarding", mapOf("ageGroup" to "TWENTIES", "gender" to "FEMALE"), s.bearer) },
		)
		for ((what, save) in saves) {
			// 앞선 요청이 행을 잠그고 사진을 next로 바꾼 뒤 아직 커밋하지 않았다. 겹친 요청은 옛 key가 든 행을 읽고, 저장할 때 행 잠금을 기다린다
			val next = storeFile()
			val r = contention.run(
				holder = {
					val old = users.findByIdForUpdate(s.userId)!!.profileImageKey!!
					users.updateProfileImageKey(s.userId, next)
					storage.delete(old)
				},
				contender = { save().andReturn().response.status },
			)
			assertThat(r.contenderWaited).describedAs("$what: 저장이 사용자 행 잠금을 기다렸다").isTrue()
			assertThat(r.contender).describedAs(what).isEqualTo(200)
			assertThat(imageKey(s.userId)).describedAs("$what 뒤의 key").isEqualTo(next)
			assertThat(newFiles()).describedAs(what).containsExactly(fileName(next))
		}
		getAuth("/users/me", s.bearer)
			.andExpect(jsonPath("$.data.nickname").value("사진겹침둘"))
			.andExpect(jsonPath("$.data.onboardingCompleted").value(true))
			.andExpect(jsonPath("$.data.profileImageUrl").value("/files/${imageKey(s.userId)}"))
	}

	@Test
	@DisplayName("key 변경은 자기 트랜잭션을 직접 연다: 바깥 트랜잭션(읽기 전용 포함) 안에서 부르면 바로 실패하고 아무것도 바뀌지 않는다")
	fun keyChangeRejectsOuterTransaction() {
		val s = registerEmailUser("image15@example.com", "사진바깥")
		uploadOk(s)
		val key = imageKey(s.userId)!!
		val photo = MockMultipartFile("photo", "me.jpg", "image/jpeg", ImageTestSupport.jpeg())
		val readOnly = TransactionTemplate(tx.transactionManager!!).apply { isReadOnly = true }

		assertThrows<IllegalStateException> { tx.execute { userProfileService.deleteImage(s.userId) } }
		assertThrows<IllegalStateException> { readOnly.execute { userProfileService.deleteImage(s.userId) } }
		assertThrows<IllegalStateException> { tx.execute { userProfileService.uploadImage(s.userId, photo) } }
		assertThrows<IllegalStateException> { tx.execute { userProfileService.cleanupWithdrawn(s.userId) } }

		assertThat(imageKey(s.userId)).isEqualTo(key)
		// 올리기가 먼저 저장한 새 파일도 지워졌다
		assertThat(newFiles()).containsExactly(fileName(key))
	}

	@Test
	@DisplayName("사용자 행 잠금은 쓰기 트랜잭션에서만 건다: 읽기 전용 트랜잭션으로 설정된 경우 H2에서도 바로 실패한다(PostgreSQL은 읽기 전용 트랜잭션의 FOR UPDATE를 거절한다)")
	fun lockRequiresWriteTransaction() {
		val s = registerEmailUser("image16@example.com", "사진읽기전용")
		uploadOk(s)
		val key = imageKey(s.userId)!!
		// 서비스가 쓰는 트랜잭션 설정이 읽기 전용으로 바뀐 상황을 만든다
		val readOnly = TransactionTemplate(tx.transactionManager!!).apply { isReadOnly = true }
		val misconfigured = UserProfileService(users, storage, readOnly)

		assertThrows<IllegalStateException> { misconfigured.deleteImage(s.userId) }
		assertThrows<IllegalStateException> {
			misconfigured.uploadImage(s.userId, MockMultipartFile("photo", "me.jpg", "image/jpeg", ImageTestSupport.jpeg()))
		}

		assertThat(imageKey(s.userId)).isEqualTo(key)
		assertThat(newFiles()).containsExactly(fileName(key))
	}

	// ---- Swagger 문서

	@Test
	@DisplayName("Swagger 문서: 프로필 사진 올리기는 photo 파트 하나인 multipart로 문서화되고, photo 파트는 인증 사진 올리기와 같은 모양(파일, 필수)이다")
	fun swaggerMultipartShape() {
		val docs = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)
		val schemaPath = "requestBody.content['multipart/form-data'].schema"
		// 인증 사진 올리기에는 photo 파트 말고도 장소 임무 폼 필드 두 개(선택)가 있다. photo 파트의 모양과 필수 여부는 같다.
		val completion: Map<String, Any?> = JsonPath.read(docs, "$.paths['/completions/{completionId}/photo'].post.$schemaPath")
		assertThat(completion["required"]).isEqualTo(listOf("photo"))
		assertThat(JsonPath.read<Map<String, Any?>>(docs, "$.paths['/completions/{completionId}/photo'].post.$schemaPath.properties.photo"))
			.containsEntry("type", "string")
			.containsEntry("format", "binary")

		val schema: Map<String, Any?> = JsonPath.read(docs, "$.paths['/users/me/profile-image'].post.$schemaPath")
		assertThat((schema["properties"] as Map<*, *>).keys).containsExactly("photo")
		assertThat(schema["required"]).isEqualTo(listOf("photo"))
		assertThat(JsonPath.read<Map<String, Any?>>(docs, "$.paths['/users/me/profile-image'].post.requestBody.content['multipart/form-data'].schema.properties.photo"))
			.containsEntry("type", "string")
			.containsEntry("format", "binary")
		// 에러 코드: 400 FILE4001, 404 USER404, 413 FILE413, 503 FILE503과 자동으로 붙는 401
		assertThat(JsonPath.read<Map<String, Any?>>(docs, "$.paths['/users/me/profile-image'].post.responses").keys)
			.containsExactly("201", "400", "401", "404", "413", "503")
		assertThat(JsonPath.read<Map<String, Any?>>(docs, "$.paths['/users/me/profile-image'].delete.responses").keys)
			.containsExactly("200", "401", "404")
	}
}
