package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.review.dto.PlaceReviewItem
import com.bbolbbol.server.domain.review.dto.ReviewWriter
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.MutableClockConfig
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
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
 * 한줄평 목록의 쓴 사람 정보(shareProfile, writer, matchedInterests)와 "나와 취향이 비슷한 사람"(similarItems)(H2).
 * 쓴 사람 정보는 공개를 고른 한줄평에만 붙고, 값은 읽을 때의 회원 정보다. 비슷한 사람은 첫 쪽에서만, 쓴 사람마다 최신 하나씩 최대 3개다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(MutableClockConfig::class)
class PlaceReviewShareProfileListTest {

	@Autowired lateinit var service: PlaceReviewService
	@Autowired lateinit var clock: MutableClockConfig.MutableClock
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository
	@Autowired lateinit var entityManagerFactory: EntityManagerFactory

	private lateinit var fx: DbFixture
	private var placeId = 0L
	private val start: LocalDateTime = LocalDateTime.of(2026, 11, 10, 9, 0)
	private val firstVisit: LocalDateTime = LocalDateTime.of(2026, 10, 1, 10, 0)
	private var minutes = 0L
	private var visitDay = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		placeId = fx.place("HERITAGE", "궁")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	/** 온보딩 정보(연령대, 성별, 관심 카테고리 순서)를 가진 사용자. null은 미입력, "UNDISCLOSED"는 비공개다. */
	private fun person(nickname: String, ageGroup: String?, gender: String?, vararg interests: String): Long {
		val id = fx.user(nickname)
		fx.onboarding(id, ageGroup, gender, interests.toList())
		return id
	}

	/** 방문을 하나 만들고 한줄평을 쓴다(나중에 쓴 것이 id가 크다). 방문 날짜는 하루씩 밀어 겹치지 않게 한다. 반환값은 한줄평 id. */
	private fun review(userId: Long, content: String, share: Boolean, place: Long = placeId): Long {
		val visit = fx.completion(userId, place, firstVisit.plusDays(visitDay++))
		clock.setKst(start.plusMinutes(minutes++))
		return service.write(userId, visit, content, null, share).reviewId
	}

	private fun itemOf(viewer: Long, reviewId: Long): PlaceReviewItem =
		service.list(viewer, placeId, null, null).items.single { it.reviewId == reviewId }

	private fun similarIds(viewer: Long): List<Long> = service.list(viewer, placeId, null, null).similarItems.map { it.reviewId }

	private fun hide(reviewId: Long) {
		check(jdbc.update("UPDATE place_reviews SET hidden = TRUE, report_count = 3 WHERE id = ?", reviewId) == 1)
	}

	private fun withdraw(userId: Long) {
		check(jdbc.update("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP WHERE id = ?", userId) == 1)
	}

	// ---- 쓴 사람 정보(writer, matchedInterests)

	@Test
	@DisplayName("공개하지 않은 한줄평: shareProfile false, writer null, matchedInterests 빈 배열이다(관심사가 겹쳐도 쓰지 않는다)")
	fun notShared() {
		val id = review(person("공개안함", "TWENTIES", "MALE", "CAFE"), "좋아요", share = false)
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")

		val page = service.list(viewer, placeId, null, null)

		val item = page.items.single { it.reviewId == id }
		assertThat(item.shareProfile).isFalse()
		assertThat(item.writer).isNull()
		assertThat(item.matchedInterests).isEmpty()
		assertThat(page.similarItems).isEmpty()
	}

	@Test
	@DisplayName("공개한 한줄평: writer에 연령대, 성별, 관심 카테고리(온보딩 순서)를 회원 코드 그대로 담는다")
	fun shared() {
		val id = review(person("공개", "TWENTIES", "MALE", "HERITAGE", "CAFE"), "좋아요", share = true)

		val item = itemOf(fx.user(), id)

		assertThat(item.shareProfile).isTrue()
		assertThat(item.writer).isEqualTo(ReviewWriter("TWENTIES", "MALE", listOf("HERITAGE", "CAFE")))
		assertThat(item.nickname).isEqualTo("공개")
	}

	@Test
	@DisplayName("연령대나 성별을 비공개로 했거나 입력하지 않았으면 그 칸만 null이고 나머지는 그대로 준다")
	fun undisclosedFields() {
		val noAge = review(person("나이비공개", "UNDISCLOSED", "FEMALE", "PARK"), "하나", share = true)
		val noGender = review(person("성별비공개", "THIRTIES", "UNDISCLOSED"), "둘", share = true)
		val notEntered = review(person("미입력", null, null, "CAFE"), "셋", share = true)
		val viewer = fx.user()

		assertThat(itemOf(viewer, noAge).writer).isEqualTo(ReviewWriter(null, "FEMALE", listOf("PARK")))
		assertThat(itemOf(viewer, noGender).writer).isEqualTo(ReviewWriter("THIRTIES", null, emptyList()))
		assertThat(itemOf(viewer, notEntered).writer).isEqualTo(ReviewWriter(null, null, listOf("CAFE")))
	}

	@Test
	@DisplayName("공개했지만 보일 것이 하나도 없으면(모두 비공개이거나 온보딩 전) writer는 null이다. shareProfile은 저장한 값 그대로 true다")
	fun nothingToShow() {
		val allUndisclosed = review(person("다비공개", "UNDISCLOSED", "UNDISCLOSED"), "하나", share = true)
		val beforeOnboarding = review(person("온보딩전", null, null), "둘", share = true)
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")

		for (id in listOf(allUndisclosed, beforeOnboarding)) {
			val item = itemOf(viewer, id)
			assertThat(item.shareProfile).isTrue()
			assertThat(item.writer).isNull()
			assertThat(item.matchedInterests).isEmpty()
		}
	}

	@Test
	@DisplayName("탈퇴한 사람의 한줄평이 남아 있어도 writer는 null이고 비슷한 사람에도 나오지 않는다")
	fun withdrawnWriter() {
		val writer = person("떠난이", "TWENTIES", "MALE", "CAFE")
		val id = review(writer, "좋아요", share = true)
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")
		assertThat(itemOf(viewer, id).writer).isNotNull()
		assertThat(similarIds(viewer)).containsExactly(id)

		withdraw(writer)

		val page = service.list(viewer, placeId, null, null)
		val item = page.items.single()
		assertThat(item.nickname).isEqualTo(UserService.WITHDRAWN_NICKNAME)
		assertThat(item.shareProfile).isTrue()
		assertThat(item.writer).isNull()
		assertThat(item.matchedInterests).isEmpty()
		assertThat(page.similarItems).isEmpty()
	}

	@Test
	@DisplayName("내 한줄평도 같은 규칙이다: 공개한 것에만 writer가 붙고(남에게 보이는 대로), matchedInterests는 늘 빈 배열이다")
	fun mine() {
		val me = person("나", "TWENTIES", "FEMALE", "CAFE", "PARK")
		val shared = review(me, "공개", share = true)
		val notShared = review(me, "공개 안 함", share = false)

		val page = service.list(me, placeId, null, null)

		val sharedItem = page.items.single { it.reviewId == shared }
		assertThat(sharedItem.isMine).isTrue()
		assertThat(sharedItem.shareProfile).isTrue()
		assertThat(sharedItem.writer).isEqualTo(ReviewWriter("TWENTIES", "FEMALE", listOf("CAFE", "PARK")))
		assertThat(sharedItem.matchedInterests).isEmpty()
		val notSharedItem = page.items.single { it.reviewId == notShared }
		assertThat(notSharedItem.shareProfile).isFalse()
		assertThat(notSharedItem.writer).isNull()
		assertThat(notSharedItem.matchedInterests).isEmpty()
		assertThat(page.similarItems).isEmpty()
	}

	@Test
	@DisplayName("matchedInterests: 쓴 사람의 관심 카테고리 중 보는 사람과 겹치는 것을 쓴 사람의 온보딩 순서로 준다. 보는 사람에 따라 달라지고 writer는 같다")
	fun matchedInterests() {
		val id = review(person("글쓴이", "THIRTIES", "MALE", "PARK", "HERITAGE", "SHOPPING", "CAFE"), "좋아요", share = true)
		val viewer = person("보는이", "TWENTIES", "FEMALE", "CAFE", "LIBRARY", "HERITAGE")
		val noOverlap = person("안겹침", "TWENTIES", "FEMALE", "LIBRARY")
		val noInterests = person("관심없음", "THIRTIES", "MALE")

		assertThat(itemOf(viewer, id).matchedInterests).containsExactly("HERITAGE", "CAFE")
		assertThat(itemOf(noOverlap, id).matchedInterests).isEmpty()
		assertThat(itemOf(noInterests, id).matchedInterests).isEmpty()
		assertThat(itemOf(noOverlap, id).writer).isEqualTo(itemOf(viewer, id).writer)
		assertThat(itemOf(noOverlap, id).writer!!.interests).containsExactly("PARK", "HERITAGE", "SHOPPING", "CAFE")
	}

	@Test
	@DisplayName("공개되는 값은 쓸 때가 아니라 읽을 때의 회원 정보다: 쓴 사람이 온보딩을 고치면 바뀐 값이 보인다")
	fun readTimeProfile() {
		val writer = person("글쓴이", "TWENTIES", "MALE", "CAFE")
		val id = review(writer, "좋아요", share = true)
		val viewer = person("보는이", "TWENTIES", "MALE", "PARK")
		assertThat(itemOf(viewer, id).matchedInterests).isEmpty()
		assertThat(similarIds(viewer)).isEmpty()

		fx.onboarding(writer, "THIRTIES", "UNDISCLOSED", listOf("PARK", "CAFE"))

		val item = itemOf(viewer, id)
		assertThat(item.writer).isEqualTo(ReviewWriter("THIRTIES", null, listOf("PARK", "CAFE")))
		assertThat(item.matchedInterests).containsExactly("PARK")
		assertThat(similarIds(viewer)).containsExactly(id)
	}

	// ---- 나와 취향이 비슷한 사람(similarItems)

	@Test
	@DisplayName("비슷한 사람: 관심사가 안 겹치는 것, 공개하지 않은 것, 숨긴 것, 내 것, 탈퇴한 사람 것, 다른 장소 것은 빠진다. 목록(items)과 개수는 그대로다")
	fun similarExclusions() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE", "HERITAGE")
		val mine = review(viewer, "내 것", share = true)
		val noOverlap = review(person("안겹침", "TWENTIES", "MALE", "PARK"), "안 겹침", share = true)
		val notShared = review(person("공개안함", "TWENTIES", "MALE", "CAFE"), "공개 안 함", share = false)
		val hidden = review(person("숨김", "TWENTIES", "MALE", "CAFE"), "숨김", share = true)
		hide(hidden)
		val gone = person("떠난이", "TWENTIES", "MALE", "CAFE")
		val withdrawn = review(gone, "탈퇴", share = true)
		withdraw(gone)
		review(person("다른곳", "TWENTIES", "MALE", "CAFE"), "다른 장소", share = true, place = fx.place("CAFE", "카페"))
		val ok = review(person("비슷한이", "THIRTIES", "FEMALE", "HERITAGE"), "비슷", share = true)

		val page = service.list(viewer, placeId, null, null)

		val item = page.similarItems.single()
		assertThat(item.reviewId).isEqualTo(ok)
		assertThat(item.nickname).isEqualTo("비슷한이")
		assertThat(item.content).isEqualTo("비슷")
		assertThat(item.shareProfile).isTrue()
		assertThat(item.writer).isEqualTo(ReviewWriter("THIRTIES", "FEMALE", listOf("HERITAGE")))
		assertThat(item.matchedInterests).containsExactly("HERITAGE")
		assertThat(item.isMine).isFalse()
		assertThat(item.hidden).isFalse()
		assertThat(page.items.map { it.reviewId }).containsExactly(ok, withdrawn, notShared, noOverlap, mine)
		assertThat(page.totalCount).isEqualTo(5)
	}

	@Test
	@DisplayName("비슷한 사람 순위: 겹침 2개 > 겹침 1개 + 같은 연령대 > 겹침 1개, 같으면 최신순이고 3개까지만 준다. 연령대 점수는 둘 다 공개했을 때만 있다")
	fun similarRanking() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE", "HERITAGE")
		val undisclosedAge = review(person("나이비공개", "UNDISCLOSED", "MALE", "CAFE"), "겹침 1개, 연령대 비공개", share = true)
		val oneSameAge = review(person("같은나이", "TWENTIES", "FEMALE", "PARK", "CAFE"), "겹침 1개, 같은 연령대", share = true)
		val two = review(person("둘겹침", "FORTIES", "FEMALE", "HERITAGE", "CAFE"), "겹침 2개", share = true)
		val oneNewer = review(person("나중", "THIRTIES", "MALE", "HERITAGE"), "겹침 1개, 가장 최신", share = true)

		val similar = service.list(viewer, placeId, null, null).similarItems

		assertThat(similar.map { it.reviewId }).containsExactly(two, oneSameAge, oneNewer)
		assertThat(similar.map { it.matchedInterests }).containsExactly(listOf("HERITAGE", "CAFE"), listOf("CAFE"), listOf("HERITAGE"))

		// 보는 사람이 연령대를 비공개로 하면 연령대 점수가 없다: 겹침 1개끼리는 최신순이고, 연령대가 둘 다 비공개인 것도 점수를 받지 않는다
		fx.onboarding(viewer, "UNDISCLOSED", "MALE", listOf("CAFE", "HERITAGE"))
		assertThat(similarIds(viewer)).containsExactly(two, oneNewer, oneSameAge).doesNotContain(undisclosedAge)
	}

	@Test
	@DisplayName("비슷한 사람은 첫 쪽에서만 주고 쪽 크기와 상관없다. 목록(items)과 겹쳐도 그대로 두고, 개수와 커서는 바뀌지 않는다")
	fun similarOnFirstPageOnly() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")
		val older = review(person("먼저", "TWENTIES", "MALE", "CAFE"), "첫째", share = true)
		val newer = review(person("나중", "THIRTIES", "MALE", "CAFE"), "둘째", share = true)

		val first = service.list(viewer, placeId, null, 1)

		assertThat(first.items.map { it.reviewId }).containsExactly(newer)
		assertThat(first.similarItems.map { it.reviewId }).containsExactly(older, newer)
		assertThat(first.similarItems.last()).isEqualTo(first.items.single())
		// 목록 쪽에 없는 한줄평(older)도 방문 시각과 내용이 채워진다
		assertThat(first.similarItems.first().visitedAt).isEqualTo(firstVisit)
		assertThat(first.similarItems.first().content).isEqualTo("첫째")
		assertThat(first.hasNext).isTrue()
		assertThat(first.nextCursor).isEqualTo(newer)
		assertThat(first.totalCount).isEqualTo(2)

		val next = service.list(viewer, placeId, first.nextCursor, 1)

		assertThat(next.items.map { it.reviewId }).containsExactly(older)
		assertThat(next.similarItems).isEmpty()
		// 다음 쪽의 한 줄에도 쓴 사람 정보와 겹친 관심사는 붙는다
		assertThat(next.items.single().writer).isEqualTo(ReviewWriter("TWENTIES", "MALE", listOf("CAFE")))
		assertThat(next.items.single().matchedInterests).containsExactly("CAFE")
		assertThat(next.hasNext).isFalse()
		assertThat(next.totalCount).isEqualTo(2)
	}

	@Test
	@DisplayName("보는 사람의 관심 카테고리가 없으면 비슷한 사람은 빈 배열이다(연령대가 같아도). 쓴 사람 정보는 그대로 보인다")
	fun viewerWithoutInterests() {
		review(person("글쓴이", "TWENTIES", "MALE", "CAFE"), "좋아요", share = true)
		val noInterests = person("관심없음", "TWENTIES", "MALE")
		val beforeOnboarding = fx.user("온보딩전", onboarded = false)

		for (viewer in listOf(noInterests, beforeOnboarding)) {
			val page = service.list(viewer, placeId, null, null)
			assertThat(page.similarItems).isEmpty()
			assertThat(page.items.single().writer).isEqualTo(ReviewWriter("TWENTIES", "MALE", listOf("CAFE")))
			assertThat(page.items.single().matchedInterests).isEmpty()
		}
	}

	@Test
	@DisplayName("한 사람이 여러 방문으로 썼으면 가장 최신 하나만 나온다. 최신 것을 공개하지 않았거나 숨겨졌으면 그다음 최신의 공개 한줄평이 나온다")
	fun similarLatestPerWriter() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE", "HERITAGE")
		val regular = person("단골", "TWENTIES", "MALE", "CAFE", "HERITAGE")
		review(regular, "첫 방문", share = true)
		val second = review(regular, "두 번째", share = true)
		val other = review(person("다른이", "THIRTIES", "FEMALE", "CAFE"), "한 번", share = true)
		val third = review(regular, "세 번째", share = true)

		assertThat(similarIds(viewer)).containsExactly(third, other)

		review(regular, "네 번째(공개 안 함)", share = false)
		assertThat(similarIds(viewer)).containsExactly(third, other)

		hide(third)
		assertThat(similarIds(viewer)).containsExactly(second, other)
	}

	@Test
	@DisplayName("목록(items)에 없고 비슷한 사람(similarItems)에만 나온 한줄평도 키워드, 사진, 방문 시각, 쓴 사람 정보가 채워지고 다음 쪽에서 받는 값과 같다")
	fun similarOnlyItemIsComplete() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")
		val writer = person("비슷한이", "TWENTIES", "FEMALE", "PARK", "CAFE")
		val visitedAt = firstVisit.plusDays(visitDay++)
		val visit = fx.completion(writer, placeId, visitedAt)
		clock.setKst(start.plusMinutes(minutes++))
		val similar = service.write(writer, visit, null, listOf("QUIET", "COZY"), shareProfile = true).reviewId
		check(jdbc.update("UPDATE place_reviews SET photo_key = ? WHERE id = ?", "reviews/similar-only.jpg", similar) == 1)
		val newer = review(person("공개안함", "TWENTIES", "MALE", "CAFE"), "최신", share = false)

		val page = service.list(viewer, placeId, null, 1)

		assertThat(page.items.map { it.reviewId }).containsExactly(newer)
		val item = page.similarItems.single()
		assertThat(item.reviewId).isEqualTo(similar)
		assertThat(item.content).isNull()
		assertThat(item.tags.map { it.code }).containsExactly("COZY", "QUIET")
		assertThat(item.photoUrl).endsWith("/files/reviews/similar-only.jpg")
		assertThat(item.visitedAt).isEqualTo(visitedAt)
		assertThat(item.nickname).isEqualTo("비슷한이")
		assertThat(item.shareProfile).isTrue()
		assertThat(item.writer).isEqualTo(ReviewWriter("TWENTIES", "FEMALE", listOf("PARK", "CAFE")))
		assertThat(item.matchedInterests).containsExactly("CAFE")
		assertThat(item.isMine).isFalse()
		assertThat(item.hidden).isFalse()
		// 다음 쪽에서 목록(items)으로 받을 때와 모든 칸이 같다
		assertThat(service.list(viewer, placeId, page.nextCursor, 1).items.single()).isEqualTo(item)
	}

	@Test
	@DisplayName("비슷한 사람 후보는 공개 한줄평 중 최신 100개까지다: 101번째(가장 오래된 것)는 순위가 높아도 빠지고, 하나가 숨겨져 100개 안에 들면 나온다")
	fun similarScanLimit() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")
		// 같은 연령대라 점수가 더 높지만(3점) 가장 오래된 공개 한줄평이다
		val oldest = review(person("오래된이", "TWENTIES", "MALE", "CAFE"), "가장 오래됨", share = true)
		val regular = person("단골", "THIRTIES", "FEMALE", "CAFE")
		val regularIds = bulkSharedReviews(regular, PlaceReviewService.SIMILAR_SCAN_LIMIT)
		// 공개하지 않은 한줄평은 100개에 세지 않는다
		review(person("공개안함", "TWENTIES", "MALE", "CAFE"), "공개 안 함", share = false)

		// 단골의 공개 한줄평 100개가 후보를 다 채워 oldest는 후보에 들지 못한다(단골은 최신 하나로 줄어 한 칸)
		assertThat(similarIds(viewer)).containsExactly(regularIds.last())

		// 단골의 최신 하나가 숨겨지면 후보 100개 안에 oldest가 들어온다
		hide(regularIds.last())
		assertThat(similarIds(viewer)).containsExactly(oldest, regularIds[regularIds.size - 2])
	}

	/**
	 * 한 사람이 이 장소를 [count]번 방문해 모두 공개 한줄평을 쓴 데이터를 JDBC로 한꺼번에 넣는다(서비스로 하나씩 쓰면 느리다).
	 * 그 사람의 이 장소 한줄평 id를 오래된 순으로 돌려준다.
	 */
	private fun bulkSharedReviews(userId: Long, count: Int): List<Long> {
		val firstDay = firstVisit.plusDays(visitDay)
		visitDay += count
		jdbc.batchUpdate(
			"INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point, lat, lng, accuracy_m) " +
				"VALUES (?, ?, ?, ?, FALSE, 100, 37.58, 126.98, 5.0)",
			(0 until count).map { val at = firstDay.plusDays(it.toLong()); arrayOf<Any>(userId, placeId, at.toLocalDate(), at) },
		)
		val completionIds = jdbc.queryForList(
			"SELECT id FROM completions WHERE user_id = ? AND place_id = ? ORDER BY id", Long::class.java, userId, placeId,
		).map { it!! }
		check(completionIds.size == count)
		val at = start.plusMinutes(minutes++)
		jdbc.batchUpdate(
			"INSERT INTO place_reviews (user_id, place_id, completion_id, content, created_at, updated_at, share_profile) VALUES (?, ?, ?, ?, ?, ?, TRUE)",
			completionIds.mapIndexed { i, completionId -> arrayOf<Any>(userId, placeId, completionId, "방문 $i", at, at) },
		)
		return jdbc.queryForList("SELECT id FROM place_reviews WHERE user_id = ? AND place_id = ? ORDER BY id", Long::class.java, userId, placeId)
			.map { it!! }
	}

	@Test
	@DisplayName("쓴 사람과 후보가 늘어도 목록 한 번에 쓰는 쿼리 수는 같다(프로필과 방문 시각을 묶어 읽는다, N+1 없음)")
	fun noNPlusOne() {
		val viewer = person("보는이", "TWENTIES", "MALE", "CAFE")
		repeat(2) { review(person("적음$it", "TWENTIES", "MALE", "CAFE"), "좋아요 $it", share = true) }
		service.list(viewer, placeId, null, null) // 처음 한 번에만 드는 쿼리가 있어도 비교에 섞이지 않게 먼저 한 번 부른다
		val few = statementsOf { service.list(viewer, placeId, null, null) }

		repeat(6) { review(person("많음$it", "THIRTIES", "FEMALE", "CAFE", "PARK"), "좋아요 $it", share = it % 2 == 0) }
		val many = statementsOf { service.list(viewer, placeId, null, null) }

		assertThat(service.list(viewer, placeId, null, null).items).hasSize(8)
		assertThat(few).isPositive()
		assertThat(many).isEqualTo(few)
	}

	/** block이 DB에 보낸 SQL 문 수(Hibernate 통계). */
	private fun statementsOf(block: () -> Unit): Long {
		val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
		statistics.isStatisticsEnabled = true
		try {
			statistics.clear()
			block()
			return statistics.prepareStatementCount
		} finally {
			statistics.isStatisticsEnabled = false
		}
	}
}
