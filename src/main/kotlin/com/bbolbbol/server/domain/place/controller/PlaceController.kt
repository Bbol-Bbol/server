package com.bbolbbol.server.domain.place.controller

import com.bbolbbol.server.domain.place.dto.CategoryListResponse
import com.bbolbbol.server.domain.place.dto.PlaceDetail
import com.bbolbbol.server.domain.place.dto.PlaceListResponse
import com.bbolbbol.server.domain.place.dto.RecommendationListResponse
import com.bbolbbol.server.domain.place.service.PlaceRecommendationService
import com.bbolbbol.server.domain.place.service.PlaceSearchCondition
import com.bbolbbol.server.domain.place.service.RecommendationCondition
import com.bbolbbol.server.domain.place.service.PlaceService
import com.bbolbbol.server.global.common.ApiResponse
import com.bbolbbol.server.global.config.swagger.ApiErrorCodes
import com.bbolbbol.server.global.config.swagger.ApiTags
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 모든 엔드포인트는 인증이 필요하다(SecurityConfig의 anyRequest().authenticated()). */
@Tag(name = ApiTags.PLACE)
@RestController
class PlaceController(
	private val placeService: PlaceService,
	private val recommendationService: PlaceRecommendationService,
) {

	@Operation(
		summary = "장소 카테고리 목록",
		description = "장소 카테고리의 코드(`code`), 이름(`name`), 기본 점수(`rewardPoint`)를 돌려줍니다. " +
			"다른 API의 `category` 값과 온보딩의 `interests`에 이 코드를 씁니다.\n\n" +
			"**Notion과 다른 점**: Notion의 8개 뒤에 `EVENT`(행사, 500점)가 더 있습니다. 기간 한정 행사 장소의 카테고리입니다.",
	)
	@GetMapping("/place-categories")
	fun categories(): ApiResponse<CategoryListResponse> = ApiResponse.ok(placeService.listCategories())

	@Operation(
		summary = "주변 장소 목록",
		description = "내 위치(`lat`, `lng`) 반경 안의 장소를 가까운 순(같으면 id 순)으로 돌려줍니다.\n\n" +
			"- `lat`, `lng`: 필수. 위도 -90~90, 경도 -180~180\n" +
			"- `radius`: 검색 반경(m). 기본 1000, 1~5000\n" +
			"- `category`: 카테고리 코드. 쉼표로 여러 개를 줄 수 있고(`HERITAGE,LIBRARY`), 없으면 전체입니다.\n" +
			"- `excludeCompletedToday`: true면 오늘 이미 인증한 장소를 뺍니다. 기본 false\n" +
			"- `size`: 최대 개수. 기본 100, 1~200\n" +
			"- 응답의 `distance`는 m 단위이고, `radius`는 그 장소의 인증 반경(m), `expectedPoint`는 지금 인증하면 받을 점수(첫 방문은 전액, 재방문은 절반), `isCompleted`는 오늘 이미 인증했는지입니다.\n" +
			"- 응답의 `isAccepted`는 진행 중인 퀘스트인지(오늘 수락했고 아직 인증하지 않음)입니다. 수락은 `POST /places/{placeId}/quest`로 합니다.\n" +
			"- 응답의 `availableFrom`, `availableUntil`은 기간 한정 장소(행사, 카테고리 `EVENT`)가 열리는 첫날과 마지막 날입니다(`\"2026-12-25\"` 형식, 그날 포함, 한국 날짜). 일반 장소는 둘 다 null입니다.\n" +
			"- 기간 한정 장소는 오늘(한국 시간)이 그 기간 안일 때만 나옵니다. 시작 전과 끝난 뒤에는 목록에 없습니다.\n\n" +
			"**Notion과 다른 점**: `hotType`은 `CURATED`(뽈뽈 추천)이거나 null입니다. `POPULAR`(요즘 핫플)는 만들지 않아서 `isHot`도 `CURATED`일 때만 true입니다. " +
			"`isAccepted`, `availableFrom`, `availableUntil`은 Notion에 없는 필드이고, 기간 한정 장소(행사)도 Notion에 없는 기능입니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/places")
	fun places(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) lat: Double?,
		@RequestParam(required = false) lng: Double?,
		@RequestParam(required = false) radius: Int?,
		@RequestParam(required = false) category: String?,
		@RequestParam(required = false) excludeCompletedToday: Boolean?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<PlaceListResponse> {
		val cond = PlaceSearchCondition.validated(
			lat, lng, radius, category, excludeCompletedToday, size, placeService.categoryCodes(),
		)
		return ApiResponse.ok(placeService.search(userId, cond))
	}

	/** /places/{placeId}보다 구체적인 경로라 "recommendations"가 placeId로 해석되지 않는다. */
	@Operation(
		summary = "추천 장소",
		description = "온보딩 정보(연령대, 성별, 관심 카테고리)와 최근 30일 인증 기록으로 추천 장소를 구역(`sections`)별로 돌려줍니다.\n\n" +
			"- `lat`, `lng`: 필수(현재 위치. 거리 계산과 반경 제한에 씀). 위도 -90~90, 경도 -180~180\n" +
			"- `size`: 구역마다 담을 장소 수. 기본 3, 1~10\n\n" +
			"**구역(`sections[].type`)** 순서대로, 장소가 없는 구역은 빠집니다.\n" +
			"1. `AGE_GENDER`: 내 연령대+성별 사용자가 많이 인증한 곳(예: \"20대 남성에게 인기\")\n" +
			"2. `INTEREST`: 관심 카테고리마다 한 구역(고른 순서). `category`에 카테고리 코드가 들어갑니다. 다른 구역은 `category`가 null입니다.\n" +
			"3. `AGE`: 내 연령대 사용자가 많이 인증한 곳\n" +
			"4. `GENDER`: 내 성별 사용자가 많이 인증한 곳\n" +
			"5. `CURATED`: 뽈뽈이 고른 장소\n\n" +
			"- 인기는 최근 30일 동안 그 그룹의 서로 다른 사용자 3명 이상이 인증한 장소만 칩니다. 연령대나 성별이 없거나 비공개면 해당 인기 구역이 빠집니다.\n" +
			"- 구역 안 순서: 인기 구역은 오늘 인증하지 않은 곳 → 인증한 사용자가 많은 순 → 가까운 순, 나머지 구역은 오늘 인증하지 않은 곳 → 아직 안 가본 곳 → 가까운 순(같으면 id 순)\n" +
			"- 반경: 모든 구역은 `lat`, `lng`에서 2km 안 장소만 고릅니다. 어떤 구역이 2km 안에서 `size`개를 못 채우면 그 구역만 3km 안에서 같은 순서 규칙으로 다시 고르고, 3km 안에도 없으면 그 구역은 빠집니다(서버 설정 `bbolbbol.recommendation.radius-m`, `fallback-radius-m`으로 바꿀 수 있음).\n" +
			"- 한 장소가 여러 구역에 나올 수 있습니다.\n" +
			"- 장소 필드는 주변 장소 목록과 같고(`isAccepted`, `availableFrom`, `availableUntil` 포함) 추천 이유 문장(`reason`)과 배지(`badges`)가 더해집니다.\n" +
			"- `badges[]`: 그 장소가 해당하는 추천 근거 전부. `type`은 `EVENT`, `AGE_GENDER_POPULAR`, `AGE_POPULAR`, `GENDER_POPULAR`, `INTEREST`, `CURATED`이고(이 순서로 담깁니다) `label`은 화면에 그대로 보여줄 글자입니다(예: \"12/25까지\", \"20대 남성 인기\", \"카페\", \"뽈뽈 추천\"). 어느 구역에 있든 같은 장소면 배지가 같습니다.\n" +
			"- `EVENT` 배지는 종료일(`availableUntil`)이 있는 기간 한정 장소(행사)에 붙고 `label`은 \"12/25까지\"처럼 종료일입니다. 행사는 오늘이 기간 안일 때만 후보가 되고, 뽈뽈 추천이면 `CURATED` 구역에 나옵니다.\n\n" +
			"**Notion과 다른 점**: 응답이 `places` 목록이 아니라 `sections`입니다. `isAccepted`, `badges`, `availableFrom`, `availableUntil`은 Notion에 없는 필드입니다.",
	)
	@ApiErrorCodes("COMMON400")
	@GetMapping("/places/recommendations")
	fun recommendations(
		@AuthenticationPrincipal userId: Long,
		@RequestParam(required = false) lat: Double?,
		@RequestParam(required = false) lng: Double?,
		@RequestParam(required = false) size: Int?,
	): ApiResponse<RecommendationListResponse> =
		ApiResponse.ok(recommendationService.recommend(userId, RecommendationCondition.validated(lat, lng, size)))

	@Operation(
		summary = "장소 상세",
		description = "장소 하나의 상세 정보와 내 방문 상태를 돌려줍니다. 없거나 운영하지 않는(비활성) 장소면 `PLACE404`입니다. " +
			"기간 한정 장소(행사)는 오늘(한국 시간)이 기간 밖이면(시작 전, 끝난 뒤) 없는 장소와 같이 `PLACE404`입니다.\n\n" +
			"- `expectedPoint`: 지금 인증하면 받을 점수(첫 방문은 전액, 재방문은 절반)\n" +
			"- `photoBonusAvailable`: 첫 방문이고 오늘 아직 인증하지 않았으면 true(사진 보너스 50점을 받을 수 있음)\n" +
			"- `completedCount`: 이 장소를 인증한 전체 횟수(모든 사용자). `myLastCompletedAt`: 내가 마지막으로 인증한 시각(없으면 null)\n" +
			"- `isAccepted`: 진행 중인 퀘스트면 true(오늘 수락했고 아직 인증하지 않음). 수락은 `POST /places/{placeId}/quest`로 합니다.\n" +
			"- `todayCompletion`: 오늘(한국 시간) 이 장소에서 한 내 인증. 오늘 인증하지 않았으면 null입니다. 인증한 뒤 다시 열어도 사진 올리기(`POST /completions/{completionId}/photo`)와 인증 카드(`GET /completions/{completionId}/card`)에 쓸 값을 알 수 있습니다.\n" +
			"  - `completionId`, `completedAt`(인증 시각), `photoUploaded`(사진을 올렸는지)\n" +
			"  - `photoDeadline`: 사진 보너스 마감(첫 방문 인증 + 1시간). 재방문은 보너스가 없어서 null입니다. 마감이 지났는지는 앱이 지금 시각과 비교합니다.\n" +
			"- `badges`: 추천 목록(`GET /places/recommendations`)과 같은 추천 근거 배지. 해당하는 근거가 없으면 빈 배열입니다. 종료일이 있는 행사는 맨 앞에 `EVENT` 배지(`label` 예: \"12/25까지\")가 붙습니다.\n" +
			"- `availableFrom`, `availableUntil`: 기간 한정 장소(행사)가 열리는 첫날과 마지막 날(`\"2026-12-25\"` 형식, 그날 포함). 일반 장소는 둘 다 null입니다.\n" +
			"- `imageUrl`: 대표 이미지(행사 포스터)의 외부 주소. 토큰 없이 받습니다. 없으면 null입니다.\n" +
			"- 행사 장소(카테고리 `EVENT`)의 `kakaoPlaceUrl`은 카카오맵이 아니라 행사 안내 페이지(서울 문화포털) 주소입니다. 행사 정보의 출처는 서울 열린데이터광장입니다.\n" +
			"- `visitorStats`: 이 장소를 인증한 사람들의 통계. 항상 들어 있습니다.\n" +
			"  - `visitorCount`: 서로 다른 방문자 수(같은 사람이 여러 번 와도 1명, 탈퇴한 사람은 빠짐). 항상 줍니다.\n" +
			"  - `minVisitorsForStats`: 방문자 구성을 보여주는 최소 방문자 수(지금 5). 앱은 이 숫자를 직접 적지 말고 `demographics`가 null인지로 나눕니다.\n" +
			"  - `demographics`: 방문자가 `minVisitorsForStats`명 미만이면 null입니다(몇 명만으로 누가 왔는지 짐작되지 않게). 비율(`ratio`)은 `visitorCount`에 대한 0~100 정수 퍼센트이고 많은 순입니다.\n" +
			"    - `topGroup`: 가장 많은 연령대·성별 묶음(`ageGroup`, `gender`, `label` 예: \"20대 남성\", `ratio`). 둘 다 밝힌 방문자가 없으면 null입니다.\n" +
			"    - `ageRatios[]`(`ageGroup`, `label`, `ratio`), `genderRatios[]`(`gender`, `label`, `ratio`): 비공개로 고른 방문자는 목록에서 빠지지만 분모에는 들어가서 합이 100보다 작을 수 있습니다.\n" +
			"    - `visitorInterests[]`: 방문자가 고른 관심 카테고리 상위 3개(`category`, `label`, `ratio`). 한 사람이 여러 개를 고르므로 합이 100을 넘을 수 있습니다.\n" +
			"  - `topKeywords[]`: 한줄평 키워드 상위 3개(`code`, `name`, `count`). 방문자 수와 관계없이 줍니다. 숨겨진 한줄평은 세지 않고, 한줄평이 없으면 빈 배열입니다.\n\n" +
			"**Notion과 다른 점**: `hotType`은 `CURATED`이거나 null입니다(`POPULAR`는 만들지 않음). " +
			"`isAccepted`, `todayCompletion`, `badges`, `availableFrom`, `availableUntil`, `imageUrl`, `visitorStats`는 Notion에 없는 필드입니다.",
	)
	@ApiErrorCodes("COMMON400", "PLACE404")
	@GetMapping("/places/{placeId}")
	fun detail(@AuthenticationPrincipal userId: Long, @PathVariable placeId: Long): ApiResponse<PlaceDetail> =
		ApiResponse.ok(placeService.detail(userId, placeId))
}
