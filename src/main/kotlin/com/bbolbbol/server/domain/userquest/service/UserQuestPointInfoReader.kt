package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.point.service.UserQuestPointBrief
import com.bbolbbol.server.domain.point.service.UserQuestPointInfoProvider
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * point 도메인의 [UserQuestPointInfoProvider] 구현. 포인트 내역의 보너스 줄에 퀘스트 제목과 카테고리를 준다.
 * UserQuestService가 아니라 같은 도메인의 repository만 쓰는 읽기 전용 클래스로 둔 이유: UserQuestService -> PointService -> 이 포트 -> UserQuestService로
 * 이어지는 순환을 만들지 않으려는 것이다. 삭제한 퀘스트, 숨긴 퀘스트도 돌려준다(포인트 내역은 남는다).
 */
@Component
@Transactional(readOnly = true)
class UserQuestPointInfoReader(private val quests: UserQuestRepository) : UserQuestPointInfoProvider {

	override fun briefs(userQuestIds: Collection<Long>): Map<Long, UserQuestPointBrief> {
		if (userQuestIds.isEmpty()) return emptyMap()
		return quests.findAllById(userQuestIds.toSet()).associate { it.id!! to UserQuestPointBrief(it.title, it.categoryCode) }
	}
}
