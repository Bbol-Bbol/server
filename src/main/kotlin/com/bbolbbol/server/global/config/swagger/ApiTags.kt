package com.bbolbbol.server.global.config.swagger

/**
 * Swagger 화면의 API 묶음 이름. 컨트롤러는 @Tag(name = ApiTags.XXX)로 쓰고,
 * 화면에 나오는 순서와 설명은 SwaggerConfig가 정한다.
 */
object ApiTags {
	const val AUTH = "인증(auth)"
	const val USER = "회원(user)"
	const val PLACE = "장소(place)"
	const val QUEST = "퀘스트(quest)"
	const val COMPLETION = "도착 인증(completion)"
	const val POINT = "포인트(point)"
	const val RANKING = "랭킹(ranking)"
	const val HEALTH = "상태 확인(health)"
	const val USER_QUEST = "사용자 퀘스트(userquest)"
	const val REVIEW = "장소 한줄평(review)"
}
