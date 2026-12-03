package com.bbolbbol.server.domain.point.service

/** 포인트 내역의 사용자 퀘스트 보너스 줄에 보여 줄 퀘스트 정보. categoryCode는 퀘스트의 장소 카테고리이고 맞는 것이 없으면 null이다. */
data class UserQuestPointBrief(
	val title: String,
	val categoryCode: String?,
)

/**
 * 사용자 퀘스트 성공 보너스 줄의 이름을 얻는 창구. point 도메인은 퀘스트를 직접 읽지 않고 이 인터페이스로만 받는다
 * (PlaceAcceptanceProvider와 같은 방식). 구현은 userquest 도메인의 UserQuestPointInfoReader이고, 그쪽은 이 서비스(PointService)를 쓰지 않아서
 * 의존이 순환하지 않는다. 삭제한 퀘스트와 숨긴 퀘스트의 이름도 돌려준다(포인트 내역은 남아야 하기 때문).
 */
interface UserQuestPointInfoProvider {

	/** 퀘스트 id -> 표시 정보. 없는 id는 결과에 없다. 여러 퀘스트를 한 번에 읽는다(N+1 없음). */
	fun briefs(userQuestIds: Collection<Long>): Map<Long, UserQuestPointBrief>
}
