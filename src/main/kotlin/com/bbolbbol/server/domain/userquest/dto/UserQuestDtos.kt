package com.bbolbbol.server.domain.userquest.dto

import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * 사용자 퀘스트 요청, 응답 DTO 모음. isMember, isCreator, isMe는 @get:JsonProperty로 키를 명시해 고정한다(계약이라 방어한다).
 * 요청 DTO는 필드를 nullable로 두고 서비스(UserQuestPolicy)가 검증해서, 누락돼도 data.errors에 필드명이 담긴 COMMON400이 된다.
 */

// ---- 장소 검색

/**
 * 장소 검색 결과 한 곳(GET /user-quests/place-candidates). category는 우리 카테고리 코드이고 맞는 것이 없으면(편의점 등) null,
 * kakaoCategory는 카카오의 카테고리 경로 그대로다. placeId는 이미 places에 있는 장소일 때만, distance(m)는 lat과 lng를 보냈을 때만 값이 있다.
 */
data class PlaceCandidate(
	val kakaoPlaceId: String,
	val name: String,
	val address: String,
	val lat: Double,
	val lng: Double,
	val category: String?,
	val kakaoCategory: String,
	val placeId: Long?,
	val distance: Long?,
)

data class PlaceCandidateResponse(val candidates: List<PlaceCandidate>)

// ---- 요청

/**
 * POST /user-quests. 장소는 placeId(뽈뽈에 있는 장소)나 kakaoPlaceId(카카오 검색 결과) 중 하나만 보낸다.
 * kakaoPlaceId를 보내면 서버가 카카오에 다시 검색해 확인하므로 placeName(검색 결과의 name, 최대 100자), lat, lng(검색 결과의 좌표)도 함께 보낸다.
 * questDate(수행일, 오늘 ~ 오늘 + 14일)와 recruitUntil(모집 마감일, 오늘 <= 마감 <= 수행일)은 필수이고 한국 시간 날짜다.
 * description과 showCreatorProfile(기본 true)은 선택이다.
 */
data class UserQuestCreateRequest(
	val placeId: Long?,
	val kakaoPlaceId: String?,
	val placeName: String?,
	val lat: Double?,
	val lng: Double?,
	val title: String?,
	val description: String?,
	val questDate: LocalDate?,
	val recruitUntil: LocalDate?,
	val capacity: Int?,
	val showCreatorProfile: Boolean?,
)

/**
 * PATCH /user-quests/{id}. 보낸 필드만 바꾼다(모두 선택, 하나는 있어야 한다). 설명을 지우려면 빈 문자열을 보낸다.
 * recruitUntil(모집 마감일)은 모집 중일 때만 바꾼다(오늘 <= 마감 <= 수행일). questDate(수행일)는 바꿀 수 없다: 보내면 COMMON400(data.errors의 questDate)이다.
 */
data class UserQuestUpdateRequest(
	val title: String?,
	val description: String?,
	val recruitUntil: LocalDate?,
	val capacity: Int?,
	val showCreatorProfile: Boolean?,
	val questDate: LocalDate? = null,
)

// ---- 응답

/** 목록에 보이는 만든 사람: 닉네임, 연령대, 성별. 비공개, 미입력, 퀘스트에서 끈 값은 null이다. */
data class CreatorBrief(
	val nickname: String,
	val ageGroup: String?,
	val gender: String?,
)

/** 상세에 보이는 만든 사람: 목록의 값에 관심 카테고리(최대 3개)가 더해진다. 비공개, 미입력, 끈 값은 null이나 빈 배열이다. */
data class CreatorDetail(
	val nickname: String,
	val ageGroup: String?,
	val gender: String?,
	val interests: List<String>,
)

/**
 * 퀘스트 목록의 한 줄(공개 목록, 내 목록 공통). questDate는 수행일(이날만 인증), recruitUntil은 모집 마감일(이날까지 참여)이다.
 * status는 RECRUITING(모집 중), CLOSED(모집 마감, 수행일 전), TODAY(오늘 수행), SUCCEEDED(수행일에 2명 이상 인증해 성공), ENDED(수행일이 지났는데 성공하지 못함),
 * CANCELLED(모집 실패: 마감이 지났는데 만든 사람뿐)다. recruiting은 지금 참여할 수 있는 기간인지(오늘 <= 모집 마감일. 마감 = 수행일이면 TODAY이면서 true일 수 있다),
 * verifiedCount는 인증한 사람 수다. distance(m)는 좌표를 보냈을 때만 값이 있다. isMember, verified, rewardPoint는 나(요청한 사용자)의 상태이고
 * rewardPoint는 성공 보너스로 내가 받은 점수(못 받았으면 0)다.
 */
data class UserQuestSummary(
	val userQuestId: Long,
	val title: String,
	val placeName: String,
	val address: String,
	val category: String?,
	val lat: Double,
	val lng: Double,
	val questDate: LocalDate,
	val recruitUntil: LocalDate,
	val status: String,
	val recruiting: Boolean,
	val memberCount: Int,
	val verifiedCount: Int,
	val capacity: Int,
	val distance: Long?,
	val creator: CreatorBrief,
	@get:JsonProperty("isMember") val isMember: Boolean,
	val verified: Boolean,
	val rewardPoint: Int,
)

/**
 * 퀘스트 목록 한 쪽(공개 목록, 내 목록). hasNext가 true이면 items가 size보다 적거나 비어 있어도 nextCursor로 이어 받는다
 * (공개 목록은 반경 필터로 거른 뒤 한 쪽을 못 채우고 읽기를 멈출 수 있다. 커서는 읽은 곳까지를 가리키므로 빠지는 퀘스트는 없다).
 */
data class UserQuestListResponse(
	val items: List<UserQuestSummary>,
	val nextCursor: Long?,
	val hasNext: Boolean,
)

/**
 * 참여자 한 명. userId는 만든 사람이 내보내기를 할 수 있도록 만든 사람에게만, 그리고 내 줄에는 보인다(그 밖에는 null).
 * 참여자의 온보딩 정보는 보여 주지 않는다(닉네임과 인증 여부만). 참여자 목록 자체가 참여한 사람에게만 보인다([UserQuestDetail.members]).
 */
data class UserQuestMemberItem(
	val userId: Long?,
	val nickname: String,
	@get:JsonProperty("isCreator") val isCreator: Boolean,
	@get:JsonProperty("isMe") val isMe: Boolean,
	val verified: Boolean,
)

/**
 * 퀘스트 상세. radius는 도착을 인정하는 반경(m), placeId는 뽈뽈에 있는 장소일 때만 값이 있다. questDate, recruitUntil, status, recruiting, verifiedCount는
 * 목록의 한 줄([UserQuestSummary])과 같다. succeededAt은 인증한 사람이 2명이 되어 성공한 시각이다.
 * isCreator, isMember, verified, myRewardPoint는 나(요청한 사용자)의 상태다. shareCode는 초대 코드다.
 * members는 이 퀘스트에 참여한 사람(만든 사람 포함)에게만 채워지고, 참여하지 않은 사람에게는 빈 배열이다(인원은 memberCount로만 알려 준다).
 */
data class UserQuestDetail(
	val userQuestId: Long,
	val title: String,
	val description: String,
	val placeName: String,
	val address: String,
	val lat: Double,
	val lng: Double,
	val radius: Int,
	val category: String?,
	val placeId: Long?,
	val questDate: LocalDate,
	val recruitUntil: LocalDate,
	val capacity: Int,
	val memberCount: Int,
	val verifiedCount: Int,
	val status: String,
	val recruiting: Boolean,
	val succeededAt: LocalDateTime?,
	val shareCode: String,
	val showCreatorProfile: Boolean,
	val creator: CreatorDetail,
	val members: List<UserQuestMemberItem>,
	@get:JsonProperty("isCreator") val isCreator: Boolean,
	@get:JsonProperty("isMember") val isMember: Boolean,
	val verified: Boolean,
	val myRewardPoint: Int,
	val createdAt: LocalDateTime,
)

/** GET /users/me/user-quests의 role: 내가 만든 퀘스트(CREATED)나 내가 참여한 퀘스트(JOINED, 내가 만든 것은 빼고). 없으면 둘 다다. */
enum class UserQuestRole { CREATED, JOINED }

/** 참여 성공(201)의 data. memberCount는 참여한 뒤의 참여자 수(만든 사람 포함)다. */
data class UserQuestJoinResponse(
	val userQuestId: Long,
	val memberCount: Int,
	val capacity: Int,
)

/** POST /user-quests/{id}/verifications 요청. 도착 인증(POST /places/{placeId}/completions)과 같은 모양과 규칙이다. */
data class UserQuestVerifyRequest(
	@field:NotNull(message = "lat은 필수입니다.")
	@field:DecimalMin(value = "-90.0", message = "위도는 -90 이상 90 이하여야 합니다.")
	@field:DecimalMax(value = "90.0", message = "위도는 -90 이상 90 이하여야 합니다.")
	val lat: Double?,

	@field:NotNull(message = "lng는 필수입니다.")
	@field:DecimalMin(value = "-180.0", message = "경도는 -180 이상 180 이하여야 합니다.")
	@field:DecimalMax(value = "180.0", message = "경도는 -180 이상 180 이하여야 합니다.")
	val lng: Double?,

	@field:NotNull(message = "accuracy는 필수입니다.")
	@field:DecimalMin(value = "0.0", message = "accuracy는 0 이상이어야 합니다.")
	val accuracy: Double?,

	@get:JsonProperty("isMockLocation")
	@param:JsonProperty("isMockLocation")
	@field:NotNull(message = "isMockLocation은 필수입니다.")
	val isMockLocation: Boolean?,
)

/**
 * 인증 성공(201)의 data. 모두 이 요청 기준이다. succeeded는 이 인증 뒤 퀘스트가 성공 상태인지(이 인증으로 2명이 되었거나, 이미 성공한 퀘스트에 같은 날 인증),
 * earnedPoint는 이 인증으로 내가 받은 점수(이 인증으로 성공했거나 성공 뒤 인증했고 오늘 처음 받으면 100, 아니면 0. 성공 전에 먼저 인증한 사람의 점수는
 * 다른 사람의 인증으로 성공할 때 들어가므로 여기에는 0이다), totalPoint는 그 뒤의 내 전체 포인트,
 * remainingCount는 성공까지 남은 인증 수(max(0, 2 - 인증한 사람 수), 탈퇴한 사람은 세지 않는다. 성공했으면 0)다.
 */
data class UserQuestVerifyResponse(
	val verifiedAt: LocalDateTime,
	val succeeded: Boolean,
	val earnedPoint: Int,
	val totalPoint: Long,
	val remainingCount: Int,
)

/**
 * POST /user-quests/{id}/reports 요청. reason은 SPAM(광고, 도배), ABUSE(욕설, 혐오), INAPPROPRIATE(부적절한 내용),
 * DANGEROUS_PLACE(위험한 장소), OTHER 중 하나다. 잘못된 값이 Jackson 역직렬화 오류(필드명 없는 COMMON400)가 아니라 data.errors에
 * 필드명이 담긴 COMMON400이 되도록 enum 대신 문자열과 @Pattern으로 받는다(온보딩 요청과 같은 방식).
 */
data class UserQuestReportRequest(
	@field:NotNull(message = "reason은 필수입니다.")
	@field:Pattern(regexp = "SPAM|ABUSE|INAPPROPRIATE|DANGEROUS_PLACE|OTHER", message = "신고 사유 값이 올바르지 않습니다.")
	val reason: String?,
)
