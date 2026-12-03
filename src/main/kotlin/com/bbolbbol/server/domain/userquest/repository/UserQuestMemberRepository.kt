package com.bbolbbol.server.domain.userquest.repository

import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.time.LocalDateTime

/** 퀘스트별 참여자 수와 인증한 사람 수(목록에서 한 번에 센다). */
interface MemberCountRow {
	val userQuestId: Long
	val total: Long
	val verified: Long
}

interface UserQuestMemberRepository : JpaRepository<UserQuestMember, Long> {

	/** 참여한 순서(같으면 id순). 만든 사람이 늘 첫 줄이다. */
	fun findByUserQuestIdOrderByIdAsc(userQuestId: Long): List<UserQuestMember>

	fun findByUserQuestIdAndUserId(userQuestId: Long, userId: Long): UserQuestMember?

	fun existsByUserQuestIdAndUserId(userQuestId: Long, userId: Long): Boolean

	/** 이 퀘스트의 참여자 수(만든 사람 포함). 모집 실패(마감이 지났는데 만든 사람뿐) 판단에 쓴다. */
	fun countByUserQuestId(userQuestId: Long): Long

	/** 이 사용자가 userQuestIds 가운데 참여한 퀘스트의 참여 기록(목록의 "내 상태"용). */
	fun findByUserQuestIdInAndUserId(userQuestIds: Collection<Long>, userId: Long): List<UserQuestMember>

	/** 퀘스트별 참여자 수와 인증한 사람 수. 참여자가 없는 퀘스트는 결과에 없다. userQuestIds는 비어 있으면 안 된다(호출하는 쪽이 거른다). */
	@Query(
		"select m.userQuestId as userQuestId, count(m) as total, " +
			"sum(case when m.verifiedAt is not null then 1L else 0L end) as verified from UserQuestMember m " +
			"where m.userQuestId in :ids group by m.userQuestId",
	)
	fun countByQuests(@Param("ids") ids: Collection<Long>): List<MemberCountRow>

	/** [from, to)에 성공 보너스를 받은 사용자(userIds 가운데). "한 사람당 하루 1번" 검사용이다. userIds는 비어 있으면 안 된다. */
	@Query(
		"select distinct m.userId from UserQuestMember m " +
			"where m.userId in :userIds and m.rewardedAt >= :from and m.rewardedAt < :to",
	)
	fun findUserIdsRewardedBetween(
		@Param("userIds") userIds: Collection<Long>,
		@Param("from") from: LocalDateTime,
		@Param("to") to: LocalDateTime,
	): List<Long>

	/**
	 * 탈퇴 정리용: 이 사용자가 참여 중인(만든 사람이 아닌) 퀘스트 가운데 진행 중인 것(삭제, 성공하지 않았고 수행일이 지나지 않은 것)의 id를
	 * 오름차순으로. 인증했는지는 가리지 않는다(인증한 사람도 빠져야 정원을 계속 차지하지 않는다).
	 */
	@Query(
		"select m.userQuestId from UserQuestMember m, UserQuest q " +
			"where q.id = m.userQuestId and m.userId = :userId and m.creator = false " +
			"and q.deletedAt is null and q.succeededAt is null and q.questDate >= :today order by m.userQuestId",
	)
	fun findOpenJoinedQuestIds(@Param("userId") userId: Long, @Param("today") today: LocalDate): List<Long>

	/** 탈퇴 정리용: 인증 좌표와 정확도를 지운다. 이미 지워진 기록은 건드리지 않아서 여러 번 불러도 같다. 반환값은 바뀐 행 수. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(
		"update UserQuestMember m set m.verifiedLat = null, m.verifiedLng = null, m.verifiedAccuracyM = null " +
			"where m.userId = :userId and (m.verifiedLat is not null or m.verifiedLng is not null or m.verifiedAccuracyM is not null)",
	)
	fun anonymizeCoordinates(@Param("userId") userId: Long): Int
}
