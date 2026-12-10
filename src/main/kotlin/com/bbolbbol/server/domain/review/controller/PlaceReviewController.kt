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
 * Notion 명세에 없는 기능이다. 한줄평은 방문(도착 인증 기록) 하나에 하나라 쓰기는 방문 id(`/completions/{completionId}/review`)로,
 * 고치기, 지우기, 사진, 신고는 한줄평 id(`/reviews/{reviewId}`)로 가리킨다.
 * 쓴 사람 정보(연령대, 성별, 관심 카테고리)는 한줄평마다 공개를 고른 것(shareProfile)에만 목록에서 붙는다(writer, similarItems).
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
		description = "장소의 한줄평을 최신순으로 돌려줍니다(커서 방식). 한줄평은 방문 하나에 하나라 같은 사람이 여러 개 쓸 수 있습니다.\n\n" +
			"- `cursor`: 앞 쪽의 `nextCursor`. 첫 쪽은 빼고 보냅니다(1 이상).\n" +
			"- `size`: 한 번에 받을 개수(1~50, 기본 20)\n" +
			"- `writableVisits[]`: 이 장소에서 한줄평을 안 쓴 내 방문(도착 인증)의 `completionId`와 `visitedAt`(최신순). 쓰기는 이 `completionId`로 부릅니다.\n" +
			"- `canWrite`: `writableVisits`가 하나라도 있으면 true입니다(\"한줄평 쓰기\" 버튼).\n" +
			"- `totalCount`, `tagCounts`: 쪽과 상관없이 장소 전체 기준이고 숨긴 한줄평은 세지 않습니다. `tagCounts`는 그 키워드를 고른 한줄평 수이고 많은 순(같으면 키워드 순서)입니다.\n" +
			"- `items[]`: 쓴 사람의 `nickname`, `profileColor`(고르지 않았으면 null), `profileImageUrl`(사진이 없으면 null)과 `content`(키워드만 고르면 null), " +
			"`tags`, `photoUrl`(사진이 없으면 null), `visitedAt`(이 한줄평의 방문 시각), `createdAt`, `updatedAt`, `isMine`(내 한줄평이면 true), `hidden`. 내 한줄평도 목록에 들어 있습니다.\n" +
			"- 신고 3명으로 숨긴 한줄평은 다른 사람에게는 안 나오고, 쓴 사람의 목록에만 `hidden: true`로 나옵니다.\n" +
			"- `items[].shareProfile`: 쓴 사람이 그 한줄평에 자기 정보를 함께 보이기로 했으면 true입니다(한줄평마다 고르고 기본은 false).\n" +
			"- `items[].writer`: 쓴 사람 정보 `{ageGroup, gender, interests}`. `shareProfile`이 true이고 쓴 사람이 탈퇴하지 않았을 때만 있고 아니면 null입니다. " +
			"값은 회원 코드 그대로입니다(`TWENTIES`, `MALE`, 장소 카테고리 코드. 문구는 앱이 만듭니다). 쓴 사람이 연령대나 성별을 비공개로 했거나 입력하지 않았으면 그 칸만 null이고, " +
			"셋 다 비면 `writer`가 null입니다. 내 한줄평도 같은 규칙입니다(남에게 보이는 대로). " +
			"쓸 때의 값이 아니라 **읽을 때의 회원 정보**라서, 쓴 사람이 온보딩을 고치면 공개한 한줄평에도 바뀐 값이 보입니다.\n" +
			"- `items[].matchedInterests`: `writer.interests` 중 내 관심 카테고리와 겹치는 코드(쓴 사람의 온보딩 순서). `writer`가 null이거나 내 한줄평이면 빈 배열입니다.\n" +
			"- `similarItems[]`: \"나와 취향이 비슷한 사람\"의 한줄평(모양은 `items[]`와 같음, 최대 3개). **첫 쪽(`cursor` 없음)에서만** 채우고 그 밖에는 빈 배열입니다. " +
			"이 장소의 숨기지 않은 한줄평 중 쓴 사람 정보를 공개한(`shareProfile`) 남의 한줄평에서, 관심 카테고리가 나와 하나 이상 겹치는 것을 쓴 사람마다 가장 최신 하나씩 고릅니다. " +
			"순위는 `겹친 관심사 수 × 2 + (연령대가 같고 둘 다 공개면 1)`이 큰 순, 같으면 최신순입니다(성별은 쓰지 않습니다). " +
			"내 온보딩 관심 카테고리가 없으면 빈 배열입니다. 공개 한줄평 중 최신 100개 안에서 고릅니다. `items`와 겹칠 수 있고(같은 `reviewId`가 양쪽에 나옵니다) " +
			"`totalCount`, `tagCounts`, `nextCursor`, `hasNext`에는 영향을 주지 않습니다. 보는 사람(나)의 정보는 계산에만 쓰고 응답에 넣지 않습니다.\n" +
			"- 없거나 비활성인 장소는 `PLACE404`입니다. 기간이 끝난 행사 장소는 상세(`GET /places/{placeId}`)가 `PLACE404`여도 한줄평 목록은 그대로 나옵니다(내 기록에서 다시 볼 수 있게).\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 쓴 사람 정보 공개(`shareProfile`, `writer`, `matchedInterests`)와 `similarItems`도 Notion에 없는 기능이고, " +
			"비슷한 사람의 기준과 순위는 서버가 정한 값입니다.",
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
		description = "내 방문(도착 인증 기록) 하나에 한줄평을 남깁니다. 방문 하나에 하나라 같은 장소를 여러 번 방문하면 그만큼 쓸 수 있고, 예전 방문에도 나중에 쓸 수 있습니다. " +
			"포인트는 없습니다. 성공하면 HTTP 201입니다.\n\n" +
			"- `completionId`: 도착 인증 응답의 `completionId`(인증 직후 축하 화면에서 바로 쓸 때)나 방문 기록의 id\n" +
			"- `content`: 한 줄 후기(선택, 100자, 앞뒤 공백은 지웁니다)\n" +
			"- `tags`: 키워드 코드 배열(선택, 최대 3개, `GET /review-tags`의 코드). 같은 코드를 두 번 보내면 하나로 칩니다.\n" +
			"- `content`와 `tags` 중 하나는 있어야 합니다. 어기면 `COMMON400`이고 `data.errors[].field`가 `content`나 `tags`입니다.\n" +
			"- `shareProfile`: 이 한줄평에 내 정보(연령대, 성별, 관심 카테고리)를 함께 보일지(선택, 빼거나 null이면 false). true면 목록에서 이 한줄평에 `writer`가 붙고 " +
			"다른 사람의 \"나와 취향이 비슷한 사람\"(`similarItems`)에 나올 수 있습니다. 값은 저장하지 않고 목록을 읽을 때의 회원 정보를 씁니다. 응답의 `shareProfile`로 저장된 값을 돌려줍니다.\n" +
			"- 사진은 쓴 뒤에 `POST /reviews/{reviewId}/photo`로 따로 올립니다. 같은 사진으로 사진 보너스를 받으려면 인증 사진 업로드(`POST /completions/{completionId}/photo`)도 따로 부릅니다.\n" +
			"- 검사 순서: 입력(`COMMON400`) → 금칙어(`REVIEW4001`, `data.errors`에 `content`) → 방문 기록 없음(`COMPLETION404`) → 내 방문이 아님(`COMPLETION403`) → 이 방문에 이미 씀(`REVIEW409`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 에러 코드(REVIEW*)는 임시 번호입니다. 쓴 사람 정보 공개(`shareProfile`)도 Notion에 없는 기능입니다.",
	)
	@ApiCreated
	@ApiErrorCodes(
		"COMMON400", "REVIEW4001", "COMPLETION404", "COMPLETION403", "REVIEW409",
		data = [ErrorData("REVIEW4001", FORBIDDEN_WORD_DATA)],
	)
	@PostMapping("/completions/{completionId}/review")
	fun write(
		@AuthenticationPrincipal userId: Long,
		@PathVariable completionId: Long,
		@RequestBody request: PlaceReviewRequest,
	): ResponseEntity<ApiResponse<MyPlaceReview>> =
		ApiResponse.created(
			reviewService.write(userId, completionId, request.content, request.tags, request.shareProfile ?: false),
			"한줄평을 남겼습니다.",
		)

	@Operation(
		summary = "내 한줄평 고치기",
		description = "내 한줄평의 내용과 키워드를 보낸 값으로 **통째로** 바꿉니다(뺀 칸은 비웁니다: `tags`를 빼면 키워드가 모두 빠집니다). 사진과 작성 시각은 그대로이고 `updatedAt`만 바뀝니다.\n\n" +
			"- 규칙은 쓰기와 같습니다(`content`나 `tags` 중 하나는 필수, 100자, 키워드 3개).\n" +
			"- `shareProfile`(내 정보 함께 보이기)도 통째로 바뀝니다. **빼거나 null이면 false(공개 안 함)로 돌아갑니다.** 공개를 유지하려면 true를 다시 보냅니다.\n" +
			"- 숨겨진(신고 3명) 내 한줄평도 고칠 수 있습니다.\n" +
			"- 검사 순서: 입력(`COMMON400`) → 금칙어(`REVIEW4001`) → 한줄평 없음(`REVIEW404`) → 내 한줄평이 아님(`REVIEW403`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 쓴 사람 정보 공개(`shareProfile`)도 Notion에 없는 기능입니다.",
	)
	@ApiErrorCodes(
		"COMMON400", "REVIEW4001", "REVIEW404", "REVIEW403",
		data = [ErrorData("REVIEW4001", FORBIDDEN_WORD_DATA)],
	)
	@PatchMapping("/reviews/{reviewId}")
	fun edit(
		@AuthenticationPrincipal userId: Long,
		@PathVariable reviewId: Long,
		@RequestBody request: PlaceReviewRequest,
	): ApiResponse<MyPlaceReview> =
		ApiResponse.ok(
			reviewService.edit(userId, reviewId, request.content, request.tags, request.shareProfile ?: false),
			"한줄평을 고쳤습니다.",
		)

	@Operation(
		summary = "내 한줄평 지우기",
		description = "내 한줄평을 지웁니다(사진, 받은 신고도 함께). 지운 뒤 그 방문에 다시 쓸 수 있습니다. " +
			"한줄평이 없으면 `REVIEW404`, 내 한줄평이 아니면 `REVIEW403`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "REVIEW404", "REVIEW403")
	@DeleteMapping("/reviews/{reviewId}")
	fun delete(@AuthenticationPrincipal userId: Long, @PathVariable reviewId: Long): ApiResponse<Unit> {
		reviewService.delete(userId, reviewId)
		return ApiResponse.ok(message = "한줄평을 지웠습니다.")
	}

	@Operation(
		summary = "한줄평 사진 올리기",
		description = "내 한줄평에 사진 한 장을 올립니다(선택). 이미 있으면 새 사진으로 바꾸고 옛 사진은 지웁니다. 성공하면 HTTP 201이고 `data`는 바뀐 내 한줄평입니다(`photoUrl`). 내용, 키워드, `shareProfile`은 그대로입니다.\n\n" +
			"- multipart 파트 이름은 `photo`, JPEG나 PNG, 10MB까지입니다. 서버가 위치 정보(EXIF)를 지우고 JPEG(긴 변 1920px 이하)로 다시 저장합니다.\n" +
			"- 인증 사진과는 따로 저장합니다. 사진 보너스는 인증 사진 업로드로만 받습니다.\n" +
			"- 검사 순서: 한줄평 없음(`REVIEW404`) → 내 한줄평이 아님(`REVIEW403`) → 크기(`FILE413`) → 형식(`FILE4001`, 파트 없음 포함) → 처리 요청 많음(`FILE503`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "REVIEW404", "REVIEW403", "FILE413", "FILE4001", "FILE503")
	@PostMapping("/reviews/{reviewId}/photo", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
	fun uploadPhoto(
		@AuthenticationPrincipal userId: Long,
		@PathVariable reviewId: Long,
		@RequestPart("photo") photo: MultipartFile,
	): ResponseEntity<ApiResponse<MyPlaceReview>> =
		ApiResponse.created(reviewService.uploadPhoto(userId, reviewId, photo), "한줄평 사진을 올렸습니다.")

	@Operation(
		summary = "한줄평 사진 지우기",
		description = "내 한줄평의 사진을 지웁니다. 내용과 키워드는 그대로입니다. 사진이 없어도 성공입니다. " +
			"한줄평이 없으면 `REVIEW404`, 내 한줄평이 아니면 `REVIEW403`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "REVIEW404", "REVIEW403")
	@DeleteMapping("/reviews/{reviewId}/photo")
	fun deletePhoto(@AuthenticationPrincipal userId: Long, @PathVariable reviewId: Long): ApiResponse<Unit> {
		reviewService.deletePhoto(userId, reviewId)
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
