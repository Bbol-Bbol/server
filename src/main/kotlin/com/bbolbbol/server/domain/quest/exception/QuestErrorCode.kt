package com.bbolbbol.server.domain.quest.exception

import com.bbolbbol.server.global.error.ErrorCode
import org.springframework.http.HttpStatus

/**
 * 퀘스트 수락은 Notion 명세에 없는 기능이라 번호도 명세에 없다(임시 번호, 팀 확인 필요).
 * 오늘 이미 인증한 장소를 수락하려 할 때는 completion 도메인의 COMPLETION409를 그대로 쓴다.
 */
enum class QuestErrorCode(
	override val status: HttpStatus,
	override val code: String,
	override val message: String,
) : ErrorCode {

	/** NOT IN SPEC: 최소로 추가한 코드, 팀 확인 필요(진행 중이 아닌 퀘스트를 포기: 오늘 수락한 적이 없거나 오늘 이미 인증함). */
	NOT_IN_PROGRESS(HttpStatus.NOT_FOUND, "QUEST404", "진행 중인 퀘스트가 아닙니다."),

	/** NOT IN SPEC: 최소로 추가한 코드, 팀 확인 필요(오늘 이미 수락해서 진행 중인 퀘스트를 다시 수락). */
	ALREADY_ACCEPTED(HttpStatus.CONFLICT, "QUEST409", "이미 수락한 퀘스트입니다."),
}
