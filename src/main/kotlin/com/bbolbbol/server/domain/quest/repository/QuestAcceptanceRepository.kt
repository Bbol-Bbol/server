package com.bbolbbol.server.domain.quest.repository

import com.bbolbbol.server.domain.quest.entity.QuestAcceptance
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate

interface QuestAcceptanceRepository : JpaRepository<QuestAcceptance, Long> {

	fun existsByUserIdAndPlaceIdAndAcceptDate(userId: Long, placeId: Long, acceptDate: LocalDate): Boolean

	/** 그날 수락한 기록을 수락한 순서(같으면 id순)로. 인증 여부는 따지지 않는다. */
	fun findByUserIdAndAcceptDateOrderByAcceptedAtAscIdAsc(userId: Long, acceptDate: LocalDate): List<QuestAcceptance>

	/** 그날 수락한 기록 가운데 placeIds에 있는 장소의 id만(순서는 정해져 있지 않다). 인증 여부는 따지지 않는다. placeIds는 비어 있으면 안 된다(호출하는 쪽이 거른다). */
	@Query("select q.placeId from QuestAcceptance q where q.userId = :userId and q.acceptDate = :acceptDate and q.placeId in :placeIds")
	fun findAcceptedPlaceIds(
		@Param("userId") userId: Long,
		@Param("acceptDate") acceptDate: LocalDate,
		@Param("placeIds") placeIds: Collection<Long>,
	): List<Long>

	/** 포기: 그날 그 장소의 수락 기록을 지운다. 반환값 0이면 지울 기록이 없었던 것이다. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from QuestAcceptance q where q.userId = :userId and q.placeId = :placeId and q.acceptDate = :acceptDate")
	fun deleteAcceptance(
		@Param("userId") userId: Long,
		@Param("placeId") placeId: Long,
		@Param("acceptDate") acceptDate: LocalDate,
	): Int

	/** 탈퇴 정리용: 그 사용자의 수락 기록을 날짜와 상관없이 모두 지운다. 반환값은 지운 행 수. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from QuestAcceptance q where q.userId = :userId")
	fun deleteAllByUser(@Param("userId") userId: Long): Int

	/** 탈퇴 재정리용: 여러 사용자의 수락 기록을 날짜와 상관없이 모두 지운다. 반환값은 지운 행 수. userIds는 비어 있으면 안 된다(호출하는 쪽이 나눠서 넘긴다). */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from QuestAcceptance q where q.userId in :userIds")
	fun deleteAllByUserIds(@Param("userIds") userIds: Collection<Long>): Int
}
