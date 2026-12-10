package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.ErrorCode
import com.bbolbbol.server.global.error.FileErrorCode
import com.bbolbbol.server.global.infra.storage.FileStorage
import com.bbolbbol.server.global.infra.storage.PhotoSanitizer
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import javax.imageio.ImageIO

/**
 * 한줄평 사진(선택, 한 장) 올리기, 바꾸기, 지우기와 한줄평을 지울 때의 파일 정리(H2).
 * 저장 파일은 build/test-uploads/reviews(application-test.yml)에 생기고 테스트가 만든 파일은 끝날 때 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceReviewPhotoTest {

	@Autowired lateinit var service: PlaceReviewService
	@Autowired lateinit var reviews: PlaceReviewRepository
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@MockitoSpyBean lateinit var storage: FileStorage
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var me = 0L
	private var placeId = 0L
	private var visit = 0L
	private var reviewId = 0L
	private val now: LocalDateTime = LocalDateTime.of(2026, 11, 10, 15, 0)
	private val storageDir: Path = Path.of("build/test-uploads/reviews").toAbsolutePath()
	private lateinit var leftovers: Set<String>

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		me = fx.user()
		placeId = fx.place("HERITAGE", "궁")
		visit = fx.completion(me, placeId, LocalDateTime.of(2026, 11, 3, 10, 0))
		reviewId = 0L
		clock.setKst(now)
		leftovers = storedFiles()
	}

	@AfterEach
	fun cleanUp() {
		fx.cleanUp()
		for (name in storedFiles() - leftovers) Files.deleteIfExists(storageDir.resolve(name))
	}

	private fun storedFiles(): Set<String> =
		if (Files.isDirectory(storageDir)) Files.list(storageDir).use { s -> s.map { it.fileName.toString() }.toList().toSet() } else emptySet()

	private fun newFiles(): Set<String> = storedFiles() - leftovers

	private fun fileOf(key: String): Path = storageDir.resolve(key.substringAfter('/'))

	private fun photo(bytes: ByteArray = ImageTestSupport.jpeg(), type: String = "image/jpeg") =
		MockMultipartFile("photo", "p.jpg", type, bytes)

	private fun keyOf(): String? = reviews.findWithTagsById(reviewId)?.photoKey

	private fun fails(code: ErrorCode, block: () -> Unit) {
		assertThatThrownBy(block).isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.errorCode).isEqualTo(code) }
	}

	@Test
	@DisplayName("올리기: reviews 폴더에 JPEG로 저장하고 key를 붙인다. 응답과 목록에 사진 주소가 담기고 수정 시각이 바뀐다")
	fun upload() {
		reviewId = service.write(me, visit, "좋아요", null).reviewId
		clock.setKst(now.plusMinutes(5))

		val result = service.uploadPhoto(me, reviewId, photo(ImageTestSupport.png()))

		val key = keyOf()!!
		assertThat(key).startsWith("reviews/").endsWith(".jpg")
		assertThat(Files.exists(fileOf(key))).isTrue()
		assertThat(ImageIO.read(fileOf(key).toFile())).isNotNull()
		assertThat(result.photoUrl).endsWith("/files/$key")
		assertThat(result.updatedAt).isEqualTo(now.plusMinutes(5))
		assertThat(service.list(fx.user(), placeId, null, null).items.single().photoUrl).endsWith("/files/$key")
		assertThat(service.list(me, placeId, null, null).items.single { it.isMine }.photoUrl).endsWith("/files/$key")
	}

	@Test
	@DisplayName("사진을 올리거나 지워도 쓴 사람 정보 공개 여부(shareProfile)는 그대로이고, 올리기 응답에 담긴다")
	fun photoKeepsShareProfile() {
		reviewId = service.write(me, visit, "좋아요", null, shareProfile = true).reviewId

		assertThat(service.uploadPhoto(me, reviewId, photo()).shareProfile).isTrue()
		service.deletePhoto(me, reviewId)

		assertThat(reviews.findWithTagsById(reviewId)!!.shareProfile).isTrue()
	}

	@Test
	@DisplayName("사진이 없으면 photoUrl은 null이다")
	fun noPhoto() {
		assertThat(service.write(me, visit, "좋아요", null).photoUrl).isNull()
		assertThat(service.list(me, placeId, null, null).items.single().photoUrl).isNull()
	}

	@Test
	@DisplayName("바꾸기: 다시 올리면 새 key로 바뀌고 옛 파일은 지워진다(파일은 하나만 남는다)")
	fun replace() {
		reviewId = service.write(me, visit, "좋아요", null).reviewId
		service.uploadPhoto(me, reviewId, photo())
		val first = keyOf()!!

		service.uploadPhoto(me, reviewId, photo())

		val second = keyOf()!!
		assertThat(second).isNotEqualTo(first)
		assertThat(Files.exists(fileOf(first))).isFalse()
		assertThat(Files.exists(fileOf(second))).isTrue()
		assertThat(newFiles()).hasSize(1)
	}

	@Test
	@DisplayName("사진 지우기: key를 떼고 파일을 지운다. 사진이 없어도 성공이다. 한줄평 내용과 키워드는 그대로다")
	fun deletePhoto() {
		reviewId = service.write(me, visit, "좋아요", listOf("COZY")).reviewId
		service.uploadPhoto(me, reviewId, photo())
		val key = keyOf()!!

		service.deletePhoto(me, reviewId)

		assertThat(keyOf()).isNull()
		assertThat(Files.exists(fileOf(key))).isFalse()
		val saved = reviews.findWithTagsById(reviewId)!!
		assertThat(saved.content).isEqualTo("좋아요")
		assertThat(saved.tags.map { it.name }).containsExactly("COZY")

		service.deletePhoto(me, reviewId)
		assertThat(keyOf()).isNull()
	}

	@Test
	@DisplayName("한줄평을 지우면 사진 파일도 지워진다")
	fun deleteReviewRemovesFile() {
		reviewId = service.write(me, visit, "좋아요", null).reviewId
		service.uploadPhoto(me, reviewId, photo())
		val key = keyOf()!!

		service.delete(me, reviewId)

		assertThat(reviews.findWithTagsById(reviewId)).isNull()
		assertThat(Files.exists(fileOf(key))).isFalse()
	}

	@Test
	@DisplayName("오류: 없는 한줄평은 REVIEW404, 남의 한줄평은 REVIEW403(올리기, 지우기), 이미지가 아니면 FILE4001, 너무 크면 FILE413. 실패하면 파일이 남지 않는다")
	fun errors() {
		fails(ReviewErrorCode.NOT_FOUND) { service.uploadPhoto(me, reviewId, photo()) }
		fails(ReviewErrorCode.NOT_FOUND) { service.deletePhoto(me, reviewId) }

		reviewId = service.write(me, visit, "좋아요", null).reviewId
		val stranger = fx.user()
		fails(ReviewErrorCode.NOT_MINE) { service.uploadPhoto(stranger, reviewId, photo()) }
		fails(ReviewErrorCode.NOT_MINE) { service.deletePhoto(stranger, reviewId) }
		fails(FileErrorCode.INVALID_FILE) { service.uploadPhoto(me, reviewId, photo("not image".toByteArray())) }
		val tooBig = MockMultipartFile("photo", "p.jpg", "image/jpeg", ByteArray((PhotoSanitizer.MAX_BYTES + 1).toInt()))
		fails(FileErrorCode.FILE_TOO_LARGE) { service.uploadPhoto(me, reviewId, tooBig) }

		assertThat(keyOf()).isNull()
		assertThat(newFiles()).isEmpty()
	}

	@Test
	@DisplayName("옛 파일을 지우지 못하면 사진 바꾸기가 되돌려진다: 옛 key가 그대로이고 새 파일은 남지 않는다")
	fun oldFileDeleteFails() {
		reviewId = service.write(me, visit, "좋아요", null).reviewId
		service.uploadPhoto(me, reviewId, photo())
		val first = keyOf()!!
		doThrow(RuntimeException("disk")).`when`(storage).delete(first)

		assertThatThrownBy { service.uploadPhoto(me, reviewId, photo()) }.isInstanceOf(RuntimeException::class.java)

		assertThat(keyOf()).isEqualTo(first)
		assertThat(newFiles()).containsExactly(first.substringAfter('/'))
	}

	@Test
	@DisplayName("사진 파일을 지우지 못하면 한줄평 지우기도 되돌려진다(다시 시도할 수 있다)")
	fun deleteReviewFileFails() {
		reviewId = service.write(me, visit, "좋아요", null).reviewId
		service.uploadPhoto(me, reviewId, photo())
		val key = keyOf()!!
		doThrow(RuntimeException("disk")).`when`(storage).delete(key)

		assertThatThrownBy { service.delete(me, reviewId) }.isInstanceOf(RuntimeException::class.java)

		assertThat(keyOf()).isEqualTo(key)
		assertThat(Files.exists(fileOf(key))).isTrue()
	}
}
