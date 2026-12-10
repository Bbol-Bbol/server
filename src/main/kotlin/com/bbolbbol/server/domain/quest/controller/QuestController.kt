package com.bbolbbol.server.domain.quest.controller

import com.bbolbbol.server.domain.quest.dto.QuestAcceptResponse
import com.bbolbbol.server.domain.quest.dto.QuestListResponse
import com.bbolbbol.server.domain.quest.service.QuestService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiCreated
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

/** 모든 엔드포인트는 인증이 필요하다(SecurityConfig의 anyRequest().authenticated()). */
@Tag(name = ApiTags.QUEST)
@RestController
class QuestController(private val questService: QuestService) {

	@Operation(
		summary = "퀘스트 수락",
		description = "장소의 퀘스트를 수락합니다. 요청 본문은 없고, 성공하면 HTTP 201입니다. 수락한 퀘스트는 진행 중인 퀘스트 목록(`GET /users/me/quests`)에 나옵니다.\n\n" +
			"- 지금은 수락하지 않아도 도착 인증(`POST /places/{placeId}/completions`)을 할 수 있습니다.\n" +
			"- 수락은 하루 단위(한국 시간)입니다. `expiresAt`(수락한 날의 다음 날 00:00:00)이 되면 만료되고, 그 뒤에는 다시 수락할 수 있습니다.\n" +
			"- 검사 순서: 장소(`PLACE404`, 없거나 운영하지 않는 장소, 오늘이 기간 밖인 행사 장소) → 오늘 이미 인증한 장소(`COMPLETION409`) → 이미 수락해서 진행 중(`QUEST409`)\n" +
			"- 수락 개수에는 제한이 없고, 수락할 때 위치와 온보딩 여부는 검사하지 않습니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. `QUEST409`는 임시로 정한 코드입니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "PLACE404", "COMPLETION409", "QUEST409")
	@PostMapping("/places/{placeId}/quest")
	fun accept(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
	): ResponseEntity<ApiResponse<QuestAcceptResponse>> =
		ApiResponse.created(questService.accept(userId, placeId), "퀘스트를 수락했습니다.")

	@Operation(
		summary = "퀘스트 포기",
		description = "진행 중인 퀘스트를 포기합니다. 포기한 뒤 같은 날 다시 수락할 수 있습니다.\n\n" +
			"- 진행 중인 퀘스트가 아니면 `QUEST404`입니다: 오늘 수락한 적이 없거나(어제 수락해 만료된 것 포함) 오늘 이미 인증한 장소입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. `QUEST404`는 임시로 정한 코드입니다.",
	)
	@ApiErrorCodes("COMMON400", "QUEST404")
	@DeleteMapping("/places/{placeId}/quest")
	fun abandon(@AuthenticationPrincipal userId: Long, @PathVariable placeId: Long): ApiResponse<Unit> {
		questService.abandon(userId, placeId)
		return ApiResponse.ok(message = "퀘스트를 포기했습니다.")
	}

	@Operation(
		summary = "진행 중인 퀘스트 목록",
		description = "오늘(한국 시간) 수락했고 아직 인증하지 않은 퀘스트를 수락한 순서로 돌려줍니다. 없으면 `quests`는 빈 배열입니다.\n\n" +
			"- `category`는 카테고리 코드, `radius`는 그 장소의 인증 반경(m), `expectedPoint`는 지금 인증하면 받을 점수(첫 방문은 전액, 재방문은 절반)입니다.\n" +
			"- `acceptedAt`은 수락한 시각, `expiresAt`은 만료 시각(수락한 날의 다음 날 00:00:00)입니다.\n" +
			"- 오늘 인증을 마친 퀘스트, 날짜가 바뀌어 만료된 퀘스트, 운영하지 않는(비활성) 장소의 퀘스트, 기간이 끝난 행사 장소의 퀘스트는 나오지 않습니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@GetMapping("/users/me/quests")
	fun inProgress(@AuthenticationPrincipal userId: Long): ApiResponse<QuestListResponse> =
		ApiResponse.ok(questService.inProgress(userId))
}
