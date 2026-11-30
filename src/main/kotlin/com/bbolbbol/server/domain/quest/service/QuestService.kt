package com.bbolbbol.server.domain.quest.service

import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.place.service.PlaceUserStateProvider
import com.bbolbbol.server.domain.quest.dto.QuestAcceptResponse
import com.bbolbbol.server.domain.quest.dto.QuestItem
import com.bbolbbol.server.domain.quest.dto.QuestListResponse
import com.bbolbbol.server.domain.quest.entity.QuestAcceptance
import com.bbolbbol.server.domain.quest.exception.QuestErrorCode
import com.bbolbbol.server.domain.quest.repository.QuestAcceptanceRepository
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

/**
 * quest 도메인의 공개 진입점. quest_acceptances는 이 서비스만 읽고 쓴다.
 *
 * 규칙: 수락은 하루 단위(한국 시간)이고 날짜가 바뀌면 만료된다. "진행 중"은 오늘 수락했고 오늘 아직 그 장소를 인증하지 않은 것이다.
 * 수락 개수 제한, 수락할 때의 위치 검사와 온보딩 검사는 두지 않는다.
 * 장소 정보는 place 도메인의 [PlaceQueryService]로, 오늘 인증 여부와 예상 점수는 [PlaceUserStateProvider]로 얻는다(다른 도메인의 테이블을 직접 읽지 않는다).
 */
@Service
@Transactional(readOnly = true)
class QuestService(
	private val acceptances: QuestAcceptanceRepository,
	private val placeQueryService: PlaceQueryService,
	private val placeUserStateProvider: PlaceUserStateProvider,
	private val clock: Clock,
) {

	/**
	 * 퀘스트 수락. 검사 순서: 장소 없음(비활성 포함) PLACE404 -> 오늘 이미 인증 COMPLETION409 -> 이미 진행 중 QUEST409.
	 * 동시 요청은 하루 1회 유니크 제약([UNIQUE_CONSTRAINT]) 위반만 QUEST409로 바꾼다.
	 */
	@Transactional
	fun accept(userId: Long, placeId: Long): QuestAcceptResponse {
		val place = placeQueryService.findCompletionTarget(placeId)
			?: throw BusinessException(PlaceErrorCode.PLACE_NOT_FOUND)

		val now: LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
		val today: LocalDate = QuestPolicy.acceptDate(now)
		if (completedToday(userId, placeId)) throw BusinessException(CompletionErrorCode.ALREADY_COMPLETED_TODAY)
		if (acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, placeId, today)) {
			throw BusinessException(QuestErrorCode.ALREADY_ACCEPTED)
		}
		try {
			acceptances.saveAndFlush(QuestAcceptance(userId = userId, placeId = placeId, acceptDate = today, acceptedAt = now))
		} catch (e: DataIntegrityViolationException) {
			// 같은 날 같은 장소의 유니크 위반(연타, 동시 요청)만 409다. 다른 무결성 위반은 숨기지 않고 500으로 올린다.
			if (!isDuplicateAcceptance(e)) {
				log.error("퀘스트 수락 저장 중 예상하지 못한 무결성 위반: {}", rootCauseOf(e).javaClass.name)
				throw e
			}
			throw BusinessException(QuestErrorCode.ALREADY_ACCEPTED)
		}
		return QuestAcceptResponse(
			placeId = placeId,
			placeName = place.name,
			acceptedAt = now,
			expiresAt = QuestPolicy.expiresAt(today),
		)
	}

	/**
	 * 퀘스트 포기: 오늘의 수락 기록을 지운다(같은 날 다시 수락할 수 있다). 진행 중이 아니면 QUEST404다:
	 * 오늘 수락한 적이 없거나(어제 수락해 만료된 것, 다른 사용자의 수락 포함) 오늘 이미 인증했다.
	 * 장소가 있는지는 따로 보지 않는다(없는 장소는 수락 기록도 없으므로 QUEST404).
	 */
	@Transactional
	fun abandon(userId: Long, placeId: Long) {
		val today = today()
		val accepted = acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, placeId, today)
		if (!accepted || completedToday(userId, placeId)) throw BusinessException(QuestErrorCode.NOT_IN_PROGRESS)
		// 같은 포기 요청이 겹쳐 다른 쪽이 먼저 지웠으면 0이다
		if (acceptances.deleteAcceptance(userId, placeId, today) == 0) throw BusinessException(QuestErrorCode.NOT_IN_PROGRESS)
	}

	/**
	 * 진행 중인 퀘스트 목록: 수락한 순서(같으면 수락 id순). 오늘 인증한 장소와 비활성(폐업) 장소는 뺀다.
	 * 쿼리는 수락 기록 1번, 장소 1번, 인증 상태 2번으로 고정이다(N+1 없음).
	 */
	fun inProgress(userId: Long): QuestListResponse {
		val today = today()
		val rows = acceptances.findByUserIdAndAcceptDateOrderByAcceptedAtAscIdAsc(userId, today)
		if (rows.isEmpty()) return QuestListResponse(emptyList())

		val placeIds = rows.map { it.placeId }
		val places = placeQueryService.completionTargets(placeIds)
		val states = placeUserStateProvider.statesFor(userId, placeIds)
		val quests = rows.mapNotNull { row ->
			val place = places[row.placeId] ?: return@mapNotNull null
			val state = states.getValue(row.placeId)
			if (state.completedToday) return@mapNotNull null
			QuestItem(
				placeId = place.placeId,
				name = place.name,
				category = place.categoryCode,
				lat = place.lat,
				lng = place.lng,
				radius = place.radiusM,
				expectedPoint = state.expectedPoint(place.rewardPoint),
				acceptedAt = row.acceptedAt,
				expiresAt = QuestPolicy.expiresAt(row.acceptDate),
			)
		}
		return QuestListResponse(quests)
	}

	/** 탈퇴 정리용: 그 사용자의 수락 기록을 모두 지운다. 반환값은 지운 행 수. 여러 번 불러도 결과가 같다. */
	@Transactional
	fun deleteAllByUser(userId: Long): Int = acceptances.deleteAllByUser(userId)

	private fun today(): LocalDate = QuestPolicy.acceptDate(LocalDateTime.now(clock))

	private fun completedToday(userId: Long, placeId: Long): Boolean =
		placeUserStateProvider.statesFor(userId, listOf(placeId)).getValue(placeId).completedToday

	companion object {
		private val log = LoggerFactory.getLogger(QuestService::class.java)

		/** quest_acceptances의 하루 1회 유니크 제약 이름(V600). H2와 PostgreSQL 모두 예외 메시지나 constraintName에 담긴다. */
		const val UNIQUE_CONSTRAINT = "uk_quest_acceptances_user_place_date"

		private fun causes(e: Throwable): Sequence<Throwable> = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }

		private fun rootCauseOf(e: Throwable): Throwable = causes(e).last()

		/** 예외 원인 사슬에 하루 1회 유니크 제약 이름이 있으면 true. */
		internal fun isDuplicateAcceptance(e: Throwable): Boolean = causes(e).any {
			(it is ConstraintViolationException && it.constraintName.equals(UNIQUE_CONSTRAINT, ignoreCase = true)) ||
				it.message?.contains(UNIQUE_CONSTRAINT, ignoreCase = true) == true
		}
	}
}
