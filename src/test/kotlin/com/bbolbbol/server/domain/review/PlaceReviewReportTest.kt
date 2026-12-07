package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.entity.ReviewReportReason
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.review.service.ReviewReportService
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.ErrorCode
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDateTime

/**
 * 한줄평 신고와 숨김(H2). 한 사람은 한 한줄평을 한 번만 신고하고, 3명이 신고하면 숨긴다.
 * 숨긴 한줄평은 다른 사람의 목록, 개수, 키워드 개수에서 빠진다. 쓴 사람의 목록에는 남고 hidden이 true다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceReviewReportTest {

	@Autowired lateinit var reportService: ReviewReportService
	@Autowired lateinit var service: PlaceReviewService
	@Autowired lateinit var reviews: PlaceReviewRepository
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var writer = 0L
	private var placeId = 0L
	private var reviewId = 0L
	private val now: LocalDateTime = LocalDateTime.of(2026, 11, 10, 15, 0)

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("HERITAGE", "궁")
		writer = fx.user("쓴사람")
		val visit = fx.completion(writer, placeId, LocalDateTime.of(2026, 11, 3, 10, 0))
		clock.setKst(now)
		reviewId = service.write(writer, visit, "광고 글", listOf("COZY")).reviewId
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun fails(code: ErrorCode, block: () -> Unit) {
		assertThatThrownBy(block).isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.errorCode).isEqualTo(code) }
	}

	private fun reportRows(): List<Map<String, Any?>> =
		jdbc.queryForList("SELECT reporter_id, reason, created_at FROM place_review_reports WHERE review_id = ?", reviewId)

	@Test
	@DisplayName("신고하면 기록(신고자, 사유, 시각)이 남고 신고 수가 오른다. 1명, 2명까지는 숨기지 않는다")
	fun report() {
		val a = fx.user()
		val b = fx.user()

		reportService.report(a, reviewId, ReviewReportReason.SPAM)
		reportService.report(b, reviewId, ReviewReportReason.ABUSE)

		val rows = reportRows()
		assertThat(rows.map { (it["REPORTER_ID"] as Number).toLong() }).containsExactlyInAnyOrder(a, b)
		assertThat(rows.map { it["REASON"] }).containsExactlyInAnyOrder("SPAM", "ABUSE")
		val saved = reviews.findById(reviewId).get()
		assertThat(saved.reportCount).isEqualTo(2)
		assertThat(saved.hidden).isFalse()
		assertThat(service.list(fx.user(), placeId, null, null).items).hasSize(1)
	}

	@Test
	@DisplayName("3명이 신고하면 숨긴다: 다른 사람의 목록, 개수, 키워드 개수에서 빠지고 쓴 사람의 목록에는 hidden = true로 남는다. 수정 시각은 그대로다")
	fun hideAfterThreeReports() {
		repeat(3) { reportService.report(fx.user(), reviewId, ReviewReportReason.INAPPROPRIATE) }

		val saved = reviews.findById(reviewId).get()
		assertThat(saved.reportCount).isEqualTo(3)
		assertThat(saved.hidden).isTrue()
		assertThat(saved.updatedAt).isEqualTo(now)

		val forOthers = service.list(fx.user(), placeId, null, null)
		assertThat(forOthers.items).isEmpty()
		assertThat(forOthers.totalCount).isZero()
		assertThat(forOthers.tagCounts).isEmpty()

		val forWriter = service.list(writer, placeId, null, null)
		assertThat(forWriter.items.single().hidden).isTrue()
		assertThat(forWriter.items.single().isMine).isTrue()
		assertThat(forWriter.totalCount).isZero()
		assertThat(forWriter.canWrite).isFalse()
	}

	@Test
	@DisplayName("숨기지 않은 한줄평은 hidden이 false다")
	fun notHidden() {
		assertThat(service.list(writer, placeId, null, null).items.single().hidden).isFalse()
	}

	@Test
	@DisplayName("오류: 내 한줄평은 REVIEW4002, 이미 신고했으면 REVIEW4091, 없거나 숨긴 한줄평은 REVIEW4041. 실패하면 기록이 늘지 않는다")
	fun errors() {
		fails(ReviewErrorCode.SELF_REPORT) { reportService.report(writer, reviewId, ReviewReportReason.SPAM) }

		val a = fx.user()
		reportService.report(a, reviewId, ReviewReportReason.SPAM)
		fails(ReviewErrorCode.ALREADY_REPORTED) { reportService.report(a, reviewId, ReviewReportReason.OTHER) }

		fails(ReviewErrorCode.REVIEW_NOT_FOUND) { reportService.report(a, Long.MAX_VALUE, ReviewReportReason.SPAM) }

		reportService.report(fx.user(), reviewId, ReviewReportReason.SPAM)
		reportService.report(fx.user(), reviewId, ReviewReportReason.SPAM)
		fails(ReviewErrorCode.REVIEW_NOT_FOUND) { reportService.report(fx.user(), reviewId, ReviewReportReason.SPAM) }

		assertThat(reportRows()).hasSize(3)
	}

	@Test
	@DisplayName("한줄평을 지우면 신고 기록도 지워진다")
	fun deleteReviewRemovesReports() {
		reportService.report(fx.user(), reviewId, ReviewReportReason.SPAM)

		service.delete(writer, reviewId)

		assertThat(reportRows()).isEmpty()
	}
}
