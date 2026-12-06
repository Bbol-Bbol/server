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

/** 201 응답 data. 명세 필드명 그대로. */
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
)

/** 활동 일지 한 줄(방문 기준). earnedPoint는 이 방문으로 받은 점수 합계. */
data class CompletionLogItem(
	val completionId: Long,
	val placeId: Long,
	val placeName: String,
	val category: String,
	val address: String,
	val earnedPoint: Int,
	val photoUrl: String?,
	val completedAt: LocalDateTime,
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
 * photoUrl은 사진이 없으면 null(앱이 기본 이미지를 그린다), earnedPoint는 이 방문으로 받은 점수 합계(기본 점수 + 사진 보너스)다.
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

/** 201 응답 data(사진 업로드). bonusPoint는 이번에 받은 보너스(재방문이면 0). */
data class PhotoUploadResponse(
	val completionId: Long,
	val photoUrl: String,
	val bonusPoint: Int,
	val totalPoint: Long,
)

/** 다른 도메인(한줄평)에 넘기는 방문 기록 요약. visitedAt은 도착 인증 시각(한국 시간)이다. */
data class CompletionVisit(val completionId: Long, val userId: Long, val placeId: Long, val visitedAt: LocalDateTime) {
	companion object {
		fun of(c: Completion) = CompletionVisit(c.id!!, c.userId, c.placeId, c.completedAt)
	}
}
