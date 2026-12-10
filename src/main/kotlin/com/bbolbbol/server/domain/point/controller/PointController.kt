package com.bbolbbol.server.domain.point.controller

import com.bbolbbol.server.domain.point.dto.PointHistoryPage
import com.bbolbbol.server.domain.point.dto.PointSummary
import com.bbolbbol.server.domain.point.entity.PointType
import com.bbolbbol.server.domain.point.service.PointService
import com.bbolbbol.server.domain.point.service.PointSummaryService
import com.bbolbbol.server.domain.point.service.StatsPeriod
import com.bbolbbol.server.domain.point.service.StatsService
import com.bbolbbol.server.domain.point.dto.StatsResponse
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@Tag(name = ApiTags.POINT)
@RestController
@RequestMapping("/users/me")
class PointController(
	private val pointService: PointService,
	private val pointSummaryService: PointSummaryService,
	private val statsService: StatsService,
) {

	/** period 누락/없는 값, date 형식 오류는 타입 변환 실패로, 미래 날짜는 서비스에서 COMMON400이 된다. */
	@Operation(
		summary = "기간별 활동 통계",
		description = "기간(`period`) 동안의 내 활동을 돌려줍니다. 기준은 포인트 적립 시각(한국 시간)입니다.\n\n" +
			"- `period`: 필수. `WEEK`(월~일), `MONTH`, `YEAR`\n" +
			"- `date`: 그 날짜가 들어 있는 기간을 봅니다(`2026-11-19`). 기본은 오늘이고, 미래 날짜는 `COMMON400`입니다.\n" +
			"- `completionCount`는 도착 인증 횟수, `totalPoint`는 사진 보너스, 장소 임무 보너스, 사용자 퀘스트 성공 보너스를 포함한 점수, `placeCount`는 서로 다른 장소 수, `previous`는 바로 앞 기간의 횟수와 점수입니다.\n" +
			"- `categories`는 카테고리별 횟수와 점수(횟수 많은 순, 같으면 점수, 그다음 코드 순)이고, `timeline`은 활동이 없는 날·달도 0으로 채웁니다(WEEK 7개, MONTH 28~31개, YEAR 12개).\n\n" +
			"**Notion과 다른 점**: 적립 시각 기준이라 이번 기간에 사진 보너스나 장소 임무 보너스만 적립된 카테고리는 `count`가 0으로 올 수 있습니다. 사용자 퀘스트 성공 보너스(`USER_QUEST_BONUS`)는 장소가 없어서 `totalPoint`와 `timeline`의 `point`에는 들어가지만 `categories`에는 들어가지 않습니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/stats")
	fun stats(
		@AuthenticationPrincipal userId: Long,
		@RequestParam period: StatsPeriod,
		@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate?,
	): ApiResponse<StatsResponse> =
		ApiResponse.ok(statsService.stats(userId, period, date))


	@Operation(
		summary = "내 포인트 요약",
		description = "내 전체 포인트(`totalPoint`), 오늘(한국 시간) 받은 포인트(`todayPoint`), 도착 인증 횟수(`completionCount`)를 돌려줍니다.\n\n" +
			"**Notion과 다른 점**: Notion은 `totalPoint`를 사용자 테이블에 누적 저장하기를 권했지만, 포인트 내역의 합으로 계산합니다(응답은 같습니다).",
	)
	@GetMapping("/points")
	fun points(@AuthenticationPrincipal userId: Long): ApiResponse<PointSummary> =
		ApiResponse.ok(pointSummaryService.summary(userId))

	/** type이 QUEST_COMPLETE, PHOTO_BONUS, MISSION_BONUS, USER_QUEST_BONUS가 아니면 타입 변환 실패로 COMMON400이 된다. */
	@Operation(
		summary = "포인트 적립 내역",
		description = "내 포인트 적립 내역을 최신순으로 돌려줍니다.\n\n" +
			"- `type`: `QUEST_COMPLETE`(도착 인증), `PHOTO_BONUS`(사진 보너스), `MISSION_BONUS`(장소 임무 보너스), `USER_QUEST_BONUS`(사용자 퀘스트 성공 보너스) 중 하나로 거릅니다. 없으면 전체입니다.\n" +
			"- 장소 임무 보너스 줄은 사진 보너스 줄처럼 `completionId`, `placeId`, `placeName`, `category`가 그 인증의 장소 값이고 `point`는 30, `createdAt`은 사진을 올린 시각입니다.\n" +
			"- 사용자 퀘스트 성공 보너스 줄은 `completionId`와 `placeId`가 null이고 `userQuestId`가 퀘스트 id이며, `placeName`은 퀘스트 제목, `category`는 퀘스트의 카테고리(없으면 빈 문자열)입니다. 다른 줄은 `userQuestId`가 null입니다.\n" +
			"- `cursor`: 이전 응답의 `nextCursor`(1 이상). `size`: 기본 20, 1~50\n\n" +
			"**Notion과 다른 점**: `cursor`가 1보다 작아도 `COMMON400`입니다. `USER_QUEST_BONUS` 종류와 `userQuestId`, 그리고 `completionId`와 `placeId`가 null일 수 있는 것은 Notion에 없습니다. " +
			"`MISSION_BONUS` 종류(장소 임무 보너스)도 Notion에 없습니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/point-histories")
	fun histories(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) cursor: Long?,
		@RequestParam(required = false) size: Int?,
		@RequestParam(required = false) type: PointType?,
	): ApiResponse<PointHistoryPage> {
		val s = size ?: DEFAULT_SIZE
		val errors = mutableListOf<FieldError>()
		if (s < 1 || s > MAX_SIZE) errors += FieldError("size", "size는 1 이상 $MAX_SIZE 이하여야 합니다.")
		if (cursor != null && cursor < 1) errors += FieldError("cursor", "cursor는 1 이상이어야 합니다.")
		if (errors.isNotEmpty()) throw BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
		return ApiResponse.ok(pointService.page(userId, cursor, s, type))
	}

	private companion object {
		const val DEFAULT_SIZE = 20
		const val MAX_SIZE = 50
	}
}
