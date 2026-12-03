package com.bbolbbol.server.domain.user.controller

import com.bbolbbol.server.domain.auth.service.WithdrawalService
import com.bbolbbol.server.domain.user.dto.MeResponse
import com.bbolbbol.server.domain.user.dto.NicknameChangeRequest
import com.bbolbbol.server.domain.user.dto.NicknameChangeResponse
import com.bbolbbol.server.domain.user.dto.OnboardingInfo
import com.bbolbbol.server.domain.user.dto.OnboardingRequest
import com.bbolbbol.server.domain.user.dto.OnboardingResult
import com.bbolbbol.server.domain.user.dto.ProfileImageResponse
import com.bbolbbol.server.domain.user.dto.ProfileUpdateRequest
import com.bbolbbol.server.domain.user.dto.ProfileUpdateResponse
import com.bbolbbol.server.domain.user.service.OnboardingService
import com.bbolbbol.server.domain.user.service.UserProfileService
import com.bbolbbol.server.domain.user.service.UserService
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
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

@Tag(name = ApiTags.USER)
@RestController
@RequestMapping("/users")
class UserController(
	private val userService: UserService,
	private val onboardingService: OnboardingService,
	private val withdrawalService: WithdrawalService,
	private val userProfileService: UserProfileService,
) {

	@Operation(
		summary = "내 정보",
		description = "로그인한 사용자의 기본 정보입니다.\n\n" +
			"- `loginType`: `EMAIL` 또는 `KAKAO`. 카카오 가입자는 이메일 제공에 동의하지 않았으면 `email`이 null입니다.\n" +
			"- `nickname`: 온보딩 전인 카카오 가입자는 null입니다.\n" +
			"- `onboardingCompleted`가 false면 온보딩(`PATCH /users/me/onboarding`)을 아직 마치지 않은 사용자입니다.\n" +
			"- `profileColor`: 프로필(발바닥 아이콘) 바탕색(`#RRGGBB`, 대문자). 아직 고르지 않았으면 null이고 앱이 기본색으로 그립니다. `PATCH /users/me/profile`로 바꿉니다.\n" +
			"- `profileImageUrl`: 프로필 사진 주소(`/files/...` 상대 경로, 내려받을 때 Authorization 헤더 필요). 사진이 없으면 null이고 앱이 색 발바닥을 그립니다. " +
			"`POST /users/me/profile-image`로 올리고 `DELETE /users/me/profile-image`로 지웁니다.\n\n" +
			"**Notion과 다른 점**: 탈퇴한 사용자의 토큰은 `USER404`가 아니라 `AUTH401`입니다(`USER404`는 탈퇴와 동시에 요청한 경우에만 나옵니다). " +
			"`profileColor`와 `profileImageUrl`은 Notion에 없는 추가 필드입니다.",
	)
	@ApiErrorCodes("USER404")
	@GetMapping("/me")
	fun me(@AuthenticationPrincipal userId: Long): ApiResponse<MeResponse> {
		val user = userService.getActiveUser(userId)
		return ApiResponse.ok(MeResponse.from(user, userProfileService.imageUrl(user.profileImageKey)))
	}

	@Operation(
		summary = "닉네임 변경",
		description = "닉네임을 바꿉니다. 바꾼 뒤 30일 동안은 다시 바꿀 수 없고, 응답의 `nextChangeableAt`이 다음에 바꿀 수 있는 시각입니다.\n\n" +
			"- `nickname`: 2~10자 한글·영문·숫자\n" +
			"- 금칙어가 들어 있으면 `USER4001`, 이미 쓰는 닉네임(대소문자 무시, 지금 닉네임과 같은 값 포함)이면 `USER4092`입니다.\n" +
			"- 30일이 지나지 않았으면 `USER4002`이고 `data.nextChangeableAt`에 바꿀 수 있는 시각이 옵니다.",
	)
	@ApiErrorCodes(
		"COMMON400", "USER4001", "USER4002", "USER404", "USER4092",
		data = [ErrorData("USER4002", """{"nextChangeableAt": "2026-12-19T15:20:00"}""")],
	)
	@PatchMapping("/me")
	fun changeNickname(
		@AuthenticationPrincipal userId: Long,
		@Valid @RequestBody request: NicknameChangeRequest,
	): ApiResponse<NicknameChangeResponse> {
		val user = userService.changeNickname(userId, request.nickname!!)
		return ApiResponse.ok(
			NicknameChangeResponse(user.nickname, user.nextNicknameChangeableAt()),
			"닉네임이 변경되었습니다.",
		)
	}

	/** 탈퇴: 개인정보 즉시 삭제, 모든 기기 로그아웃, 카카오 연결 끊기. 인증 기록과 포인트는 통계용으로 남는다. */
	@Operation(
		summary = "회원 탈퇴",
		description = "회원 탈퇴합니다. 되돌릴 수 없습니다.\n\n" +
			"- 이메일, 닉네임, 비밀번호, 카카오 연결 정보, 연령대, 성별, 관심 카테고리를 바로 지우고 모든 기기에서 로그아웃시킵니다. 프로필 색과 프로필 사진도 지웁니다.\n" +
			"- 카카오 가입자는 카카오 연결도 끊습니다. 연결 끊기에 실패해도 탈퇴는 완료됩니다.\n" +
			"- 도착 인증 기록과 포인트는 통계용으로 남습니다. 올린 인증 사진과 인증 때 보낸 좌표는 지웁니다.\n" +
			"- 퀘스트 수락 기록(진행 중인 퀘스트 포함)도 모두 지웁니다.\n" +
			"- 사용자 퀘스트(만들기, 같이 인증): 내가 만든 진행 중인 퀘스트(삭제, 성공하지 않았고 수행일이 지나지 않은 것)는 삭제하고, 참여 중이던 모집 중인 퀘스트(오늘 ≤ 모집 마감일)에서는 인증했는지와 상관없이 빠집니다. 모집이 끝났거나 성공했거나 수행일이 지난 퀘스트의 참여 기록은 남기고 인증 때 보낸 좌표만 지웁니다(마감 뒤에 남은 참여자가 혼자가 되어 모집 실패로 바뀌지 않게). 만든 사람이 탈퇴하면 진행 중인 퀘스트는 삭제되고, 수행일에 다른 참여자가 인증했어도 성공 처리되지 않습니다.\n" +
			"- 탈퇴한 뒤에는 이 사용자의 토큰이 모두 `AUTH401`입니다.\n\n" +
			"**Notion과 다른 점**: 탈퇴한 사용자의 토큰은 `USER404`가 아니라 `AUTH401`입니다.",
	)
	@ApiErrorCodes("USER404")
	@DeleteMapping("/me")
	fun withdraw(@AuthenticationPrincipal userId: Long): ApiResponse<Unit> {
		withdrawalService.withdraw(userId)
		return ApiResponse.ok(message = "회원 탈퇴가 완료되었습니다.")
	}

	@Operation(
		summary = "온보딩 정보 조회",
		description = "연령대(`ageGroup`), 성별(`gender`), 관심 카테고리(`interests`, 장소 카테고리 코드)와 온보딩 완료 여부를 돌려줍니다. " +
			"온보딩 전이면 `ageGroup`과 `gender`는 null이고, 관심 카테고리가 없으면 `interests`는 빈 배열입니다.",
	)
	@ApiErrorCodes("USER404")
	@GetMapping("/me/onboarding")
	fun getOnboarding(@AuthenticationPrincipal userId: Long): ApiResponse<OnboardingInfo> =
		ApiResponse.ok(onboardingService.get(userId))

	@Operation(
		summary = "온보딩 저장",
		description = "온보딩 정보를 저장합니다. 보낸 필드만 바꿉니다.\n\n" +
			"- 첫 온보딩에서는 `ageGroup`과 `gender`가 필수이고, 카카오 가입자는 `nickname`도 필수입니다. 다 저장되면 `onboardingCompleted`가 true가 됩니다.\n" +
			"- `ageGroup`: `TEENS`, `TWENTIES`, `THIRTIES`, `FORTIES`, `FIFTIES_PLUS`\n" +
			"- `gender`: `MALE`, `FEMALE`\n" +
			"- `UNDISCLOSED`(비공개)는 더 받지 않습니다(COMMON400). 추천에 쓰려고 연령대와 성별을 꼭 고르게 바꿨습니다. 예전에 저장된 `UNDISCLOSED`는 조회 응답에 그대로 나옵니다.\n" +
			"- `nickname`은 카카오 가입자의 첫 온보딩에서만 받고 그 밖에는 무시합니다(변경은 `PATCH /users/me`). 이때 정한 닉네임은 30일 변경 제한에 들어가지 않습니다.\n" +
			"- `interests`를 보내면 목록을 통째로 바꿉니다(빈 배열이면 모두 지움). 최대 3개이고 `GET /place-categories`의 코드만 쓸 수 있습니다.",
	)
	@ApiErrorCodes("COMMON400", "USER4001", "USER404", "USER4092")
	@PatchMapping("/me/onboarding")
	fun saveOnboarding(
		@AuthenticationPrincipal userId: Long,
		@Valid @RequestBody request: OnboardingRequest,
	): ApiResponse<OnboardingResult> =
		ApiResponse.ok(onboardingService.save(userId, request), "온보딩 정보가 저장되었습니다.")

	@Operation(
		summary = "프로필 색 변경",
		description = "프로필(발바닥 아이콘)의 바탕색을 바꿉니다. 아이콘 그림과 고를 수 있는 색 목록은 앱에 있고, " +
			"서버는 고른 색 값만 저장했다가 `GET /users/me`의 `profileColor`로 돌려줍니다.\n\n" +
			"- `profileColor`: `#RRGGBB` 형식(16진수 6자리)이고 필수입니다. 대소문자는 가리지 않고 대문자로 저장합니다. 형식이 다르면 `COMMON400`입니다.\n" +
			"- 다시 바꾸는 데 제한이 없습니다. 색을 지우는(null로 되돌리는) 기능은 없으니, 기본색으로 돌리려면 기본색 값을 보냅니다.\n" +
			"- 응답의 `profileColor`는 저장된 값(대문자)입니다.\n" +
			"- `USER404`는 탈퇴와 동시에 요청한 경우에만 나옵니다. 탈퇴한 뒤의 토큰은 `AUTH401`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 추가 API입니다.",
	)
	@ApiErrorCodes("COMMON400", "USER404")
	@PatchMapping("/me/profile")
	fun changeProfile(
		@AuthenticationPrincipal userId: Long,
		@Valid @RequestBody request: ProfileUpdateRequest,
	): ApiResponse<ProfileUpdateResponse> =
		ApiResponse.ok(
			ProfileUpdateResponse(userProfileService.changeColor(userId, request.profileColor!!)),
			"프로필 색이 변경되었습니다.",
		)

	/** multipart 파트 이름은 인증 사진 업로드와 같은 photo. 파트가 없으면 GlobalExceptionHandler가 FILE4001로 응답한다. */
	@Operation(
		summary = "프로필 사진 올리기",
		description = "프로필 사진을 올립니다(multipart, 파트 이름 `photo`). 성공하면 HTTP 201입니다. 이미 사진이 있으면 새 사진으로 바꾸고 옛 사진은 지웁니다.\n\n" +
			"- JPEG·PNG만 받고 10MB 이하입니다(`FILE413`). 파트가 없거나 그 밖의 형식(HEIC 등)이거나 이미지가 아니면 `FILE4001`입니다. 실패하면 기존 사진은 그대로입니다.\n" +
			"- 화소 수가 1600만(약 4600x3450)을 넘거나 한 변이 16,384px을 넘는 사진도 `FILE4001`입니다. 큰 사진은 앱이 줄여서 올립니다.\n" +
			"- 서버는 위치 정보(EXIF)를 지우고 긴 변 512px 이하 JPEG로 다시 저장합니다.\n" +
			"- 사진 처리 요청이 몰리면 `FILE503`이고, 잠시 뒤 다시 시도하면 됩니다.\n" +
			"- 응답의 `profileImageUrl`은 `/files/...` 상대 경로입니다. 서버 주소를 붙여 쓰고, 내려받을 때 Authorization 헤더가 필요합니다(`GET /files/{directory}/{name}`). " +
			"같은 값이 `GET /users/me`의 `profileImageUrl`로도 나옵니다.\n" +
			"- 사진을 바꾸면 주소도 바뀝니다. 앱의 사진 캐시는 주소 기준으로 두면 됩니다.\n" +
			"- `USER404`는 탈퇴와 동시에 요청한 경우에만 나옵니다. 탈퇴한 뒤의 토큰은 `AUTH401`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 추가 API입니다.",
	)
	@ApiCreated
	@ApiErrorCodes("FILE4001", "FILE413", "USER404", "FILE503")
	@PostMapping("/me/profile-image", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
	fun uploadProfileImage(
		@AuthenticationPrincipal userId: Long,
		@RequestPart("photo") photo: MultipartFile,
	): ResponseEntity<ApiResponse<ProfileImageResponse>> =
		ApiResponse.created(ProfileImageResponse(userProfileService.uploadImage(userId, photo)), "프로필 사진이 등록되었습니다.")

	@Operation(
		summary = "프로필 사진 지우기",
		description = "프로필 사진을 지웁니다. 지운 뒤에는 `GET /users/me`의 `profileImageUrl`이 null이고 앱이 색 발바닥을 그립니다.\n\n" +
			"- 사진이 없어도 200입니다(여러 번 불러도 같습니다).\n" +
			"- 프로필 색(`profileColor`)은 그대로입니다.\n" +
			"- `USER404`는 탈퇴와 동시에 요청한 경우에만 나옵니다. 탈퇴한 뒤의 토큰은 `AUTH401`입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 추가 API입니다.",
	)
	@ApiErrorCodes("USER404")
	@DeleteMapping("/me/profile-image")
	fun deleteProfileImage(@AuthenticationPrincipal userId: Long): ApiResponse<Unit> {
		userProfileService.deleteImage(userId)
		return ApiResponse.ok(message = "프로필 사진이 삭제되었습니다.")
	}
}
