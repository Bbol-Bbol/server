package com.bbolbbol.server.domain.review.exception

import com.bbolbbol.server.global.error.ErrorCode
import org.springframework.http.HttpStatus

/**
 * 장소 한줄평은 Notion 명세에 없는 기능이라 번호도 명세에 없다(임시 번호, 팀 확인 필요). 번호 모양은 명세의 규칙을 따랐다:
 * 도메인 + HTTP 상태 코드 + 일련번호(REVIEW4001 등).
 * 다른 도메인의 코드를 그대로 쓰는 경우: COMMON400(입력값 오류: 내용과 키워드 둘 다 없음, 100자 넘음, 모르는 키워드, 키워드 3개 넘음),
 * PLACE404(없거나 비활성인 장소).
 */
enum class ReviewErrorCode(
	override val status: HttpStatus,
	override val code: String,
	override val message: String,
) : ErrorCode {

	/** NOT IN SPEC: 내용에 금칙어(욕설)가 있다. data는 COMMON400과 같은 모양(errors[].field, reason)으로 걸린 칸(content)을 알려 준다. 팀 확인 필요. */
	FORBIDDEN_WORD(HttpStatus.BAD_REQUEST, "REVIEW4001", "한줄평에 사용할 수 없는 단어가 들어 있습니다."),

	/** NOT IN SPEC: 내 한줄평은 신고할 수 없다. 팀 확인 필요. */
	SELF_REPORT(HttpStatus.BAD_REQUEST, "REVIEW4002", "내 한줄평은 신고할 수 없습니다."),

	/** NOT IN SPEC: 그 장소에 도착 인증을 한 적이 없어 한줄평을 쓸 수 없다. 팀 확인 필요. */
	NOT_VISITED(HttpStatus.FORBIDDEN, "REVIEW4031", "도착 인증을 한 장소에만 한줄평을 쓸 수 있습니다."),

	/** NOT IN SPEC: 이 장소에 쓴 내 한줄평이 없다(고치기, 지우기). 팀 확인 필요. */
	NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW404", "작성한 한줄평이 없습니다."),

	/** NOT IN SPEC: 신고하려는 한줄평이 없거나(지워짐) 이미 숨겨졌다. 팀 확인 필요. */
	REVIEW_NOT_FOUND(HttpStatus.NOT_FOUND, "REVIEW4041", "존재하지 않거나 숨겨진 한줄평입니다."),

	/** NOT IN SPEC: 이 장소에 이미 한줄평을 썼다(한 사람은 한 장소에 하나만, 고치려면 수정 API를 쓴다). 팀 확인 필요. */
	ALREADY_WRITTEN(HttpStatus.CONFLICT, "REVIEW409", "이미 이 장소에 한줄평을 썼습니다."),

	/** NOT IN SPEC: 이미 신고한 한줄평이다. 팀 확인 필요. */
	ALREADY_REPORTED(HttpStatus.CONFLICT, "REVIEW4091", "이미 신고한 한줄평입니다."),
}
