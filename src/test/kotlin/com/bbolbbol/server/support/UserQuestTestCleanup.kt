package com.bbolbbol.server.support

import org.springframework.jdbc.core.JdbcTemplate

/**
 * 사용자 퀘스트 테이블을 FK 순서로 지우는 도우미. 모든 테스트가 같은 H2 메모리 DB를 쓰므로, 사용자나 장소를 지우는 정리 지점은
 * 그 전에 이 도우미로 사용자 퀘스트 데이터를 먼저 지운다(user_quests가 users, places를 FK로 가리킨다).
 * 순서: user_quest_reports -> user_quest_members -> 퀘스트를 가리키는 point_histories(성공 보너스) -> user_quests.
 */
object UserQuestTestCleanup {

	/** 모든 사용자 퀘스트 데이터(성공 보너스 포인트 내역 포함)를 지운다(사용자나 장소를 통째로 지우기 전에 부른다). */
	fun deleteAll(jdbc: JdbcTemplate) {
		jdbc.update("DELETE FROM point_histories WHERE user_quest_id IS NOT NULL")
		jdbc.update("DELETE FROM user_quest_reports")
		jdbc.update("DELETE FROM user_quest_members")
		jdbc.update("DELETE FROM user_quests")
	}

	/**
	 * userIdsSql(사용자 id를 고르는 SELECT)가 가리키는 사용자들이 만든 퀘스트(참여자, 신고, 그 퀘스트를 가리키는 성공 보너스 내역 포함)와
	 * 그 사용자들의 참여, 신고 기록을 지운다.
	 */
	fun deleteInvolving(jdbc: JdbcTemplate, userIdsSql: String) {
		val mine = "SELECT id FROM user_quests WHERE creator_id IN ($userIdsSql)"
		jdbc.update("DELETE FROM point_histories WHERE user_quest_id IN ($mine)")
		jdbc.update("DELETE FROM user_quest_reports WHERE user_quest_id IN ($mine) OR reporter_id IN ($userIdsSql)")
		jdbc.update("DELETE FROM user_quest_members WHERE user_quest_id IN ($mine) OR user_id IN ($userIdsSql)")
		jdbc.update("DELETE FROM user_quests WHERE creator_id IN ($userIdsSql)")
	}

	fun deleteInvolving(jdbc: JdbcTemplate, userId: Long) = deleteInvolving(jdbc, "SELECT id FROM users WHERE id = $userId")

	/** 이 장소를 가리키는 퀘스트(참여자, 신고, 성공 보너스 내역 포함)를 지운다. */
	fun deleteForPlace(jdbc: JdbcTemplate, placeId: Long) {
		val mine = "SELECT id FROM user_quests WHERE place_id = $placeId"
		jdbc.update("DELETE FROM point_histories WHERE user_quest_id IN ($mine)")
		jdbc.update("DELETE FROM user_quest_reports WHERE user_quest_id IN ($mine)")
		jdbc.update("DELETE FROM user_quest_members WHERE user_quest_id IN ($mine)")
		jdbc.update("DELETE FROM user_quests WHERE place_id = $placeId")
	}
}
