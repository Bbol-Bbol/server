package com.bbolbbol.server.domain.completion.repository

import com.bbolbbol.server.domain.completion.entity.Completion
import com.bbolbbol.server.domain.user.entity.AgeGroup
import com.bbolbbol.server.domain.user.entity.Gender
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.time.LocalDateTime

/** 장소별 내 인증 요약(집계 한 번으로 방문 여부, 오늘 인증 여부, 마지막 인증 시각을 얻는다). */
interface MyPlaceVisit {
	val placeId: Long
	val lastCompletedAt: LocalDateTime
	val lastCompletionDate: LocalDate
}

interface PlaceCompletionCount {
	val placeId: Long
	val total: Long
}

/** 장소 랭킹용: 기간 내 인증 횟수와 서로 다른 사용자 수. */
interface PlaceRankingRow {
	val placeId: Long
	val total: Long
	val users: Long
}

/** 그룹별 인기 장소용: 기간 내 장소별로 인증한 서로 다른 사용자 수. */
interface PlaceGroupUsersRow {
	val placeId: Long
	val users: Long
}

/** 장소 방문자 구성용: 연령대·성별 조합별 서로 다른 방문자 수. 연령대·성별을 안 정했으면 null이다. */
interface VisitorGroupRow {
	val ageGroup: AgeGroup?
	val gender: Gender?
	val users: Long
}

/** 장소 방문자 관심사용: 관심 카테고리별 그 카테고리를 고른 방문자 수. */
interface VisitorInterestRow {
	val categoryCode: String
	val users: Long
}

/** 연속 참여 계산용: 사용자가 참여한 날짜(중복 없음). */
interface ParticipationDay {
	val userId: Long
	val day: LocalDate
}

/** 탈퇴 정리용: 사진이 붙은 완료 기록의 id와 저장 key. */
interface PhotoRef {
	val id: Long
	val photoKey: String
}

interface CompletionRepository : JpaRepository<Completion, Long> {

	fun existsByUserIdAndPlaceIdAndCompletionDate(userId: Long, placeId: Long, completionDate: LocalDate): Boolean

	fun existsByUserIdAndPlaceId(userId: Long, placeId: Long): Boolean

	/** 한 사람이 한 장소에 남긴 방문 기록(최신순). 같은 장소는 하루 한 번이라 방문 수만큼이다. */
	fun findByUserIdAndPlaceIdOrderByCompletedAtDescIdDesc(userId: Long, placeId: Long): List<Completion>

	/** (user, place, 날짜)는 DB 유니크라 많아야 한 건이다. */
	fun findByUserIdAndPlaceIdAndCompletionDate(userId: Long, placeId: Long, completionDate: LocalDate): Completion?

	fun countByUserId(userId: Long): Long

	@Query(
		"""
		select c.placeId as placeId, max(c.completedAt) as lastCompletedAt, max(c.completionDate) as lastCompletionDate
		from Completion c
		where c.userId = :userId and c.placeId in :placeIds
		group by c.placeId
		""",
	)
	fun summarizeMyVisits(@Param("userId") userId: Long, @Param("placeIds") placeIds: Collection<Long>): List<MyPlaceVisit>

	@Query("select c.placeId as placeId, count(c) as total from Completion c where c.placeId in :placeIds group by c.placeId")
	fun countByPlaces(@Param("placeIds") placeIds: Collection<Long>): List<PlaceCompletionCount>

	/** 활동 일지: id 내림차순 커서. allPlaces=false면 placeIds로 카테고리 필터. 호출 쪽이 size + 1을 요청한다. */
	@Query(
		"""
		select c from Completion c
		where c.userId = :userId and c.id < :cursor
		  and c.completedAt >= :from and c.completedAt < :to
		  and (:allPlaces = true or c.placeId in :placeIds)
		order by c.id desc
		""",
	)
	fun findPage(
		@Param("userId") userId: Long,
		@Param("cursor") cursor: Long,
		@Param("from") from: LocalDateTime,
		@Param("to") to: LocalDateTime,
		@Param("allPlaces") allPlaces: Boolean,
		@Param("placeIds") placeIds: Collection<Long>,
		pageable: Pageable,
	): List<Completion>

	/**
	 * 사진을 한 번만 붙이는 조건부 갱신(photo_key IS NULL). 반환값 0이면 이미 누가 붙인 것이다(동시 업로드 방어).
	 * 사진과 함께 온 임무 코드와 판정 결과도 같은 갱신에서 적는다. 임무 없이 올리면 둘 다 null을 넘긴다.
	 */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(
		"update Completion c set c.photoKey = :key, c.photoUploadedAt = :at, " +
			"c.missionCode = :missionCode, c.missionPassed = :missionPassed " +
			"where c.id = :id and c.photoKey is null",
	)
	fun attachPhoto(
		@Param("id") id: Long,
		@Param("key") key: String,
		@Param("at") at: LocalDateTime,
		@Param("missionCode") missionCode: String?,
		@Param("missionPassed") missionPassed: Boolean?,
	): Int

	@Query(
		"""
		select c.placeId as placeId, count(c) as total, count(distinct c.userId) as users
		from Completion c
		where c.completedAt >= :from and c.completedAt < :to
		  and (:allPlaces = true or c.placeId in :placeIds)
		group by c.placeId
		""",
	)
	fun rankPlaces(
		@Param("from") from: LocalDateTime,
		@Param("to") to: LocalDateTime,
		@Param("allPlaces") allPlaces: Boolean,
		@Param("placeIds") placeIds: Collection<Long>,
	): List<PlaceRankingRow>

	/**
	 * since 이후 인증 기록을 장소별로 묶어 서로 다른 사용자 수를 센다. 활성 사용자 중 연령대·성별이 맞는 사람만 센다
	 * (anyAge/anyGender가 true면 그 조건은 보지 않는다). 사용자 정보는 user 도메인이라 User 엔티티를 서브쿼리로만 읽는다.
	 */
	@Query(
		"""
		select c.placeId as placeId, count(distinct c.userId) as users
		from Completion c
		where c.completedAt >= :since
		  and c.userId in (
		    select u.id from User u
		    where u.status = com.bbolbbol.server.domain.user.entity.UserStatus.ACTIVE
		      and (:anyAge = true or u.ageGroup = :ageGroup)
		      and (:anyGender = true or u.gender = :gender)
		  )
		group by c.placeId
		having count(distinct c.userId) >= :minUsers
		""",
	)
	fun countUsersByPlaceInGroup(
		@Param("since") since: LocalDateTime,
		@Param("anyAge") anyAge: Boolean,
		@Param("ageGroup") ageGroup: AgeGroup,
		@Param("anyGender") anyGender: Boolean,
		@Param("gender") gender: Gender,
		@Param("minUsers") minUsers: Long,
	): List<PlaceGroupUsersRow>

	/**
	 * 이 장소를 한 번이라도 인증한 활성 사용자를 연령대·성별 조합별로 센다(기간 제한 없음).
	 * 사용자 정보는 user 도메인이라 User 엔티티를 읽기만 하고, 인증 기록은 서브쿼리로 거른다.
	 */
	@Query(
		"""
		select u.ageGroup as ageGroup, u.gender as gender, count(u) as users
		from User u
		where u.status = com.bbolbbol.server.domain.user.entity.UserStatus.ACTIVE
		  and u.id in (select c.userId from Completion c where c.placeId = :placeId)
		group by u.ageGroup, u.gender
		""",
	)
	fun countVisitorGroups(@Param("placeId") placeId: Long): List<VisitorGroupRow>

	/** 이 장소를 인증한 활성 사용자의 관심 카테고리별 인원(한 사람이 여러 카테고리를 골랐으면 각각 센다). */
	@Query(
		"""
		select i.categoryCode as categoryCode, count(i) as users
		from UserInterest i
		where i.userId in (
		    select u.id from User u
		    where u.status = com.bbolbbol.server.domain.user.entity.UserStatus.ACTIVE
		      and u.id in (select c.userId from Completion c where c.placeId = :placeId)
		  )
		group by i.categoryCode
		""",
	)
	fun countVisitorInterests(@Param("placeId") placeId: Long): List<VisitorInterestRow>

	// ---- 인증 카드: 모두 (completedAt, id) 순서로 기준 인증까지(포함)만 센다. 같은 시각이면 id가 작은 쪽이 앞이다.

	@Query(
		"""
		select count(c) from Completion c
		where c.userId = :userId and (:allPlaces = true or c.placeId in :placeIds)
		  and (c.completedAt < :at or (c.completedAt = :at and c.id <= :id))
		""",
	)
	fun countMineUpTo(
		@Param("userId") userId: Long,
		@Param("allPlaces") allPlaces: Boolean,
		@Param("placeIds") placeIds: Collection<Long>,
		@Param("at") at: LocalDateTime,
		@Param("id") id: Long,
	): Long

	@Query(
		"""
		select count(distinct c.placeId) from Completion c
		where c.userId = :userId and (c.completedAt < :at or (c.completedAt = :at and c.id <= :id))
		""",
	)
	fun countMyPlacesUpTo(@Param("userId") userId: Long, @Param("at") at: LocalDateTime, @Param("id") id: Long): Long

	@Query(
		"""
		select count(distinct c.userId) from Completion c
		where c.placeId = :placeId and (c.completedAt < :at or (c.completedAt = :at and c.id <= :id))
		""",
	)
	fun countPlaceVisitorsUpTo(@Param("placeId") placeId: Long, @Param("at") at: LocalDateTime, @Param("id") id: Long): Long

	fun findFirstByUserIdAndPlaceIdOrderByCompletedAtAscIdAsc(userId: Long, placeId: Long): Completion?

	@Query("select distinct c.completionDate from Completion c where c.userId = :userId and c.completionDate <= :date")
	fun findMyDaysUpTo(@Param("userId") userId: Long, @Param("date") date: LocalDate): List<LocalDate>

	@Query("select distinct c.userId as userId, c.completionDate as day from Completion c order by c.userId, c.completionDate")
	fun participationDays(): List<ParticipationDay>

	@Query("select c.id as id, c.photoKey as photoKey from Completion c where c.userId = :userId and c.photoKey is not null")
	fun findPhotoRefs(@Param("userId") userId: Long): List<PhotoRef>

	/** 파일 삭제에 성공한(또는 이미 없는) 기록의 사진 정보만 비운다. 반환값은 바뀐 행 수. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update Completion c set c.photoKey = null, c.photoUploadedAt = null where c.userId = :userId and c.id in :ids")
	fun clearPhotos(@Param("userId") userId: Long, @Param("ids") ids: Collection<Long>): Int

	/** 제출 좌표와 정확도를 지운다. 이미 지워진 기록은 건드리지 않아서 여러 번 불러도 같다. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(
		"update Completion c set c.lat = null, c.lng = null, c.accuracyM = null where c.userId = :userId " +
			"and (c.lat is not null or c.lng is not null or c.accuracyM is not null)",
	)
	fun anonymizeCoordinates(@Param("userId") userId: Long): Int

	/** ids 중 아직 지울 개인정보(사진 key, 좌표)가 남은 사용자. 재시도 점검용. */
	@Query(
		"select distinct c.userId from Completion c where c.userId in :ids " +
			"and (c.photoKey is not null or c.lat is not null or c.lng is not null or c.accuracyM is not null)",
	)
	fun userIdsWithPersonalData(@Param("ids") ids: Collection<Long>): List<Long>
}
