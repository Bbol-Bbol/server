package com.bbolbbol.server.domain.point.service

import com.bbolbbol.server.domain.point.entity.PointHistory
import com.bbolbbol.server.domain.point.entity.PointType
import com.bbolbbol.server.domain.point.repository.PointHistoryRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDateTime

/** point 도메인의 공개 진입점. point_histories는 이 서비스만 읽고 쓴다. */
@Service
@Transactional(readOnly = true)
class PointService(
	private val histories: PointHistoryRepository,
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

	/** 완료 기록별 적립 합계(기본 점수 + 사진 보너스). 내역이 없는 id는 결과에 없다. */
	fun pointByCompletions(completionIds: Collection<Long>): Map<Long, Int> {
		if (completionIds.isEmpty()) return emptyMap()
		return histories.sumByCompletions(completionIds.toSet()).associate { it.completionId to it.total.toInt() }
	}

	fun totalPoint(userId: Long): Long = histories.sumByUser(userId)

	companion object {
		const val UNKNOWN_PLACE = "알 수 없는 장소"
	}
}
