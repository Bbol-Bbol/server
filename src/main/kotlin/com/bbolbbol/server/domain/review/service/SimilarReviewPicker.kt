package com.bbolbbol.server.domain.review.service

/**
 * "나와 취향이 비슷한 사람"의 한줄평 고르기(순수 계산, DB를 읽지 않는다). Notion 명세에 없어 정한 기준이다.
 *
 * - 비슷하다: 쓴 사람과 보는 사람의 관심 카테고리가 하나 이상 겹친다(필수). 보는 사람의 관심 카테고리가 없으면 아무도 고르지 않는다.
 * - 한 사람이 여러 방문으로 여러 개를 썼으면 가장 최신(id가 가장 큰) 하나만 남긴 뒤 순위를 매긴다(한 사람이 칸을 다 차지하지 않게).
 * - 순위: `겹친 관심사 수 x 2 + (연령대가 같으면 1)`이 큰 순, 같으면 한줄평 id가 큰 순(최신).
 *   연령대 점수는 두 사람 모두 연령대를 공개했을 때만 준다(비공개, 미입력은 null로 들어온다). 성별은 순위에 쓰지 않는다.
 *
 * 후보를 추리는 일(이 장소, 숨기지 않음, 쓴 사람 정보 공개, 내 것이 아님)은 호출하는 쪽이 한다.
 */
internal object SimilarReviewPicker {

	/** 한 번에 보여 주는 최대 개수. */
	const val MAX_ITEMS = 3

	private const val MATCH_WEIGHT = 2
	private const val SAME_AGE_BONUS = 1

	/** 후보 한줄평 하나: 한줄평 id, 쓴 사람 id, 쓴 사람의 공개 연령대(없으면 null)와 관심 카테고리(온보딩 순서). */
	data class Candidate(val reviewId: Long, val userId: Long, val ageGroup: String?, val interests: List<String>)

	/** 쓴 사람의 관심 카테고리 중 보는 사람과 겹치는 것(쓴 사람의 온보딩 순서 그대로). */
	fun matched(writerInterests: List<String>, viewerInterests: Collection<String>): List<String> {
		val mine = viewerInterests.toSet()
		return writerInterests.filter { it in mine }
	}

	fun score(matchedCount: Int, writerAgeGroup: String?, viewerAgeGroup: String?): Int =
		matchedCount * MATCH_WEIGHT + if (writerAgeGroup != null && writerAgeGroup == viewerAgeGroup) SAME_AGE_BONUS else 0

	/** 고른 한줄평의 id를 순위대로 돌려준다(최대 [limit]개). */
	fun pick(
		candidates: Collection<Candidate>,
		viewerAgeGroup: String?,
		viewerInterests: Collection<String>,
		limit: Int = MAX_ITEMS,
	): List<Long> {
		val mine = viewerInterests.toSet()
		if (mine.isEmpty()) return emptyList()
		return candidates
			.groupBy { it.userId }
			.map { (_, sameWriter) -> sameWriter.maxBy { it.reviewId } }
			.mapNotNull { latest ->
				val matchedCount = matched(latest.interests, mine).size
				if (matchedCount == 0) null else latest.reviewId to score(matchedCount, latest.ageGroup, viewerAgeGroup)
			}
			.sortedWith(compareByDescending<Pair<Long, Int>> { it.second }.thenByDescending { it.first })
			.take(limit)
			.map { it.first }
	}
}
