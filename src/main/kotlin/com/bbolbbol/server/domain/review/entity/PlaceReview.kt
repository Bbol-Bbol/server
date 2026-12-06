package com.bbolbbol.server.domain.review.entity

import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import org.hibernate.annotations.BatchSize
import java.time.LocalDateTime

/**
 * 장소 한줄평. user, place는 다른 도메인이라 연관관계 대신 id만 가진다(FK는 DB가 건다).
 * (user_id, place_id)는 DB 유니크라 한 사람이 한 장소에 하나만 쓴다. 내용 규칙(길이, 금칙어)과 작성 자격은 서비스가 확인한다.
 * 사진은 선택이고 한 장이다(photoKey). 인증 사진과는 따로 저장하며, 파일을 올리고 지우는 일은 서비스가 한다.
 * 키워드(tags)는 place_review_tags에 저장한다. 키워드를 고르면 content는 비워도 된다(null).
 * "키워드나 글 중 하나는 있어야 한다", "키워드는 최대 [ReviewTag.MAX_PER_REVIEW]개"는 서비스가 확인한다.
 */
@Entity
@Table(name = "place_reviews")
class PlaceReview(
	@Column(name = "user_id", nullable = false, updatable = false)
	val userId: Long,

	@Column(name = "place_id", nullable = false, updatable = false)
	val placeId: Long,

	@Column(name = "content", length = 100)
	var content: String?,

	@ElementCollection(fetch = FetchType.LAZY)
	@CollectionTable(name = "place_review_tags", joinColumns = [JoinColumn(name = "review_id")])
	@Enumerated(EnumType.STRING)
	@Column(name = "tag_code", nullable = false, length = 30)
	@BatchSize(size = 100)
	val tags: MutableSet<ReviewTag> = mutableSetOf(),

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

	/** 내용과 키워드를 새 값으로 바꾼다(키워드는 통째로 갈아 끼운다). */
	fun edit(newContent: String?, newTags: Set<ReviewTag>, at: LocalDateTime) {
		content = newContent
		tags.retainAll(newTags)
		tags.addAll(newTags)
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
