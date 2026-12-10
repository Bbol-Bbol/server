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
 * 장소 한줄평. user, place, 방문 기록(completion)은 다른 도메인이라 연관관계 대신 id만 가진다(FK는 DB가 건다).
 * 방문(도착 인증 기록) 하나에 하나만 쓴다(completion_id DB 유니크). 같은 장소를 여러 번 방문하면 그만큼 쓸 수 있다.
 * userId, placeId는 방문 기록의 값을 그대로 넣는다. 내용 규칙(길이, 금칙어)과 내 방문인지는 서비스가 확인한다.
 * 사진은 선택이고 한 장이다(photoKey). 인증 사진과는 따로 저장하며, 파일을 올리고 지우는 일은 서비스가 한다.
 * 키워드(tags)는 place_review_tags에 저장한다. 키워드를 고르면 content는 비워도 된다(null).
 * "키워드나 글 중 하나는 있어야 한다", "키워드는 최대 [ReviewTag.MAX_PER_REVIEW]개"는 서비스가 확인한다.
 * 신고가 [REPORT_HIDE_COUNT]명이 되면 숨긴다(hidden). 숨겨도 updatedAt(화면의 수정 시각)은 바꾸지 않는다.
 * shareProfile은 쓴 사람이 이 한줄평에 자기 정보(연령대, 성별, 관심 카테고리)를 함께 보이기로 했는지다(한줄평마다 고르고 기본은 false).
 * 공개하는 값은 여기에 저장하지 않는다. 목록을 읽을 때의 회원 정보를 서비스가 붙인다.
 */
@Entity
@Table(name = "place_reviews")
class PlaceReview(
	@Column(name = "user_id", nullable = false, updatable = false)
	val userId: Long,

	@Column(name = "place_id", nullable = false, updatable = false)
	val placeId: Long,

	@Column(name = "completion_id", nullable = false, updatable = false)
	val completionId: Long,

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

	@Column(name = "share_profile", nullable = false)
	var shareProfile: Boolean = false,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null

	@Column(name = "hidden", nullable = false)
	var hidden: Boolean = false
		protected set

	@Column(name = "report_count", nullable = false)
	var reportCount: Int = 0
		protected set

	/** 신고 기록 수(total)를 넣고, [REPORT_HIDE_COUNT]명 이상이면 숨긴다. 숨긴 뒤에 다시 보이게 하지는 않는다. */
	fun applyReportCount(total: Int) {
		reportCount = total
		if (total >= REPORT_HIDE_COUNT) hidden = true
	}

	companion object {
		/** 이만큼의 사람이 신고하면 숨긴다(사용자 퀘스트와 같은 값). */
		const val REPORT_HIDE_COUNT = 3
	}

	/** 내용, 키워드, 쓴 사람 정보 공개 여부를 새 값으로 바꾼다(키워드는 통째로 갈아 끼운다). 공개 여부를 빼면 false(공개 안 함)가 된다. */
	fun edit(newContent: String?, newTags: Set<ReviewTag>, at: LocalDateTime, shareProfile: Boolean = false) {
		content = newContent
		tags.retainAll(newTags)
		tags.addAll(newTags)
		this.shareProfile = shareProfile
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
