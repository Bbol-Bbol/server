package com.bbolbbol.server.domain.completion

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.infra.storage.PhotoSanitizer
import com.bbolbbol.server.global.security.jwt.JwtProvider
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import javax.imageio.ImageIO

/**
 * 인증 사진 업로드가 사진 정제기([PhotoSanitizer])에 넘기는 값 확인: 긴 변 1920px, 혼잡하면 COMPLETION503.
 * 정제기가 이 두 값을 인자로 받게 바뀌었으므로(여러 도메인이 같이 쓴다), 인증 사진의 동작이 그대로인지 API로 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PhotoUploadLimitsTest {

	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var jwt: JwtProvider
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var clock: MutableClock

	private lateinit var fx: DbFixture
	private val storageDir: Path = Path.of("build/test-uploads/completions").toAbsolutePath()

	private var userId = 0L
	private var completionId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		clock.setKst("2026-11-10T12:00:00")
		userId = fx.user("한도사진러")
		completionId = fx.completion(userId, fx.place("CAFE", "한도카페"), LocalDateTime.of(2026, 11, 10, 12, 0))
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun upload(bytes: ByteArray, type: String): ResultActions =
		mvc.perform(
			multipart("/completions/$completionId/photo")
				.file(MockMultipartFile("photo", "quest.jpg", type, bytes))
				.header("Authorization", "Bearer ${jwt.createAccessToken(userId)}"),
		)

	private fun photoKey(): String? =
		jdbc.queryForList("SELECT photo_key FROM completions WHERE id = ?", completionId).single()["photo_key"] as String?

	private fun bonusRows(): Int = jdbc.queryForObject(
		"SELECT COUNT(*) FROM point_histories WHERE completion_id = ? AND type = 'PHOTO_BONUS'", Int::class.java, completionId,
	)!!

	@Test
	@DisplayName("인증 사진은 긴 변이 1920px을 넘으면 비율을 지켜 줄여서 저장한다(3840x1000 -> 1920x500)")
	fun completionPhotoIsDownscaledTo1920() {
		upload(ImageTestSupport.png(3840, 1000), "image/png").andExpect(status().isCreated)
		val stored = ImageIO.read(Files.readAllBytes(storageDir.resolve(photoKey()!!.substringAfter('/'))).inputStream())
		assertThat(stored.width).isEqualTo(1920)
		assertThat(stored.height).isEqualTo(500)
	}

	@Test
	@DisplayName("긴 변이 1920px 이하인 인증 사진은 크기를 바꾸지 않는다")
	fun completionPhotoUnder1920IsKept() {
		upload(ImageTestSupport.jpeg(1600, 900), "image/jpeg").andExpect(status().isCreated)
		val stored = ImageIO.read(Files.readAllBytes(storageDir.resolve(photoKey()!!.substringAfter('/'))).inputStream())
		assertThat(stored.width).isEqualTo(1600)
		assertThat(stored.height).isEqualTo(900)
	}

	@Test
	@DisplayName("사진 처리 요청이 몰리면(디코딩 한도가 모두 찼으면) COMPLETION503(503)이고 사진과 보너스가 남지 않는다. 한도가 풀리면 다시 올릴 수 있다")
	fun busyIsCompletion503() {
		val permits = PhotoSanitizer.MAX_CONCURRENT_DECODES
		assertThat(PhotoSanitizer.decodePermits.tryAcquire(permits)).isTrue()
		val old = PhotoSanitizer.acquireTimeoutMillis
		PhotoSanitizer.acquireTimeoutMillis = 20
		try {
			upload(ImageTestSupport.jpeg(), "image/jpeg")
				.andExpect(status().isServiceUnavailable)
				.andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.code").value("COMPLETION503"))
			assertThat(photoKey()).isNull()
			assertThat(bonusRows()).isZero()
		} finally {
			PhotoSanitizer.acquireTimeoutMillis = old
			PhotoSanitizer.decodePermits.release(permits)
		}
		upload(ImageTestSupport.jpeg(), "image/jpeg").andExpect(status().isCreated)
		assertThat(photoKey()).isNotNull()
		assertThat(bonusRows()).isEqualTo(1)
	}

	@Test
	@DisplayName("한 변이 16,384px을 넘는 인증 사진은 가로든 세로든 화소 수가 적어도 FILE4001이고 사진과 보너스가 남지 않는다. 그 뒤 보통 사진은 올릴 수 있다")
	fun tooLongSideIsRejected() {
		for ((width, height) in listOf(16_385 to 1, 1 to 16_385)) {
			upload(ImageTestSupport.png(width, height), "image/png")
				.andExpect(status().isBadRequest)
				.andExpect(jsonPath("$.success").value(false))
				.andExpect(jsonPath("$.code").value("FILE4001"))
			assertThat(photoKey()).describedAs("${width}x$height").isNull()
			assertThat(bonusRows()).describedAs("${width}x$height").isZero()
		}
		upload(ImageTestSupport.jpeg(), "image/jpeg").andExpect(status().isCreated)
		assertThat(photoKey()).isNotNull()
		assertThat(bonusRows()).isEqualTo(1)
	}
}
