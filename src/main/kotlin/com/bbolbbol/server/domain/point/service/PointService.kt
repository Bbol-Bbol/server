package com.bbolbbol.server.domain.point.service

import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.point.dto.PointHistoryItem
import com.bbolbbol.server.domain.point.dto.PointHistoryPage
import com.bbolbbol.server.domain.point.entity.PointHistory
import com.bbolbbol.server.domain.point.entity.PointType
import com.bbolbbol.server.domain.point.repository.PointEntryRow
import com.bbolbbol.server.domain.point.repository.PointHistoryRepository
import com.bbolbbol.server.domain.point.repository.UserPointRow
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/**
 * point 도메인의 공개 진입점. point_histories는 이 서비스만 읽고 쓴다.
 * 사용자 퀘스트 성공 보너스 줄의 이름은 [UserQuestPointInfoProvider]로 받는다(userquest 도메인이 구현, 순환 없이).
 */
@Service
@Transactional(readOnly = true)
class PointService(
	private val histories: PointHistoryRepository,
	private val placeQueryService: PlaceQueryService,
	private val userQuestInfo: UserQuestPointInfoProvider,
) {

	/** 호출하는 쪽의 트랜잭션에 참여한다(도착 인증과 한 트랜잭션). */
	@Transactional
	fun record(
		userId: Long,
		completionId: Long,
		placeId: Long,
		type: PointType,
		point: Int,
		earnedAt: LocalDateTime,
	): PointHistory {
		require(point >= 0) { "포인트는 쌓기만 한다(음수 불가)" }
		return histories.save(PointHistory(userId, completionId, placeId, type, point, earnedAt))
	}

	/**
	 * 사용자 퀘스트 성공 보너스(USER_QUEST_BONUS)를 적는다. completion_id, place_id는 null이고 user_quest_id가 퀘스트다.
	 * (user_quest_id, user_id, type) 유니크가 같은 퀘스트의 같은 보너스를 두 번 주는 것을 막는 두 번째 방어선이다. 호출하는 쪽의 트랜잭션에 참여한다.
	 */
	@Transactional
	fun recordUserQuestBonus(userId: Long, userQuestId: Long, point: Int, earnedAt: LocalDateTime): PointHistory {
		require(point >= 0) { "포인트는 쌓기만 한다(음수 불가)" }
		return histories.save(PointHistory(userId, null, null, PointType.USER_QUEST_BONUS, point, earnedAt, userQuestId))
	}

	/** 완료 기록별 적립 합계(기본 점수 + 사진 보너스 + 임무 보너스). 내역이 없는 id는 결과에 없다. */
	fun pointByCompletions(completionIds: Collection<Long>): Map<Long, Int> {
		if (completionIds.isEmpty()) return emptyMap()
		return histories.sumByCompletions(completionIds.toSet()).associate { it.completionId to it.total.toInt() }
	}

	/** 완료 기록별로 한 종류([type])의 적립 합계(예: 임무 보너스만). 쿼리 한 번이고, 그 종류의 내역이 없는 id는 결과에 없다. */
	fun pointByCompletions(completionIds: Collection<Long>, type: PointType): Map<Long, Int> {
		if (completionIds.isEmpty()) return emptyMap()
		return histories.sumByCompletionsAndType(completionIds.toSet(), type).associate { it.completionId to it.total.toInt() }
	}

	/** [from, to) 적립 기준 사용자별 합계(랭킹용, 점수 내림차순). 탈퇴/온보딩 제외는 호출하는 쪽이 한다. */
	fun totalsByUser(from: LocalDateTime, to: LocalDateTime): List<UserPointRow> =
		histories.totalsByUser(from, to, PointType.QUEST_COMPLETE)

	/** 한 사용자의 [from, to) 적립 줄(통계용). */
	fun entries(userId: Long, from: LocalDateTime, to: LocalDateTime): List<PointEntryRow> =
		histories.entries(userId, from, to)

	fun totalPoint(userId: Long): Long = histories.sumByUser(userId)

	/** earned_at이 [from, to)인 포인트 합계(오늘 획득 포인트 등). */
	fun pointBetween(userId: Long, from: LocalDateTime, to: LocalDateTime): Long =
		histories.sumByUserBetween(userId, from, to)

	/** 최신순 커서 페이지. cursor는 이전 응답의 nextCursor(없으면 첫 페이지). */
	fun page(userId: Long, cursor: Long?, size: Int, type: PointType?): PointHistoryPage {
		val c = cursor ?: Long.MAX_VALUE
		val pageable = Pageable.ofSize(size + 1)
		val rows = if (type == null) {
			histories.findByUserIdAndIdLessThanOrderByIdDesc(userId, c, pageable)
		} else {
			histories.findByUserIdAndTypeAndIdLessThanOrderByIdDesc(userId, type, c, pageable)
		}
		val hasNext = rows.size > size
		val pageRows = rows.take(size)
		val places = placeQueryService.briefs(pageRows.mapNotNull { it.placeId })
		val quests = userQuestInfo.briefs(pageRows.mapNotNull { it.userQuestId })
		val items = pageRows.map {
			// 장소가 있는 줄(도착 인증, 사진 보너스, 임무 보너스)은 장소 이름을, 퀘스트 보너스 줄은 퀘스트 제목을 보여 준다
			val place = it.placeId?.let(places::get)
			val quest = it.userQuestId?.let(quests::get)
			PointHistoryItem(
				historyId = it.id!!,
				type = it.type,
				point = it.point,
				completionId = it.completionId,
				placeId = it.placeId,
				userQuestId = it.userQuestId,
				placeName = if (it.placeId != null) place?.name ?: UNKNOWN_PLACE else quest?.title ?: UNKNOWN_QUEST,
				category = (if (it.placeId != null) place?.categoryCode else quest?.categoryCode) ?: "",
				createdAt = it.earnedAt,
			)
		}
		return PointHistoryPage(items, if (hasNext) items.last().historyId else null, hasNext)
	}

	companion object {
		const val UNKNOWN_PLACE = "알 수 없는 장소"
		const val UNKNOWN_QUEST = "알 수 없는 퀘스트"
	}
}
