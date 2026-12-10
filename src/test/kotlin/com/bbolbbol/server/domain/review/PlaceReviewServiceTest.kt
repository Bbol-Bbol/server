package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.ErrorCode
import com.bbolbbol.server.global.error.ValidationErrors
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
 * 한줄평 쓰기, 고치기, 지우기(H2). 한줄평은 방문(도착 인증 기록) 하나에 하나다: 여러 번 방문하면 그만큼 쓸 수 있다.
 * 쓰기 검사 순서: 입력 오류 COMMON400 -> 금칙어 REVIEW4001 -> 방문 기록 없음 COMPLETION404 -> 내 방문이 아님 COMPLETION403 -> 이 방문에 이미 씀 REVIEW409.
 * 고치기, 지우기 검사 순서: (입력 오류 -> 금칙어 ->) 한줄평 없음 REVIEW404 -> 내 한줄평이 아님 REVIEW403.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceReviewServiceTest {

	@Autowired lateinit var service: PlaceReviewService
	@Autowired lateinit var reviews: PlaceReviewRepository
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var me = 0L
	private var placeId = 0L
	private var visit = 0L
	private val now: LocalDateTime = LocalDateTime.of(2026, 11, 10, 15, 0)

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		me = fx.user()
		placeId = fx.place("HERITAGE", "궁")
		visit = fx.completion(me, placeId, LocalDateTime.of(2026, 11, 3, 10, 0))
		clock.setKst(now)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun fails(code: ErrorCode, block: () -> Unit): BusinessException {
		var caught: BusinessException? = null
		assertThatThrownBy(block).isInstanceOfSatisfying(BusinessException::class.java) {
			assertThat(it.errorCode).isEqualTo(code)
			caught = it
		}
		return caught!!
	}

	private fun fields(e: BusinessException): List<String> = (e.data as ValidationErrors).errors.map { it.field }

	private fun reviewCount(): Int = jdbc.queryForObject("SELECT COUNT(*) FROM place_reviews WHERE user_id = ?", Int::class.java, me)!!

	/** DB에 저장된 쓴 사람 정보 공개 여부(share_profile). */
	private fun sharedInDb(reviewId: Long): Boolean =
		jdbc.queryForObject("SELECT share_profile FROM place_reviews WHERE id = ?", Boolean::class.java, reviewId)!!

	// ---- 쓰기

	@Test
	@DisplayName("쓰기: 방문 기록에 묶어 내용과 키워드를 저장하고, 키워드는 정해진 순서(분류, 선언 순서)로 코드와 문구를 돌려준다")
	fun write() {
		val result = service.write(me, visit, "  아침에 가면 한적해요  ", listOf("FAMILY", "COZY"))

		assertThat(result.content).isEqualTo("아침에 가면 한적해요")
		assertThat(result.tags.map { it.code }).containsExactly("COZY", "FAMILY")
		assertThat(result.tags.map { it.name }).containsExactly("아늑해요", "가족")
		assertThat(result.visitedAt).isEqualTo(LocalDateTime.of(2026, 11, 3, 10, 0))
		assertThat(result.createdAt).isEqualTo(now)
		assertThat(result.updatedAt).isEqualTo(now)

		val saved = reviews.findWithTagsById(result.reviewId)!!
		assertThat(saved.completionId).isEqualTo(visit)
		assertThat(saved.userId).isEqualTo(me)
		assertThat(saved.placeId).isEqualTo(placeId)
		assertThat(saved.tags.map { it.name }).containsExactlyInAnyOrder("COZY", "FAMILY")
	}

	@Test
	@DisplayName("쓰기: 같은 장소를 여러 번 방문하면 방문마다 하나씩 쓸 수 있다(예전 방문에도 나중에 쓸 수 있다)")
	fun writePerVisit() {
		val second = fx.completion(me, placeId, LocalDateTime.of(2026, 11, 8, 10, 0))

		service.write(me, second, "두 번째 방문", null)
		service.write(me, visit, "첫 방문", null)

		assertThat(reviewCount()).isEqualTo(2)
	}

	@Test
	@DisplayName("쓰기: 키워드만 골라도 되고(내용 없음, 빈칸만 있음), 내용만 써도 된다. 같은 키워드를 두 번 보내면 하나로 친다")
	fun writeTagsOnlyOrContentOnly() {
		val tagsOnly = service.write(me, visit, "   ", listOf("QUIET", "QUIET"))
		assertThat(tagsOnly.content).isNull()
		assertThat(tagsOnly.tags.map { it.code }).containsExactly("QUIET")

		val other = fx.user()
		val otherVisit = fx.completion(other, placeId, LocalDateTime.of(2026, 11, 4, 10, 0))
		val contentOnly = service.write(other, otherVisit, "좋아요", null)
		assertThat(contentOnly.content).isEqualTo("좋아요")
		assertThat(contentOnly.tags).isEmpty()
	}

	@Test
	@DisplayName("쓰기 입력 오류(COMMON400): 내용과 키워드가 둘 다 없음, 100자 넘음, 모르는 키워드, 키워드 4개 이상")
	fun writeInvalidInput() {
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, visit, null, emptyList()) })).containsExactly("content")
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, visit, "가".repeat(101), null) })).containsExactly("content")
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, visit, null, listOf("COZY", "NOPE")) })).containsExactly("tags")
		val four = listOf("COZY", "QUIET", "SOLO", "FAMILY")
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, visit, null, four) })).containsExactly("tags")

		assertThat(reviewCount()).isZero()
	}

	@Test
	@DisplayName("쓰기: 100자까지 되고 키워드는 3개까지 된다. 글자 수는 앱(JavaScript)처럼 세서 이모지는 2칸이다")
	fun writeLimits() {
		val emoji = "😀"
		fails(CommonErrorCode.INVALID_INPUT) { service.write(me, visit, "가".repeat(99) + emoji, null) }

		val result = service.write(me, visit, "가".repeat(98) + emoji, listOf("COZY", "QUIET", "SOLO"))

		assertThat(result.content).hasSize(100)
		assertThat(result.tags).hasSize(3)
	}

	@Test
	@DisplayName("쓰기: 내용에 금칙어가 있으면 REVIEW4001이고 data.errors에 content 칸만 담긴다(어느 낱말인지는 없다)")
	fun writeForbiddenWord() {
		val e = fails(ReviewErrorCode.FORBIDDEN_WORD) { service.write(me, visit, "여기 $PROFANITY 좋음", null) }

		val errors = (e.data as ValidationErrors).errors
		assertThat(errors.map { it.field }).containsExactly("content")
		assertThat(errors.single().reason).doesNotContain(PROFANITY)
		assertThat(reviewCount()).isZero()
	}

	@Test
	@DisplayName("쓰기: 없는 방문 기록은 COMPLETION404, 다른 사람의 방문 기록은 COMPLETION403")
	fun writeUnknownOrOthersVisit() {
		fails(CompletionErrorCode.COMPLETION_NOT_FOUND) { service.write(me, Long.MAX_VALUE, "좋아요", null) }

		val other = fx.user()
		val othersVisit = fx.completion(other, placeId, LocalDateTime.of(2026, 11, 4, 10, 0))
		fails(CompletionErrorCode.NOT_MY_COMPLETION) { service.write(me, othersVisit, "좋아요", null) }
		assertThat(reviewCount()).isZero()
	}

	@Test
	@DisplayName("쓰기: 이 방문에 이미 한줄평을 썼으면 REVIEW409이고 처음 것은 그대로다")
	fun writeTwice() {
		val first = service.write(me, visit, "처음", null)

		fails(ReviewErrorCode.ALREADY_WRITTEN) { service.write(me, visit, "두 번째", null) }
		assertThat(reviews.findWithTagsById(first.reviewId)!!.content).isEqualTo("처음")
		assertThat(reviewCount()).isEqualTo(1)
	}

	@Test
	@DisplayName("검사 순서: 입력 오류가 금칙어보다, 금칙어가 방문 기록 확인보다, 방문 기록 없음이 내 방문 확인보다 먼저다")
	fun checkOrder() {
		fails(CommonErrorCode.INVALID_INPUT) { service.write(me, Long.MAX_VALUE, PROFANITY, listOf("NOPE")) }
		fails(ReviewErrorCode.FORBIDDEN_WORD) { service.write(me, Long.MAX_VALUE, PROFANITY, null) }
		val stranger = fx.user()
		fails(CompletionErrorCode.COMPLETION_NOT_FOUND) { service.write(stranger, Long.MAX_VALUE, "좋아요", null) }
		service.write(me, visit, "처음", null)
		fails(CompletionErrorCode.NOT_MY_COMPLETION) { service.write(stranger, visit, "좋아요", null) }
	}

	// ---- 고치기

	@Test
	@DisplayName("고치기: 내용과 키워드를 새 값으로 바꾸고 수정 시각만 바뀐다(작성 시각은 그대로)")
	fun edit() {
		val written = service.write(me, visit, "처음", listOf("COZY", "FAMILY"))
		clock.setKst(now.plusHours(2))

		val result = service.edit(me, written.reviewId, null, listOf("NIGHT", "FAMILY"))

		assertThat(result.content).isNull()
		assertThat(result.tags.map { it.code }).containsExactly("FAMILY", "NIGHT")
		assertThat(result.visitedAt).isEqualTo(LocalDateTime.of(2026, 11, 3, 10, 0))
		assertThat(result.createdAt).isEqualTo(now)
		assertThat(result.updatedAt).isEqualTo(now.plusHours(2))
		assertThat(reviews.findWithTagsById(written.reviewId)!!.tags.map { it.name }).containsExactlyInAnyOrder("FAMILY", "NIGHT")
	}

	@Test
	@DisplayName("고치기 오류: 없는 한줄평은 REVIEW404, 남의 한줄평은 REVIEW403, 입력 오류는 COMMON400, 금칙어는 REVIEW4001(바뀌지 않는다)")
	fun editErrors() {
		fails(ReviewErrorCode.NOT_FOUND) { service.edit(me, Long.MAX_VALUE, "고침", null) }

		val written = service.write(me, visit, "처음", listOf("COZY"))
		fails(ReviewErrorCode.NOT_MINE) { service.edit(fx.user(), written.reviewId, "고침", null) }
		fails(CommonErrorCode.INVALID_INPUT) { service.edit(me, written.reviewId, " ", emptyList()) }
		fails(ReviewErrorCode.FORBIDDEN_WORD) { service.edit(me, written.reviewId, PROFANITY, null) }

		val saved = reviews.findWithTagsById(written.reviewId)!!
		assertThat(saved.content).isEqualTo("처음")
		assertThat(saved.tags.map { it.name }).containsExactly("COZY")
	}

	// ---- 쓴 사람 정보 공개(shareProfile)

	@Test
	@DisplayName("쓰기: shareProfile을 저장하고 응답에 담는다. 주지 않으면 false(공개 안 함)다")
	fun writeShareProfile() {
		val shared = service.write(me, visit, "공개", null, shareProfile = true)
		val second = fx.completion(me, placeId, LocalDateTime.of(2026, 11, 8, 10, 0))
		val notShared = service.write(me, second, "공개 안 함", listOf("COZY"))

		assertThat(shared.shareProfile).isTrue()
		assertThat(sharedInDb(shared.reviewId)).isTrue()
		assertThat(notShared.shareProfile).isFalse()
		assertThat(sharedInDb(notShared.reviewId)).isFalse()
	}

	@Test
	@DisplayName("고치기: shareProfile도 통째로 바꾼다. 주지 않으면 false로 돌아가고 true를 주면 다시 켜진다")
	fun editShareProfile() {
		val written = service.write(me, visit, "처음", listOf("COZY"), shareProfile = true)

		val turnedOff = service.edit(me, written.reviewId, "고침", listOf("COZY"))
		assertThat(turnedOff.shareProfile).isFalse()
		assertThat(sharedInDb(written.reviewId)).isFalse()

		val turnedOn = service.edit(me, written.reviewId, "또 고침", null, shareProfile = true)
		assertThat(turnedOn.shareProfile).isTrue()
		assertThat(sharedInDb(written.reviewId)).isTrue()
		assertThat(turnedOn.content).isEqualTo("또 고침")
		assertThat(turnedOn.tags).isEmpty()
	}

	@Test
	@DisplayName("고치기가 오류로 끝나면 shareProfile도 그대로다(입력 오류, 금칙어, 남의 한줄평)")
	fun editErrorsKeepShareProfile() {
		val written = service.write(me, visit, "처음", null, shareProfile = true)

		fails(CommonErrorCode.INVALID_INPUT) { service.edit(me, written.reviewId, " ", emptyList()) }
		fails(ReviewErrorCode.FORBIDDEN_WORD) { service.edit(me, written.reviewId, PROFANITY, null) }
		fails(ReviewErrorCode.NOT_MINE) { service.edit(fx.user(), written.reviewId, "고침", null) }

		assertThat(sharedInDb(written.reviewId)).isTrue()
	}

	// ---- 지우기

	@Test
	@DisplayName("지우기: 내 한줄평과 키워드를 지우고, 지운 뒤에는 그 방문에 다시 쓸 수 있다. 없으면 REVIEW404, 남의 것은 REVIEW403")
	fun delete() {
		val written = service.write(me, visit, "처음", listOf("COZY"))
		fails(ReviewErrorCode.NOT_MINE) { service.delete(fx.user(), written.reviewId) }

		service.delete(me, written.reviewId)

		assertThat(reviewCount()).isZero()
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place_review_tags", Int::class.java)).isZero()
		fails(ReviewErrorCode.NOT_FOUND) { service.delete(me, written.reviewId) }
		assertThat(service.write(me, visit, "다시", null).content).isEqualTo("다시")
	}

	companion object {
		const val PROFANITY = "시발"
	}
}
