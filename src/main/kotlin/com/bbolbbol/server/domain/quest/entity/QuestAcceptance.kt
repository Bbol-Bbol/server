package com.bbolbbol.server.domain.quest.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 퀘스트 수락 기록. user, place는 다른 도메인이라 연관관계 대신 id만 가진다(FK는 DB가 건다).
 * (user_id, place_id, accept_date)는 DB 유니크다. 포기하면 행을 지우고, 날짜가 바뀌어 만료된 행은 그대로 남는다.
 */
@Entity
@Table(name = "quest_acceptances")
class QuestAcceptance(
	@Column(name = "user_id", nullable = false, updatable = false)
	val userId: Long,

	@Column(name = "place_id", nullable = false, updatable = false)
	val placeId: Long,

	/** 한국 시간 기준 날짜(Clock). 수락은 이 날짜가 끝나면 만료된다. */
	@Column(name = "accept_date", nullable = false, updatable = false)
	val acceptDate: LocalDate,

	@Column(name = "accepted_at", nullable = false, updatable = false)
	val acceptedAt: LocalDateTime,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null
}
