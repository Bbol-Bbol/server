package com.bbolbbol.server.domain.user.service

import com.bbolbbol.server.domain.user.entity.AgeGroup
import com.bbolbbol.server.domain.user.entity.Gender
import com.bbolbbol.server.domain.user.repository.UserInterestRepository
import com.bbolbbol.server.domain.user.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * (userquest 추가) 다른 사용자에게 보여 줄 수 있는 공개 프로필. 탈퇴했거나 없는 사용자는 닉네임이 "탈퇴한 사용자"이고 나머지는 비어 있다.
 * ageGroup, gender는 본인이 비공개(UNDISCLOSED)를 골랐거나 아직 입력하지 않았으면 null, interests는 없으면 빈 배열이다(withInterests가 false면 늘 빈 배열).
 */
data class PublicProfile(
	val nickname: String,
	val ageGroup: String?,
	val gender: String?,
	val interests: List<String>,
	/** (review 추가) 프로필 색(`#RRGGBB`). 고르지 않았거나 탈퇴한 사용자면 null이다. */
	val profileColor: String? = null,
	/** (review 추가) 프로필 사진의 저장 key. 주소는 호출하는 쪽이 FileStorage로 만든다. 사진이 없거나 탈퇴한 사용자면 null이다. */
	val profileImageKey: String? = null,
)

/**
 * 다른 도메인(completion, ranking, userquest)이 사용자 정보를 읽는 읽기 전용 진입점.
 * 다른 도메인은 UserRepository 대신 이 서비스를 쓴다.
 */
@Service
@Transactional(readOnly = true)
class UserQueryService internal constructor(
	private val userRepository: UserRepository,
	private val userService: UserService,
	private val withdrawnLookup: com.bbolbbol.server.domain.user.repository.WithdrawnUserLookup,
	private val interestRepository: UserInterestRepository,
	private val forbiddenWordFilter: ForbiddenWordFilter,
) {

	/** 표시용 닉네임(랭킹 등). 탈퇴/없는 사용자는 "탈퇴한 사용자", 활성인데 닉네임이 없으면 "이름 없음". */
	fun displayNicknames(userIds: Collection<Long>): Map<Long, String> {
		if (userIds.isEmpty()) return emptyMap()
		return userService.getDisplayNicknames(userIds.toSet()).mapValues { it.value ?: UNNAMED }
	}

	/**
	 * (userquest 추가) 여러 사용자의 공개 프로필을 한 번에 읽는다(N+1 없음). 요청한 id마다 결과가 있다(없는 사용자도 "탈퇴한 사용자").
	 * 연령대와 성별은 UNDISCLOSED(비공개를 골랐음)와 미입력을 null로 가리고, 관심 카테고리는 withInterests일 때만 읽는다.
	 * 큰 목록은 나눠서 조회한다. 이 값은 다른 사용자에게 보여 주는 용도이므로 호출하는 쪽이 "보여 줘도 되는지"(퀘스트별 끄기)를 정한다.
	 */
	fun publicProfiles(userIds: Collection<Long>, withInterests: Boolean): Map<Long, PublicProfile> {
		val ids = userIds.toSet()
		if (ids.isEmpty()) return emptyMap()
		val users = ids.chunked(CHUNK).flatMap { userRepository.findAllByIdIn(it) }.associateBy { it.id!! }
		val interests = if (withInterests) {
			ids.chunked(CHUNK).flatMap { interestRepository.findByUserIdInOrderByUserIdAscSortOrderAsc(it) }
				.groupBy({ it.userId }, { it.categoryCode })
		} else {
			emptyMap()
		}
		return ids.associateWith { id ->
			val user = users[id]
			if (user == null || !user.isActive()) {
				PublicProfile(UserService.WITHDRAWN_NICKNAME, null, null, emptyList())
			} else {
				PublicProfile(
					nickname = user.nickname ?: UNNAMED,
					ageGroup = user.ageGroup?.takeIf { it != AgeGroup.UNDISCLOSED }?.name,
					gender = user.gender?.takeIf { it != Gender.UNDISCLOSED }?.name,
					interests = interests[id].orEmpty(),
					profileColor = user.profileColor,
					profileImageKey = user.profileImageKey,
				)
			}
		}
	}

	/** (userquest 추가) ids 중 활성 사용자. 탈퇴한 사용자와 없는 사용자는 빠진다. 큰 목록은 나눠서 조회한다. */
	fun filterActive(userIds: Collection<Long>): Set<Long> =
		userIds.toSet().chunked(CHUNK).flatMap { chunk ->
			userRepository.findAllByIdIn(chunk).filter { it.isActive() }.map { it.id!! }
		}.toSet()

	/**
	 * (userquest 추가) 퀘스트 제목, 설명에 금칙어가 들어 있는지. 닉네임 금칙어 목록에서 닉네임 전용(사칭 방지) 낱말을 빼고,
	 * 공백과 줄바꿈을 넘어 이어 붙이지 않고 비교한다([ForbiddenWordFilter.containsForbiddenWordInContent]). null이면 false.
	 */
	fun containsForbiddenContentWord(text: String?): Boolean = forbiddenWordFilter.containsForbiddenWordInContent(text)

	/** 활성 사용자이면서 온보딩을 마쳤으면 true. 탈퇴/없는 사용자는 false. */
	fun isOnboardingCompleted(userId: Long): Boolean =
		userRepository.findById(userId).map { it.isActive() && it.onboardingCompleted }.orElse(false)

	/** 탈퇴한 사용자만 true(없는 사용자, 활성 사용자는 false). 파괴적인 정리 작업의 안전장치로 쓴다. */
	fun isWithdrawn(userId: Long): Boolean =
		userRepository.findById(userId).map { !it.isActive() }.orElse(false)

	/** 탈퇴한 모든 사용자 id(재시도용 점검에서만 쓴다). */
	fun withdrawnUserIds(): List<Long> = withdrawnLookup.findWithdrawnIds()

	/** ids 중 랭킹에 노출해도 되는 사용자(활성, 온보딩 완료, 닉네임 있음). 큰 목록은 나눠서 조회한다. */
	fun filterRankable(userIds: Collection<Long>): Set<Long> =
		userIds.toSet().chunked(CHUNK).flatMap { chunk ->
			userRepository.findAllByIdIn(chunk)
				.filter { it.isActive() && it.onboardingCompleted && !it.nickname.isNullOrBlank() }
				.map { it.id!! }
		}.toSet()

	companion object {
		const val UNNAMED = "이름 없음"
		private const val CHUNK = 500
	}
}
