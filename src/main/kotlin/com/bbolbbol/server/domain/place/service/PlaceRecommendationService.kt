package com.bbolbbol.server.domain.place.service

import com.bbolbbol.server.domain.place.dto.PlaceSummary
import com.bbolbbol.server.domain.place.dto.RecommendationListResponse
import com.bbolbbol.server.domain.place.dto.RecommendationSection
import com.bbolbbol.server.domain.place.dto.RecommendedPlace
import com.bbolbbol.server.domain.place.dto.SectionType
import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 장소 추천. 온보딩 정보(연령대, 성별, 관심 카테고리)와 인증 집계로 구역을 나눠 돌려준다.
 *
 * 구역 순서: 연령대+성별 인기 → 관심 카테고리(고른 순서) → 연령대 인기 → 성별 인기 → 뽈뽈 추천(CURATED).
 * 장소가 없는 구역은 뺀다. 한 장소가 여러 구역에 나올 수 있다(장소가 적어서 중복을 빼면 구역이 금방 빈다).
 *
 * 구역 안 순서
 * - 인기 구역: 오늘 인증한 곳은 뒤로 → 인증한 사용자 수가 많은 순 → 가까운 순 → id순
 * - 관심 카테고리, 뽈뽈 추천: 오늘 인증한 곳은 뒤로 → 안 가본 곳 먼저 → 가까운 순 → id순
 *
 * 장소마다 해당하는 근거를 모두 배지로 단다([RecommendationContext.badgesOf]). 배지는 어느 구역에 있든 같다.
 * 활성 장소 전체를 한 번 읽어 메모리에서 나눈다(장소가 수십 곳이라 충분하다. 많아지면 후보 조회를 구역별로 나눌 것).
 */
@Service
@Transactional(readOnly = true)
class PlaceRecommendationService(
	private val placeRepository: PlaceRepository,
	private val contextFactory: RecommendationContextFactory,
	private val userStateProvider: PlaceUserStateProvider,
	private val acceptanceProvider: PlaceAcceptanceProvider,
) {

	private data class Candidate(val place: Place, val distance: Double, val state: PlaceUserState)

	/** 구역 하나의 초안. picks는 이미 정렬하고 자른 후보, reason은 장소별 추천 이유 문장 */
	private class Draft(
		val type: SectionType,
		val title: String,
		val category: String?,
		val picks: List<Candidate>,
		val reason: (Candidate) -> String,
	)

	fun recommend(userId: Long, c: RecommendationCondition): RecommendationListResponse {
		val ctx = contextFactory.create(userId)
		val places = placeRepository.findAllActive()
		val states = userStateProvider.statesFor(userId, places.map { it.id!! })
		val all = places.map { Candidate(it, GeoDistance.haversineMeters(c.lat, c.lng, it.lat, it.lng), states.getValue(it.id!!)) }

		val age = ctx.ageLabel
		val gender = ctx.genderLabel
		val drafts = buildList {
			if (age != null && gender != null) {
				add(popularDraft(SectionType.AGE_GENDER, "$age ${gender}에게 인기", "${subject("$age $gender")} 많이 방문했어요", all, ctx.ageGenderPopular, c.size))
			}
			for (code in ctx.profile.interests) {
				val inCategory = all.filter { it.place.category.code == code }
				val name = inCategory.firstOrNull()?.place?.category?.name ?: continue
				add(Draft(SectionType.INTEREST, "$name 추천", code, byVisit(inCategory).take(c.size)) { reasonOf(it, "관심 있는 $name 장소예요") })
			}
			if (age != null) add(popularDraft(SectionType.AGE, "${age}에게 인기", "${subject(age)} 많이 방문했어요", all, ctx.agePopular, c.size))
			if (gender != null) add(popularDraft(SectionType.GENDER, "${gender}에게 인기", "${subject(gender)} 많이 방문했어요", all, ctx.genderPopular, c.size))
			val curated = all.filter { it.place.hotType == HotType.CURATED }
			add(Draft(SectionType.CURATED, "뽈뽈 추천", null, byVisit(curated).take(c.size), ::curatedReason))
		}.filter { it.picks.isNotEmpty() }

		// 수락 여부는 응답에 담을 장소만 한 번에 묻는다(추천 순서에는 쓰지 않는다)
		val accepted = acceptanceProvider.inProgressPlaceIds(userId, drafts.flatMap { d -> d.picks.map { it.place.id!! } }.toSet())
		val sections = drafts.map { d ->
			RecommendationSection(
				type = d.type,
				title = d.title,
				category = d.category,
				places = d.picks.map {
					val summary = PlaceSummary.of(
						it.place, it.distance, it.state, PlaceService.hotTypeOf(it.place, it.state), it.place.id!! in accepted,
					)
					RecommendedPlace.of(summary, d.reason(it), ctx.badgesOf(it.place))
				},
			)
		}
		return RecommendationListResponse(sections)
	}

	private fun popularDraft(
		type: SectionType, title: String, reason: String, all: List<Candidate>, popular: Map<Long, Long>, size: Int,
	): Draft {
		val picks = all.filter { it.place.id!! in popular }
			.sortedWith(
				compareBy<Candidate> { it.state.completedToday }
					.thenByDescending { popular.getValue(it.place.id!!) }
					.thenBy { it.distance }
					.thenBy { it.place.id },
			)
			.take(size)
		return Draft(type, title, null, picks) { reasonOf(it, reason) }
	}

	/** 기존 추천 규칙: 오늘 인증한 곳은 뒤로, 안 가본 곳 먼저, 가까운 순, id순 */
	private fun byVisit(cs: List<Candidate>): List<Candidate> = cs.sortedWith(
		compareBy<Candidate> { it.state.completedToday }
			.thenBy { it.state.visitedBefore }
			.thenBy { it.distance }
			.thenBy { it.place.id },
	)

	/** 주격 조사: 받침이 있으면 "이", 없으면 "가" (예: "20대가", "50대 이상이", "남성이") */
	private fun subject(word: String): String {
		val last = word.last()
		val hasBatchim = last in '가'..'힣' && (last - '가') % 28 != 0
		return word + if (hasBatchim) "이" else "가"
	}

	private fun reasonOf(c: Candidate, reason: String): String =
		if (c.state.completedToday) "오늘 이미 다녀온 곳이에요" else reason

	private fun curatedReason(c: Candidate): String = when {
		c.state.completedToday -> "오늘 이미 다녀온 뽈뽈 추천 장소예요"
		c.state.visitedBefore -> "뽈뽈이 고른 추천 장소예요"
		else -> "뽈뽈이 고른 추천 장소, 아직 가보지 않았어요"
	}
}
