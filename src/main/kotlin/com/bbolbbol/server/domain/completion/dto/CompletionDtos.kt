package com.bbolbbol.server.domain.completion.dto

import com.bbolbbol.server.domain.completion.entity.Completion
import com.fasterxml.jackson.annotation.JsonProperty
import jakarta.validation.constraints.DecimalMax
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotNull
import java.time.LocalDateTime

/**
 * POST /places/{placeId}/completions 요청. 필드를 nullable로 둬서 누락돼도 @NotNull이 data.errors에 필드명을 담는다.
 * isMockLocation은 Kotlin is 접두사 프로퍼티라 키를 명시한다.
 */
data class CompletionRequest(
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
 * 201 응답 data. 명세 필드명 그대로이고, missionBonusPoint와 missionDeadline은 명세에 없는 추가 필드다(장소 임무).
 * missionBonusPoint는 임무를 통과한 사진을 missionDeadline(인증 + 1시간)까지 올리면 더 받을 점수(30, 첫 방문과 재방문 모두 같음)다.
 */
data class CompletionResponse(
	val completionId: Long,
	val placeId: Long,
	val placeName: String,
	@get:JsonProperty("isFirstVisit")
	@param:JsonProperty("isFirstVisit")
	val isFirstVisit: Boolean,
	val earnedPoint: Int,
	val totalPoint: Long,
	val completedAt: LocalDateTime,
	val photoBonusPoint: Int,
	val photoDeadline: LocalDateTime?,
	val missionBonusPoint: Int,
	val missionDeadline: LocalDateTime,
)

/**
 * 활동 일지 한 줄(방문 기준). earnedPoint는 이 방문으로 받은 점수 합계(기본 점수 + 사진 보너스 + 임무 보너스).
 * missionCode, missionPassed, missionBonusPoint는 명세에 없는 추가 필드다(장소 임무). 앱이 인증을 다시 열 때 임무 결과를 그리는 근거다.
 * missionCode와 missionPassed는 사진과 함께 기록된 임무 코드와 휴대폰의 판정 결과이고, 임무 없이 올린 사진(옛 앱)이나 사진이 없는 인증은 둘 다 null이다.
 * missionBonusPoint는 이 인증에서 받은 임무 보너스(MISSION_BONUS 적립 합, 0 또는 30)다. 통과(true)여도 인증 뒤 1시간이 지나 올렸으면 0이다.
 */
data class CompletionLogItem(
	val completionId: Long,
	val placeId: Long,
	val placeName: String,
	val category: String,
	val address: String,
	val earnedPoint: Int,
	val photoUrl: String?,
	val completedAt: LocalDateTime,
	val missionCode: String?,
	val missionPassed: Boolean?,
	val missionBonusPoint: Int,
)

data class CompletionLogPage(
	val completions: List<CompletionLogItem>,
	val nextCursor: Long?,
	val hasNext: Boolean,
)

/** 인증 카드의 장소. 위치 노출을 줄이려고 좌표와 상세 주소는 넣지 않고 구 이름(district)만 준다(못 읽으면 null). */
data class CompletionCardPlace(
	val placeId: Long,
	val name: String,
	val category: String,
	val categoryName: String,
	val district: String?,
)

/**
 * 인증 카드(공유용) 한 장. 몇 번째인지를 나타내는 숫자는 모두 이 인증 시점까지 센 값이라 나중에 다시 열어도 같다.
 * photoUrl은 사진이 없으면 null(앱이 기본 이미지를 그린다), earnedPoint는 이 방문으로 받은 점수 합계(기본 점수 + 사진 보너스 + 임무 보너스)다.
 * visitNumber는 이 장소를 내가 몇 번째로 인증했는지, myCompletionNumber는 나의 몇 번째 인증인지, myPlaceNumber는 서로 다른 장소 수,
 * categoryVisitNumber는 같은 카테고리에서 몇 번째 인증인지, streakDays는 인증한 날까지 이어진 연속 참여 일수,
 * placeVisitorNumber는 내 첫 방문까지 이 장소를 인증한 서로 다른 사람 수(나 포함)다.
 */
data class CompletionCard(
	val completionId: Long,
	val photoUrl: String?,
	val place: CompletionCardPlace,
	val visitedAt: LocalDateTime,
	@get:JsonProperty("isFirstVisit")
	@param:JsonProperty("isFirstVisit")
	val isFirstVisit: Boolean,
	val visitNumber: Int,
	val earnedPoint: Int,
	val nickname: String,
	val myCompletionNumber: Int,
	val myPlaceNumber: Int,
	val categoryVisitNumber: Int,
	val streakDays: Int,
	val placeVisitorNumber: Int,
)

/**
 * 201 응답 data(사진 업로드). bonusPoint는 이번에 받은 사진 보너스(재방문이면 0)이고 임무 보너스는 들어 있지 않다.
 * missionBonusPoint는 이번에 받은 임무 보너스(0 또는 30, 명세에 없는 추가 필드)다. totalPoint는 둘 다 더한 뒤의 내 전체 포인트다.
 */
data class PhotoUploadResponse(
	val completionId: Long,
	val photoUrl: String,
	val bonusPoint: Int,
	val missionBonusPoint: Int,
	val totalPoint: Long,
)

/**
 * 인증 사진과 함께 온 장소 임무 결과(폼 필드 missionCode, missionPassed를 확인한 값). 임무 목록과 판정은 앱에 있어서
 * 서버는 코드가 실제 임무인지 확인하지 않고 passed(휴대폰 판정)를 믿는다.
 */
data class PhotoMission(val code: String, val passed: Boolean)

/** 다른 도메인(한줄평)에 넘기는 방문 기록 요약. visitedAt은 도착 인증 시각(한국 시간)이다. */
data class CompletionVisit(val completionId: Long, val userId: Long, val placeId: Long, val visitedAt: LocalDateTime) {
	companion object {
		fun of(c: Completion) = CompletionVisit(c.id!!, c.userId, c.placeId, c.completedAt)
	}
}
