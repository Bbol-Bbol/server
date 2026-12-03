package com.bbolbbol.server.domain.userquest.repository

import com.bbolbbol.server.domain.userquest.entity.UserQuest
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.time.LocalDateTime

interface UserQuestRepository : JpaRepository<UserQuest, Long> {

	/**
	 * 퀘스트 행을 잠그고 읽는다(SELECT ... FOR UPDATE). 참여, 취소, 내보내기, 인증, 수정, 삭제, 신고는 모두 먼저 잠근 뒤 검사한다.
	 * 서비스는 이 메서드를 직접 부르지 말고 UserQuestLocks.lockQuest를 쓴다(쓰기 트랜잭션인지 먼저 확인한다: PostgreSQL은 읽기 전용
	 * 트랜잭션의 FOR UPDATE를 거절하고 H2는 통과해서 테스트로는 못 잡는다).
	 * 잠그는 쿼리라서 한 행만 읽는 단순 조회로 둔다(DISTINCT, GROUP BY, 외부 조인을 붙이지 않는다).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select q from UserQuest q where q.id = :id")
	fun findByIdForUpdate(@Param("id") id: Long): UserQuest?

	fun findByShareCode(shareCode: String): UserQuest?

	fun existsByShareCode(shareCode: String): Boolean

	/** 하루 만들기 한도: [from, to)에 이 사용자가 만든 퀘스트 수(삭제한 것도 센다). */
	@Query("select count(q) from UserQuest q where q.creatorId = :creatorId and q.createdAt >= :from and q.createdAt < :to")
	fun countCreatedBetween(
		@Param("creatorId") creatorId: Long,
		@Param("from") from: LocalDateTime,
		@Param("to") to: LocalDateTime,
	): Long

	/**
	 * 공개 목록 한 쪽: 모집 중(오늘 <= 모집 마감일)이고 삭제, 숨김, 성공이 아닌 퀘스트를 id 내림차순(최신순) 커서로. 호출 쪽이 size + 1을 요청해 hasNext를 판단한다.
	 * useBox가 true면 바운딩 박스 안의 퀘스트만 읽는다(정확한 거리는 호출 쪽이 haversine으로 거른다).
	 */
	@Query(
		"""
		select q from UserQuest q
		where q.id < :cursor and q.deletedAt is null and q.hidden = false and q.succeededAt is null and q.recruitUntil >= :today
		  and (:useBox = false or (q.lat between :minLat and :maxLat and q.lng between :minLng and :maxLng))
		order by q.id desc
		""",
	)
	fun findPublicPage(
		@Param("cursor") cursor: Long,
		@Param("today") today: LocalDate,
		@Param("useBox") useBox: Boolean,
		@Param("minLat") minLat: Double,
		@Param("maxLat") maxLat: Double,
		@Param("minLng") minLng: Double,
		@Param("maxLng") maxLng: Double,
		pageable: Pageable,
	): List<UserQuest>

	/**
	 * 내가 만들었거나 참여한 퀘스트(끝난 것, 숨긴 것 포함, 삭제한 것 제외)를 id 내림차순 커서로.
	 * activeOnly가 true면 아직 할 일이 남은 것만: 수행일이 오늘이거나 그 뒤이고, 모집 실패가 아닌 것(모집 마감일이 지났으면 참여자가 minMembers명 이상).
	 * 수행일 당일에 성공한 퀘스트도 넣는다(남은 참여자가 그날 인증할 수 있다). 홈의 "진행 중인 퀘스트"가 쓴다.
	 */
	@Query(
		"""
		select q from UserQuest q, UserQuestMember m
		where m.userQuestId = q.id and m.userId = :userId and q.deletedAt is null and q.id < :cursor
		  and ((:includeCreated = true and m.creator = true) or (:includeJoined = true and m.creator = false))
		  and (:activeOnly = false or (q.questDate >= :today and (q.recruitUntil >= :today
		    or (select count(m2) from UserQuestMember m2 where m2.userQuestId = q.id) >= :minMembers)))
		order by q.id desc
		""",
	)
	fun findMine(
		@Param("userId") userId: Long,
		@Param("cursor") cursor: Long,
		@Param("includeCreated") includeCreated: Boolean,
		@Param("includeJoined") includeJoined: Boolean,
		@Param("activeOnly") activeOnly: Boolean,
		@Param("today") today: LocalDate,
		@Param("minMembers") minMembers: Long,
		pageable: Pageable,
	): List<UserQuest>

	/** 탈퇴 정리용: 이 사용자가 만든 진행 중 퀘스트(삭제, 성공하지 않았고 수행일이 지나지 않은 것, 모집 실패 포함)의 id를 오름차순으로. */
	@Query(
		"select q.id from UserQuest q where q.creatorId = :userId and q.deletedAt is null and q.succeededAt is null " +
			"and q.questDate >= :today order by q.id",
	)
	fun findOpenIdsCreatedBy(@Param("userId") userId: Long, @Param("today") today: LocalDate): List<Long>
}
