package com.bbolbbol.server.domain.userquest.controller

import com.bbolbbol.server.domain.userquest.dto.PlaceCandidateResponse
import com.bbolbbol.server.domain.userquest.dto.UserQuestCreateRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestDetail
import com.bbolbbol.server.domain.userquest.dto.UserQuestJoinResponse
import com.bbolbbol.server.domain.userquest.dto.UserQuestListResponse
import com.bbolbbol.server.domain.userquest.dto.UserQuestReportRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestRole
import com.bbolbbol.server.domain.userquest.dto.UserQuestUpdateRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestVerifyRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestVerifyResponse
import com.bbolbbol.server.domain.userquest.entity.UserQuestReportReason
import com.bbolbbol.server.domain.userquest.service.PlaceCandidateService
import com.bbolbbol.server.domain.userquest.service.UserQuestCreationService
import com.bbolbbol.server.domain.userquest.service.UserQuestParticipationService
import com.bbolbbol.server.domain.userquest.service.UserQuestReportService
import com.bbolbbol.server.domain.userquest.service.UserQuestService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiCreated
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.config.swagger.ErrorData
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 사용자 퀘스트(만들기, 공유, 같이 인증). 모든 엔드포인트는 인증이 필요하다(SecurityConfig의 anyRequest().authenticated()).
 * Notion 명세에 없는 기능이다. 경로가 다 달라서(`/user-quests/...`, `/users/me/user-quests`) 클래스에 공통 경로를 두지 않는다.
 * `/user-quests/place-candidates`, `/user-quests/codes/{shareCode}`는 `/user-quests/{userQuestId}`보다 구체적인 경로라 id로 해석되지 않는다.
 */
@Tag(name = ApiTags.USER_QUEST)
@RestController
class UserQuestController(
	private val placeCandidateService: PlaceCandidateService,
	private val creationService: UserQuestCreationService,
	private val questService: UserQuestService,
	private val participationService: UserQuestParticipationService,
	private val reportService: UserQuestReportService,
) {

	@Operation(
		summary = "퀘스트 장소 검색",
		description = "사용자 퀘스트를 만들 장소를 카카오에서 검색합니다. 서버가 카카오 로컬 키워드 검색을 대신 부르고, 서울 안의 장소만(주소가 `서울`로 시작) 최대 15곳을 돌려줍니다.\n\n" +
			"- `query`: 필수. 장소 이름 등 검색어(1~50자)\n" +
			"- `lat`, `lng`: 내 위치. 함께 보내거나 함께 빼야 합니다. 보내면 `distance`(m, 내 위치에서의 거리)가 채워지고, 안 보내면 `distance`는 null입니다.\n" +
				"- 정렬: 내 위치가 서울 근처(서울시청에서 30km 안)면 가까운 순입니다. 위치를 안 보냈거나 서울에서 멀면 서울시청에서 20km 안을 카카오의 정확도 순으로 찾습니다.\n" +
			"- `category`는 뽈뽈의 카테고리 코드(`GET /place-categories`)이고, 맞는 것이 없으면(편의점 등) null입니다. `kakaoCategory`는 카카오의 카테고리 경로 그대로입니다.\n" +
			"- 이미 뽈뽈에 있는 장소(같은 카카오 장소 id)는 `placeId`가 채워집니다. 그 장소로 퀘스트를 만들면 그 장소의 좌표와 인증 반경을 씁니다.\n" +
			"- 대형 프랜차이즈 카페(스타벅스, 투썸플레이스 등)는 퀘스트 장소가 아니라서 결과에서 뺍니다. 그래서 결과가 15곳보다 적을 수 있고, 브랜드 이름으로 검색하면 비어 있을 수 있습니다.\n" +
			"- 카카오 검색에 실패하면 `KAKAO502`입니다.\n" +
			"- 한 사람이 1분에 30번까지 검색할 수 있습니다. 넘으면 `USERQUEST4291`(HTTP 429)이고 1분이 지나면 다시 됩니다(입력 오류 `COMMON400`인 요청은 세지 않습니다).\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 장소는 종로구만 한 번 수집하고 실시간 카카오 호출은 없다는 결정(Gray Area A2)과 달리, 서울 안의 장소를 실시간으로 검색합니다. " +
			"검색어와 좌표가 카카오로 전달됩니다. 카카오 키(`KAKAO_REST_API_KEY`)가 없는 local 환경에서는 가짜 검색 결과가 나옵니다.",
	)
	@ApiErrorCodes("COMMON400", "USERQUEST4291", "KAKAO502")
	@GetMapping("/user-quests/place-candidates")
	fun placeCandidates(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) query: String?,
		@RequestParam(required = false) lat: Double?,
		@RequestParam(required = false) lng: Double?,
	): ApiResponse<PlaceCandidateResponse> =
		ApiResponse.ok(placeCandidateService.search(userId, query, lat, lng))

	@Operation(
		summary = "퀘스트 만들기",
		description = "장소를 골라 사용자 퀘스트를 만듭니다. 만든 사람은 자동으로 첫 참여자가 되고, 성공하면 HTTP 201과 퀘스트 상세(`GET /user-quests/{userQuestId}`와 같은 모양)를 돌려줍니다.\n\n" +
			"- 장소는 둘 중 하나만 보냅니다. `placeId`(뽈뽈에 있는 장소, 지도에서 고른 장소) 또는 `kakaoPlaceId`(장소 검색 결과). " +
			"`kakaoPlaceId`를 보낼 때는 서버가 카카오에 다시 검색해 확인하므로 `placeName`(검색 결과의 `name`, 최대 100자), `lat`, `lng`(검색 결과의 좌표)도 함께 보내야 하고, 이름과 좌표는 클라이언트 값이 아니라 카카오 값으로 저장합니다(재검색에는 이름의 앞 50자를 씁니다).\n" +
			"- 새 장소(뽈뽈에 없는 장소)의 인증 반경은 100m이고, 공원·유적지로 분류되면 300m입니다. 그 퀘스트에만 저장하고 지도의 일반 장소 목록은 바뀌지 않습니다.\n" +
			"- `placeId`가 기간 한정 장소(행사)면 `questDate`(수행일)가 그 행사 기간(`availableFrom`~`availableUntil`) 안이어야 합니다. 밖이면 없는 장소와 같이 `PLACE404`입니다.\n" +
			"- `title` 2~30자(줄바꿈, 제어 문자, 보이지 않는 글자(폭 없는 공백 U+200B, 글자 순서 뒤집기 U+202E 같은 형식 문자, 한글 채움 문자 U+3164 등) 불가. 공백과 이런 글자를 뺀 보이는 글자가 2자 이상. 이모지를 잇는 ZWJ U+200D는 쓸 수 있음), " +
				"`description` 0~300자(선택, 줄바꿈과 탭은 쓸 수 있고 그 밖의 제어 문자와 형식 문자는 `COMMON400`), `capacity` 2~10명(만든 사람 포함)\n" +
			"- 날짜(한국 시간): `questDate`(수행일)는 오늘부터 14일 안(오늘 ~ 오늘+14일)이고 이날 하루만 인증합니다. `recruitUntil`(모집 마감일)은 오늘 이후이면서 수행일과 같거나 앞입니다(오늘 만들어 오늘 수행하려면 둘 다 오늘). 수행일은 만든 뒤 바꿀 수 없습니다.\n" +
			"- 성공 규칙: 수행일에 인증한 참여자가 2명이 되는 순간 성공이고, 인증한 사람만 100점을 받습니다. 모집 마감일이 지났는데 참여자가 만든 사람뿐이면 모집 실패(`CANCELLED`)입니다.\n" +
			"- `showCreatorProfile`(기본 true): 만든 사람의 연령대, 성별, 관심 카테고리를 다른 사용자에게 보여 줄지. 닉네임은 늘 보입니다.\n" +
			"- 제목, 설명에 금칙어(욕설)가 있으면 `USERQUEST4002`이고, `data`는 `COMMON400`과 같은 모양(`{\"errors\":[{\"field\":\"title\",\"reason\":\"...\"}]}`)으로 걸린 칸(`title`, `description`)을 알려 줍니다. 어느 낱말인지는 알려 주지 않습니다. 공백과 줄바꿈으로 나눈 낱말마다 비교합니다.\n" +
			"- 한 사람이 하루(한국 시간)에 3개까지 만들 수 있습니다(삭제한 퀘스트도 셉니다). 넘으면 `USERQUEST429`입니다.\n" +
			"- `kakaoPlaceId`로 만들 때는 카카오로 장소를 확인하므로 한 사람이 1분에 10번까지 할 수 있습니다(실패한 요청도 셉니다). 넘으면 `USERQUEST4291`(HTTP 429)이고 1분이 지나면 다시 됩니다. `placeId`로 만들 때는 세지 않습니다.\n" +
			"- 검사 순서: 입력(`COMMON400`) → 제목, 설명의 금칙어(`USERQUEST4002`) → 하루 한도(`USERQUEST429`) → 카카오 호출 제한(`USERQUEST4291`, `kakaoPlaceId`일 때만) → 장소(`PLACE404`, `USERQUEST4003`: 서울 밖이거나 카카오에서 확인 안 됨, `USERQUEST4009`: 대형 프랜차이즈 카페, `KAKAO502`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API이고, Gray Area A1(장소 = 퀘스트)과 다르게 사용자가 직접 만드는 새 퀘스트 종류입니다(장소를 퀘스트로 보는 기존 퀘스트와 따로 동작합니다). 에러 코드도 모두 임시로 정한 값입니다. 금칙어는 닉네임용 목록에서 사칭 방지 낱말(닉네임 전용)을 뺀 욕설만 봅니다.",
	)
	@ApiCreated
	@ApiErrorCodes(
		"COMMON400", "USERQUEST4002", "USERQUEST429", "USERQUEST4291", "PLACE404", "USERQUEST4003", "USERQUEST4009", "KAKAO502",
		data = [ErrorData("USERQUEST4002", FORBIDDEN_WORD_DATA)],
	)
	@PostMapping("/user-quests")
	fun create(
		@AuthenticationPrincipal userId: Long,
		@RequestBody request: UserQuestCreateRequest,
	): ResponseEntity<ApiResponse<UserQuestDetail>> =
		ApiResponse.created(creationService.create(userId, request), "퀘스트를 만들었습니다.")

	@Operation(
		summary = "공개 퀘스트 목록",
		description = "모두에게 공개된 퀘스트를 최신순으로 돌려줍니다. 모집 중(오늘이 모집 마감일 이전이거나 당일)이고 삭제, 숨김, 성공이 아닌 퀘스트만 나옵니다.\n\n" +
			"- `lat`, `lng`: 내 위치. 함께 보내거나 함께 빼야 합니다. 보내면 `radius`(m, 기본 3000, 1~20000) 안의 퀘스트만 나오고 `distance`(m)가 채워집니다. 안 보내면 거리 필터가 없고 `distance`는 null입니다. `radius`는 좌표와 함께만 보냅니다.\n" +
			"- `cursor`: 이전 응답의 `nextCursor`(1 이상). `size`: 기본 20, 1~50\n" +
			"- **이어 받기**: `items`가 `size`보다 적거나 비어 있어도 `hasNext`가 true이면 `nextCursor`로 이어서 받으세요. 반경 필터로 거른 뒤 한 쪽을 다 못 채우고 읽기를 멈출 수 있습니다(커서는 읽은 곳까지를 가리켜서 빠지는 퀘스트가 없습니다). `hasNext`가 false이면 끝입니다.\n" +
			"- 줄마다 `creator`는 만든 사람의 닉네임, 연령대, 성별입니다. 비공개로 골랐거나 입력하지 않은 값, 퀘스트에서 끈 값은 null입니다. 관심 카테고리는 상세에서만 보입니다.\n" +
			"- `questDate`는 수행일(이날만 인증), `recruitUntil`은 모집 마감일(이날까지 참여)입니다.\n" +
			"- `status`(우선순위 순): `SUCCEEDED`(수행일에 2명 이상 인증해 성공), `CANCELLED`(모집 실패: 마감이 지났는데 만든 사람뿐), `ENDED`(수행일이 지났는데 성공 못 함), `TODAY`(오늘이 수행일), `RECRUITING`(모집 중), `CLOSED`(모집 마감, 수행일 전).\n" +
			"- `recruiting`: 지금 참여할 수 있는 기간인지(오늘 <= 모집 마감일). 마감일 = 수행일이면 수행일 당일은 `TODAY`이면서 `recruiting`이 true입니다. 앱의 [참여]는 `recruiting && status != SUCCEEDED`일 때만 보입니다.\n" +
			"- `verifiedCount`: 인증한 사람 수. `isMember`, `verified`, `rewardPoint`는 내 상태입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/user-quests")
	fun list(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) lat: Double?,
		@RequestParam(required = false) lng: Double?,
		@RequestParam(required = false) radius: Int?,
		@RequestParam(required = false) cursor: Long?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<UserQuestListResponse> =
		ApiResponse.ok(questService.list(userId, lat, lng, radius, cursor, size))

	@Operation(
		summary = "퀘스트 상세",
		description = "퀘스트 하나의 상세를 돌려줍니다. 삭제한 퀘스트는 `USERQUEST404`이고, 숨긴 퀘스트(신고가 쌓임)와 성공했거나 수행일이 지났거나 모집에 실패한 퀘스트는 참여자(만든 사람 포함)에게만 보입니다. 참여자가 아니면 `USERQUEST404`입니다(참여한 사람의 정보가 새지 않게 하려는 규칙이고, 참여, 취소, 인증, 수정 같은 쓰기 API는 상태에 맞는 에러 `USERQUEST4094`, `USERQUEST4007`, `USERQUEST4008`, `USERQUEST4001` 등을 돌려줍니다).\n\n" +
			"- `creator`: 만든 사람의 닉네임, 연령대(`ageGroup`), 성별(`gender`), 관심 카테고리(`interests`, 최대 3개). 비공개(`UNDISCLOSED`)로 골랐거나 입력하지 않은 값, 퀘스트의 `showCreatorProfile`을 끈 경우는 null이나 빈 배열입니다. 탈퇴한 사람은 닉네임이 `탈퇴한 사용자`입니다.\n" +
			"- `members`: **참여한 사람(만든 사람 포함)에게만** 채워집니다. 참여한 순서(만든 사람이 첫 줄)이고 닉네임과 인증 여부(`verified`)만 보입니다. 참여하지 않은 사람에게는 빈 배열이고 인원은 `memberCount`로만 알 수 있습니다. 다른 참여자의 온보딩 정보는 보이지 않습니다. `userId`는 내보내기에 쓰도록 만든 사람에게만, 그리고 내 줄에만 채워집니다.\n" +
			"- `questDate`, `recruitUntil`, `status`, `recruiting`, `verifiedCount`는 공개 목록의 줄과 같습니다. 모집 실패(`CANCELLED`) 퀘스트도 참여자에게만 보입니다.\n" +
			"- `shareCode`: 6자리 초대 코드. `isCreator`, `isMember`, `verified`, `myRewardPoint`는 내 상태입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 온보딩 정보(연령대, 성별, 관심 카테고리)는 추천용으로 받은 값인데 이 API에서 다른 사용자에게도 보입니다(본인이 비공개를 고르거나 퀘스트에서 끌 수 있습니다).",
	)
	@ApiErrorCodes("COMMON400", "USERQUEST404")
	@GetMapping("/user-quests/{userQuestId}")
	fun detail(@AuthenticationPrincipal userId: Long, @PathVariable userQuestId: Long): ApiResponse<UserQuestDetail> =
		ApiResponse.ok(questService.detail(userId, userQuestId))

	@Operation(
		summary = "초대 코드로 퀘스트 찾기",
		description = "친구에게 받은 6자리 초대 코드(대소문자 무시, 앞뒤 공백은 무시)로 퀘스트를 찾아 상세를 돌려줍니다. 응답은 `GET /user-quests/{userQuestId}`와 같습니다.\n\n" +
			"- 없는 코드, 삭제한 퀘스트, 참여자가 아닌 사람에게 숨겨진 퀘스트, 참여자가 아닌 사람이 읽는 성공했거나 수행일이 지났거나 모집에 실패한 퀘스트는 모두 `USERQUEST404`입니다. 참여하지 않은 사람에게는 `members`가 빈 배열입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("USERQUEST404")
	@GetMapping("/user-quests/codes/{shareCode}")
	fun detailByCode(@AuthenticationPrincipal userId: Long, @PathVariable shareCode: String): ApiResponse<UserQuestDetail> =
		ApiResponse.ok(questService.detailByCode(userId, shareCode))

	@Operation(
		summary = "퀘스트 수정",
		description = "만든 사람이 퀘스트를 고칩니다. 보낸 필드만 바꾸고 하나는 있어야 합니다. 성공하면 바뀐 상세를 돌려줍니다.\n\n" +
			"- 바꿀 수 있는 것: `title`(2~30자, 만들기와 같은 글자 규칙), `description`(0~300자, 지우려면 빈 문자열), `recruitUntil`, `capacity`(2~10, 지금 참여한 사람 수보다 적게는 안 됨), `showCreatorProfile`\n" +
			"- 제목, 설명, 정원, 정보 공개는 모집 중, 모집 마감, 오늘 수행(성공 전)일 때 고칠 수 있습니다.\n" +
			"- `recruitUntil`(모집 마감일)은 **모집 중일 때만** 고칠 수 있고 오늘 이후이면서 수행일과 같거나 앞이어야 합니다. 마감이 지난 뒤 늘려 다시 모집할 수는 없습니다(`USERQUEST4007`).\n" +
			"- 장소와 `questDate`(수행일)는 못 바꿉니다. `questDate`를 보내면 `COMMON400`(`data.errors`의 `questDate`)입니다.\n" +
			"- 성공한 퀘스트는 `USERQUEST4094`, 수행일이 지났거나 모집에 실패한 퀘스트는 `USERQUEST4008`입니다.\n" +
			"- 보낸 제목, 설명에 금칙어(욕설)가 있으면 `USERQUEST4002`이고 `data.errors`에 걸린 칸이 담깁니다(만들기와 같음).\n" +
			"- 검사 순서: 퀘스트(`USERQUEST404`) → 만든 사람(`USERQUEST403`) → 성공함(`USERQUEST4094`) → 끝남이나 모집 실패(`USERQUEST4008`) → 모집 마감일을 보냈는데 모집이 끝남(`USERQUEST4007`) → 입력(`COMMON400`) → 금칙어(`USERQUEST4002`) → 정원(`USERQUEST4004`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes(
		"COMMON400", "USERQUEST404", "USERQUEST403", "USERQUEST4094", "USERQUEST4008", "USERQUEST4007", "USERQUEST4002", "USERQUEST4004",
		data = [ErrorData("USERQUEST4002", FORBIDDEN_WORD_DATA)],
	)
	@PatchMapping("/user-quests/{userQuestId}")
	fun update(
		@AuthenticationPrincipal userId: Long,
		@PathVariable userQuestId: Long,
		@RequestBody request: UserQuestUpdateRequest,
	): ApiResponse<UserQuestDetail> =
		ApiResponse.ok(questService.update(userId, userQuestId, request), "퀘스트를 수정했습니다.")

	@Operation(
		summary = "퀘스트 삭제",
		description = "만든 사람이 퀘스트를 삭제합니다. 삭제 표시만 하고 기록은 남깁니다(포인트 내역이 가리키기 때문). 성공했거나 끝난 퀘스트도 삭제할 수 있고, 삭제한 퀘스트는 누구에게도 보이지 않으며 하루 만들기 한도에는 계속 셉니다. `data`는 null입니다.\n" +
			"- 만든 사람이 탈퇴하면 진행 중인 퀘스트는 삭제되고, 수행일에 다른 참여자가 인증했어도 성공 처리되지 않습니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "USERQUEST404", "USERQUEST403")
	@DeleteMapping("/user-quests/{userQuestId}")
	fun delete(@AuthenticationPrincipal userId: Long, @PathVariable userQuestId: Long): ApiResponse<Unit> {
		questService.delete(userId, userQuestId)
		return ApiResponse.ok(message = "퀘스트를 삭제했습니다.")
	}

	@Operation(
		summary = "내 퀘스트 목록",
		description = "내가 만들었거나 참여한 퀘스트를 최신순으로 돌려줍니다. 수행일이 지났거나 성공했거나 모집에 실패한 퀘스트, 숨겨진 퀘스트도(`active=true`가 아니면) 나오고 삭제한 퀘스트는 빠집니다. 줄 모양은 공개 목록과 같습니다(`distance`는 늘 null).\n\n" +
			"- `role`: `CREATED`(내가 만든 것) 또는 `JOINED`(내가 참여한 것, 내가 만든 것은 빠짐). 없으면 둘 다입니다.\n" +
			"- `active`(기본 false): true면 아직 할 일이 남은 퀘스트만 줍니다. 수행일이 오늘이거나 그 뒤이고 모집 실패가 아닌 것(마감이 지났으면 참여자 2명 이상)이며, 수행일 당일에 성공한 퀘스트도 들어갑니다(남은 참여자가 그날 인증할 수 있음). 홈의 \"진행 중인 퀘스트\"가 씁니다.\n" +
			"- `cursor`: 이전 응답의 `nextCursor`(1 이상). `size`: 기본 20, 1~50\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/users/me/user-quests")
	fun mine(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) role: UserQuestRole?,
		@RequestParam(required = false, defaultValue = "false") active: Boolean,
		@RequestParam(required = false) cursor: Long?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<UserQuestListResponse> =
		ApiResponse.ok(questService.myList(userId, role, active, cursor, size))

	@Operation(
		summary = "퀘스트 참여",
		description = "퀘스트에 참여합니다. 본문은 없고 성공하면 HTTP 201과 `{ userQuestId, memberCount, capacity }`를 돌려줍니다. `memberCount`는 참여한 뒤의 참여자 수(만든 사람 포함)입니다.\n\n" +
			"- **모집 마감일까지**(오늘 <= `recruitUntil`), 정원이 남았고 아직 성공하지 않은 퀘스트에 참여할 수 있습니다. 마감이 지나면 `USERQUEST4007`이고, 마감일 = 수행일이라 아직 모집 중이어도 성공한 퀘스트에는 참여할 수 없습니다(`USERQUEST4094`). 온보딩 여부는 검사하지 않습니다(인증할 때는 필요합니다).\n" +
			"- 참여한 사람은 모집 마감일까지, 인증하기 전이면 `DELETE /user-quests/{userQuestId}/members/me`로 취소할 수 있고, 만든 사람은 모집 마감일까지 인증하지 않은 참여자를 내보낼 수 있습니다. 내보낸 사람이 다시 참여하는 것은 막지 않습니다.\n" +
			"- 검사 순서: 퀘스트(`USERQUEST404`: 없음, 삭제, 참여자가 아닌 사람에게 숨김) → 성공함(`USERQUEST4094`) → 모집 끝남(`USERQUEST4007`) → 이미 참여(`USERQUEST4091`) → 정원 참(`USERQUEST4092`)\n" +
			"- 동시에 여러 명이 참여해도 정원을 넘지 않습니다(퀘스트 행을 먼저 잠그고 검사합니다).\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "USERQUEST404", "USERQUEST4094", "USERQUEST4007", "USERQUEST4091", "USERQUEST4092")
	@PostMapping("/user-quests/{userQuestId}/members")
	fun join(
		@AuthenticationPrincipal userId: Long,
		@PathVariable userQuestId: Long,
	): ResponseEntity<ApiResponse<UserQuestJoinResponse>> =
		ApiResponse.created(participationService.join(userId, userQuestId), "퀘스트에 참여했습니다.")

	@Operation(
		summary = "퀘스트 참여 취소",
		description = "내 참여를 취소합니다. 모집 마감일까지, 인증하기 전에만 할 수 있습니다. `data`는 null입니다.\n\n" +
			"- 만든 사람은 취소할 수 없습니다(퀘스트를 삭제합니다: `USERQUEST4005`). 이미 성공한 퀘스트(`USERQUEST4094`)와 모집 마감일이 지난 퀘스트(`USERQUEST4007`)도 취소할 수 없습니다.\n" +
			"- 검사 순서: 퀘스트(`USERQUEST404`) → 참여자가 아님(`USERQUEST4041`) → 만든 사람(`USERQUEST4005`) → 성공함(`USERQUEST4094`) → 모집 끝남(`USERQUEST4007`) → 이미 인증함(`USERQUEST4006`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "USERQUEST404", "USERQUEST4041", "USERQUEST4005", "USERQUEST4094", "USERQUEST4007", "USERQUEST4006")
	@DeleteMapping("/user-quests/{userQuestId}/members/me")
	fun cancel(@AuthenticationPrincipal userId: Long, @PathVariable userQuestId: Long): ApiResponse<Unit> {
		participationService.cancel(userId, userQuestId)
		return ApiResponse.ok(message = "참여를 취소했습니다.")
	}

	@Operation(
		summary = "참여자 내보내기",
		description = "만든 사람이 인증하지 않은 참여자를 내보냅니다(모르는 사람이 들어와 인증하지 않아 아무도 점수를 못 받는 일을 막습니다). `userId`는 상세(`GET /user-quests/{userQuestId}`)의 `members[].userId`입니다(만든 사람에게만 보입니다). 모집 마감일까지만 할 수 있습니다. `data`는 null입니다.\n\n" +
			"- 이미 인증한 참여자(`USERQUEST4006`), 만든 사람 자신(`USERQUEST4005`)은 내보낼 수 없고, 성공했거나(`USERQUEST4094`) 모집 마감일이 지난(`USERQUEST4007`) 퀘스트에서도 할 수 없습니다.\n" +
			"- 검사 순서: 퀘스트(`USERQUEST404`) → 만든 사람이 아님(`USERQUEST403`) → 대상이 참여자가 아님(`USERQUEST4041`) → 대상이 만든 사람(`USERQUEST4005`) → 성공함(`USERQUEST4094`) → 모집 끝남(`USERQUEST4007`) → 대상이 이미 인증함(`USERQUEST4006`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다.",
	)
	@ApiErrorCodes(
		"COMMON400", "USERQUEST404", "USERQUEST403", "USERQUEST4041", "USERQUEST4005", "USERQUEST4094", "USERQUEST4007", "USERQUEST4006",
	)
	@DeleteMapping("/user-quests/{userQuestId}/members/{userId}")
	fun kick(
		@AuthenticationPrincipal userId: Long,
		@PathVariable userQuestId: Long,
		@PathVariable("userId") targetUserId: Long,
	): ApiResponse<Unit> {
		participationService.kick(userId, userQuestId, targetUserId)
		return ApiResponse.ok(message = "참여자를 내보냈습니다.")
	}

	@Operation(
		summary = "퀘스트 인증",
		description = "퀘스트 장소에서 도착을 인증합니다. 참여자만, **수행일(`questDate`) 당일에만**, 한 번만 할 수 있습니다. 성공하면 HTTP 201입니다.\n\n" +
			"- 요청은 도착 인증과 같습니다: `lat`, `lng`(지금 위치), `accuracy`(GPS 정확도, m), `isMockLocation`(모의 위치 여부) 모두 필수. 판정도 같습니다(정확도 100m 이하, 퀘스트의 인증 반경 `radius` 안, 모의 위치 불가).\n" +
			"- 수행일에 인증한 참여자(탈퇴 제외)가 **2명이 되는 순간** 퀘스트가 성공합니다. 그때까지 인증한 사람 모두 100점(`USER_QUEST_BONUS`)을 받습니다. 성공한 뒤에도 같은 날 인증한 참여자는 인증하는 즉시 100점을 받습니다. 인증하지 않은 참여자는 점수가 없습니다.\n" +
			"- 수행일에 2명이 인증하지 못하면 점수 없이 `ENDED`입니다. 모집 마감일이 지났는데 참여자가 만든 사람뿐인 모집 실패 퀘스트는 인증할 수 없습니다(`USERQUEST4008`).\n" +
			"- 성공 보너스는 한 사람당 하루(한국 시간) 1번까지라서, 같은 날 두 번째 성공부터는 완료 표시만 되고 점수는 0입니다. 보너스도 랭킹과 통계에 들어갑니다.\n" +
			"- 응답은 이 요청 기준입니다. `succeeded`는 이 인증 뒤 퀘스트가 성공 상태인지(이 인증으로 2명이 되었거나 이미 성공한 퀘스트에 인증), `earnedPoint`는 이 인증으로 내가 받은 점수(이 인증으로 성공했거나 성공 뒤 인증했고 오늘 처음 받으면 100, 아니면 0. 먼저 인증한 사람의 점수는 두 번째 사람이 인증할 때 들어갑니다), `totalPoint`는 그 뒤의 내 전체 포인트, `remainingCount`는 성공까지 남은 인증 수(`max(0, 2 - 인증한 사람 수)`)입니다.\n" +
			"- 검사 순서: 퀘스트(`USERQUEST404`) → 참여자가 아님(`USERQUEST4041`) → 모집 실패(`USERQUEST4008`) → 수행일이 아님(`USERQUEST4001`) → 이미 인증함(`USERQUEST4093`) → 온보딩 미완료(`COMPLETION4031`) → 모의 위치(`COMPLETION4003`) → 정확도(`COMPLETION4002`) → 반경 밖(`COMPLETION4001`)\n" +
			"- 두 명이 동시에 인증해도 성공 처리와 보너스는 한 번씩만 일어납니다(퀘스트 행을 먼저 잠그고 판정합니다).\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 위치는 도착 인증처럼 클라이언트가 보낸 값을 믿습니다.",
	)
	@ApiCreated
	@ApiErrorCodes(
		"COMMON400", "USERQUEST404", "USERQUEST4041", "USERQUEST4008", "USERQUEST4001", "USERQUEST4093", "COMPLETION4031", "COMPLETION4003",
		"COMPLETION4002", "COMPLETION4001",
	)
	@PostMapping("/user-quests/{userQuestId}/verifications")
	fun verify(
		@AuthenticationPrincipal userId: Long,
		@PathVariable userQuestId: Long,
		@Valid @RequestBody request: UserQuestVerifyRequest,
	): ResponseEntity<ApiResponse<UserQuestVerifyResponse>> {
		val result = participationService.verify(
			userId, userQuestId, request.lat!!, request.lng!!, request.accuracy!!, request.isMockLocation!!,
		)
		return ApiResponse.created(result, "퀘스트를 인증했습니다.")
	}

	@Operation(
		summary = "퀘스트 신고",
		description = "부적절하거나 위험한 퀘스트를 신고합니다. 성공하면 HTTP 201이고 `data`는 null입니다. 사유 `reason`은 `SPAM`(광고, 도배), `ABUSE`(욕설, 혐오), `INAPPROPRIATE`(부적절한 내용), `DANGEROUS_PLACE`(위험한 장소), `OTHER` 중 하나입니다.\n\n" +
			"- 퀘스트를 만든 사람이 아닌 사용자가 퀘스트마다 한 번씩 신고할 수 있습니다. 상세를 볼 수 있는 퀘스트만 신고할 수 있습니다: 성공했거나 수행일이 지났거나 모집에 실패한 퀘스트는 참여자만 신고할 수 있고, 참여자가 아니면 `USERQUEST404`입니다.\n" +
			"- 3명이 신고하면 퀘스트가 숨겨집니다. 숨긴 퀘스트는 참여자(만든 사람 포함)에게만 보이고, 공개 목록과 초대 코드 검색에서는 빠집니다. 참여자는 숨긴 퀘스트도 계속 인증할 수 있습니다.\n" +
			"- 검사 순서: 퀘스트(`USERQUEST404`: 없음, 삭제, 참여자가 아닌 사람에게 숨김, 참여자가 아닌 사람에게 성공했거나 끝남) → 만든 사람(`USERQUEST4005`) → 이미 신고함(`USERQUEST4095`)\n\n" +
			"**Notion과 다른 점**: Notion에 없는 API입니다. 신고를 사람이 검토하는 절차는 없고 숨기기만 합니다.",
	)
	@ApiCreated
	@ApiErrorCodes("COMMON400", "USERQUEST404", "USERQUEST4005", "USERQUEST4095")
	@PostMapping("/user-quests/{userQuestId}/reports")
	fun report(
		@AuthenticationPrincipal userId: Long,
		@PathVariable userQuestId: Long,
		@Valid @RequestBody request: UserQuestReportRequest,
	): ResponseEntity<ApiResponse<Unit>> {
		reportService.report(userId, userQuestId, UserQuestReportReason.valueOf(request.reason!!))
		return ApiResponse.created(message = "신고했습니다.")
	}

	private companion object {
		/** USERQUEST4002의 data 예시(COMMON400과 같은 모양, 걸린 칸만 알려 준다). */
		const val FORBIDDEN_WORD_DATA = """{"errors": [{"field": "title", "reason": "제목에 사용할 수 없는 단어가 들어 있습니다."}]}"""
	}
}
