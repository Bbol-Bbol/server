package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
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
 * 한줄평 쓰기, 고치기, 지우기(H2).
 * 검사 순서: 입력 오류 COMMON400 -> 금칙어 REVIEW4001 -> 장소 없음 PLACE404 -> 인증 기록 없음 REVIEW4031 -> 이미 씀 REVIEW409.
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
	private val now: LocalDateTime = LocalDateTime.of(2026, 11, 10, 15, 0)

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		me = fx.user()
		placeId = fx.place("HERITAGE", "궁")
		fx.completion(me, placeId, LocalDateTime.of(2026, 11, 3, 10, 0))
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

	// ---- 쓰기

	@Test
	@DisplayName("쓰기: 내용과 키워드를 저장하고, 키워드는 정해진 순서(분류, 선언 순서)로 코드와 문구를 돌려준다")
	fun write() {
		val result = service.write(me, placeId, "  아침에 가면 한적해요  ", listOf("FAMILY", "COZY"))

		assertThat(result.content).isEqualTo("아침에 가면 한적해요")
		assertThat(result.tags.map { it.code }).containsExactly("COZY", "FAMILY")
		assertThat(result.tags.map { it.name }).containsExactly("아늑해요", "가족")
		assertThat(result.createdAt).isEqualTo(now)
		assertThat(result.updatedAt).isEqualTo(now)

		val saved = reviews.findByUserIdAndPlaceId(me, placeId)!!
		assertThat(saved.id).isEqualTo(result.reviewId)
		assertThat(saved.tags.map { it.name }).containsExactlyInAnyOrder("COZY", "FAMILY")
	}

	@Test
	@DisplayName("쓰기: 키워드만 골라도 되고(내용 없음, 빈칸만 있음), 내용만 써도 된다. 같은 키워드를 두 번 보내면 하나로 친다")
	fun writeTagsOnlyOrContentOnly() {
		val tagsOnly = service.write(me, placeId, "   ", listOf("QUIET", "QUIET"))
		assertThat(tagsOnly.content).isNull()
		assertThat(tagsOnly.tags.map { it.code }).containsExactly("QUIET")

		val other = fx.user()
		fx.completion(other, placeId, LocalDateTime.of(2026, 11, 4, 10, 0))
		val contentOnly = service.write(other, placeId, "좋아요", null)
		assertThat(contentOnly.content).isEqualTo("좋아요")
		assertThat(contentOnly.tags).isEmpty()
	}

	@Test
	@DisplayName("쓰기 입력 오류(COMMON400): 내용과 키워드가 둘 다 없음, 100자 넘음, 모르는 키워드, 키워드 6개 이상")
	fun writeInvalidInput() {
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, placeId, null, emptyList()) })).containsExactly("content")
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, placeId, "가".repeat(101), null) })).containsExactly("content")
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, placeId, null, listOf("COZY", "NOPE")) })).containsExactly("tags")
		val six = listOf("COZY", "QUIET", "RELAXED", "LIVELY", "SOLO", "FAMILY")
		assertThat(fields(fails(CommonErrorCode.INVALID_INPUT) { service.write(me, placeId, null, six) })).containsExactly("tags")

		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)).isNull()
	}

	@Test
	@DisplayName("쓰기: 100자까지 되고 키워드는 5개까지 된다. 글자 수는 앱(JavaScript)처럼 세서 이모지는 2칸이다")
	fun writeLimits() {
		val emoji = "😀"
		fails(CommonErrorCode.INVALID_INPUT) { service.write(me, placeId, "가".repeat(99) + emoji, null) }

		val result = service.write(me, placeId, "가".repeat(98) + emoji, listOf("COZY", "QUIET", "RELAXED", "LIVELY", "SOLO"))

		assertThat(result.content).hasSize(100)
		assertThat(result.tags).hasSize(5)
	}

	@Test
	@DisplayName("쓰기: 내용에 금칙어가 있으면 REVIEW4001이고 data.errors에 content 칸만 담긴다(어느 낱말인지는 없다)")
	fun writeForbiddenWord() {
		val e = fails(ReviewErrorCode.FORBIDDEN_WORD) { service.write(me, placeId, "여기 $PROFANITY 좋음", null) }

		val errors = (e.data as ValidationErrors).errors
		assertThat(errors.map { it.field }).containsExactly("content")
		assertThat(errors.single().reason).doesNotContain(PROFANITY)
		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)).isNull()
	}

	@Test
	@DisplayName("쓰기: 없는 장소나 비활성 장소는 PLACE404")
	fun writeUnknownPlace() {
		fails(PlaceErrorCode.PLACE_NOT_FOUND) { service.write(me, Long.MAX_VALUE, "좋아요", null) }

		val closed = fx.place("CAFE", "닫은 카페", active = false)
		fails(PlaceErrorCode.PLACE_NOT_FOUND) { service.write(me, closed, "좋아요", null) }
	}

	@Test
	@DisplayName("쓰기: 그 장소에 도착 인증을 한 적이 없으면 REVIEW4031(다른 장소 인증은 소용없다)")
	fun writeWithoutVisit() {
		val cafe = fx.place("CAFE", "카페")

		fails(ReviewErrorCode.NOT_VISITED) { service.write(me, cafe, "좋아요", null) }
		assertThat(reviews.findByUserIdAndPlaceId(me, cafe)).isNull()
	}

	@Test
	@DisplayName("쓰기: 이미 한줄평을 쓴 장소면 REVIEW409이고 처음 것은 그대로다")
	fun writeTwice() {
		service.write(me, placeId, "처음", null)

		fails(ReviewErrorCode.ALREADY_WRITTEN) { service.write(me, placeId, "두 번째", null) }
		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)!!.content).isEqualTo("처음")
	}

	@Test
	@DisplayName("검사 순서: 입력 오류가 금칙어보다, 금칙어가 장소 확인보다, 장소 확인이 인증 기록보다 먼저다")
	fun checkOrder() {
		fails(CommonErrorCode.INVALID_INPUT) { service.write(me, Long.MAX_VALUE, PROFANITY, listOf("NOPE")) }
		fails(ReviewErrorCode.FORBIDDEN_WORD) { service.write(me, Long.MAX_VALUE, PROFANITY, null) }
		val stranger = fx.user()
		fails(PlaceErrorCode.PLACE_NOT_FOUND) { service.write(stranger, Long.MAX_VALUE, "좋아요", null) }
	}

	// ---- 고치기

	@Test
	@DisplayName("고치기: 내용과 키워드를 새 값으로 바꾸고 수정 시각만 바뀐다(작성 시각은 그대로)")
	fun edit() {
		service.write(me, placeId, "처음", listOf("COZY", "FAMILY"))
		clock.setKst(now.plusHours(2))

		val result = service.edit(me, placeId, null, listOf("NIGHT", "FAMILY"))

		assertThat(result.content).isNull()
		assertThat(result.tags.map { it.code }).containsExactly("FAMILY", "NIGHT")
		assertThat(result.createdAt).isEqualTo(now)
		assertThat(result.updatedAt).isEqualTo(now.plusHours(2))
		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)!!.tags.map { it.name }).containsExactlyInAnyOrder("FAMILY", "NIGHT")
	}

	@Test
	@DisplayName("고치기 오류: 쓴 한줄평이 없으면 REVIEW404, 입력 오류는 COMMON400, 금칙어는 REVIEW4001(바뀌지 않는다)")
	fun editErrors() {
		fails(ReviewErrorCode.NOT_FOUND) { service.edit(me, placeId, "고침", null) }

		service.write(me, placeId, "처음", listOf("COZY"))
		fails(CommonErrorCode.INVALID_INPUT) { service.edit(me, placeId, " ", emptyList()) }
		fails(ReviewErrorCode.FORBIDDEN_WORD) { service.edit(me, placeId, PROFANITY, null) }

		val saved = reviews.findByUserIdAndPlaceId(me, placeId)!!
		assertThat(saved.content).isEqualTo("처음")
		assertThat(saved.tags.map { it.name }).containsExactly("COZY")
	}

	// ---- 지우기

	@Test
	@DisplayName("지우기: 내 한줄평과 키워드를 지우고, 지운 뒤에는 다시 쓸 수 있다. 쓴 게 없으면 REVIEW404")
	fun delete() {
		service.write(me, placeId, "처음", listOf("COZY"))

		service.delete(me, placeId)

		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)).isNull()
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place_review_tags", Int::class.java)).isZero()
		fails(ReviewErrorCode.NOT_FOUND) { service.delete(me, placeId) }
		assertThat(service.write(me, placeId, "다시", null).content).isEqualTo("다시")
	}

	companion object {
		const val PROFANITY = "시발"
	}
}
