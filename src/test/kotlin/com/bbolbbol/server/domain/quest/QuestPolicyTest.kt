package com.bbolbbol.server.domain.quest

import com.bbolbbol.server.domain.completion.service.CompletionPolicy
import com.bbolbbol.server.domain.quest.service.QuestPolicy
import com.bbolbbol.server.domain.quest.service.QuestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.LocalDate
import java.time.LocalDateTime

/** 퀘스트 수락의 순수 규칙(날짜 경계, 만료 시각)과 하루 1회 유니크 위반 식별을 스프링 없이 확인한다. */
class QuestPolicyTest {

	@Test
	@DisplayName("수락 날짜: 23:59:59와 00:00:00은 서로 다른 날이고 도착 인증 날짜와 같은 기준이다")
	fun acceptDate() {
		val lastSecond = LocalDateTime.of(2026, 11, 10, 23, 59, 59)
		val midnight = LocalDateTime.of(2026, 11, 11, 0, 0, 0)
		assertThat(QuestPolicy.acceptDate(lastSecond)).isEqualTo(LocalDate.of(2026, 11, 10))
		assertThat(QuestPolicy.acceptDate(midnight)).isEqualTo(LocalDate.of(2026, 11, 11))
		for (now in listOf(lastSecond, midnight, LocalDateTime.of(2026, 11, 10, 9, 0), LocalDateTime.of(2026, 12, 31, 23, 59, 59))) {
			assertThat(QuestPolicy.acceptDate(now)).isEqualTo(CompletionPolicy.completionDate(now))
		}
	}

	@Test
	@DisplayName("만료 시각: 수락한 날의 다음 날 00:00:00(월말, 연말, 윤일 포함)")
	fun expiresAt() {
		assertThat(QuestPolicy.expiresAt(LocalDate.of(2026, 11, 10))).isEqualTo(LocalDateTime.of(2026, 11, 11, 0, 0, 0))
		assertThat(QuestPolicy.expiresAt(LocalDate.of(2026, 11, 30))).isEqualTo(LocalDateTime.of(2026, 12, 1, 0, 0, 0))
		assertThat(QuestPolicy.expiresAt(LocalDate.of(2026, 12, 31))).isEqualTo(LocalDateTime.of(2027, 1, 1, 0, 0, 0))
		assertThat(QuestPolicy.expiresAt(LocalDate.of(2028, 2, 28))).isEqualTo(LocalDateTime.of(2028, 2, 29, 0, 0, 0))
	}

	@Test
	@DisplayName("PostgreSQL 형태와 H2 형태(대문자)의 유니크 위반 메시지는 제약 이름으로 중복 수락으로 본다")
	fun duplicateAcceptance() {
		val postgres = RuntimeException(
			"ERROR: duplicate key value violates unique constraint \"uk_quest_acceptances_user_place_date\"\n  Detail: Key (...)=(...) already exists.",
		)
		assertThat(QuestService.isDuplicateAcceptance(DataIntegrityViolationException("could not execute statement", postgres))).isTrue()
		val h2 = RuntimeException("Unique index or primary key violation: \"PUBLIC.UK_QUEST_ACCEPTANCES_USER_PLACE_DATE_INDEX_7 ON ...\"")
		assertThat(QuestService.isDuplicateAcceptance(DataIntegrityViolationException("x", h2))).isTrue()
	}

	@Test
	@DisplayName("다른 제약(FK, NOT NULL, 다른 테이블의 유니크) 위반은 중복 수락이 아니다")
	fun otherConstraints() {
		for (msg in listOf(
			"ERROR: insert or update on table \"quest_acceptances\" violates foreign key constraint \"fk_quest_acceptances_place\"",
			"ERROR: null value in column \"accepted_at\" violates not-null constraint",
			"ERROR: duplicate key value violates unique constraint \"uk_completions_user_place_date\"",
		)) {
			assertThat(QuestService.isDuplicateAcceptance(DataIntegrityViolationException("x", RuntimeException(msg)))).isFalse()
		}
		assertThat(QuestService.isDuplicateAcceptance(DataIntegrityViolationException("no cause"))).isFalse()
	}
}
