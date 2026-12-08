package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.review.service.SimilarReviewPicker
import com.bbolbbol.server.domain.review.service.SimilarReviewPicker.Candidate
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * "나와 취향이 비슷한 사람" 고르기(순수 계산): 관심 카테고리가 하나 이상 겹쳐야 하고,
 * 순위는 겹친 수 x 2 + (연령대가 같고 둘 다 공개면 1)이 큰 순, 같으면 한줄평 id가 큰 순이다. 쓴 사람마다 최신 하나만 남긴다.
 */
class SimilarReviewPickerTest {

	private val viewerInterests = listOf("CAFE", "HERITAGE")

	private fun pick(vararg candidates: Candidate, age: String? = "TWENTIES", interests: List<String> = viewerInterests, limit: Int = 3) =
		SimilarReviewPicker.pick(candidates.toList(), age, interests, limit)

	@Test
	@DisplayName("겹친 관심사: 쓴 사람의 온보딩 순서대로 준다. 겹치는 것이 없으면 빈 목록")
	fun matched() {
		assertThat(SimilarReviewPicker.matched(listOf("PARK", "HERITAGE", "SHOPPING", "CAFE"), viewerInterests)).containsExactly("HERITAGE", "CAFE")
		assertThat(SimilarReviewPicker.matched(listOf("PARK"), viewerInterests)).isEmpty()
		assertThat(SimilarReviewPicker.matched(emptyList(), viewerInterests)).isEmpty()
		assertThat(SimilarReviewPicker.matched(listOf("CAFE"), emptyList())).isEmpty()
	}

	@Test
	@DisplayName("점수: 겹친 수 x 2에 연령대가 같으면 1을 더한다. 한쪽이라도 연령대가 없으면(비공개, 미입력) 더하지 않는다")
	fun score() {
		assertThat(SimilarReviewPicker.score(1, "THIRTIES", "TWENTIES")).isEqualTo(2)
		assertThat(SimilarReviewPicker.score(1, "TWENTIES", "TWENTIES")).isEqualTo(3)
		assertThat(SimilarReviewPicker.score(2, "THIRTIES", "TWENTIES")).isEqualTo(4)
		assertThat(SimilarReviewPicker.score(2, "TWENTIES", "TWENTIES")).isEqualTo(5)
		assertThat(SimilarReviewPicker.score(1, null, "TWENTIES")).isEqualTo(2)
		assertThat(SimilarReviewPicker.score(1, "TWENTIES", null)).isEqualTo(2)
		assertThat(SimilarReviewPicker.score(1, null, null)).isEqualTo(2)
	}

	@Test
	@DisplayName("순위: 겹침 2개 > 겹침 1개 + 같은 연령대 > 겹침 1개. 관심사가 안 겹치면 연령대가 같아도 빠진다")
	fun ranking() {
		val picked = pick(
			Candidate(reviewId = 1, userId = 11, ageGroup = "THIRTIES", interests = listOf("CAFE")),
			Candidate(reviewId = 2, userId = 12, ageGroup = "TWENTIES", interests = listOf("PARK", "CAFE")),
			Candidate(reviewId = 3, userId = 13, ageGroup = "FORTIES", interests = listOf("HERITAGE", "CAFE")),
			Candidate(reviewId = 4, userId = 14, ageGroup = "TWENTIES", interests = listOf("PARK")),
			Candidate(reviewId = 5, userId = 15, ageGroup = "TWENTIES", interests = emptyList()),
		)

		assertThat(picked).containsExactly(3L, 2L, 1L)
	}

	@Test
	@DisplayName("점수가 같으면 최신(id 큰 순)이고, 정한 개수까지만 고른다")
	fun tieAndLimit() {
		val sameScore = (1L..5L).map { Candidate(reviewId = it, userId = 10 + it, ageGroup = null, interests = listOf("CAFE")) }.toTypedArray()

		assertThat(pick(*sameScore)).containsExactly(5L, 4L, 3L)
		assertThat(pick(*sameScore, limit = 1)).containsExactly(5L)
		assertThat(SimilarReviewPicker.pick(sameScore.toList(), "TWENTIES", viewerInterests)).hasSize(SimilarReviewPicker.MAX_ITEMS)
	}

	@Test
	@DisplayName("한 사람이 여러 개를 썼으면 가장 최신 하나만 남긴 뒤 순위를 매긴다(한 사람이 칸을 다 차지하지 않는다)")
	fun latestPerWriter() {
		val picked = pick(
			Candidate(reviewId = 1, userId = 11, ageGroup = "TWENTIES", interests = listOf("CAFE", "HERITAGE")),
			Candidate(reviewId = 2, userId = 12, ageGroup = "THIRTIES", interests = listOf("CAFE")),
			Candidate(reviewId = 3, userId = 11, ageGroup = "TWENTIES", interests = listOf("CAFE", "HERITAGE")),
			Candidate(reviewId = 4, userId = 11, ageGroup = "TWENTIES", interests = listOf("CAFE", "HERITAGE")),
		)

		assertThat(picked).containsExactly(4L, 2L)
	}

	@Test
	@DisplayName("보는 사람의 관심 카테고리가 없으면 아무도 고르지 않는다(연령대가 같아도). 후보가 없어도 빈 목록")
	fun viewerWithoutInterests() {
		val candidate = Candidate(reviewId = 1, userId = 11, ageGroup = "TWENTIES", interests = listOf("CAFE"))

		assertThat(pick(candidate, interests = emptyList())).isEmpty()
		assertThat(pick()).isEmpty()
	}

	@Test
	@DisplayName("보는 사람이 연령대를 공개하지 않았으면 연령대 점수 없이 겹친 수와 최신순으로만 고른다")
	fun viewerWithoutAgeGroup() {
		val picked = pick(
			Candidate(reviewId = 1, userId = 11, ageGroup = "TWENTIES", interests = listOf("CAFE")),
			Candidate(reviewId = 2, userId = 12, ageGroup = null, interests = listOf("CAFE")),
			age = null,
		)

		assertThat(picked).containsExactly(2L, 1L)
	}
}
