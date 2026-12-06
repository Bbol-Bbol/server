package com.bbolbbol.server.domain.review.repository

import com.bbolbbol.server.domain.review.entity.PlaceReview
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional

interface PlaceReviewRepository : JpaRepository<PlaceReview, Long> {

	/** (user, place)는 DB 유니크라 많아야 한 건이다. */
	fun findByUserIdAndPlaceId(userId: Long, placeId: Long): PlaceReview?

	/** 장소별 목록: id 내림차순(최신순) 커서. 호출 쪽이 size + 1을 요청해 다음 쪽이 있는지 안다. */
	@Query("select r from PlaceReview r where r.placeId = :placeId and r.id < :cursor order by r.id desc")
	fun findPage(@Param("placeId") placeId: Long, @Param("cursor") cursor: Long, pageable: Pageable): List<PlaceReview>

	fun countByPlaceId(placeId: Long): Long

	/** 탈퇴 정리용: 그 사람 한줄평에 붙은 사진 key(파일을 지우려고). */
	@Query("select r.photoKey from PlaceReview r where r.userId = :userId and r.photoKey is not null")
	fun findPhotoKeysByUserId(@Param("userId") userId: Long): List<String>

	/** 탈퇴 정리: 그 사람의 한줄평을 모두 지운다. 반환값은 지운 행 수. */
	@Transactional
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("delete from PlaceReview r where r.userId = :userId")
	fun deleteAllByUserId(@Param("userId") userId: Long): Int
}
