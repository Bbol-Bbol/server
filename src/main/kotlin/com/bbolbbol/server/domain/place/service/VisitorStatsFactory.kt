package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.dto.VisitorAgeRatio
import com.bbolbbol.server.domain.place.dto.VisitorDemographics
import com.bbolbbol.server.domain.place.dto.VisitorGenderRatio
import com.bbolbbol.server.domain.place.dto.VisitorGroupRatio
import com.bbolbbol.server.domain.place.dto.VisitorInterestRatio
import com.bbolbbol.server.domain.place.dto.VisitorKeyword
import com.bbolbbol.server.domain.place.dto.VisitorStats
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import org.springframework.stereotype.Component
import kotlin.math.roundToInt

/**
 * 장소 상세의 방문자 정보를 만든다. 방문자 구성 쿼리 1번 + 키워드 쿼리 1번,
 * 방문자가 [MIN_VISITORS_FOR_STATS]명 이상이면 관심사 쿼리와 카테고리 이름 조회가 1번씩 더 나간다.
 */
@Component
class VisitorStatsFactory(
	private val visitorProvider: PlaceVisitorProvider,
	private val keywordProvider: PlaceKeywordProvider,
	private val categoryRepository: PlaceCategoryRepository,
) {

	fun create(placeId: Long): VisitorStats {
		val groups = visitorProvider.visitorGroups(placeId)
		val visitorCount = groups.sumOf { it.users }
		val demographics = if (visitorCount >= MIN_VISITORS_FOR_STATS) demographicsOf(placeId, groups, visitorCount) else null
		val keywords = keywordProvider.topKeywords(placeId, TOP_KEYWORDS).map { VisitorKeyword(it.code, it.name, it.count) }
		return VisitorStats(visitorCount, MIN_VISITORS_FOR_STATS, demographics, keywords)
	}

	private fun demographicsOf(placeId: Long, groups: List<VisitorGroupCount>, total: Long): VisitorDemographics {
		// 라벨을 모르는 값(UNDISCLOSED, null)은 모르는 것으로 보고 비율 목록에서 뺀다
		val known = groups.map {
			it.copy(
				ageGroup = it.ageGroup?.takeIf { a -> a in AGE_LABELS },
				gender = it.gender?.takeIf { g -> g in GENDER_LABELS },
			)
		}
		val ageOrder = AGE_LABELS.keys.toList()
		val genderOrder = GENDER_LABELS.keys.toList()

		val topGroup = known
			.filter { it.ageGroup != null && it.gender != null }
			.groupBy { it.ageGroup!! to it.gender!! }
			.mapValues { (_, rows) -> rows.sumOf { it.users } }
			.entries
			.sortedWith(
				compareByDescending<Map.Entry<Pair<String, String>, Long>> { it.value }
					.thenBy { ageOrder.indexOf(it.key.first) }
					.thenBy { genderOrder.indexOf(it.key.second) },
			)
			.firstOrNull()
			?.let { (key, users) ->
				val (age, gender) = key
				VisitorGroupRatio(age, gender, "${AGE_LABELS[age]} ${GENDER_LABELS[gender]}", ratio(users, total))
			}

		val ageRatios = known.filter { it.ageGroup != null }
			.groupBy { it.ageGroup!! }
			.mapValues { (_, rows) -> rows.sumOf { it.users } }
			.entries
			.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { ageOrder.indexOf(it.key) })
			.map { VisitorAgeRatio(it.key, AGE_LABELS.getValue(it.key), ratio(it.value, total)) }

		val genderRatios = known.filter { it.gender != null }
			.groupBy { it.gender!! }
			.mapValues { (_, rows) -> rows.sumOf { it.users } }
			.entries
			.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { genderOrder.indexOf(it.key) })
			.map { VisitorGenderRatio(it.key, GENDER_LABELS.getValue(it.key), ratio(it.value, total)) }

		// 카테고리는 id 순서가 화면 순서다. 지금 없는 카테고리 코드는 뺀다.
		val categories = categoryRepository.findAllByOrderByIdAsc()
		val categoryOrder = categories.map { it.code }
		val categoryNames = categories.associate { it.code to it.name }
		val visitorInterests = visitorProvider.visitorInterests(placeId)
			.filterKeys { it in categoryNames }
			.entries
			.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { categoryOrder.indexOf(it.key) })
			.take(TOP_INTERESTS)
			.map { VisitorInterestRatio(it.key, categoryNames.getValue(it.key), ratio(it.value, total)) }

		return VisitorDemographics(topGroup, ageRatios, genderRatios, visitorInterests)
	}

	private fun ratio(part: Long, total: Long): Int = (part * 100.0 / total).roundToInt()

	companion object {
		/** 방문자 구성(연령대·성별·관심사)을 보여 주는 최소 방문자 수. 이보다 적으면 누가 왔는지 짐작될 수 있어서 숨긴다. */
		const val MIN_VISITORS_FOR_STATS = 5

		/** 많이 고른 키워드를 몇 개까지 줄지 */
		const val TOP_KEYWORDS = 3

		/** 방문자 관심 카테고리를 몇 개까지 줄지 */
		const val TOP_INTERESTS = 3

		private val AGE_LABELS = RecommendationContext.AGE_LABELS
		private val GENDER_LABELS = RecommendationContext.GENDER_LABELS
	}
}
