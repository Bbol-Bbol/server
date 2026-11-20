package com.bbolbbol.server.domain.completion.service

import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.completion.dto.CompletionResponse
import com.bbolbbol.server.domain.completion.entity.Completion
import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.completion.repository.CompletionRepository
import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.point.entity.PointType
import com.bbolbbol.server.domain.point.service.PointService
import com.bbolbbol.server.global.error.BusinessException
import org.hibernate.exception.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** completion 도메인의 공개 진입점. completions는 이 서비스(와 같은 도메인의 provider)만 읽고 쓴다. */
@Service
@Transactional(readOnly = true)
class CompletionService(
	private val completions: CompletionRepository,
	private val placeQueryService: PlaceQueryService,
	private val pointService: PointService,
	private val userQueryService: UserQueryService,
	private val clock: Clock,
) {

	/**
	 * 도착 인증. 검사 순서(명세에 없어 정한 값): 장소 없음 PLACE404 -> 오늘 이미 인증 COMPLETION409
	 * -> 모의 위치 COMPLETION4003 -> 정확도 COMPLETION4002 -> 반경 밖 COMPLETION4001.
	 * 완료 기록과 포인트 내역은 한 트랜잭션이다. 동시 요청은 하루 1회 유니크 제약([UNIQUE_CONSTRAINT]) 위반만 COMPLETION409로 바꾼다.
	 *
	 * 신뢰 경계: lat, lng, accuracy, isMockLocation은 클라이언트가 보낸 값을 그대로 믿는다. 명세의 백엔드 참고대로
	 * "완벽한 방어는 아니지만 과제 범위에서는 충분"하다고 본 것이다. 요청 빈도 제한과 불가능한 이동(짧은 시간 안의 먼 거리)
	 * 검사도 하지 않는다. 제출 좌표와 정확도는 completions(lat, lng, accuracy_m)에 남기므로 나중에 이상 징후 탐지에 쓸 수 있다.
	 */
	@Transactional
	fun complete(
		userId: Long,
		placeId: Long,
		lat: Double,
		lng: Double,
		accuracy: Double,
		isMockLocation: Boolean,
	): CompletionResponse {
		// Gray Area A4: 온보딩을 마치지 않은 사용자는 도착 인증을 할 수 없다(명세에 에러 코드 없음, COMPLETION4031은 임시).
		if (!userQueryService.isOnboardingCompleted(userId)) throw BusinessException(CompletionErrorCode.ONBOARDING_REQUIRED)
		val place = placeQueryService.findCompletionTarget(placeId)
			?: throw BusinessException(PlaceErrorCode.PLACE_NOT_FOUND)

		val now: LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
		val today: LocalDate = CompletionPolicy.completionDate(now)
		if (completions.existsByUserIdAndPlaceIdAndCompletionDate(userId, placeId, today)) {
			throw BusinessException(CompletionErrorCode.ALREADY_COMPLETED_TODAY)
		}
		if (isMockLocation) throw BusinessException(CompletionErrorCode.MOCK_LOCATION)
		if (accuracy > CompletionPolicy.MAX_ACCURACY_M) throw BusinessException(CompletionErrorCode.LOW_ACCURACY)
		val distance = GeoDistance.haversineMeters(lat, lng, place.lat, place.lng)
		if (distance > place.radiusM) throw BusinessException(CompletionErrorCode.OUT_OF_RADIUS)

		val firstVisit = !completions.existsByUserIdAndPlaceId(userId, placeId)
		val earned = CompletionPolicy.earnedPoint(place.rewardPoint, firstVisit)
		val completion = try {
			completions.saveAndFlush(
				Completion(
					userId = userId,
					placeId = placeId,
					completionDate = today,
					completedAt = now,
					firstVisit = firstVisit,
					earnedPoint = earned,
					lat = lat,
					lng = lng,
					accuracyM = accuracy,
				),
			)
			} catch (e: DataIntegrityViolationException) {
			// 같은 날 같은 장소의 유니크 위반(연타, 동시 요청)만 409다. 다른 무결성 위반은 숨기지 않고 500으로 올린다.
			if (!isDuplicateCompletion(e)) {
				// 개인정보(좌표, 값이 담긴 메시지)는 남기지 않는다: 예외 종류와 고정 문구만.
				log.error("도착 인증 저장 중 예상하지 못한 무결성 위반: {}", rootCauseOf(e).javaClass.name)
				throw e
			}
			throw BusinessException(CompletionErrorCode.ALREADY_COMPLETED_TODAY)
		}
		pointService.record(userId, completion.id!!, placeId, PointType.QUEST_COMPLETE, earned, now)

		return CompletionResponse(
			completionId = completion.id!!,
			placeId = placeId,
			placeName = place.name,
			isFirstVisit = firstVisit,
			earnedPoint = earned,
			totalPoint = pointService.totalPoint(userId),
			completedAt = now,
			photoBonusPoint = CompletionPolicy.photoBonusPoint(firstVisit),
			photoDeadline = CompletionPolicy.photoDeadline(now, firstVisit),
		)
	}

	companion object {
		private val log = LoggerFactory.getLogger(CompletionService::class.java)

		/** completions의 하루 1회 유니크 제약 이름(V300). H2와 PostgreSQL 모두 예외 메시지나 constraintName에 담긴다. */
		const val UNIQUE_CONSTRAINT = "uk_completions_user_place_date"

		private fun causes(e: Throwable): Sequence<Throwable> = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }

		private fun rootCauseOf(e: Throwable): Throwable = causes(e).last()

		/** 예외 원인 사슬에 하루 1회 유니크 제약 이름이 있으면 true. */
		internal fun isDuplicateCompletion(e: Throwable): Boolean = causes(e).any {
			(it is ConstraintViolationException && it.constraintName.equals(UNIQUE_CONSTRAINT, ignoreCase = true)) ||
				it.message?.contains(UNIQUE_CONSTRAINT, ignoreCase = true) == true
		}
	}
}
