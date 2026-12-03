package com.bbolbbol.server.domain.point.dto

import com.bbolbbol.server.domain.point.entity.PointType
import java.time.LocalDateTime

/** GET /users/me/points */
data class PointSummary(val totalPoint: Long, val todayPoint: Long, val completionCount: Long)

/**
 * 명세 필드명 그대로(userQuestId는 명세에 없는 필드). createdAt은 적립 시각(earned_at)이다.
 * 사용자 퀘스트 성공 보너스(USER_QUEST_BONUS) 줄은 completionId와 placeId가 null이고 userQuestId가 퀘스트 id이며,
 * placeName은 퀘스트 제목, category는 퀘스트의 카테고리(없으면 빈 문자열)다. 다른 줄은 userQuestId가 null이다.
 */
data class PointHistoryItem(
	val historyId: Long,
	val type: PointType,
	val point: Int,
	val completionId: Long?,
	val placeId: Long?,
	val userQuestId: Long?,
	val placeName: String,
	val category: String,
	val createdAt: LocalDateTime,
)

data class PointHistoryPage(
	val histories: List<PointHistoryItem>,
	val nextCursor: Long?,
	val hasNext: Boolean,
)
