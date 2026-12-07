package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.entity.ReviewReportReason
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.review.service.ReviewReportService
import com.bbolbbol.server.domain.review.service.ReviewWithdrawalService
import com.bbolbbol.server.domain.user.event.UserWithdrawnEvent
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.ImageTestSupport
import com.bbolbbol.server.support.MutableClockConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime

/**
 * 탈퇴한 사용자의 한줄평 정리(H2): 사진 파일을 지우고 한줄평(키워드, 받은 신고 포함)을 지운다.
 * 파일 삭제에 실패한 한줄평은 남겨 두고 다음 정리(매일 재정리)가 다시 시도한다. 활성 사용자는 건드리지 않는다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class ReviewWithdrawalTest {

	@Autowired lateinit var cleanup: ReviewWithdrawalService
	@Autowired lateinit var service: PlaceReviewService
	@Autowired lateinit var reportService: ReviewReportService
	@Autowired lateinit var reviews: PlaceReviewRepository
	@Autowired lateinit var events: ApplicationEventPublisher
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@MockitoSpyBean lateinit var storage: com.bbolbbol.server.global.infra.storage.FileStorage
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var palace = 0L
	private var cafe = 0L
	private val storageDir: Path = Path.of("build/test-uploads/reviews").toAbsolutePath()
	private lateinit var leftovers: Set<String>

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		palace = fx.place("HERITAGE", "궁")
		cafe = fx.place("CAFE", "카페")
		clock.setKst(LocalDateTime.of(2026, 11, 10, 15, 0))
		leftovers = storedFiles()
	}

	@AfterEach
	fun cleanUp() {
		fx.cleanUp()
		for (name in storedFiles() - leftovers) Files.deleteIfExists(storageDir.resolve(name))
	}

	private fun storedFiles(): Set<String> =
		if (Files.isDirectory(storageDir)) Files.list(storageDir).use { s -> s.map { it.fileName.toString() }.toList().toSet() } else emptySet()

	private fun fileOf(key: String): Path = storageDir.resolve(key.substringAfter('/'))

	/** 두 장소에 한줄평을 쓴 사용자(궁에는 사진과 키워드, 카페에는 글만). 반환값은 사용자 id. */
	private fun reviewer(): Long {
		val id = fx.user()
		val palaceVisit = fx.completion(id, palace, LocalDateTime.of(2026, 11, 1, 10, 0))
		val cafeVisit = fx.completion(id, cafe, LocalDateTime.of(2026, 11, 2, 10, 0))
		val palaceReview = service.write(id, palaceVisit, "궁 좋아요", listOf("COZY")).reviewId
		service.uploadPhoto(id, palaceReview, MockMultipartFile("photo", "p.jpg", "image/jpeg", ImageTestSupport.jpeg()))
		service.write(id, cafeVisit, "카페 좋아요", null)
		return id
	}

	private fun withdraw(userId: Long) {
		jdbc.update("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP WHERE id = ?", userId)
	}

	private fun reviewCount(userId: Long): Int =
		jdbc.queryForObject("SELECT COUNT(*) FROM place_reviews WHERE user_id = ?", Int::class.java, userId)!!

	/** 그 사람이 그 장소에 쓴 한줄평 id(이 테스트에서는 장소마다 하나만 쓴다). 없으면 null. */
	private fun reviewIdOf(userId: Long, placeId: Long): Long? =
		jdbc.queryForList("SELECT id FROM place_reviews WHERE user_id = ? AND place_id = ?", Long::class.java, userId, placeId).singleOrNull()

	private fun photoKey(userId: Long, placeId: Long): String? = reviewIdOf(userId, placeId)?.let { reviews.findWithTagsById(it)?.photoKey }

	@Test
	@DisplayName("탈퇴한 사람의 한줄평을 모두 지운다: 사진 파일, 키워드, 그 한줄평이 받은 신고까지. 다른 사람 것은 남는다")
	fun cleanupWithdrawn() {
		val leaver = reviewer()
		val stayer = reviewer()
		val key = photoKey(leaver, palace)!!
		val stayerKey = photoKey(stayer, palace)!!
		reportService.report(stayer, reviewIdOf(leaver, palace)!!, ReviewReportReason.SPAM)
		withdraw(leaver)

		val result = cleanup.cleanupUser(leaver)

		assertThat(result.deleted).isEqualTo(2)
		assertThat(result.failed).isZero()
		assertThat(reviewCount(leaver)).isZero()
		assertThat(Files.exists(fileOf(key))).isFalse()
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place_review_reports", Int::class.java)).isZero()
		assertThat(reviewCount(stayer)).isEqualTo(2)
		assertThat(Files.exists(fileOf(stayerKey))).isTrue()
		assertThat(service.list(fx.user(), palace, null, null).items).hasSize(1)
	}

	@Test
	@DisplayName("탈퇴한 사람이 남긴 신고는 그대로 둔다(신고 수와 숨김이 바뀌지 않는다)")
	fun keepsReportsMadeByLeaver() {
		val writer = reviewer()
		val leaver = reviewer()
		val reviewId = reviewIdOf(writer, palace)!!
		reportService.report(leaver, reviewId, ReviewReportReason.SPAM)
		withdraw(leaver)

		cleanup.cleanupUser(leaver)

		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place_review_reports WHERE review_id = ?", Int::class.java, reviewId)).isEqualTo(1)
		assertThat(reviews.findById(reviewId).get().reportCount).isEqualTo(1)
	}

	@Test
	@DisplayName("안전장치: 탈퇴하지 않은 사용자는 건드리지 않는다")
	fun skipsActiveUser() {
		val active = reviewer()

		val result = cleanup.cleanupUser(active)

		assertThat(result.skipped).isTrue()
		assertThat(reviewCount(active)).isEqualTo(2)
	}

	@Test
	@DisplayName("사진 파일을 지우지 못한 한줄평은 남기고(나머지는 지운다), 재정리가 다시 시도해 끝낸다")
	fun retryAfterFileFailure() {
		val leaver = reviewer()
		val key = photoKey(leaver, palace)!!
		withdraw(leaver)
		doThrow(RuntimeException("disk")).`when`(storage).delete(key)

		val first = cleanup.cleanupUser(leaver)

		assertThat(first.deleted).isEqualTo(1)
		assertThat(first.failed).isEqualTo(1)
		assertThat(photoKey(leaver, palace)).isEqualTo(key)
		assertThat(reviewIdOf(leaver, cafe)).isNull()

		org.mockito.Mockito.reset(storage)
		val summary = cleanup.cleanupWithdrawnUsers()

		assertThat(summary.checked).isEqualTo(1)
		assertThat(summary.cleaned).isEqualTo(1)
		assertThat(reviewCount(leaver)).isZero()
		assertThat(Files.exists(fileOf(key))).isFalse()
	}

	@Test
	@DisplayName("재정리는 한줄평이 남은 탈퇴 사용자만 본다")
	fun retryOnlyPending() {
		reviewer()
		val leaver = reviewer()
		withdraw(leaver)
		withdraw(fx.user())

		val summary = cleanup.cleanupWithdrawnUsers()

		assertThat(summary.checked).isEqualTo(1)
		assertThat(summary.cleaned).isEqualTo(1)
		assertThat(cleanup.cleanupWithdrawnUsers().checked).isZero()
	}

	@Test
	@DisplayName("탈퇴 이벤트를 받으면 리스너가 바로 정리한다")
	fun listener() {
		val leaver = reviewer()
		withdraw(leaver)

		events.publishEvent(UserWithdrawnEvent(leaver))

		assertThat(reviewCount(leaver)).isZero()
	}
}
