package com.bbolbbol.server.domain.userquest.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 직렬화가 필요한 규칙을 지키는 전역 잠금용 표(V701이 아래 행들을 넣는다). 행마다 규칙 하나이고, 읽거나 바꾸지 않고 잠그기만 한다. 행을 지우거나 늘리지 않는다.
 * - [REWARD_ID]: 성공 보너스의 "한 사람당 하루 1번". 보너스를 주는 트랜잭션은 퀘스트 행을 먼저 잠그고 그다음 이 행을 잠근다(순서는 늘 퀘스트 -> 보너스).
 * - [CREATE_ID]: 하루 만들기 한도(한 사람당 3개). 퀘스트를 저장하는 트랜잭션이 "오늘 만든 수"를 세기 전에 잠근다. 퀘스트 행을 잠그지 않는 트랜잭션에서만 쓴다.
 * 잠그는 방법과 순서는 [com.bbolbbol.server.domain.userquest.service.UserQuestLocks]에 있다.
 */
@Entity
@Table(name = "user_quest_lock")
class UserQuestLock(
	@Id
	@Column(name = "id")
	val id: Long = REWARD_ID,
) {
	companion object {
		const val REWARD_ID = 1L
		const val CREATE_ID = 2L
	}
}
