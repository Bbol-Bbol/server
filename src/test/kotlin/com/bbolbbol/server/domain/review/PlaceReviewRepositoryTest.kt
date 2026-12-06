package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.entity.PlaceReview
import com.bbolbbol.server.domain.review.entity.ReviewTag
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.DbFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.Pageable
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDateTime

/**
 * place_reviews 스키마(한줄평)와 엔티티, 리포지토리 확인(H2). 컨텍스트가 뜨면 Hibernate validate(엔티티와 DDL 일치)도 통과한 것이다.
 * 제약 위반을 실제로 일으키므로 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
class PlaceReviewRepositoryTest {

	@Autowired lateinit var reviews: PlaceReviewRepository
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var me = 0L
	private var other = 0L
	private var placeId = 0L
	private val noon: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		me = fx.user()
		other = fx.user()
		placeId = fx.place("HERITAGE", "궁")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun save(
		user: Long = me,
		place: Long = placeId,
		content: String? = "아침에 가면 한적해요",
		tags: Set<ReviewTag> = emptySet(),
		at: LocalDateTime = noon,
	): PlaceReview =
		reviews.saveAndFlush(PlaceReview(userId = user, placeId = place, content = content, tags = tags.toMutableSet(), createdAt = at, updatedAt = at))

	private fun tagRows(): Int = jdbc.queryForObject("SELECT COUNT(*) FROM place_review_tags", Int::class.java)!!

	@Test
	@DisplayName("저장하고 (사용자, 장소)로 찾는다")
	fun saveAndFind() {
		val saved = save()

		val found = reviews.findByUserIdAndPlaceId(me, placeId)!!

		assertThat(found.id).isEqualTo(saved.id)
		assertThat(found.content).isEqualTo("아침에 가면 한적해요")
		assertThat(found.createdAt).isEqualTo(noon)
		assertThat(found.updatedAt).isEqualTo(noon)
		assertThat(reviews.findByUserIdAndPlaceId(other, placeId)).isNull()
	}

	@Test
	@DisplayName("한 사람은 한 장소에 하나만 쓴다(DB 유니크)")
	fun oneReviewPerUserAndPlace() {
		save()

		assertThrows<DataIntegrityViolationException> { save(content = "두 번째") }
	}

	@Test
	@DisplayName("내용은 100자까지 저장된다(101자는 DB가 막는다)")
	fun contentLength() {
		save(content = "가".repeat(100))

		assertThrows<DataIntegrityViolationException> { save(user = other, content = "가".repeat(101)) }
	}

	@Test
	@DisplayName("고치면 내용과 수정 시각이 바뀌고 작성 시각은 그대로다")
	fun edit() {
		val saved = save()

		saved.edit("주말엔 붐벼요", emptySet(), noon.plusHours(3))
		reviews.saveAndFlush(saved)

		val found = reviews.findByUserIdAndPlaceId(me, placeId)!!
		assertThat(found.content).isEqualTo("주말엔 붐벼요")
		assertThat(found.createdAt).isEqualTo(noon)
		assertThat(found.updatedAt).isEqualTo(noon.plusHours(3))
	}

	@Test
	@DisplayName("장소별 목록: 최신순(id 내림차순), cursor보다 작은 id만, 그 장소 것만")
	fun pageByPlace() {
		val otherPlace = fx.place("CAFE", "카페")
		val third = fx.user()
		val a = save(user = me)
		val b = save(user = other)
		val c = save(user = third)
		save(user = me, place = otherPlace)

		val first = reviews.findPage(placeId, Long.MAX_VALUE, Pageable.ofSize(2))
		assertThat(first.map { it.id }).containsExactly(c.id, b.id)

		val next = reviews.findPage(placeId, b.id!!, Pageable.ofSize(2))
		assertThat(next.map { it.id }).containsExactly(a.id)
		assertThat(reviews.countVisibleByPlaceId(placeId)).isEqualTo(3)
	}

	@Test
	@DisplayName("숨긴 한줄평은 장소별 목록, 개수, 키워드 개수에서 빠진다(쓴 사람 찾기는 된다)")
	fun hiddenExcluded() {
		val shown = save(user = me, tags = setOf(ReviewTag.COZY))
		val hidden = save(user = other, tags = setOf(ReviewTag.COZY, ReviewTag.QUIET))
		jdbc.update("UPDATE place_reviews SET hidden = TRUE, report_count = 3 WHERE id = ?", hidden.id)

		assertThat(reviews.findPage(placeId, Long.MAX_VALUE, Pageable.ofSize(10)).map { it.id }).containsExactly(shown.id)
		assertThat(reviews.countVisibleByPlaceId(placeId)).isEqualTo(1)
		assertThat(reviews.countTagsByPlaceId(placeId).map { it.tag to it.count }).containsExactly(ReviewTag.COZY to 1L)
		val found = reviews.findByUserIdAndPlaceId(other, placeId)!!
		assertThat(found.hidden).isTrue()
		assertThat(found.reportCount).isEqualTo(3)
	}

	@Test
	@DisplayName("사진은 선택이다: 없으면 null, 붙이면 key가 저장되고 다시 떼면 null이다")
	fun optionalPhoto() {
		val saved = save()
		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)!!.photoKey).isNull()

		saved.attachPhoto("reviews/a.jpg", noon.plusMinutes(5))
		reviews.saveAndFlush(saved)
		val withPhoto = reviews.findByUserIdAndPlaceId(me, placeId)!!
		assertThat(withPhoto.photoKey).isEqualTo("reviews/a.jpg")
		assertThat(withPhoto.updatedAt).isEqualTo(noon.plusMinutes(5))

		withPhoto.detachPhoto(noon.plusMinutes(10))
		reviews.saveAndFlush(withPhoto)
		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)!!.photoKey).isNull()
	}

	@Test
	@DisplayName("같은 사진 key는 두 한줄평에 붙을 수 없다(사진 없는 한줄평은 여럿이어도 된다)")
	fun photoKeyUnique() {
		save(user = me)
		save(user = other)
		val third = fx.user()
		reviews.saveAndFlush(
			PlaceReview(userId = third, placeId = placeId, content = "a", createdAt = noon, updatedAt = noon).also { it.attachPhoto("reviews/same.jpg", noon) },
		)

		val fourth = fx.user()
		assertThrows<DataIntegrityViolationException> {
			reviews.saveAndFlush(
				PlaceReview(userId = fourth, placeId = placeId, content = "b", createdAt = noon, updatedAt = noon).also { it.attachPhoto("reviews/same.jpg", noon) },
			)
		}
	}

	@Test
	@DisplayName("탈퇴 정리용: 그 사람 한줄평의 id와 사진 key(없으면 null)를 모으고, 한줄평이 남은 사용자를 고른다")
	fun refsOfUser() {
		val otherPlace = fx.place("CAFE", "카페")
		val withPhoto = save(user = me).also { it.attachPhoto("reviews/mine.jpg", noon); reviews.saveAndFlush(it) }
		val noPhoto = save(user = me, place = otherPlace)
		save(user = other).also { it.attachPhoto("reviews/theirs.jpg", noon); reviews.saveAndFlush(it) }
		val nobody = fx.user()

		assertThat(reviews.findRefsByUserId(me).map { it.id to it.photoKey as String? })
			.containsExactlyInAnyOrder(withPhoto.id!! to "reviews/mine.jpg", noPhoto.id!! to null)
		assertThat(reviews.findUserIdsWithReviews(listOf(me, nobody))).containsExactly(me)
	}

	@Test
	@DisplayName("고른 한줄평만 한 번에 지운다(탈퇴용). 다른 것은 남는다")
	fun deleteByIds() {
		val otherPlace = fx.place("CAFE", "카페")
		val a = save(user = me)
		val b = save(user = me, place = otherPlace)
		save(user = other)

		assertThat(reviews.deleteAllByIdIn(listOf(a.id!!, b.id!!))).isEqualTo(2)

		assertThat(reviews.findByUserIdAndPlaceId(me, placeId)).isNull()
		assertThat(reviews.findByUserIdAndPlaceId(other, placeId)).isNotNull()
	}

	@Test
	@DisplayName("키워드를 함께 저장하고 (사용자, 장소)로 찾을 때 같이 읽는다")
	fun saveWithTags() {
		save(tags = setOf(ReviewTag.COZY, ReviewTag.FAMILY))

		val found = reviews.findByUserIdAndPlaceId(me, placeId)!!

		assertThat(found.tags).containsExactlyInAnyOrder(ReviewTag.COZY, ReviewTag.FAMILY)
		assertThat(tagRows()).isEqualTo(2)
	}

	@Test
	@DisplayName("키워드만 고르면 내용은 비어 있어도 된다(null)")
	fun contentOptionalWithTags() {
		save(content = null, tags = setOf(ReviewTag.QUIET))

		val found = reviews.findByUserIdAndPlaceId(me, placeId)!!

		assertThat(found.content).isNull()
		assertThat(found.tags).containsExactly(ReviewTag.QUIET)
	}

	@Test
	@DisplayName("고치면 키워드가 새 목록으로 바뀐다(빠진 것은 지워지고 새것은 더해진다)")
	fun editReplacesTags() {
		val saved = save(tags = setOf(ReviewTag.COZY, ReviewTag.FAMILY))

		saved.edit(null, setOf(ReviewTag.FAMILY, ReviewTag.NIGHT), noon.plusHours(1))
		reviews.saveAndFlush(saved)

		val found = reviews.findByUserIdAndPlaceId(me, placeId)!!
		assertThat(found.content).isNull()
		assertThat(found.tags).containsExactlyInAnyOrder(ReviewTag.FAMILY, ReviewTag.NIGHT)
		assertThat(found.updatedAt).isEqualTo(noon.plusHours(1))
		assertThat(tagRows()).isEqualTo(2)
	}

	@Test
	@DisplayName("장소별 키워드 개수: 그 장소 한줄평만 센다(정렬은 서비스가 한다)")
	fun tagCountsByPlace() {
		val otherPlace = fx.place("CAFE", "카페")
		val third = fx.user()
		save(user = me, tags = setOf(ReviewTag.COZY, ReviewTag.FAMILY))
		save(user = other, tags = setOf(ReviewTag.COZY, ReviewTag.QUIET))
		save(user = third, tags = setOf(ReviewTag.COZY))
		save(user = me, place = otherPlace, tags = setOf(ReviewTag.FAMILY, ReviewTag.QUIET))

		val counts = reviews.countTagsByPlaceId(placeId)

		assertThat(counts.map { it.tag to it.count }).containsExactlyInAnyOrder(
			ReviewTag.COZY to 3L,
			ReviewTag.QUIET to 1L,
			ReviewTag.FAMILY to 1L,
		)
	}

	@Test
	@DisplayName("한줄평을 지우면 키워드 행도 지워진다(엔티티 삭제와 탈퇴용 일괄 삭제 모두)")
	fun tagsRemovedWithReview() {
		val otherPlace = fx.place("CAFE", "카페")
		val mine = save(user = me, tags = setOf(ReviewTag.COZY))
		save(user = me, place = otherPlace, tags = setOf(ReviewTag.QUIET, ReviewTag.SOLO))
		save(user = other, tags = setOf(ReviewTag.KIND))

		reviews.delete(mine)
		reviews.flush()
		assertThat(tagRows()).isEqualTo(3)

		val remaining = reviews.findByUserIdAndPlaceId(me, otherPlace)!!
		assertThat(reviews.deleteAllByIdIn(listOf(remaining.id!!))).isEqualTo(1)
		assertThat(tagRows()).isEqualTo(1)
	}

	@Test
	@DisplayName("같은 키워드는 한 한줄평에 두 번 저장되지 않는다(DB 기본키)")
	fun duplicateTagRejected() {
		val saved = save(tags = setOf(ReviewTag.COZY))

		assertThrows<DataIntegrityViolationException> {
			jdbc.update("INSERT INTO place_review_tags (review_id, tag_code) VALUES (?, ?)", saved.id, "COZY")
		}
	}
}
