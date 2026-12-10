package com.bbolbbol.server.domain.completion.controller

import com.bbolbbol.server.domain.completion.dto.CompletionCard
import com.bbolbbol.server.domain.completion.dto.CompletionLogPage
import com.bbolbbol.server.domain.completion.service.CompletionCardService
import com.bbolbbol.server.domain.completion.dto.CompletionRequest
import com.bbolbbol.server.domain.completion.dto.CompletionResponse
import com.bbolbbol.server.domain.completion.dto.PhotoMission
import com.bbolbbol.server.domain.completion.service.CompletionService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiCreated
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.media.SchemaProperty
import io.swagger.v3.oas.annotations.parameters.RequestBody as SwaggerRequestBody
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import com.bbolbbol.server.domain.completion.dto.PhotoUploadResponse
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.multipart.MultipartFile
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** 모든 엔드포인트는 인증이 필요하다(SecurityConfig의 anyRequest().authenticated()). */
@Tag(name = ApiTags.COMPLETION)
@RestController
class CompletionController(
	private val completionService: CompletionService,
	private val cardService: CompletionCardService,
) {

	@Operation(
		summary = "도착 인증",
		description = "장소에 도착했음을 인증하고 포인트를 적립합니다. 성공하면 HTTP 201입니다.\n\n" +
			"- 요청: `lat`, `lng`(지금 위치), `accuracy`(GPS 정확도, m), `isMockLocation`(모의 위치 여부) 모두 필수\n" +
			"- 검사 순서: 온보딩 완료(`COMPLETION4031`) → 장소(`PLACE404`) → 같은 장소는 하루 1번(`COMPLETION409`) → 모의 위치(`COMPLETION4003`) → 정확도 100m 이하(`COMPLETION4002`) → 장소의 인증 반경 안(`COMPLETION4001`)\n" +
			"- 점수: 첫 방문은 장소 점수 전액, 재방문은 절반(내림)입니다. `totalPoint`는 적립한 뒤의 내 전체 포인트입니다.\n" +
			"- 첫 방문이면 `photoDeadline`(인증 + 1시간)까지 사진을 올려 보너스 50점(`photoBonusPoint`)을 받을 수 있습니다. 재방문이면 `photoBonusPoint`는 0, `photoDeadline`은 null입니다.\n" +
			"- 장소 임무: `missionDeadline`(인증 + 1시간)까지 임무를 통과한 사진을 올리면 임무 보너스 `missionBonusPoint`(30점)를 더 받을 수 있습니다. 첫 방문과 재방문 모두 같은 값이고 `missionDeadline`은 null이 아닙니다(사진 업로드 API의 `missionCode`, `missionPassed` 참고).\n" +
			"- \"하루\"는 한국 시간 날짜 기준입니다.\n" +
			"- 기간 한정 장소(행사)는 오늘이 기간(`availableFrom`~`availableUntil`) 밖이면 없는 장소와 같이 `PLACE404`입니다.\n\n" +
			"**Notion과 다른 점**: 온보딩 미완료 코드(`COMPLETION4031`)와 검사 순서는 Notion에 없어서 정한 값입니다. `missionBonusPoint`와 `missionDeadline`(장소 임무)은 Notion에 없는 추가 필드입니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "COMPLETION4031", "PLACE404", "COMPLETION409", "COMPLETION4003", "COMPLETION4002", "COMPLETION4001")
	@PostMapping("/places/{placeId}/completions")
	fun complete(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
		@Valid @RequestBody request: CompletionRequest,
	): ResponseEntity<ApiResponse<CompletionResponse>> {
		val result = completionService.complete(
			userId, placeId, request.lat!!, request.lng!!, request.accuracy!!, request.isMockLocation!!,
		)
		return ApiResponse.created(result, "퀘스트를 완료했습니다.")
	}

	/**
	 * multipart 파트 이름은 명세대로 photo. 파트가 없으면 GlobalExceptionHandler가 FILE4001로 응답한다.
	 * 임무 폼 필드(missionCode, missionPassed)는 파일 이름이 없는 multipart 파트라 서블릿 컨테이너가 요청 파라미터로 넘긴다.
	 * 형식 검사([missionOf])는 서비스의 검사(COMPLETION404 등)보다 먼저 한다.
	 * springdoc은 multipart API의 @RequestParam을 쿼리 파라미터로 적으므로, 두 필드를 문서에서 숨기고(@Parameter(hidden))
	 * 본문 모양을 직접 적는다(@SwaggerRequestBody). 파트를 더하거나 바꾸면 이 모양도 같이 고친다.
	 */
	@Operation(
		summary = "인증 사진 업로드",
		description = "도착 인증에 사진을 붙입니다(multipart, 파트 이름 `photo`). 성공하면 HTTP 201입니다.\n\n" +
			"- 첫 방문 인증은 인증 시각부터 1시간 안에 올려야 하고(`COMPLETION4004`) 사진 보너스 50점(`bonusPoint`)을 받습니다. 재방문 인증은 마감이 없고 사진 보너스는 0점입니다.\n" +
			"- 장소 임무(선택): 사진과 함께 **폼 필드** 두 개를 보낼 수 있습니다(파일이 아닌 multipart 파트, JSON이 아니라 평문 값).\n" +
			"  - `missionCode`: 앱이 낸 임무의 코드. 영문 대문자, 숫자, 밑줄(`_`) 1~40자(`^[A-Z0-9_]{1,40}\$`, 예: `CAFE_DRINK`)\n" +
			"  - `missionPassed`: 휴대폰이 사진을 보고 판정한 결과. 정확히 `true` 또는 `false`\n" +
			"  - 둘 다 보내거나 둘 다 빼야 합니다. 하나만 있거나 형식이 틀리면 `COMMON400`이고 `data.errors`에 필드 이름이 담깁니다(따옴표가 붙은 `\"CAFE_DRINK\"`, `1`, `TRUE`도 틀린 형식). 형식은 인증 기록 검사(`COMPLETION404` 등)보다 먼저 봅니다.\n" +
			"  - `missionPassed`가 `true`이고 올린 시각이 인증 + 1시간 이하(정각 포함)면 임무 보너스 30점(`missionBonusPoint`)을 받습니다. 첫 방문과 재방문 모두 받습니다.\n" +
			"  - `false`이거나 1시간이 지났으면 `missionBonusPoint`는 0이고 임무 코드와 결과만 기록합니다. 재방문은 1시간이 지나도 사진은 올라가고 임무 보너스만 없습니다. 두 필드를 빼면(옛 앱) 전과 똑같이 동작하고 `missionBonusPoint`는 0입니다.\n" +
			"  - 임무 목록과 판정은 앱에 있습니다. 서버는 코드가 실제 임무인지 확인하지 않고 휴대폰의 판정을 믿습니다.\n" +
			"- 응답의 `bonusPoint`는 사진 보너스만이고(임무 보너스 제외) `totalPoint`는 사진 보너스와 임무 보너스를 모두 더한 뒤의 내 전체 포인트입니다.\n" +
			"- 인증 하나에 사진은 한 번만 올릴 수 있습니다(`COMPLETION4091`). 그래서 임무 보너스도 인증 하나에 한 번입니다. 내 인증이 아니면 `COMPLETION403`, 없으면 `COMPLETION404`입니다.\n" +
			"- JPEG·PNG만 받고 10MB 이하입니다(`FILE413`). 파트가 없거나 그 밖의 형식(HEIC 등)이거나 이미지가 아니면 `FILE4001`입니다. 서버는 위치 정보(EXIF)를 지우고 긴 변 1920px 이하 JPEG로 다시 저장합니다.\n" +
			"- 화소 수가 1600만(약 4600x3450)을 넘거나 한 변이 16,384px을 넘는 사진도 `FILE4001`입니다. 큰 사진은 앱이 줄여서 올립니다.\n" +
			"- 사진 처리 요청이 몰리면 `COMPLETION503`이고, 잠시 뒤 다시 시도하면 됩니다.\n" +
			"- 응답의 `photoUrl`은 `/files/...` 상대 경로입니다. 서버 주소를 붙여 쓰고, 내려받을 때 Authorization 헤더가 필요합니다(`GET /files/{directory}/{name}`).\n\n" +
			"**Notion과 다른 점**: HEIC는 받지 않습니다(앱이 JPEG로 바꿔 보냄). `photoUrl`은 절대 주소가 아니라 상대 경로입니다(`storage.public-base-url`을 정하면 그 값이 앞에 붙음). `COMPLETION503`은 Notion에 없는 코드입니다. " +
			"장소 임무(폼 필드 `missionCode`·`missionPassed`, 응답 `missionBonusPoint`, 임무 보너스 30점)는 Notion에 없는 추가 기능입니다. 기존 필드의 이름과 뜻은 그대로입니다.",
	)
	@SwaggerRequestBody(
		content = [
			Content(
				mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
				schema = Schema(type = "object", requiredProperties = ["photo"]),
				schemaProperties = [
					SchemaProperty(
						name = "photo",
						schema = Schema(type = "string", format = "binary", description = "인증 사진 파일(JPEG, PNG, 10MB 이하)"),
					),
					SchemaProperty(
						name = "missionCode",
						schema = Schema(
							type = "string", pattern = "^[A-Z0-9_]{1,40}$",
							description = "(선택, 폼 필드) 장소 임무 코드(예: `CAFE_DRINK`). `missionPassed`와 함께 보냅니다.",
						),
					),
					SchemaProperty(
						name = "missionPassed",
						schema = Schema(
							type = "string", allowableValues = ["true", "false"],
							description = "(선택, 폼 필드) 휴대폰이 판정한 임무 통과 여부. `missionCode`와 함께 보냅니다.",
						),
					),
				],
			),
		],
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "FILE4001", "COMPLETION404", "COMPLETION403", "COMPLETION4091", "COMPLETION4004", "FILE413", "COMPLETION503")
	@PostMapping("/completions/{completionId}/photo", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
	fun uploadPhoto(
		@AuthenticationPrincipal userId: Long,
		@PathVariable completionId: Long,
		@RequestPart("photo") photo: MultipartFile,
		@Parameter(hidden = true) @RequestParam(required = false) missionCode: String?,
		@Parameter(hidden = true) @RequestParam(required = false) missionPassed: String?,
	): ResponseEntity<ApiResponse<PhotoUploadResponse>> =
		ApiResponse.created(
			completionService.uploadPhoto(userId, completionId, photo, missionOf(missionCode, missionPassed)),
			"사진이 등록되었습니다.",
		)

	/**
	 * 임무 폼 필드 두 개를 확인해 [PhotoMission]으로 바꾼다. 둘 다 없으면 임무 없는 업로드(null)다.
	 * 하나만 있거나 형식이 틀리면 COMMON400 + data.errors다.
	 * missionPassed를 Boolean으로 받지 않는 이유: Spring이 1, yes, on도 true로 바꾸므로 "true"/"false"만 받으려면 문자열로 받아 직접 봐야 한다.
	 */
	private fun missionOf(missionCode: String?, missionPassed: String?): PhotoMission? {
		if (missionCode == null && missionPassed == null) return null
		val errors = mutableListOf<FieldError>()
		when {
			missionCode == null -> errors += FieldError("missionCode", "missionPassed를 보내면 missionCode도 보내야 합니다.")
			!MISSION_CODE.matches(missionCode) ->
				errors += FieldError("missionCode", "missionCode는 영문 대문자, 숫자, 밑줄(_) 1~40자여야 합니다.")
		}
		when (missionPassed) {
			null -> errors += FieldError("missionPassed", "missionCode를 보내면 missionPassed도 보내야 합니다.")
			"true", "false" -> Unit
			else -> errors += FieldError("missionPassed", "missionPassed는 true 또는 false여야 합니다.")
		}
		if (missionCode == null || errors.isNotEmpty()) throw BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
		return PhotoMission(missionCode, missionPassed == "true")
	}

	@Operation(
		summary = "인증 카드",
		description = "인증 하나를 SNS에 공유할 카드로 그릴 값을 돌려줍니다. 카드 이미지는 앱이 그리고, 서버는 값만 줍니다. 내 인증만 볼 수 있습니다.\n\n" +
			"- `photoUrl`: 인증 사진(`/files/...` 상대 경로, 내려받을 때 Authorization 헤더 필요). 사진을 안 올렸으면 null이고 앱이 기본 이미지를 그립니다.\n" +
			"- `place`: 장소 이름, 카테고리 코드(`category`)와 이름(`categoryName`), 구 이름(`district`, 예: `종로구`, 못 읽으면 null). 위치 노출을 줄이려고 좌표와 상세 주소는 주지 않습니다.\n" +
			"- `visitedAt`: 인증 시각(한국 시간). `isFirstVisit`: 이 장소 첫 방문인지. `earnedPoint`: 이 방문으로 받은 점수 합계(기본 점수 + 사진 보너스 + 임무 보너스). `nickname`: 내 닉네임\n" +
			"- 몇 번째인지(모두 **이 인증 시점까지** 센 값이라 나중에 다시 열어도 같습니다):\n" +
			"  - `visitNumber`: 이 장소를 내가 몇 번째로 인증했는지(\"3번째 방문\")\n" +
			"  - `myCompletionNumber`: 나의 몇 번째 인증인지(\"27번째 인증\"), `myPlaceNumber`: 지금까지 다녀온 서로 다른 장소 수(\"18번째 장소\")\n" +
			"  - `categoryVisitNumber`: 같은 카테고리에서 몇 번째 인증인지(\"유적지 5번째\")\n" +
			"  - `streakDays`: 인증한 날부터 거슬러 이어진 연속 참여 일수(1 이상)\n" +
			"  - `placeVisitorNumber`: 내 첫 방문까지 이 장소를 인증한 서로 다른 사람 수(나 포함, \"42번째 뽈뽈러\"). 재방문 카드도 첫 방문 기준이라 같은 값입니다.\n" +
			"- 검사 순서: 인증 기록 없음(`COMPLETION404`) → 내 인증이 아님(`COMPLETION403`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다(아이디어 \"인증 카드 공유\").",
	)
	@ApiErrorCodes("COMMON400", "COMPLETION404", "COMPLETION403")
	@GetMapping("/completions/{completionId}/card")
	fun card(@AuthenticationPrincipal userId: Long, @PathVariable completionId: Long): ApiResponse<CompletionCard> =
		ApiResponse.ok(cardService.card(userId, completionId))

	@Operation(
		summary = "활동 일지",
		description = "내 도착 인증 기록을 최신순으로 돌려줍니다. 방문 하나가 한 줄입니다.\n\n" +
			"- `from`, `to`: 날짜(`2026-11-19`). 한국 시간 기준이고 `to`는 그날 끝까지 포함합니다. `from`이 `to`보다 늦으면 `COMMON400`입니다.\n" +
			"- `category`: 카테고리 코드 하나로 거릅니다.\n" +
			"- `cursor`: 이전 응답의 `nextCursor`(1 이상). `size`: 기본 20, 1~50\n" +
			"- 줄마다 `earnedPoint`는 그 방문으로 받은 점수 합계(기본 점수 + 사진 보너스 + 임무 보너스)이고, `photoUrl`은 사진이 없으면 null, 있으면 `/files/...` 상대 경로입니다.\n" +
			"- 장소 임무 결과(인증을 다시 열 때 임무 완료 표시에 씁니다):\n" +
			"  - `missionCode`: 사진과 함께 기록된 임무 코드(예: `CAFE_DRINK`). 임무 없이 올린 사진이거나 사진이 없으면 null\n" +
			"  - `missionPassed`: 기록된 판정 결과(`true`/`false`). 임무 코드가 없으면 null\n" +
			"  - `missionBonusPoint`: 이 인증에서 받은 임무 보너스(0 또는 30). 통과(`true`)여도 인증 뒤 1시간이 지나 올렸으면 0입니다. null이 아닙니다.\n\n" +
			"**Notion과 다른 점**: `missionCode`, `missionPassed`, `missionBonusPoint`(장소 임무)는 Notion에 없는 추가 필드입니다. 기존 필드의 이름과 뜻은 그대로입니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/users/me/completions")
	fun log(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
		@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
		@RequestParam(required = false) category: String?,
		@RequestParam(required = false) cursor: Long?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<CompletionLogPage> =
		ApiResponse.ok(completionService.log(userId, from, to, category, cursor, size))

	private companion object {
		/** 임무 코드 형식. 전체가 맞아야 한다(Regex.matches). 임무 목록은 앱에 있어서 서버는 형식만 본다. */
		val MISSION_CODE = Regex("[A-Z0-9_]{1,40}")
	}
}
