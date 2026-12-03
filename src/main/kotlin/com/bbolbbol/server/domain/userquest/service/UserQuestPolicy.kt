package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.userquest.dto.UserQuestCreateRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestUpdateRequest
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import com.bbolbbol.server.global.infra.kakao.KakaoLocalClient
import java.security.SecureRandom
import java.time.LocalDate
import java.util.Locale

/**
 * 퀘스트의 현재 상태(저장하지 않고 날짜, 성공 여부, 참여자 수로 계산한다). 우선순위는 위에서 아래다:
 * SUCCEEDED -> CANCELLED -> ENDED -> TODAY -> RECRUITING -> CLOSED. 모집 마감일 = 수행일이면 수행일 당일은 TODAY이면서 참여도 할 수 있어서
 * "지금 참여할 수 있는가"는 상태가 아니라 [UserQuestPolicy.isRecruiting](응답의 recruiting)으로 본다.
 */
enum class UserQuestStatus {
	/** 모집 마감일 전이거나 당일(오늘 <= 마감)이고 수행일 전이다. 참여할 수 있고 아직 인증할 수 없다. */
	RECRUITING,

	/** 모집 마감일이 지났고 수행일 전이다. 참여자가 2명 이상이라 수행일을 기다린다. */
	CLOSED,

	/** 오늘이 수행일이고 아직 성공하지 않았다. 참여자가 인증할 수 있다. */
	TODAY,

	/** 수행일에 인증한 참여자가 2명이 되어 성공했다. 그날 안에는 남은 참여자도 인증해 점수를 받을 수 있다. */
	SUCCEEDED,

	/** 수행일이 지났는데 성공하지 못했다(점수 없음). */
	ENDED,

	/** 모집 실패: 모집 마감일이 지났는데 참여자가 만든 사람뿐이다. 인증할 수 없다(삭제하지 않고 상태로만 보인다). */
	CANCELLED,
}

/** 검증을 통과한 만들기 요청(앞뒤 공백을 자르고 기본값을 채운 값). 카카오 장소면 kakaoPlaceId, placeName, lat, lng가 있다. */
data class ValidCreate(
	val placeId: Long?,
	val kakaoPlaceId: String?,
	val placeName: String?,
	val lat: Double?,
	val lng: Double?,
	val title: String,
	val description: String,
	val questDate: LocalDate,
	val recruitUntil: LocalDate,
	val capacity: Int,
	val showCreatorProfile: Boolean,
)

/** 검증을 통과한 수정 요청. 보내지 않은 필드는 null이다(바꾸지 않는다). 수행일은 바꿀 수 없어서 없다. */
data class ValidUpdate(
	val title: String?,
	val description: String?,
	val recruitUntil: LocalDate?,
	val capacity: Int?,
	val showCreatorProfile: Boolean?,
)

/** 검증을 통과한 공개 목록 조건. 좌표가 있으면 lat, lng 모두 값이 있고 radius(m) 안만 읽는다. */
data class ListCondition(
	val lat: Double?,
	val lng: Double?,
	val radius: Int,
	val cursor: Long,
	val size: Int,
)

/**
 * 사용자 퀘스트의 순수 규칙(입력 검증, 상태, 초대 코드, 장소 반경). 숫자는 나중에 바꿀 수 있는 상수다.
 * 입력 검증 실패는 COMMON400 + data.errors(필드별 사유)다. 날짜와 시각 계산은 여기서 하지 않고 서비스가 Clock(한국 시간)으로 한 날짜를 넘겨 준다.
 */
object UserQuestPolicy {

	// ---- 장소

	/** places에 없는 새 장소의 인증 반경(m). */
	const val NEW_PLACE_RADIUS_M = 100

	/** 공원, 유적지로 분류된 새 장소의 인증 반경(m). 넓은 장소라서 더 넓게 둔다(Gray Area A2+와 같은 기준). */
	const val WIDE_PLACE_RADIUS_M = 300

	private val WIDE_CATEGORIES = setOf("PARK", "HERITAGE")

	/** 카카오 재검색으로 장소를 확인할 때의 반경(m). 클라이언트가 보낸 좌표 힌트에서 이 안에 있어야 한다. */
	const val VERIFY_RADIUS_M = 2000

	fun newPlaceRadius(categoryCode: String?): Int = if (categoryCode in WIDE_CATEGORIES) WIDE_PLACE_RADIUS_M else NEW_PLACE_RADIUS_M

	/** 서울 안의 장소인가: 지번 주소나 도로명 주소가 "서울"로 시작한다(카카오는 "서울 종로구 ..."로 준다). */
	fun isInSeoul(address: String, roadAddress: String): Boolean = address.startsWith("서울") || roadAddress.startsWith("서울")

	/** 장소 검색에서 서울 중심으로 쓰는 좌표(서울시청). */
	const val SEOUL_CENTER_LAT = 37.5665
	const val SEOUL_CENTER_LNG = 126.9780

	/** 내 위치가 서울 중심에서 이 거리(m) 안이면 "서울 근처"로 보고 내 위치에서 가까운 순으로 검색한다. */
	const val SEOUL_NEAR_M = 30_000

	/** 위치가 없거나 서울에서 멀 때 서울 중심에서 검색할 반경(m). 카카오 키워드 검색의 radius 최댓값이다. */
	const val SEOUL_SEARCH_RADIUS_M = KakaoLocalClient.MAX_RADIUS_M

	/** 좌표가 서울 중심에서 [SEOUL_NEAR_M] 안인가. */
	fun isNearSeoul(lat: Double, lng: Double): Boolean = GeoDistance.haversineMeters(lat, lng, SEOUL_CENTER_LAT, SEOUL_CENTER_LNG) <= SEOUL_NEAR_M

	// ---- 만들기, 수정 규칙

	const val TITLE_MIN = 2
	const val TITLE_MAX = 30
	const val DESCRIPTION_MAX = 300
	const val CAPACITY_MIN = 2
	const val CAPACITY_MAX = 10

	/** 수행일은 오늘부터 이 일수 안이어야 한다(오늘 ~ 오늘 + 14일). */
	const val MAX_QUEST_AHEAD_DAYS = 14L

	/** 한 사람이 하루(한국 시간)에 만들 수 있는 퀘스트 수. 삭제한 퀘스트도 센다. */
	const val DAILY_CREATE_LIMIT = 3

	/** 신고가 이만큼 쌓이면 퀘스트를 숨긴다(숨긴 퀘스트는 참여자에게만 보인다). */
	const val REPORT_HIDE_COUNT = 3

	/**
	 * 퀘스트가 성공했을 때 인증한 참여자 한 명이 받는 점수(사용자 퀘스트 성공 보너스). 한 사람당 하루(한국 시간) 1번까지다.
	 * 성공 전에 인증한 사람은 성공하는 순간에, 성공 뒤 같은 날 인증한 사람은 인증하는 순간에 받는다. 인증하지 않은 사람은 받지 않는다.
	 */
	const val BONUS_POINT = 100

	/**
	 * 성공하려면 수행일에 인증해야 하는 최소 인원(만든 사람 포함, 탈퇴하지 않은 사람). 혼자서는 성공할 수 없다.
	 * 모집 마감일이 지났는데 참여자가 이보다 적으면(만든 사람뿐) 모집 실패([UserQuestStatus.CANCELLED])다.
	 */
	const val MIN_SUCCESS_MEMBERS = 2

	/**
	 * 카카오 장소 id와 장소 이름 힌트의 최대 길이. 이름 힌트는 장소 검색 결과의 name을 그대로 보내므로 저장 길이(places.name, user_quests.place_name)와 같은
	 * 100자까지 받는다(검색어 한도 50자보다 길다). 재검색에는 앞 50자만 쓴다([PlaceCandidateService.resolveKakao]).
	 */
	const val MAX_KAKAO_ID_LENGTH = 30
	const val MAX_PLACE_NAME_HINT = 100

	/**
	 * 퀘스트의 상태([UserQuestStatus]의 우선순위대로). memberCount는 이 퀘스트의 참여자 수(만든 사람 포함)이고 모집 실패(CANCELLED)를 가르는 데만 쓴다.
	 */
	fun statusOf(quest: UserQuest, today: LocalDate, memberCount: Int): UserQuestStatus = when {
		quest.succeededAt != null -> UserQuestStatus.SUCCEEDED
		isRecruitFailed(quest, today, memberCount) -> UserQuestStatus.CANCELLED
		today.isAfter(quest.questDate) -> UserQuestStatus.ENDED
		today.isEqual(quest.questDate) -> UserQuestStatus.TODAY
		isRecruiting(quest, today) -> UserQuestStatus.RECRUITING
		else -> UserQuestStatus.CLOSED
	}

	/** 지금 모집 기간인가(오늘 <= 모집 마감일). 참여, 참여 취소, 내보내기는 이때만 한다. 성공 여부는 보지 않는다(성공한 퀘스트의 참여는 서비스가 따로 막는다). */
	fun isRecruiting(quest: UserQuest, today: LocalDate): Boolean = !today.isAfter(quest.recruitUntil)

	/** 오늘이 수행일인가. 인증은 이날만 한다. */
	fun isQuestDay(quest: UserQuest, today: LocalDate): Boolean = today.isEqual(quest.questDate)

	/** 수행일이 지났는가. */
	fun isPastQuestDay(quest: UserQuest, today: LocalDate): Boolean = today.isAfter(quest.questDate)

	/** 모집 실패인가: 성공하지 않았고, 모집 마감일이 지났는데 참여자가 [MIN_SUCCESS_MEMBERS]명보다 적다(만든 사람뿐). */
	fun isRecruitFailed(quest: UserQuest, today: LocalDate, memberCount: Int): Boolean =
		quest.succeededAt == null && today.isAfter(quest.recruitUntil) && memberCount < MIN_SUCCESS_MEMBERS

	fun validateCreate(request: UserQuestCreateRequest, today: LocalDate): ValidCreate {
		val errors = mutableListOf<FieldError>()

		// 장소: placeId와 kakaoPlaceId 중 하나. 카카오 장소는 재검색에 쓸 이름과 좌표 힌트가 필요하다.
		val kakaoId = request.kakaoPlaceId?.trim()?.takeIf { it.isNotEmpty() }
		var placeName: String? = null
		if (request.placeId == null && kakaoId == null) {
			errors += FieldError("placeId", "placeId 또는 kakaoPlaceId 중 하나를 보내야 합니다.")
		} else if (request.placeId != null && kakaoId != null) {
			errors += FieldError("kakaoPlaceId", "placeId와 kakaoPlaceId는 함께 보낼 수 없습니다.")
		} else if (kakaoId != null) {
			if (kakaoId.length > MAX_KAKAO_ID_LENGTH) errors += FieldError("kakaoPlaceId", "kakaoPlaceId는 ${MAX_KAKAO_ID_LENGTH}자 이하여야 합니다.")
			placeName = request.placeName?.trim()
			if (placeName.isNullOrEmpty() || placeName.length > MAX_PLACE_NAME_HINT) {
				errors += FieldError("placeName", "placeName은 1자 이상 ${MAX_PLACE_NAME_HINT}자 이하여야 합니다. 장소 검색 결과의 name을 보내세요.")
			}
			validateLatLng(request.lat, request.lng, errors)
		}

		val title = request.title?.trim()
		if (title == null) {
			errors += FieldError("title", "필수 값입니다.")
		} else {
			titleError(title)?.let { errors += FieldError("title", it) }
		}
		val description = request.description?.trim().orEmpty()
		if (description.length > DESCRIPTION_MAX) {
			errors += FieldError("description", "설명은 ${DESCRIPTION_MAX}자 이하여야 합니다.")
		} else if (hasUnsafeControlChar(description)) {
			errors += FieldError("description", DESCRIPTION_CONTROL_MESSAGE)
		}

		val questDate = request.questDate
		val recruitUntil = request.recruitUntil
		if (questDate == null) {
			errors += FieldError("questDate", "필수 값입니다.")
		} else if (questDate.isBefore(today)) {
			errors += FieldError("questDate", "수행일은 오늘 이후여야 합니다.")
		} else if (questDate.isAfter(today.plusDays(MAX_QUEST_AHEAD_DAYS))) {
			errors += FieldError("questDate", "수행일은 오늘부터 ${MAX_QUEST_AHEAD_DAYS}일 안이어야 합니다.")
		}
		if (recruitUntil == null) {
			errors += FieldError("recruitUntil", "필수 값입니다.")
		} else {
			recruitUntilError(recruitUntil, questDate, today)?.let { errors += FieldError("recruitUntil", it) }
		}

		val capacity = request.capacity
		if (capacity == null) {
			errors += FieldError("capacity", "필수 값입니다.")
		} else if (capacity < CAPACITY_MIN || capacity > CAPACITY_MAX) {
			errors += FieldError("capacity", "정원은 ${CAPACITY_MIN}명 이상 ${CAPACITY_MAX}명 이하여야 합니다(만든 사람 포함).")
		}

		if (errors.isNotEmpty()) throw invalid(errors)
		return ValidCreate(
			placeId = request.placeId,
			kakaoPlaceId = kakaoId,
			placeName = placeName,
			lat = request.lat.takeIf { kakaoId != null },
			lng = request.lng.takeIf { kakaoId != null },
			title = title!!,
			description = description,
			questDate = questDate!!,
			recruitUntil = recruitUntil!!,
			capacity = capacity!!,
			showCreatorProfile = request.showCreatorProfile ?: true,
		)
	}

	/**
	 * 수정 요청 검증(만든 사람이 수정할 수 있는 상태인 퀘스트에 대해서). 바꿀 값이 하나는 있어야 한다.
	 * 모집 마감일은 오늘 이상, 수행일 이하다(모집 중인지는 서비스가 먼저 본다: USERQUEST4007). 수행일(questDate)은 바꿀 수 없어서 보내면 COMMON400이다.
	 * 정원이 지금 참여 인원보다 적은지는 서비스가 따로 본다(USERQUEST4004).
	 */
	fun validateUpdate(request: UserQuestUpdateRequest, quest: UserQuest, today: LocalDate): ValidUpdate {
		val errors = mutableListOf<FieldError>()
		if (request.questDate != null) errors += FieldError("questDate", "수행일은 바꿀 수 없습니다.")
		if (request.title == null && request.description == null && request.recruitUntil == null && request.capacity == null &&
			request.showCreatorProfile == null && request.questDate == null
		) {
			errors += FieldError("body", "바꿀 값(title, description, recruitUntil, capacity, showCreatorProfile) 중 하나는 보내야 합니다.")
		}
		val title = request.title?.trim()
		if (title != null) {
			titleError(title)?.let { errors += FieldError("title", it) }
		}
		val description = request.description?.trim()
		if (description != null) {
			if (description.length > DESCRIPTION_MAX) {
				errors += FieldError("description", "설명은 ${DESCRIPTION_MAX}자 이하여야 합니다.")
			} else if (hasUnsafeControlChar(description)) {
				errors += FieldError("description", DESCRIPTION_CONTROL_MESSAGE)
			}
		}
		val recruitUntil = request.recruitUntil
		if (recruitUntil != null) {
			recruitUntilError(recruitUntil, quest.questDate, today)?.let { errors += FieldError("recruitUntil", it) }
		}
		val capacity = request.capacity
		if (capacity != null && (capacity < CAPACITY_MIN || capacity > CAPACITY_MAX)) {
			errors += FieldError("capacity", "정원은 ${CAPACITY_MIN}명 이상 ${CAPACITY_MAX}명 이하여야 합니다(만든 사람 포함).")
		}
		if (errors.isNotEmpty()) throw invalid(errors)
		return ValidUpdate(title, description, recruitUntil, capacity, request.showCreatorProfile)
	}

	/** 모집 마감일의 오류 사유(오늘 <= 마감 <= 수행일). 수행일을 모르면(만들기에서 빠짐) 오늘 이후인지만 본다. 문제가 없으면 null이다. */
	private fun recruitUntilError(recruitUntil: LocalDate, questDate: LocalDate?, today: LocalDate): String? = when {
		recruitUntil.isBefore(today) -> "모집 마감일은 오늘 이후여야 합니다."
		questDate != null && recruitUntil.isAfter(questDate) -> "모집 마감일은 수행일과 같거나 앞이어야 합니다."
		else -> null
	}

	/**
	 * 제목, 설명의 금칙어 검사(isForbidden은 user 도메인의 검사). 걸린 칸마다 COMMON400의 필드 오류와 같은 모양(data.errors[].field, reason)을 담아
	 * USERQUEST4002를 던진다. 어느 낱말이 걸렸는지는 알려 주지 않는다. 값이 null인 칸(수정에서 보내지 않은 칸)은 보지 않는다.
	 */
	fun checkForbiddenWords(title: String?, description: String?, isForbidden: (String) -> Boolean) {
		val errors = mutableListOf<FieldError>()
		if (title != null && isForbidden(title)) errors += FieldError("title", "제목에 사용할 수 없는 단어가 들어 있습니다.")
		if (description != null && isForbidden(description)) errors += FieldError("description", "설명에 사용할 수 없는 단어가 들어 있습니다.")
		if (errors.isNotEmpty()) throw BusinessException(UserQuestErrorCode.FORBIDDEN_WORD, ValidationErrors(errors))
	}

	// ---- 목록

	const val DEFAULT_LIST_RADIUS_M = 3000
	const val MAX_LIST_RADIUS_M = 20_000
	const val DEFAULT_PAGE_SIZE = 20
	const val MAX_PAGE_SIZE = 50

	/** 공개 목록 조건 검증. lat과 lng는 함께 주거나 함께 빼야 하고, radius는 좌표와 함께만 쓴다. */
	fun validateList(lat: Double?, lng: Double?, radius: Int?, cursor: Long?, size: Int?): ListCondition {
		val errors = mutableListOf<FieldError>()
		validateOptionalLatLng(lat, lng, errors)
		if (lat == null && lng == null && radius != null) errors += FieldError("radius", "radius는 lat, lng와 함께 보내야 합니다.")
		val r = radius ?: DEFAULT_LIST_RADIUS_M
		if (r < 1 || r > MAX_LIST_RADIUS_M) errors += FieldError("radius", "반경은 1 이상 $MAX_LIST_RADIUS_M 이하여야 합니다.")
		val (c, s) = validatePage(cursor, size, errors)
		if (errors.isNotEmpty()) throw invalid(errors)
		return ListCondition(lat, lng, r, c, s)
	}

	/** 커서와 size 검증(내 목록과 공용). 반환값은 (커서, size)이고 커서가 없으면 Long.MAX_VALUE다. */
	fun validatePage(cursor: Long?, size: Int?, errors: MutableList<FieldError>): Pair<Long, Int> {
		val s = size ?: DEFAULT_PAGE_SIZE
		if (s < 1 || s > MAX_PAGE_SIZE) errors += FieldError("size", "size는 1 이상 $MAX_PAGE_SIZE 이하여야 합니다.")
		if (cursor != null && cursor < 1) errors += FieldError("cursor", "cursor는 1 이상이어야 합니다.")
		return (cursor ?: Long.MAX_VALUE) to s
	}

	fun validateMine(cursor: Long?, size: Int?): Pair<Long, Int> {
		val errors = mutableListOf<FieldError>()
		val page = validatePage(cursor, size, errors)
		if (errors.isNotEmpty()) throw invalid(errors)
		return page
	}

	// ---- 초대 코드

	const val SHARE_CODE_LENGTH = 6

	/** 헷갈리는 글자(0, O, 1, I)를 뺀 대문자와 숫자 32자. */
	const val SHARE_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

	fun newShareCode(random: SecureRandom): String =
		buildString(SHARE_CODE_LENGTH) { repeat(SHARE_CODE_LENGTH) { append(SHARE_CODE_ALPHABET[random.nextInt(SHARE_CODE_ALPHABET.length)]) } }

	/** 사용자가 입력한 코드를 찾을 수 있는 모양으로: 앞뒤 공백을 자르고 대문자로 바꾼다(대소문자 무시). */
	fun normalizeShareCode(raw: String): String = raw.trim().uppercase(Locale.ROOT)

	// ---- 공용

	/**
	 * 선택 좌표 검증(공개 목록, 장소 검색이 같이 쓴다): lat과 lng는 함께 주거나 함께 빼야 하고(한쪽만 있으면 없는 쪽의 필드 오류), 주면 범위를 본다.
	 * 만들기의 카카오 장소처럼 둘 다 필수인 곳은 [validateLatLng]를 쓴다.
	 */
	fun validateOptionalLatLng(lat: Double?, lng: Double?, errors: MutableList<FieldError>) {
		if ((lat == null) != (lng == null)) {
			errors += FieldError(if (lat == null) "lat" else "lng", "lat와 lng는 함께 보내야 합니다.")
		} else if (lat != null && lng != null) {
			validateLatLng(lat, lng, errors)
		}
	}

	private const val DESCRIPTION_CONTROL_MESSAGE = "설명에 쓸 수 없는 제어 문자나 보이지 않는 글자가 있습니다(줄바꿈과 탭은 쓸 수 있습니다)."

	private const val TITLE_CONTROL_MESSAGE = "제목에 줄바꿈이나 제어 문자, 보이지 않는 글자를 쓸 수 없습니다."

	/** 제목(앞뒤 공백을 자른 값)의 오류 사유. 문제가 없으면 null이다. 길이 -> 쓸 수 없는 글자 -> 보이는 글자 수 순서로 본다. */
	private fun titleError(title: String): String? = when {
		title.length < TITLE_MIN || title.length > TITLE_MAX -> "제목은 ${TITLE_MIN}자 이상 ${TITLE_MAX}자 이하여야 합니다."
		title.codePoints().anyMatch { Character.isISOControl(it) || isInvisible(it) || isLineOrParagraphSeparator(it) } -> TITLE_CONTROL_MESSAGE
		visibleLength(title) < TITLE_MIN -> "제목은 보이는 글자로 ${TITLE_MIN}자 이상이어야 합니다."
		else -> null
	}

	/** 폭 없는 이음표(ZWJ). 이모지를 이어 붙이는 데(가족, 직업 이모지 등) 쓰여서 막지 않는다. */
	private const val ZERO_WIDTH_JOINER = 0x200D

	/** 한글 채움 문자(U+3164 호환 자모 채움, U+115F·U+1160 초성·중성 채움, U+FFA0 반각 채움). 글자로 분류되지만 화면에는 빈칸으로 보인다. */
	private val HANGUL_FILLERS = setOf(0x3164, 0x115F, 0x1160, 0xFFA0)

	/**
	 * 보이지 않는 글자인가: 형식 문자(Character.getType이 FORMAT: U+200B 폭 없는 공백, U+202E 글자 순서 뒤집기, U+FEFF 등)와 한글 채움 문자.
	 * 목록에 빈 제목으로 보이거나 다른 글자의 순서를 뒤집어 보이게 할 수 있어 막는다.
	 * ZWJ(U+200D)도 FORMAT이지만 이모지 결합(가족 이모지 등)에 쓰이므로 허용한다. 앞뒤가 이모지일 때만 허용하는 데까지는 보지 않고,
	 * 대신 [visibleLength]에서 세지 않아 ZWJ만으로 길이를 채울 수는 없다. 이모지 변형 선택자(U+FE0F)는 FORMAT이 아니라 결합 문자(NON_SPACING_MARK)라
	 * 여기서 막지 않는다. 지역 깃발 이모지의 태그 문자(U+E0020~E007F)는 FORMAT이라 막힌다(드문 경우라 받아들였다).
	 */
	private fun isInvisible(codePoint: Int): Boolean =
		(Character.getType(codePoint) == Character.FORMAT.toInt() && codePoint != ZERO_WIDTH_JOINER) || codePoint in HANGUL_FILLERS

	/** 줄 구분 문자(U+2028)와 문단 구분 문자(U+2029). 줄바꿈처럼 보이므로 제목에서 막는다(설명은 줄바꿈을 쓸 수 있어 막지 않는다). */
	private fun isLineOrParagraphSeparator(codePoint: Int): Boolean {
		val type = Character.getType(codePoint)
		return type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt()
	}

	/**
	 * 보이는 글자 수(코드 포인트 기준): 공백, ZWJ, 앞 글자에 붙는 결합 문자(NON_SPACING_MARK, ENCLOSING_MARK. 변형 선택자 포함)는 세지 않는다.
	 * 쓸 수 없는 글자(형식 문자, 한글 채움 문자)는 이 계산 전에 거절된다.
	 */
	private fun visibleLength(text: String): Int = text.codePoints().filter {
		val type = Character.getType(it)
		!(
			Character.isWhitespace(it) || Character.isSpaceChar(it) || it == ZERO_WIDTH_JOINER ||
				type == Character.NON_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()
			)
	}.count().toInt()

	/**
	 * 줄바꿈(LF, CR)과 탭을 뺀 제어 문자(ISO 제어 문자: U+0000~001F, U+007F~009F)나 보이지 않는 글자([isInvisible]: 형식 문자, 한글 채움 문자.
	 * ZWJ는 허용)가 있는가. 특히 NUL(U+0000)은 PostgreSQL이 문자열로 저장하지 못해 500이 나는데 H2는 통과시키므로 입력에서 막는다.
	 * 제목은 [titleError]가 줄바꿈과 탭, 줄·문단 구분 문자까지 모두 막는다.
	 */
	private fun hasUnsafeControlChar(text: String): Boolean = text.codePoints().anyMatch {
		(Character.isISOControl(it) && it != '\n'.code && it != '\r'.code && it != '\t'.code) || isInvisible(it)
	}

	private fun validateLatLng(lat: Double?, lng: Double?, errors: MutableList<FieldError>) {
		if (lat == null) {
			errors += FieldError("lat", "필수 값입니다.")
		} else if (!lat.isFinite() || lat < -90 || lat > 90) {
			errors += FieldError("lat", "위도는 -90 이상 90 이하여야 합니다.")
		}
		if (lng == null) {
			errors += FieldError("lng", "필수 값입니다.")
		} else if (!lng.isFinite() || lng < -180 || lng > 180) {
			errors += FieldError("lng", "경도는 -180 이상 180 이하여야 합니다.")
		}
	}

	private fun invalid(errors: List<FieldError>) = BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
}
