package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.userquest.dto.UserQuestCreateRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestDetail
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 퀘스트 만들기. 카카오 호출(장소 확인)을 DB 트랜잭션 밖에서 하려고 클래스에 @Transactional을 두지 않고 저장만 TransactionTemplate으로 감싼다.
 *
 * 검사 순서: 입력 검증 COMMON400 -> 금칙어 USERQUEST4002 -> 하루 한도 USERQUEST429 -> (카카오 장소면) 호출 제한 USERQUEST4291 ->
 * 장소 확인(PLACE404, USERQUEST4003, 대형 프랜차이즈 카페 USERQUEST4009, KAKAO502) -> 저장. 호출 제한은 카카오로 장소를 확인할 때만 센다(뽈뽈 장소 placeId는 세지 않는다).
 * 하루 한도는 삭제한 퀘스트도 센다. 저장 전에 한 번 세서 빨리 거절하고(잠금 없음), 저장 트랜잭션에서는 처음에 만들기 한도 잠금 행([UserQuestLocks.lockCreate])을
 * FOR UPDATE로 잡은 뒤 다시 센다. 같은 사람이 요청을 동시에 여럿 보내도 앞선 요청이 커밋해야 다음 요청이 그 퀘스트를 세고 들어오므로 한도(3개)를
 * 넘지 않는다(READ COMMITTED 전제). 카카오 호출(장소 확인)은 이 트랜잭션 밖이라 잠금이 카카오 응답을 기다리지 않는다. 이 트랜잭션은 퀘스트 행을
 * 잠그지 않고 잠금 행도 이것 하나만 잡아서 "퀘스트 -> 보너스" 순서와 부딪히지 않는다.
 * 만든 사람은 자동으로 첫 참여자가 된다. 초대 코드는 저장 전에 existsByShareCode로 비어 있는지 확인하고 만든다(유니크 위반 뒤 다시 시도하지 않는다:
 * PostgreSQL은 위반한 트랜잭션을 더 쓸 수 없다).
 */
@Service
class UserQuestCreationService(
	private val quests: UserQuestRepository,
	private val members: UserQuestMemberRepository,
	private val locks: UserQuestLocks,
	private val placeCandidateService: PlaceCandidateService,
	private val rateLimiter: UserQuestRateLimiter,
	private val userQueryService: UserQueryService,
	private val assembler: UserQuestViewAssembler,
	private val tx: TransactionTemplate,
	private val clock: Clock,
) {

	private val random = SecureRandom()

	fun create(userId: Long, request: UserQuestCreateRequest): UserQuestDetail {
		val now: LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
		val today: LocalDate = now.toLocalDate()
		val input = UserQuestPolicy.validateCreate(request, today)
		UserQuestPolicy.checkForbiddenWords(input.title, input.description, userQueryService::containsForbiddenContentWord)
		ensureUnderDailyLimit(userId, today)
		val place = resolvePlace(userId, input)
		val quest = tx.execute { save(userId, input, place, now) }
		return assembler.detail(quest, userId, today)
	}

	private fun resolvePlace(userId: Long, input: ValidCreate): ResolvedPlace =
		if (input.kakaoPlaceId != null) {
			rateLimiter.reservePlaceVerify(userId) // 카카오를 부르기 전에 센다
			placeCandidateService.resolveKakao(input.kakaoPlaceId, input.placeName!!, input.lat!!, input.lng!!)
		} else {
			placeCandidateService.resolveExisting(input.placeId!!, input.questDate)
		}

	private fun save(userId: Long, input: ValidCreate, place: ResolvedPlace, now: LocalDateTime): UserQuest {
		locks.lockCreate() // 한도를 세기 전에 잠가서 같은 사람의 동시 요청이 서로의 개수를 보게 한다
		ensureUnderDailyLimit(userId, now.toLocalDate())
		val quest = quests.saveAndFlush(
			UserQuest(
				creatorId = userId,
				placeId = place.placeId,
				kakaoPlaceId = place.kakaoPlaceId,
				placeName = place.name,
				placeAddress = place.address,
				lat = place.lat,
				lng = place.lng,
				radiusM = place.radiusM,
				categoryCode = place.categoryCode,
				title = input.title,
				description = input.description,
				questDate = input.questDate,
				recruitUntil = input.recruitUntil,
				capacity = input.capacity,
				showCreatorProfile = input.showCreatorProfile,
				shareCode = uniqueShareCode(),
				createdAt = now,
			),
		)
		members.save(UserQuestMember(quest.id!!, userId, creator = true, joinedAt = now))
		return quest
	}

	private fun ensureUnderDailyLimit(userId: Long, today: LocalDate) {
		val from = today.atStartOfDay()
		if (quests.countCreatedBetween(userId, from, from.plusDays(1)) >= UserQuestPolicy.DAILY_CREATE_LIMIT) {
			throw BusinessException(UserQuestErrorCode.DAILY_LIMIT)
		}
	}

	private fun uniqueShareCode(): String {
		repeat(MAX_CODE_ATTEMPTS) {
			val code = UserQuestPolicy.newShareCode(random)
			if (!quests.existsByShareCode(code)) return code
		}
		throw IllegalStateException("초대 코드를 만들지 못했습니다.")
	}

	private companion object {
		const val MAX_CODE_ATTEMPTS = 20
	}
}
