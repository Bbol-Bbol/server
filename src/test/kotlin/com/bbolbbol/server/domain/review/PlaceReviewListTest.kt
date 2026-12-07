package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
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

/** 장소별 한줄평 목록(H2): 최신순 커서, 쓴 사람 프로필, 방문 시각, 키워드 개수, 쓸 수 있는 내 방문(한줄평이 없는 방문). */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceReviewListTest {

	@Autowired lateinit var service: PlaceReviewService
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var placeId = 0L
	private val start: LocalDateTime = LocalDateTime.of(2026, 11, 10, 9, 0)
	private var minutes = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("HERITAGE", "궁")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	/** 인증한 사용자를 만들고 한줄평을 쓴다(쓸 때마다 1분씩 뒤). 반환값은 사용자 id. */
	private fun reviewer(nickname: String, content: String?, tags: List<String> = emptyList(), place: Long = placeId): Long {
		val id = fx.user(nickname)
		val visit = fx.completion(id, place, LocalDateTime.of(2026, 11, 1, 10, 0))
		clock.setKst(start.plusMinutes(minutes++))
		service.write(id, visit, content, tags)
		return id
	}

	@Test
	@DisplayName("최신순으로 주고, size만큼 자르고 nextCursor로 다음 쪽을 읽는다. 전체 개수(totalCount)는 쪽과 상관없다")
	fun paging() {
		reviewer("하나", "첫째")
		reviewer("둘", "둘째")
		reviewer("셋", "셋째")
		val viewer = fx.user()

		val first = service.list(viewer, placeId, null, 2)
		assertThat(first.items.map { it.content }).containsExactly("셋째", "둘째")
		assertThat(first.hasNext).isTrue()
		assertThat(first.nextCursor).isEqualTo(first.items.last().reviewId)
		assertThat(first.totalCount).isEqualTo(3)

		val next = service.list(viewer, placeId, first.nextCursor, 2)
		assertThat(next.items.map { it.content }).containsExactly("첫째")
		assertThat(next.hasNext).isFalse()
		assertThat(next.nextCursor).isNull()
		assertThat(next.totalCount).isEqualTo(3)
	}

	@Test
	@DisplayName("항목: 쓴 사람의 닉네임, 프로필 색, 프로필 사진 주소와 내용, 키워드(정해진 순서), 방문, 작성, 수정 시각, 내 것인지를 담는다")
	fun itemFields() {
		val writer = reviewer("궁덕후", "아침이 한적해요", listOf("FAMILY", "COZY"))
		jdbc.update("UPDATE users SET profile_color = '#FFAA00', profile_image_key = 'profiles/p.jpg' WHERE id = ?", writer)

		val mine = service.list(writer, placeId, null, null).items.single()
		val others = service.list(fx.user(), placeId, null, null).items.single()

		assertThat(mine.nickname).isEqualTo("궁덕후")
		assertThat(mine.profileColor).isEqualTo("#FFAA00")
		assertThat(mine.profileImageUrl).endsWith("/files/profiles/p.jpg")
		assertThat(mine.content).isEqualTo("아침이 한적해요")
		assertThat(mine.tags.map { it.code }).containsExactly("COZY", "FAMILY")
		assertThat(mine.tags.map { it.name }).containsExactly("아늑해요", "가족")
		assertThat(mine.visitedAt).isEqualTo(LocalDateTime.of(2026, 11, 1, 10, 0))
		assertThat(mine.createdAt).isEqualTo(start)
		assertThat(mine.updatedAt).isEqualTo(start)
		assertThat(mine.isMine).isTrue()
		assertThat(others.isMine).isFalse()
	}

	@Test
	@DisplayName("프로필 색과 사진을 고르지 않은 사람은 둘 다 null이다(앱이 기본 발바닥을 그린다)")
	fun defaultProfile() {
		reviewer("기본", "좋아요")

		val item = service.list(fx.user(), placeId, null, null).items.single()

		assertThat(item.profileColor).isNull()
		assertThat(item.profileImageUrl).isNull()
	}

	@Test
	@DisplayName("키워드 개수: 그 장소 한줄평의 키워드를 세서 많은 순(같으면 키워드 순서)으로 준다. 다른 장소는 세지 않는다")
	fun tagCounts() {
		val cafe = fx.place("CAFE", "카페")
		reviewer("a", null, listOf("QUIET", "FAMILY"))
		reviewer("b", null, listOf("FAMILY", "COZY"))
		reviewer("c", "좋음", listOf("FAMILY"))
		reviewer("d", null, listOf("COZY", "NIGHT"), place = cafe)

		val counts = service.list(fx.user(), placeId, null, null).tagCounts

		assertThat(counts.map { Triple(it.code, it.group, it.count) }).containsExactly(
			Triple("FAMILY", "COMPANION", 3L),
			Triple("COZY", "MOOD", 1L),
			Triple("QUIET", "MOOD", 1L),
		)
		assertThat(counts.first().name).isEqualTo("가족")
	}

	@Test
	@DisplayName("쓸 수 있는 방문(writableVisits, canWrite): 한줄평을 안 쓴 내 방문만 최신순으로 준다. 다시 방문하면 또 쓸 수 있다")
	fun canWrite() {
		val writer = reviewer("쓴사람", "좋아요", listOf("COZY"))
		val visitor = fx.user()
		fx.completion(visitor, placeId, LocalDateTime.of(2026, 11, 2, 10, 0))
		val stranger = fx.user()

		assertThat(service.list(writer, placeId, null, null).canWrite).isFalse()
		assertThat(service.list(writer, placeId, null, null).writableVisits).isEmpty()
		val forVisitor = service.list(visitor, placeId, null, null)
		assertThat(forVisitor.canWrite).isTrue()
		assertThat(forVisitor.writableVisits.map { it.visitedAt }).containsExactly(LocalDateTime.of(2026, 11, 2, 10, 0))
		assertThat(service.list(stranger, placeId, null, null).canWrite).isFalse()
		assertThat(service.list(stranger, placeId, null, null).writableVisits).isEmpty()

		val revisit = fx.completion(writer, placeId, LocalDateTime.of(2026, 11, 5, 10, 0))
		val later = fx.completion(writer, placeId, LocalDateTime.of(2026, 11, 7, 10, 0))
		val withRevisits = service.list(writer, placeId, null, null)
		assertThat(withRevisits.canWrite).isTrue()
		assertThat(withRevisits.writableVisits.map { it.completionId }).containsExactly(later, revisit)
		assertThat(withRevisits.writableVisits.map { it.visitedAt })
			.containsExactly(LocalDateTime.of(2026, 11, 7, 10, 0), LocalDateTime.of(2026, 11, 5, 10, 0))

		clock.setKst(start.plusMinutes(minutes++))
		service.write(writer, revisit, "또 왔어요", null)
		val page = service.list(writer, placeId, null, null)
		assertThat(page.writableVisits.map { it.completionId }).containsExactly(later)
		assertThat(page.items.map { it.content }).containsExactly("또 왔어요", "좋아요")
		assertThat(page.items).allMatch { it.isMine }
		assertThat(page.totalCount).isEqualTo(2)
	}

	@Test
	@DisplayName("한줄평이 없는 장소: 빈 목록, 개수 0, 키워드 개수 없음")
	fun empty() {
		val page = service.list(fx.user(), placeId, null, null)

		assertThat(page.items).isEmpty()
		assertThat(page.totalCount).isZero()
		assertThat(page.tagCounts).isEmpty()
		assertThat(page.hasNext).isFalse()
		assertThat(page.nextCursor).isNull()
	}

	@Test
	@DisplayName("오류: size는 1~50이고 cursor는 1 이상(COMMON400), 없거나 비활성인 장소는 PLACE404")
	fun errors() {
		val viewer = fx.user()
		fun fields(block: () -> Unit): List<String> {
			var result = emptyList<String>()
			assertThatThrownBy(block).isInstanceOfSatisfying(BusinessException::class.java) {
				assertThat(it.errorCode).isEqualTo(CommonErrorCode.INVALID_INPUT)
				result = (it.data as ValidationErrors).errors.map { e -> e.field }
			}
			return result
		}
		assertThat(fields { service.list(viewer, placeId, null, 0) }).containsExactly("size")
		assertThat(fields { service.list(viewer, placeId, null, 51) }).containsExactly("size")
		assertThat(fields { service.list(viewer, placeId, 0, null) }).containsExactly("cursor")
		assertThat(service.list(viewer, placeId, null, 50).items).isEmpty()

		assertThatThrownBy { service.list(viewer, Long.MAX_VALUE, null, null) }
			.isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.errorCode).isEqualTo(PlaceErrorCode.PLACE_NOT_FOUND) }
		val closed = fx.place("CAFE", "닫은 곳", active = false)
		assertThatThrownBy { service.list(viewer, closed, null, null) }
			.isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.errorCode).isEqualTo(PlaceErrorCode.PLACE_NOT_FOUND) }
	}
}
