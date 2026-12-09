package com.bbolbbol.server.domain.point.entity

enum class PointType {
	/** 도착 인증 기본 점수 */
	QUEST_COMPLETE,

	/** 사진 보너스(사진 업로드 구현 때 사용) */
	PHOTO_BONUS,

	/** 장소 임무 보너스: 인증 뒤 1시간 안에 올린 사진이 그 장소의 임무를 통과하면(휴대폰 판정) 30점. 첫 방문과 재방문 모두 받고 완료 기록(completion) 하나에 한 번이다. */
	MISSION_BONUS,

	/** 사용자 퀘스트 성공 보너스: 수행일 당일 참여자 2명이 인증하면 성공하고, 인증한 사람만 100점을 받는다(성공 뒤 같은 날 인증도 100점, 한 사람당 하루 1번). 완료 기록(completion)이 아니라 퀘스트를 가리킨다. */
	USER_QUEST_BONUS,
}
