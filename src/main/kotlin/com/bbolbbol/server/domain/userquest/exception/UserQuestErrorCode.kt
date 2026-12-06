package com.bbolbbol.server.domain.userquest.exception

import com.bbolbbol.server.global.error.ErrorCode
import org.springframework.http.HttpStatus

/**
 * 사용자 퀘스트는 Notion 명세에 없는 기능이라 번호도 명세에 없다(임시 번호, 팀 확인 필요). 번호 모양은 명세의 규칙을 따랐다:
 * 도메인 + HTTP 상태 코드 + 일련번호(USERQUEST4001 등).
 * 다른 도메인의 코드를 그대로 쓰는 경우: COMMON400(입력값 오류, 날짜 규칙 포함), PLACE404(없는 장소), COMPLETION4001~4003(위치 판정),
 * COMPLETION4031(온보딩 미완료), KAKAO502(카카오 검색 실패).
 */
enum class UserQuestErrorCode(
	override val status: HttpStatus,
	override val code: String,
	override val message: String,
) : ErrorCode {

	/** NOT IN SPEC: 퀘스트가 없거나, 삭제됐거나, 숨겨졌는데 참여자가 아니거나, 초대 코드가 잘못됐다. 팀 확인 필요. */
	NOT_FOUND(HttpStatus.NOT_FOUND, "USERQUEST404", "존재하지 않거나 삭제된 퀘스트입니다."),

	/** NOT IN SPEC: 만든 사람만 할 수 있는 일(수정, 삭제, 참여자 내보내기). 팀 확인 필요. */
	CREATOR_ONLY(HttpStatus.FORBIDDEN, "USERQUEST403", "퀘스트를 만든 사람만 할 수 있습니다."),

	/** NOT IN SPEC: 오늘이 수행일이 아니라 인증할 수 없다(수행일 전이나 수행일이 지난 뒤). 만들기, 수정의 날짜 입력 오류는 COMMON400이다. 팀 확인 필요. */
	NOT_QUEST_DAY(HttpStatus.BAD_REQUEST, "USERQUEST4001", "수행일이 아닙니다."),

	/** NOT IN SPEC: 제목이나 설명에 금칙어(욕설)가 있다. data는 COMMON400과 같은 모양(errors[].field, reason)으로 걸린 칸을 알려 준다. 팀 확인 필요. */
	FORBIDDEN_WORD(HttpStatus.BAD_REQUEST, "USERQUEST4002", "제목이나 설명에 사용할 수 없는 단어가 들어 있습니다."),

	/** NOT IN SPEC: 서울 밖의 장소이거나 카카오에서 확인되지 않는 장소다. 팀 확인 필요. */
	PLACE_NOT_VERIFIED(HttpStatus.BAD_REQUEST, "USERQUEST4003", "서울 안에서 카카오로 확인되는 장소만 고를 수 있습니다."),

	/** NOT IN SPEC: 정원을 지금 참여한 사람 수보다 적게 줄이려 했다. 팀 확인 필요. */
	CAPACITY_BELOW_MEMBERS(HttpStatus.BAD_REQUEST, "USERQUEST4004", "정원은 지금 참여한 사람 수보다 적게 정할 수 없습니다."),

	/** NOT IN SPEC: 만든 사람은 할 수 없는 일이다(참여 취소, 자기 퀘스트 신고, 자기를 내보내기). 팀 확인 필요. */
	CREATOR_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "USERQUEST4005", "만든 사람은 할 수 없는 일입니다."),

	/** NOT IN SPEC: 이미 인증한 참여자는 참여를 취소하거나 내보낼 수 없다. 팀 확인 필요. */
	ALREADY_VERIFIED_LOCKED(HttpStatus.BAD_REQUEST, "USERQUEST4006", "이미 인증한 참여자는 취소하거나 내보낼 수 없습니다."),

	/** NOT IN SPEC: 모집 마감일이 지났다(참여, 참여 취소, 내보내기, 모집 마감일 수정). 마감이 지난 뒤 마감일을 늘려 다시 모집할 수도 없다. 팀 확인 필요. */
	RECRUIT_CLOSED(HttpStatus.BAD_REQUEST, "USERQUEST4007", "모집이 끝났습니다."),

	/** NOT IN SPEC: 수행일이 지났거나(성공하지 못하고 끝남) 모집에 실패한 퀘스트다(모집 실패 퀘스트 인증, 끝났거나 모집 실패한 퀘스트 수정). 팀 확인 필요. */
	QUEST_CLOSED(HttpStatus.BAD_REQUEST, "USERQUEST4008", "끝났거나 모집에 실패한 퀘스트입니다."),

	/**
	 * NOT IN SPEC: 대형 프랜차이즈 카페는 퀘스트 장소로 고를 수 없다(퀘스트 장소 범위 결정, 판정은 FranchiseCafePolicy).
	 * 후보 검색에서는 빠지므로 보통은 id를 직접 보낸 요청에서만 난다. 팀 확인 필요.
	 */
	FRANCHISE_CAFE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "USERQUEST4009", "프랜차이즈 카페는 퀘스트 장소로 고를 수 없습니다."),

	/** NOT IN SPEC: 이 퀘스트의 참여자가 아니다(인증, 참여 취소, 내보내기 대상). 팀 확인 필요. */
	NOT_A_MEMBER(HttpStatus.NOT_FOUND, "USERQUEST4041", "이 퀘스트의 참여자가 아닙니다."),

	/** NOT IN SPEC: 이미 참여한 퀘스트에 다시 참여했다. 팀 확인 필요. */
	ALREADY_JOINED(HttpStatus.CONFLICT, "USERQUEST4091", "이미 참여한 퀘스트입니다."),

	/** NOT IN SPEC: 정원이 가득 찼다. 팀 확인 필요. */
	FULL(HttpStatus.CONFLICT, "USERQUEST4092", "정원이 가득 찼습니다."),

	/** NOT IN SPEC: 이미 인증했다. 팀 확인 필요. */
	ALREADY_VERIFIED(HttpStatus.CONFLICT, "USERQUEST4093", "이미 인증했습니다."),

	/**
	 * NOT IN SPEC: 이미 성공한 퀘스트다(참여, 참여 취소, 내보내기, 수정 불가). 성공한 뒤에도 수행일 당일에는 이미 참여한 사람이 인증할 수 있어서
	 * 인증에는 쓰지 않는다. 팀 확인 필요.
	 */
	ALREADY_SUCCEEDED(HttpStatus.CONFLICT, "USERQUEST4094", "이미 성공한 퀘스트입니다."),

	/** NOT IN SPEC: 이미 신고한 퀘스트다. 팀 확인 필요. */
	ALREADY_REPORTED(HttpStatus.CONFLICT, "USERQUEST4095", "이미 신고한 퀘스트입니다."),

	/** NOT IN SPEC: 하루에 만들 수 있는 퀘스트 수를 넘었다(삭제한 퀘스트도 센다). 팀 확인 필요. */
	DAILY_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "USERQUEST429", "오늘 만들 수 있는 퀘스트 수를 넘었습니다. 내일 다시 만들어 주세요."),

	/** NOT IN SPEC: 카카오를 부르는 요청(장소 검색, 카카오 장소로 만들기)을 1분 안에 너무 많이 보냈다. 팀 확인 필요. */
	TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "USERQUEST4291", "잠시 후 다시 시도해 주세요. 요청이 너무 많아요."),
}
