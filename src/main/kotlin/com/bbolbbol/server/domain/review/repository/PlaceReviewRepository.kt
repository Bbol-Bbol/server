package com.bbolbbol.server.domain.review.repository

import com.bbolbbol.server.domain.review.entity.PlaceReview
import com.bbolbbol.server.domain.review.entity.ReviewTag
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional

interface PlaceReviewRepository : JpaRepository<PlaceReview, Long> {

	/** id로 찾으면서 키워드도 같이 읽는다. */
	@EntityGraph(attributePaths = ["tags"])
	fun findWithTagsById(id: Long): PlaceReview?

	/** 이 방문에 쓴 한줄평이 있는지(방문 하나에 하나, DB 유니크). */
	fun existsByCompletionId(completionId: Long): Boolean

	/** completionIds 중 한줄평이 있는 방문 id. 한줄평을 안 쓴 방문(쓸 수 있는 방문)을 고르려고 쓴다. */
	@Query("select r.completionId from PlaceReview r where r.completionId in :completionIds")
	fun findReviewedCompletionIds(@Param("completionIds") completionIds: Collection<Long>): List<Long>

	/**
	 * 한줄평 행을 잠그고 읽는다(쓰기 트랜잭션 안에서만). 신고가 동시에 몰려도 신고 수와 숨김이 맞고,
	 * 같은 사람이 동시에 사진을 올려도 한 번에 하나씩 바꾼다(기다린 쪽은 앞 요청이 붙인 key를 옛 key로 읽어 그 파일을 지운다).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from PlaceReview r where r.id = :id")
	fun findByIdForUpdate(@Param("id") id: Long): PlaceReview?

	/**
	 * 장소별 목록: id 내림차순(최신순) 커서. 숨긴 한줄평은 쓴 사람(viewerId)에게만 나온다.
	 * 호출 쪽이 size + 1을 요청해 다음 쪽이 있는지 안다.
	 */
	@Query(
		"select r from PlaceReview r where r.placeId = :placeId and (r.hidden = false or r.userId = :viewerId) and r.id < :cursor order by r.id desc",
	)
	fun findPage(
		@Param("placeId") placeId: Long,
		@Param("viewerId") viewerId: Long,
		@Param("cursor") cursor: Long,
		pageable: Pageable,
	): List<PlaceReview>

	/**
	 * "나와 취향이 비슷한 사람" 후보: 이 장소의 숨기지 않은 한줄평 중 쓴 사람 정보를 공개했고(shareProfile) 보는 사람(viewerId)이 쓰지 않은 것.
	 * id 내림차순(최신순)이고 개수는 호출 쪽이 Pageable로 정한다.
	 */
	@Query(
		"select r from PlaceReview r where r.placeId = :placeId and r.hidden = false and r.shareProfile = true and r.userId <> :viewerId order by r.id desc",
	)
	fun findSharedByOthers(
		@Param("placeId") placeId: Long,
		@Param("viewerId") viewerId: Long,
		pageable: Pageable,
	): List<PlaceReview>

	/** 장소의 한줄평 수(숨긴 것은 빼고). */
	@Query("select count(r) from PlaceReview r where r.placeId = :placeId and r.hidden = false")
	fun countVisibleByPlaceId(@Param("placeId") placeId: Long): Long

	/** 장소별 키워드 개수(받은 키워드만, 숨긴 한줄평은 빼고). 정렬은 하지 않는다: 코드가 문자열로 저장돼 DB 정렬은 키워드 순서와 다르므로 서비스가 정렬한다. */
	@Query(
		"select new com.bbolbbol.server.domain.review.repository.ReviewTagCount(t, count(r)) " +
			"from PlaceReview r join r.tags t where r.placeId = :placeId and r.hidden = false group by t",
	)
	fun countTagsByPlaceId(@Param("placeId") placeId: Long): List<ReviewTagCount>

	/** 탈퇴 정리용: 그 사람 한줄평의 id와 사진 key(사진이 없으면 null). 파일을 먼저 지우고 지운 것만 행을 지우려고 쓴다. */
	@Query("select new com.bbolbbol.server.domain.review.repository.ReviewPhotoRef(r.id, r.photoKey) from PlaceReview r where r.userId = :userId")
	fun findRefsByUserId(@Param("userId") userId: Long): List<ReviewPhotoRef>

	/** 탈퇴 재정리용: userIds 중 한줄평이 남은 사용자. */
	@Query("select distinct r.userId from PlaceReview r where r.userId in :userIds")
	fun findUserIdsWithReviews(@Param("userIds") userIds: Collection<Long>): List<Long>

	/**
	 * 탈퇴 정리: 고른 한줄평을 지운다. 키워드와 그 한줄평이 받은 신고는 DB의 ON DELETE CASCADE로 같이 지워진다. 반환값은 지운 한줄평 수.
	 * 사진 파일은 호출하는 쪽이 먼저 지운다.
	 */
	@Transactional
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from PlaceReview r where r.id in :ids")
	fun deleteAllByIdIn(@Param("ids") ids: Collection<Long>): Int
}

/** 장소별 키워드 개수 한 줄. */
data class ReviewTagCount(val tag: ReviewTag, val count: Long)

/** 탈퇴 정리용 한 줄: 한줄평 id와 사진 key(없으면 null). */
data class ReviewPhotoRef(val id: Long, val photoKey: String?)
