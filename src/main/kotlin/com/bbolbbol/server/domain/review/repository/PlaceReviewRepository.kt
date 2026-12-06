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

	/** (user, place)는 DB 유니크라 많아야 한 건이다. 키워드도 같이 읽는다. */
	@EntityGraph(attributePaths = ["tags"])
	fun findByUserIdAndPlaceId(userId: Long, placeId: Long): PlaceReview?

	/**
	 * 사진을 바꾸거나 뗄 때 한줄평 행을 잠그고 읽는다(쓰기 트랜잭션 안에서만). 같은 사람이 동시에 사진을 올려도 한 번에 하나씩 바꾸고,
	 * 기다린 쪽은 앞 요청이 붙인 key를 옛 key로 읽어 그 파일을 지운다(파일이 하나만 남는다).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from PlaceReview r where r.userId = :userId and r.placeId = :placeId")
	fun findForUpdate(@Param("userId") userId: Long, @Param("placeId") placeId: Long): PlaceReview?

	/** 신고할 한줄평을 잠그고 읽는다(쓰기 트랜잭션 안에서만). 동시에 신고가 몰려도 신고 수와 숨김이 맞는다. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from PlaceReview r where r.id = :id")
	fun findByIdForUpdate(@Param("id") id: Long): PlaceReview?

	/** 장소별 목록: 숨기지 않은 것만, id 내림차순(최신순) 커서. 호출 쪽이 size + 1을 요청해 다음 쪽이 있는지 안다. */
	@Query("select r from PlaceReview r where r.placeId = :placeId and r.hidden = false and r.id < :cursor order by r.id desc")
	fun findPage(@Param("placeId") placeId: Long, @Param("cursor") cursor: Long, pageable: Pageable): List<PlaceReview>

	/** 장소의 한줄평 수(숨긴 것은 빼고). */
	@Query("select count(r) from PlaceReview r where r.placeId = :placeId and r.hidden = false")
	fun countVisibleByPlaceId(@Param("placeId") placeId: Long): Long

	/** 장소별 키워드 개수(받은 키워드만, 숨긴 한줄평은 빼고). 정렬은 하지 않는다: 코드가 문자열로 저장돼 DB 정렬은 키워드 순서와 다르므로 서비스가 정렬한다. */
	@Query(
		"select new com.bbolbbol.server.domain.review.repository.ReviewTagCount(t, count(r)) " +
			"from PlaceReview r join r.tags t where r.placeId = :placeId and r.hidden = false group by t",
	)
	fun countTagsByPlaceId(@Param("placeId") placeId: Long): List<ReviewTagCount>

	/** 탈퇴 정리용: 그 사람 한줄평에 붙은 사진 key(파일을 지우려고). */
	@Query("select r.photoKey from PlaceReview r where r.userId = :userId and r.photoKey is not null")
	fun findPhotoKeysByUserId(@Param("userId") userId: Long): List<String>

	/** 탈퇴 정리: 그 사람의 한줄평을 모두 지운다(키워드 행은 DB의 ON DELETE CASCADE로 같이 지워진다). 반환값은 지운 한줄평 수. */
	@Transactional
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from PlaceReview r where r.userId = :userId")
	fun deleteAllByUserId(@Param("userId") userId: Long): Int
}

/** 장소별 키워드 개수 한 줄. */
data class ReviewTagCount(val tag: ReviewTag, val count: Long)
