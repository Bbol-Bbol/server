package com.bbolbbol.server.domain.review.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

/**
 * 장소 한줄평. user, place는 다른 도메인이라 연관관계 대신 id만 가진다(FK는 DB가 건다).
 * (user_id, place_id)는 DB 유니크라 한 사람이 한 장소에 하나만 쓴다. 내용 규칙(길이, 금칙어)과 작성 자격은 서비스가 확인한다.
 * 사진은 선택이고 한 장이다(photoKey). 인증 사진과는 따로 저장하며, 파일을 올리고 지우는 일은 서비스가 한다.
 */
@Entity
@Table(name = "place_reviews")
class PlaceReview(
	@Column(name = "user_id", nullable = false, updatable = false)
	val userId: Long,

	@Column(name = "place_id", nullable = false, updatable = false)
	val placeId: Long,

	@Column(name = "content", nullable = false, length = 100)
	var content: String,

	@Column(name = "photo_key")
	var photoKey: String? = null,

	@Column(name = "created_at", nullable = false, updatable = false)
	val createdAt: LocalDateTime,

	@Column(name = "updated_at", nullable = false)
	var updatedAt: LocalDateTime,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null

	fun edit(newContent: String, at: LocalDateTime) {
		content = newContent
		updatedAt = at
	}

	fun attachPhoto(key: String, at: LocalDateTime) {
		photoKey = key
		updatedAt = at
	}

	fun detachPhoto(at: LocalDateTime) {
		photoKey = null
		updatedAt = at
	}
}
