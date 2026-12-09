package com.bbolbbol.server.domain.ranking.controller

import com.bbolbbol.server.domain.ranking.dto.PlaceRankingResponse
import com.bbolbbol.server.domain.ranking.dto.StreakRankingResponse
import com.bbolbbol.server.domain.ranking.dto.UserRankingResponse
import com.bbolbbol.server.domain.ranking.service.RankingPeriod
import com.bbolbbol.server.domain.ranking.service.RankingService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 인증 필요. period가 없는 값이면 타입 변환 실패로 COMMON400, 유저 랭킹은 period 필수다. */
@Tag(name = ApiTags.RANKING)
@RestController
@RequestMapping("/rankings")
class RankingController(private val rankingService: RankingService) {

	@Operation(
		operationId = "userRankings",
		summary = "사용자 포인트 랭킹",
		description = "기간 동안 받은 포인트(사진 보너스, 장소 임무 보너스, 사용자 퀘스트 성공 보너스 포함) 순위입니다. 기준은 적립 시각(한국 시간)입니다.\n\n" +
			"- `period`: 필수. `DAY`(오늘), `WEEK`(이번 주, 월~일), `MONTH`(이번 달)\n" +
			"- `size`: 기본 50, 1~100\n" +
			"- 같은 점수는 같은 순위이고 다음 순위는 건너뜁니다(1, 2, 2, 4). 같은 순위 안에서는 도착 인증 횟수가 많은 순입니다. `completionCount`는 기간 동안의 도착 인증 횟수입니다.\n" +
			"- 탈퇴한 사용자와 온보딩을 마치지 않았거나 닉네임이 없는 사용자는 빠집니다. 내가 빠졌거나 기간 동안 받은 포인트가 없으면 `me`는 null입니다.\n" +
			"- 요청마다 계산하고, `updatedAt`은 계산한 시각입니다.\n\n" +
			"**Notion과 다른 점**: 순위를 저장하거나 캐시하지 않고 요청마다 계산합니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/users")
	fun users(
		@AuthenticationPrincipal userId: Long,
		@RequestParam period: RankingPeriod,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<UserRankingResponse> =
		ApiResponse.ok(rankingService.userRanking(userId, period, size))

	@Operation(
		operationId = "placeRankings",
		summary = "인기 장소 랭킹",
		description = "기간 동안 도착 인증이 많은 장소의 순위입니다. 횟수가 같으면 인증한 사람 수가 많은 순이고, 그것도 같으면 같은 순위입니다.\n\n" +
			"- `period`: `DAY`, `WEEK`, `MONTH`. 기본 `WEEK`\n" +
			"- `category`: 카테고리 코드 하나로 거릅니다.\n" +
			"- `size`: 기본 10, 1~50\n" +
			"- 탈퇴한 사용자의 인증도 셉니다.\n" +
			"- 지금 갈 수 없는 장소는 뺍니다: 운영하지 않는(비활성) 장소, 그리고 오늘이 기간 밖인 행사(끝났거나 아직 열지 않은 행사). " +
			"목록의 장소는 모두 `GET /places/{placeId}`로 열 수 있습니다. 빠진 행사의 인증 기록, 포인트, 유저 랭킹 점수는 그대로입니다.\n\n" +
			"**Notion과 다른 점**: 비활성 장소와 기간 밖 행사를 빼는 규칙은 Notion에 없습니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/places")
	fun places(
		@RequestParam(required = false) period: RankingPeriod?,
		@RequestParam(required = false) category: String?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<PlaceRankingResponse> =
		ApiResponse.ok(rankingService.placeRanking(period, category, size))

	@Operation(
		operationId = "streakRankings",
		summary = "연속 참여 랭킹",
		description = "지금 이어지고 있는 연속 참여 일수(`streakDays`) 순위입니다. 하루에 도착 인증을 한 번이라도 하면(재방문 포함) 참여한 날이고, 날짜는 한국 시간 기준입니다.\n\n" +
			"- 오늘 참여했으면 오늘부터, 오늘은 아직이고 어제 참여했으면 어제부터 거슬러 올라가며 이어진 날을 셉니다. 하루라도 빠지면 끊깁니다.\n" +
			"- `size`: 기본 10, 1~50\n" +
			"- 같은 일수는 같은 순위이고, 같은 순위 안에서는 최장 기록이 긴 순입니다. 연속 일수가 0인 사용자는 목록에 없고, 내가 0이면 `me`는 null입니다. `me.longestStreakDays`는 내 최장 기록입니다.\n" +
			"- 탈퇴한 사용자와 온보딩을 마치지 않았거나 닉네임이 없는 사용자는 빠집니다.\n\n" +
			"**Notion과 다른 점**: 연속 일수를 저장하지 않고 요청마다 계산합니다. Notion은 연속 참여 랭킹의 제외 규칙을 정하지 않았습니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/streaks")
	fun streaks(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<StreakRankingResponse> =
		ApiResponse.ok(rankingService.streakRanking(userId, size))
}
