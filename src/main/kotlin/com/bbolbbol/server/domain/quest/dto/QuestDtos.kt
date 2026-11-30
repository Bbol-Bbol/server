package com.bbolbbol.server.domain.quest.dto

import java.time.LocalDateTime

/** 201 응답 data(퀘스트 수락). expiresAt은 수락한 날의 다음 날 00:00:00이다. */
data class QuestAcceptResponse(
	val placeId: Long,
	val placeName: String,
	val acceptedAt: LocalDateTime,
	val expiresAt: LocalDateTime,
)

/**
 * 진행 중인 퀘스트 한 줄. category는 카테고리 코드, radius는 그 장소의 인증 반경(m),
 * expectedPoint는 지금 인증하면 받을 점수(PlaceUserState.expectedPoint와 같은 규칙)다.
 */
data class QuestItem(
	val placeId: Long,
	val name: String,
	val category: String,
	val lat: Double,
	val lng: Double,
	val radius: Int,
	val expectedPoint: Int,
	val acceptedAt: LocalDateTime,
	val expiresAt: LocalDateTime,
)

data class QuestListResponse(val quests: List<QuestItem>)
