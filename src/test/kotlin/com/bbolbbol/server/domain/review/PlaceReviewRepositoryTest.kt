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

	private var visitDay = 0L

	/** 방문 기록(도착 인증)을 하나 만든다. 같은 사람, 같은 장소라도 날짜를 하루씩 밀어 겹치지 않게 한다. */
	private fun visit(user: Long = me, place: Long = placeId): Long = fx.completion(user, place, noon.minusDays(++visitDay))

	private fun save(
		user: Long = me,
		place: Long = placeId,
		content: String? = "아침에 가면 한적해요",
		tags: Set<ReviewTag> = emptySet(),
		at: LocalDateTime = noon,
		completionId: Long = visit(user, place),
		shareProfile: Boolean = false,
	): PlaceReview =
		reviews.saveAndFlush(
			PlaceReview(
				userId = user, placeId = place, completionId = completionId,
				content = content, tags = tags.toMutableSet(), createdAt = at, updatedAt = at, shareProfile = shareProfile,
			),
		)

	private fun tagRows(): Int = jdbc.queryForObject("SELECT COUNT(*) FROM place_review_tags", Int::class.java)!!

	@Test
	@DisplayName("저장하고 id로 찾는다. 방문 기록 id가 같이 저장된다")
	fun saveAndFind() {
		val visitId = visit()
		val saved = save(completionId = visitId)

		val found = reviews.findWithTagsById(saved.id!!)!!

		assertThat(found.completionId).isEqualTo(visitId)
		assertThat(found.content).isEqualTo("아침에 가면 한적해요")
		assertThat(found.createdAt).isEqualTo(noon)
		assertThat(found.updatedAt).isEqualTo(noon)
		assertThat(reviews.existsByCompletionId(visitId)).isTrue()
		assertThat(reviews.existsByCompletionId(visit())).isFalse()
	}

	@Test
	@DisplayName("한 방문에는 하나만 쓴다(DB 유니크). 같은 사람이 같은 장소를 다시 방문하면 또 쓸 수 있다")
	fun oneReviewPerVisit() {
		val visitId = visit()
		save(completionId = visitId)

		assertThrows<DataIntegrityViolationException> { save(content = "두 번째", completionId = visitId) }
		save(content = "재방문")
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM place_reviews WHERE user_id = ?", Int::class.java, me)).isEqualTo(2)
	}

	@Test
	@DisplayName("방문 기록이 없는 id로는 저장할 수 없다(DB 외래 키)")
	fun completionMustExist() {
		assertThrows<DataIntegrityViolationException> { save(completionId = Long.MAX_VALUE) }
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

		val found = reviews.findWithTagsById(saved.id!!)!!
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

		val first = reviews.findPage(placeId, other, Long.MAX_VALUE, Pageable.ofSize(2))
		assertThat(first.map { it.id }).containsExactly(c.id, b.id)

		val next = reviews.findPage(placeId, other, b.id!!, Pageable.ofSize(2))
		assertThat(next.map { it.id }).containsExactly(a.id)
		assertThat(reviews.countVisibleByPlaceId(placeId)).isEqualTo(3)
	}

	@Test
	@DisplayName("숨긴 한줄평은 다른 사람의 장소별 목록, 개수, 키워드 개수에서 빠진다. 쓴 사람의 목록에는 남는다")
	fun hiddenExcluded() {
		val shown = save(user = me, tags = setOf(ReviewTag.COZY))
		val hidden = save(user = other, tags = setOf(ReviewTag.COZY, ReviewTag.QUIET))
		jdbc.update("UPDATE place_reviews SET hidden = TRUE, report_count = 3 WHERE id = ?", hidden.id)

		assertThat(reviews.findPage(placeId, me, Long.MAX_VALUE, Pageable.ofSize(10)).map { it.id }).containsExactly(shown.id)
		assertThat(reviews.findPage(placeId, other, Long.MAX_VALUE, Pageable.ofSize(10)).map { it.id }).containsExactly(hidden.id, shown.id)
		assertThat(reviews.countVisibleByPlaceId(placeId)).isEqualTo(1)
		assertThat(reviews.countTagsByPlaceId(placeId).map { it.tag to it.count }).containsExactly(ReviewTag.COZY to 1L)
		val found = reviews.findWithTagsById(hidden.id!!)!!
		assertThat(found.hidden).isTrue()
		assertThat(found.reportCount).isEqualTo(3)
	}

	@Test
	@DisplayName("쓴 사람 정보 공개 여부: 기본은 false이고(생성자, DB 기본값), 저장한 값을 읽는다. 고치면서 주지 않으면 false로 돌아간다")
	fun shareProfileColumn() {
		val byDefault = reviews.saveAndFlush(
			PlaceReview(userId = me, placeId = placeId, completionId = visit(), content = "공개 여부 없이", createdAt = noon, updatedAt = noon),
		)
		val shared = save(user = other, shareProfile = true)
		// 이 칸을 모르는 SQL(예전 방식)로 넣은 행은 DB 기본값 FALSE가 된다
		val rawVisit = visit()
		jdbc.update(
			"INSERT INTO place_reviews (user_id, place_id, completion_id, content, created_at, updated_at) VALUES (?, ?, ?, '칸 없이 넣음', ?, ?)",
			me, placeId, rawVisit, noon, noon,
		)
		val raw = jdbc.queryForObject("SELECT id FROM place_reviews WHERE completion_id = ?", Long::class.java, rawVisit)!!

		assertThat(reviews.findWithTagsById(byDefault.id!!)!!.shareProfile).isFalse()
		assertThat(reviews.findWithTagsById(shared.id!!)!!.shareProfile).isTrue()
		assertThat(reviews.findWithTagsById(raw)!!.shareProfile).isFalse()

		shared.edit("고침", emptySet(), noon.plusHours(1), shareProfile = true)
		reviews.saveAndFlush(shared)
		assertThat(reviews.findWithTagsById(shared.id!!)!!.shareProfile).isTrue()
		shared.edit("또 고침", emptySet(), noon.plusHours(2))
		reviews.saveAndFlush(shared)
		assertThat(reviews.findWithTagsById(shared.id!!)!!.shareProfile).isFalse()
	}

	@Test
	@DisplayName("비슷한 사람 후보: 이 장소의 숨기지 않은, 쓴 사람 정보를 공개한, 남의 한줄평만 최신순으로 정한 개수까지 읽는다")
	fun sharedByOthers() {
		val otherPlace = fx.place("CAFE", "카페")
		val third = fx.user()
		val fourth = fx.user()
		val oldest = save(user = other, shareProfile = true)
		save(user = me, shareProfile = true) // 보는 사람(me)의 것
		save(user = third, shareProfile = false) // 공개 안 함
		val hidden = save(user = third, shareProfile = true)
		jdbc.update("UPDATE place_reviews SET hidden = TRUE, report_count = 3 WHERE id = ?", hidden.id)
		save(user = fourth, place = otherPlace, shareProfile = true) // 다른 장소
		val middle = save(user = fourth, shareProfile = true)
		val newest = save(user = other, shareProfile = true) // 같은 사람이 다시 쓴 것도 후보다(한 사람당 하나로 줄이는 일은 서비스가 한다)

		assertThat(reviews.findSharedByOthers(placeId, me, Pageable.ofSize(10)).map { it.id }).containsExactly(newest.id, middle.id, oldest.id)
		assertThat(reviews.findSharedByOthers(placeId, me, Pageable.ofSize(2)).map { it.id }).containsExactly(newest.id, middle.id)
		// 보는 사람이 달라지면 그 사람의 것이 빠지고 me의 것이 들어온다
		assertThat(reviews.findSharedByOthers(placeId, other, Pageable.ofSize(10)).map { it.userId }).containsExactly(fourth, me)
		assertThat(reviews.findSharedByOthers(otherPlace, me, Pageable.ofSize(10)).map { it.userId }).containsExactly(fourth)
	}

	@Test
	@DisplayName("사진은 선택이다: 없으면 null, 붙이면 key가 저장되고 다시 떼면 null이다")
	fun optionalPhoto() {
		val saved = save()
		assertThat(reviews.findWithTagsById(saved.id!!)!!.photoKey).isNull()

		saved.attachPhoto("reviews/a.jpg", noon.plusMinutes(5))
		reviews.saveAndFlush(saved)
		val withPhoto = reviews.findWithTagsById(saved.id!!)!!
		assertThat(withPhoto.photoKey).isEqualTo("reviews/a.jpg")
		assertThat(withPhoto.updatedAt).isEqualTo(noon.plusMinutes(5))

		withPhoto.detachPhoto(noon.plusMinutes(10))
		reviews.saveAndFlush(withPhoto)
		assertThat(reviews.findWithTagsById(saved.id!!)!!.photoKey).isNull()
	}

	@Test
	@DisplayName("같은 사진 key는 두 한줄평에 붙을 수 없다(사진 없는 한줄평은 여럿이어도 된다)")
	fun photoKeyUnique() {
		save(user = me)
		save(user = other)
		save(user = fx.user()).also { it.attachPhoto("reviews/same.jpg", noon); reviews.saveAndFlush(it) }

		val fourth = save(user = fx.user())
		assertThrows<DataIntegrityViolationException> {
			fourth.attachPhoto("reviews/same.jpg", noon)
			reviews.saveAndFlush(fourth)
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
		val c = save(user = other)

		assertThat(reviews.deleteAllByIdIn(listOf(a.id!!, b.id!!))).isEqualTo(2)

		assertThat(reviews.findWithTagsById(a.id!!)).isNull()
		assertThat(reviews.findWithTagsById(c.id!!)).isNotNull()
	}

	@Test
	@DisplayName("키워드를 함께 저장하고 id로 찾을 때 같이 읽는다")
	fun saveWithTags() {
		val saved = save(tags = setOf(ReviewTag.COZY, ReviewTag.FAMILY))

		val found = reviews.findWithTagsById(saved.id!!)!!

		assertThat(found.tags).containsExactlyInAnyOrder(ReviewTag.COZY, ReviewTag.FAMILY)
		assertThat(tagRows()).isEqualTo(2)
	}

	@Test
	@DisplayName("키워드만 고르면 내용은 비어 있어도 된다(null)")
	fun contentOptionalWithTags() {
		val saved = save(content = null, tags = setOf(ReviewTag.QUIET))

		val found = reviews.findWithTagsById(saved.id!!)!!

		assertThat(found.content).isNull()
		assertThat(found.tags).containsExactly(ReviewTag.QUIET)
	}

	@Test
	@DisplayName("고치면 키워드가 새 목록으로 바뀐다(빠진 것은 지워지고 새것은 더해진다)")
	fun editReplacesTags() {
		val saved = save(tags = setOf(ReviewTag.COZY, ReviewTag.FAMILY))

		saved.edit(null, setOf(ReviewTag.FAMILY, ReviewTag.NIGHT), noon.plusHours(1))
		reviews.saveAndFlush(saved)

		val found = reviews.findWithTagsById(saved.id!!)!!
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
		val remaining = save(user = me, place = otherPlace, tags = setOf(ReviewTag.QUIET, ReviewTag.SOLO))
		save(user = other, tags = setOf(ReviewTag.KIND))

		reviews.delete(mine)
		reviews.flush()
		assertThat(tagRows()).isEqualTo(3)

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
