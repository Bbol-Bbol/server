package com.bbolbbol.server.domain.quest.service

import java.time.LocalDate
import java.time.LocalDateTime

/** 퀘스트 수락의 순수 규칙(날짜 경계, 만료 시각). */
object QuestPolicy {

	/**
	 * 수락 날짜: 한국 시간 날짜(Clock이 Asia/Seoul). 도착 인증의 CompletionPolicy.completionDate와 같은 기준이라
	 * 수락한 날과 인증하는 날이 같은 날짜로 묶인다. 23:59와 00:01은 서로 다른 날이다.
	 */
	fun acceptDate(now: LocalDateTime): LocalDate = now.toLocalDate()

	/** 수락은 하루 단위다: 수락한 날의 다음 날 00:00:00에 만료된다. */
	fun expiresAt(acceptDate: LocalDate): LocalDateTime = acceptDate.plusDays(1).atStartOfDay()
}
