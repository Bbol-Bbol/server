package com.bbolbbol.server.domain.review.controller

import com.bbolbbol.server.domain.review.dto.MyPlaceReview
import com.bbolbbol.server.domain.review.dto.PlaceReviewPage
import com.bbolbbol.server.domain.review.dto.PlaceReviewRequest
import com.bbolbbol.server.domain.review.dto.ReviewReportRequest
import com.bbolbbol.server.domain.review.dto.ReviewTagListResponse
import com.bbolbbol.server.domain.review.entity.ReviewReportReason
import com.bbolbbol.server.domain.review.service.PlaceReviewService
import com.bbolbbol.server.domain.review.service.ReviewReportService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiCreated
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.config.swagger.ErrorData
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * 장소 한줄평(키워드, 한 줄 후기, 사진). 모든 엔드포인트는 인증이 필요하다(SecurityConfig의 anyRequest().authenticated()).
 * Notion 명세에 없는 기능이다. 내 한줄평은 장소마다 하나라 `/places/{placeId}/reviews/me`로 가리키고, 신고는 남의 한줄평이라 id로 가리킨다.
 */
@Tag(name = ApiTags.REVIEW)
@RestController
class PlaceReviewController(
	private val reviewService: PlaceReviewService,
	private val reportService: ReviewReportService,
) {

	@Operation(
		summary = "한줄평 키워드 목록",
		description = "한줄평에 고를 수 있는 키워드를 큰 분류별로 돌려줍니다. 앱은 문구를 박아 두지 말고 이 목록을 그려 주세요(문구가 바뀌어도 앱을 고치지 않아도 됩니다).\n\n" +
			"- `maxTags`: 한 한줄평에 고를 수 있는 키워드 수(지금 3). 분류 제한은 없습니다.\n" +
			"- `maxContentLength`: 한 줄 후기 최대 글자 수(지금 100, 이모지는 2칸: JavaScript `length`와 같게 셉니다).\n" +
			"- `groups[]`: 분류(`group` 코드, `groupName` 문구)와 그 안의 키워드(`tags[].code`, `tags[].name`). 순서가 화면 순서입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@GetMapping("/review-tags")
	fun tags(): ApiResponse<ReviewTagListResponse> =
		ApiResponse.ok(ReviewTagListResponse.of(PlaceReviewService.MAX_CONTENT_LENGTH))

	@Operation(
		summary = "장소 한줄평 목록",
		description = "장소의 한줄평을 최신순으로 돌려줍니다(커서 방식). 숨긴(신고 3명) 한줄평은 빠집니다.\n\n" +
			"- `cursor`: 앞 쪽의 `nextCursor`. 첫 쪽은 빼고 보냅니다(1 이상).\n" +
			"- `size`: 한 번에 받을 개수(1~50, 기본 20)\n" +
			"- `canWrite`: 이 장소에 도착 인증을 한 적이 있고 아직 한줄평을 안 썼으면 true입니다(\"한줄평 쓰기\" 버튼).\n" +
			"- `myReview`: 내가 쓴 한줄평(없으면 null). `hidden`이 true면 신고가 쌓여 다른 사람에게 숨겨진 상태입니다.\n" +
			"- `totalCount`, `tagCounts`: 쪽과 상관없이 장소 전체 기준입니다. `tagCounts`는 많이 받은 순(같으면 키워드 순서)입니다.\n" +
			"- `items[]`: 쓴 사람의 `nickname`, `profileColor`(고르지 않았으면 null), `profileImageUrl`(사진이 없으면 null)과 `content`(키워드만 고르면 null), " +
			"`tags`, `photoUrl`(사진이 없으면 null), `createdAt`, `updatedAt`, `isMine`(내 한줄평이면 true). 내 한줄평도 목록에 들어 있습니다.\n" +
			"- 없거나 비활성인 장소는 `PLACE404`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "PLACE404")
	@GetMapping("/places/{placeId}/reviews")
	fun list(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
		@RequestParam(required = false) cursor: Long?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<PlaceReviewPage> =
		ApiResponse.ok(reviewService.list(userId, placeId, cursor, size))

	@Operation(
		summary = "한줄평 쓰기",
		description = "도착 인증을 한 적이 있는 장소에 한줄평을 남깁니다. 한 사람은 한 장소에 하나만 쓸 수 있고(고칠 때는 PATCH), 포인트는 없습니다. 성공하면 HTTP 201입니다.\n\n" +
			"- `content`: 한 줄 후기(선택, 100자, 앞뒤 공백은 지웁니다)\n" +
			"- `tags`: 키워드 코드 배열(선택, 최대 3개, `GET /review-tags`의 코드). 같은 코드를 두 번 보내면 하나로 칩니다.\n" +
			"- `content`와 `tags` 중 하나는 있어야 합니다. 어기면 `COMMON400`이고 `data.errors[].field`가 `content`나 `tags`입니다.\n" +
			"- 사진은 쓴 뒤에 `POST /places/{placeId}/reviews/me/photo`로 따로 올립니다. 같은 사진으로 사진 보너스를 받으려면 인증 사진 업로드(`POST /completions/{completionId}/photo`)도 따로 부릅니다.\n" +
			"- 검사 순서: 입력(`COMMON400`) → 금칙어(`REVIEW4001`, `data.errors`에 `content`) → 장소(`PLACE404`) → 이 장소 인증 기록(`REVIEW4031`) → 이미 씀(`REVIEW409`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 에러 코드(REVIEW*)는 임시 번호입니다.",
	)
	@ApiCreated
	@ApiErrorCodes(
		"COMMON400", "REVIEW4001", "PLACE404", "REVIEW4031", "REVIEW409",
		data = [ErrorData("REVIEW4001", FORBIDDEN_WORD_DATA)],
	)
	@PostMapping("/places/{placeId}/reviews")
	fun write(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
		@RequestBody request: PlaceReviewRequest,
	): ResponseEntity<ApiResponse<MyPlaceReview>> =
		ApiResponse.created(reviewService.write(userId, placeId, request.content, request.tags), "한줄평을 남겼습니다.")

	@Operation(
		summary = "내 한줄평 고치기",
		description = "이 장소에 쓴 내 한줄평의 내용과 키워드를 보낸 값으로 **통째로** 바꿉니다(뺀 칸은 비웁니다: `tags`를 빼면 키워드가 모두 빠집니다). 사진과 작성 시각은 그대로이고 `updatedAt`만 바뀝니다.\n\n" +
			"- 규칙은 쓰기와 같습니다(`content`나 `tags` 중 하나는 필수, 100자, 키워드 3개).\n" +
			"- 검사 순서: 입력(`COMMON400`) → 금칙어(`REVIEW4001`) → 내 한줄평 없음(`REVIEW404`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes(
		"COMMON400", "REVIEW4001", "REVIEW404",
		data = [ErrorData("REVIEW4001", FORBIDDEN_WORD_DATA)],
	)
	@PatchMapping("/places/{placeId}/reviews/me")
	fun edit(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
		@RequestBody request: PlaceReviewRequest,
	): ApiResponse<MyPlaceReview> =
		ApiResponse.ok(reviewService.edit(userId, placeId, request.content, request.tags), "한줄평을 고쳤습니다.")

	@Operation(
		summary = "내 한줄평 지우기",
		description = "이 장소에 쓴 내 한줄평을 지웁니다(사진, 받은 신고도 함께). 지운 뒤 다시 쓸 수 있습니다. 내 한줄평이 없으면 `REVIEW404`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "REVIEW404")
	@DeleteMapping("/places/{placeId}/reviews/me")
	fun delete(@AuthenticationPrincipal userId: Long, @PathVariable placeId: Long): ApiResponse<Unit> {
		reviewService.delete(userId, placeId)
		return ApiResponse.ok(message = "한줄평을 지웠습니다.")
	}

	@Operation(
		summary = "한줄평 사진 올리기",
		description = "내 한줄평에 사진 한 장을 올립니다(선택). 이미 있으면 새 사진으로 바꾸고 옛 사진은 지웁니다. 성공하면 HTTP 201이고 `data`는 바뀐 내 한줄평입니다(`photoUrl`).\n\n" +
			"- multipart 파트 이름은 `photo`, JPEG나 PNG, 10MB까지입니다. 서버가 위치 정보(EXIF)를 지우고 JPEG(긴 변 1920px 이하)로 다시 저장합니다.\n" +
			"- 인증 사진과는 따로 저장합니다. 사진 보너스는 인증 사진 업로드로만 받습니다.\n" +
			"- 검사 순서: 내 한줄평 없음(`REVIEW404`) → 크기(`FILE413`) → 형식(`FILE4001`, 파트 없음 포함) → 처리 요청 많음(`FILE503`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "REVIEW404", "FILE413", "FILE4001", "FILE503")
	@PostMapping("/places/{placeId}/reviews/me/photo", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
	fun uploadPhoto(
		@AuthenticationPrincipal userId: Long,
		@PathVariable placeId: Long,
		@RequestPart("photo") photo: MultipartFile,
	): ResponseEntity<ApiResponse<MyPlaceReview>> =
		ApiResponse.created(reviewService.uploadPhoto(userId, placeId, photo), "한줄평 사진을 올렸습니다.")

	@Operation(
		summary = "한줄평 사진 지우기",
		description = "내 한줄평의 사진을 지웁니다. 내용과 키워드는 그대로입니다. 사진이 없어도 성공입니다. 내 한줄평이 없으면 `REVIEW404`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "REVIEW404")
	@DeleteMapping("/places/{placeId}/reviews/me/photo")
	fun deletePhoto(@AuthenticationPrincipal userId: Long, @PathVariable placeId: Long): ApiResponse<Unit> {
		reviewService.deletePhoto(userId, placeId)
		return ApiResponse.ok(message = "한줄평 사진을 지웠습니다.")
	}

	@Operation(
		summary = "한줄평 신고",
		description = "부적절한 한줄평을 신고합니다. 성공하면 HTTP 201이고 `data`는 null입니다. 사유 `reason`은 `SPAM`(광고, 도배), `ABUSE`(욕설, 혐오), " +
			"`INAPPROPRIATE`(부적절한 내용, 사진 포함), `MISLEADING`(장소와 상관없거나 사실과 다름), `OTHER` 중 하나입니다.\n\n" +
			"- 한 사람은 한 한줄평을 한 번만 신고할 수 있고, 3명이 신고하면 숨겨집니다(목록, 개수, 키워드 개수에서 빠지고 쓴 사람만 `myReview.hidden`으로 압니다).\n" +
			"- 검사 순서: 없거나 숨긴 한줄평(`REVIEW4041`) → 내 한줄평(`REVIEW4002`) → 이미 신고함(`REVIEW4091`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 신고를 사람이 검토하는 절차는 없고 숨기기만 합니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "REVIEW4041", "REVIEW4002", "REVIEW4091")
	@PostMapping("/reviews/{reviewId}/reports")
	fun report(
		@AuthenticationPrincipal userId: Long,
		@PathVariable reviewId: Long,
		@Valid @RequestBody request: ReviewReportRequest,
	): ResponseEntity<ApiResponse<Unit>> {
		reportService.report(userId, reviewId, ReviewReportReason.valueOf(request.reason!!))
		return ApiResponse.created(message = "신고했습니다.")
	}

	private companion object {
		/** REVIEW4001의 data 예시(COMMON400과 같은 모양, 걸린 칸만 알려 준다). */
		const val FORBIDDEN_WORD_DATA = """{"errors": [{"field": "content", "reason": "한줄평에 사용할 수 없는 단어가 들어 있습니다."}]}"""
	}
}
