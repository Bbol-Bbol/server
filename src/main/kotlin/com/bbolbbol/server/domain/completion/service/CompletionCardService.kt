package com.bbolbbol.server.domain.completion.service

import com.bbolbbol.server.domain.completion.dto.CompletionCard
import com.bbolbbol.server.domain.completion.dto.CompletionCardPlace
import com.bbolbbol.server.domain.completion.entity.Completion
import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.completion.repository.CompletionRepository
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.point.service.PointService
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.infra.storage.FileStorage
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * 인증 카드(공유용 이미지에 얹을 값). 앱이 카드를 그리고 서버는 값만 준다. 내 인증만 볼 수 있다.
 * 몇 번째인지를 나타내는 숫자는 모두 이 인증 시점까지 센다((completedAt, id) 순서). 그래서 나중에 활동 일지에서 다시 열어도 같은 카드가 나온다.
 */
@Service
@Transactional(readOnly = true)
class CompletionCardService(
	private val completions: CompletionRepository,
	private val placeQueryService: PlaceQueryService,
	private val pointService: PointService,
	private val userQueryService: UserQueryService,
	private val fileStorage: FileStorage,
) {

	/** 검사 순서: 없음 COMPLETION404 -> 내 것이 아님 COMPLETION403. */
	fun card(userId: Long, completionId: Long): CompletionCard {
		val completion = completions.findById(completionId).orElse(null)
			?: throw BusinessException(CompletionErrorCode.COMPLETION_NOT_FOUND)
		if (completion.userId != userId) throw BusinessException(CompletionErrorCode.NOT_MY_COMPLETION)

		val id = completion.id!!
		val at = completion.completedAt
		val place = placeQueryService.briefs(listOf(completion.placeId))[completion.placeId]
		val categoryPlaceIds = place?.let { placeQueryService.placeIdsByCategory(it.categoryCode) }.orEmpty().ifEmpty { listOf(-1L) }

		return CompletionCard(
			completionId = id,
			photoUrl = completion.photoKey?.let(fileStorage::url),
			place = CompletionCardPlace(
				placeId = completion.placeId,
				name = place?.name ?: PointService.UNKNOWN_PLACE,
				category = place?.categoryCode ?: "",
				categoryName = place?.categoryName ?: "",
				district = place?.address?.let(::districtOf),
			),
			visitedAt = at,
			isFirstVisit = completion.firstVisit,
			visitNumber = completions.countMineUpTo(userId, false, listOf(completion.placeId), at, id).toInt(),
			// 이 방문으로 받은 합계(기본 점수 + 사진 보너스 + 임무 보너스). point_histories가 원천이다(활동 일지와 같음).
			earnedPoint = pointService.pointByCompletions(listOf(id))[id] ?: completion.earnedPoint,
			nickname = userQueryService.displayNicknames(listOf(userId))[userId] ?: "",
			myCompletionNumber = completions.countMineUpTo(userId, true, listOf(-1L), at, id).toInt(),
			myPlaceNumber = completions.countMyPlacesUpTo(userId, at, id).toInt(),
			categoryVisitNumber = completions.countMineUpTo(userId, place == null, categoryPlaceIds, at, id).toInt(),
			streakDays = streakUntil(completions.findMyDaysUpTo(userId, completion.completionDate), completion.completionDate),
			placeVisitorNumber = placeVisitorNumber(userId, completion),
		)
	}

	/** 내 첫 방문까지 이 장소를 인증한 서로 다른 사람 수(나 포함). 재방문 카드도 첫 방문 기준이라 같은 값이다. */
	private fun placeVisitorNumber(userId: Long, completion: Completion): Int {
		val first = completions.findFirstByUserIdAndPlaceIdOrderByCompletedAtAscIdAsc(userId, completion.placeId) ?: completion
		return completions.countPlaceVisitorsUpTo(completion.placeId, first.completedAt, first.id!!).toInt()
	}

	companion object {
		/**
		 * date부터 하루씩 거슬러 올라가며 이어진 참여 일수. date에 인증했으니 1 이상이다.
		 * ranking의 StreakCalculator는 "오늘"이 기준이라(어제까지 이어지면 인정) 카드에는 맞지 않고, ranking이 completion을 읽으므로 역참조도 피한다.
		 */
		internal fun streakUntil(days: Collection<LocalDate>, date: LocalDate): Int {
			val set = days.toHashSet()
			var count = 0
			var d = date
			while (d in set) {
				count++
				d = d.minusDays(1)
			}
			return count
		}

		/** "서울 종로구 세종로 1-91" -> "종로구". 시/도 다음의 구, 군, 시 낱말을 고르고 없으면 null. */
		internal fun districtOf(address: String): String? =
			address.trim().split(Regex("\\s+")).drop(1).firstOrNull { it.endsWith("구") || it.endsWith("군") || it.endsWith("시") }
	}
}
