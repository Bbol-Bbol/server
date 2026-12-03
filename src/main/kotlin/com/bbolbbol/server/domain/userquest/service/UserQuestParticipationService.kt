package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.completion.service.CompletionPolicy
import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.point.service.PointService
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.userquest.dto.UserQuestJoinResponse
import com.bbolbbol.server.domain.userquest.dto.UserQuestVerifyResponse
import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 사용자 퀘스트의 참여, 참여 취소, 내보내기, 인증. 모두 쓰기 트랜잭션에서 퀘스트 행을 먼저 잠그고([UserQuestLoader.visibleForUpdate]) 읽은 뒤 검사하고 바꾼다.
 * 그래서 정원 초과 동시 참여, 두 사람의 동시 인증(성공 처리와 보너스가 한 번씩만 일어남)이 안전하다.
 * 참여, 참여 취소, 내보내기는 모집 마감일까지만 하고, 인증은 수행일 당일에만 한다. 인증이 끝나면 [UserQuestSuccessEvaluator]로 성공 판정과 보너스를 처리한다
 * (참여 취소, 내보내기는 인증 수를 늘리지 않아 성공을 만들지 않는다).
 *
 * 검사 순서(모두 퀘스트 행을 잠근 뒤)
 * - 참여: 퀘스트 USERQUEST404 -> 성공함 4094 -> 모집 끝남 4007 -> 이미 참여 4091 -> 정원 참 4092
 * - 참여 취소: 404 -> 참여자 아님 4041 -> 만든 사람 4005 -> 성공함 4094 -> 모집 끝남 4007 -> 이미 인증함 4006
 * - 내보내기(만든 사람만): 404 -> 만든 사람이 아님 403 -> 대상이 참여자 아님 4041 -> 대상이 만든 사람 4005 -> 성공함 4094 -> 모집 끝남 4007 -> 대상이 이미 인증함 4006
 * - 인증: 404 -> 참여자 아님 4041 -> 모집 실패 4008 -> 수행일이 아님 4001 -> 이미 인증함 4093 -> 온보딩 미완료 COMPLETION4031
 *   -> 모의 위치 COMPLETION4003 -> 정확도 100m 초과 COMPLETION4002 -> 반경 밖 COMPLETION4001. 성공한 뒤에도 수행일 당일이면 인증할 수 있다(4094 없음).
 * 내보낸 사람이 다시 참여하는 것은 막지 않는다(한계).
 *
 * 신뢰 경계: 인증의 lat, lng, accuracy, isMockLocation은 도착 인증처럼 클라이언트가 보낸 값을 그대로 믿는다. 제출 좌표와 정확도는
 * 이상 징후 탐지용으로 남기고 탈퇴하면 지운다.
 */
@Service
@Transactional(readOnly = true)
class UserQuestParticipationService(
	private val loader: UserQuestLoader,
	private val members: UserQuestMemberRepository,
	private val success: UserQuestSuccessEvaluator,
	private val userQueryService: UserQueryService,
	private val pointService: PointService,
	private val clock: Clock,
) {

	@Transactional
	fun join(userId: Long, id: Long): UserQuestJoinResponse {
		val quest = loader.visibleForUpdate(id, userId)
		val now = now()
		if (quest.succeededAt != null) throw BusinessException(UserQuestErrorCode.ALREADY_SUCCEEDED)
		if (!UserQuestPolicy.isRecruiting(quest, now.toLocalDate())) throw BusinessException(UserQuestErrorCode.RECRUIT_CLOSED)
		val rows = members.findByUserQuestIdOrderByIdAsc(id)
		if (rows.any { it.userId == userId }) throw BusinessException(UserQuestErrorCode.ALREADY_JOINED)
		if (rows.size >= quest.capacity) throw BusinessException(UserQuestErrorCode.FULL)
		members.saveAndFlush(UserQuestMember(id, userId, creator = false, joinedAt = now))
		return UserQuestJoinResponse(userQuestId = id, memberCount = rows.size + 1, capacity = quest.capacity)
	}

	@Transactional
	fun cancel(userId: Long, id: Long) {
		val quest = loader.visibleForUpdate(id, userId)
		val mine = members.findByUserQuestIdAndUserId(id, userId) ?: throw BusinessException(UserQuestErrorCode.NOT_A_MEMBER)
		if (mine.creator) throw BusinessException(UserQuestErrorCode.CREATOR_NOT_ALLOWED)
		if (quest.succeededAt != null) throw BusinessException(UserQuestErrorCode.ALREADY_SUCCEEDED)
		if (!UserQuestPolicy.isRecruiting(quest, today())) throw BusinessException(UserQuestErrorCode.RECRUIT_CLOSED)
		if (mine.verified) throw BusinessException(UserQuestErrorCode.ALREADY_VERIFIED_LOCKED)
		members.delete(mine)
	}

	@Transactional
	fun kick(userId: Long, id: Long, targetUserId: Long) {
		val quest = loader.visibleForUpdate(id, userId)
		if (quest.creatorId != userId) throw BusinessException(UserQuestErrorCode.CREATOR_ONLY)
		val target = members.findByUserQuestIdAndUserId(id, targetUserId) ?: throw BusinessException(UserQuestErrorCode.NOT_A_MEMBER)
		if (target.creator) throw BusinessException(UserQuestErrorCode.CREATOR_NOT_ALLOWED)
		if (quest.succeededAt != null) throw BusinessException(UserQuestErrorCode.ALREADY_SUCCEEDED)
		if (!UserQuestPolicy.isRecruiting(quest, today())) throw BusinessException(UserQuestErrorCode.RECRUIT_CLOSED)
		if (target.verified) throw BusinessException(UserQuestErrorCode.ALREADY_VERIFIED_LOCKED)
		members.delete(target)
	}

	@Transactional
	fun verify(userId: Long, id: Long, lat: Double, lng: Double, accuracy: Double, isMockLocation: Boolean): UserQuestVerifyResponse {
		val quest = loader.visibleForUpdate(id, userId)
		val mine = members.findByUserQuestIdAndUserId(id, userId) ?: throw BusinessException(UserQuestErrorCode.NOT_A_MEMBER)
		val now = now()
		val today = now.toLocalDate()
		val memberCount = members.countByUserQuestId(id).toInt()
		if (UserQuestPolicy.isRecruitFailed(quest, today, memberCount)) throw BusinessException(UserQuestErrorCode.QUEST_CLOSED)
		if (!UserQuestPolicy.isQuestDay(quest, today)) throw BusinessException(UserQuestErrorCode.NOT_QUEST_DAY)
		if (mine.verified) throw BusinessException(UserQuestErrorCode.ALREADY_VERIFIED)
		// 도착 인증과 같은 규칙: 온보딩을 마치지 않았으면 인증할 수 없다(만들기, 참여는 검사하지 않는다)
		if (!userQueryService.isOnboardingCompleted(userId)) throw BusinessException(CompletionErrorCode.ONBOARDING_REQUIRED)
		if (isMockLocation) throw BusinessException(CompletionErrorCode.MOCK_LOCATION)
		if (accuracy > CompletionPolicy.MAX_ACCURACY_M) throw BusinessException(CompletionErrorCode.LOW_ACCURACY)
		if (GeoDistance.haversineMeters(lat, lng, quest.lat, quest.lng) > quest.radiusM) throw BusinessException(CompletionErrorCode.OUT_OF_RADIUS)

		mine.verifiedAt = now
		mine.verifiedLat = lat
		mine.verifiedLng = lng
		mine.verifiedAccuracyM = accuracy
		val rewarded = success.onVerified(quest, mine, today, now)
		val verifiedCount = success.activeMembers(id).count { it.verified }
		return UserQuestVerifyResponse(
			verifiedAt = now,
			succeeded = quest.succeededAt != null,
			earnedPoint = if (rewarded) mine.rewardPoint else 0,
			totalPoint = pointService.totalPoint(userId),
			remainingCount = maxOf(0, UserQuestPolicy.MIN_SUCCESS_MEMBERS - verifiedCount),
		)
	}

	private fun now(): LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)

	private fun today(): LocalDate = LocalDate.now(clock)
}
