package com.bbolbbol.server.domain.review

import com.bbolbbol.server.domain.review.entity.ReviewTag
import com.bbolbbol.server.domain.review.entity.ReviewTagGroup
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/** 한줄평 키워드 목록(큰 분류 6개, 키워드 38개). 코드는 DB(place_review_tags.tag_code)에 저장되므로 지우거나 바꾸면 안 된다. */
class ReviewTagTest {

	@Test
	@DisplayName("큰 분류는 6개이고 정해진 순서다")
	fun groups() {
		assertThat(ReviewTagGroup.entries.map { it.name })
			.containsExactly("MOOD", "COMPANION", "ACTIVITY", "FACILITY", "SERVICE", "TIP")
		assertThat(ReviewTagGroup.MOOD.label).isEqualTo("분위기")
		assertThat(ReviewTagGroup.COMPANION.label).isEqualTo("함께 가기 좋은 사람")
	}

	@Test
	@DisplayName("분류별 키워드 개수: 분위기 8, 함께 7, 즐길거리 7, 시설 7, 서비스 3, 방문 팁 6 (모두 38개)")
	fun countsByGroup() {
		val byGroup = ReviewTag.entries.groupBy { it.group }.mapValues { it.value.size }

		assertThat(byGroup).containsExactlyInAnyOrderEntriesOf(
			mapOf(
				ReviewTagGroup.MOOD to 8,
				ReviewTagGroup.COMPANION to 7,
				ReviewTagGroup.ACTIVITY to 7,
				ReviewTagGroup.FACILITY to 7,
				ReviewTagGroup.SERVICE to 3,
				ReviewTagGroup.TIP to 6,
			),
		)
		assertThat(ReviewTag.entries).hasSize(38)
	}

	@Test
	@DisplayName("코드는 DB 칸(30자)에 들어가고, 문구는 비어 있지 않고 서로 다르다")
	fun codesAndLabels() {
		assertThat(ReviewTag.entries).allSatisfy {
			assertThat(it.name.length).isLessThanOrEqualTo(30)
			assertThat(it.label).isNotBlank()
		}
		assertThat(ReviewTag.entries.map { it.label }).doesNotHaveDuplicates()
	}

	@Test
	@DisplayName("문구 예시")
	fun labels() {
		assertThat(ReviewTag.COZY.label).isEqualTo("아늑해요")
		assertThat(ReviewTag.COZY.group).isEqualTo(ReviewTagGroup.MOOD)
		assertThat(ReviewTag.FAMILY.label).isEqualTo("가족과 가기 좋아요")
		assertThat(ReviewTag.ACCESSIBLE.label).isEqualTo("휠체어·유모차로 다니기 편해요")
		assertThat(ReviewTag.VALUE.label).isEqualTo("가격이 착해요")
		assertThat(ReviewTag.LONG_STAY.group).isEqualTo(ReviewTagGroup.TIP)
	}

	@Test
	@DisplayName("한 한줄평에 고를 수 있는 키워드는 최대 5개다")
	fun maxPerReview() {
		assertThat(ReviewTag.MAX_PER_REVIEW).isEqualTo(5)
	}
}
