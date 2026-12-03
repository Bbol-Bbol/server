package com.bbolbbol.server.domain.userquest.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 사용자가 만든 퀘스트. creator, place는 다른 도메인이라 연관관계 대신 id만 가진다(FK는 DB가 건다).
 * 장소는 만들 때 카카오 검색 결과(또는 places의 장소)를 스냅숏으로 함께 저장한다. placeId는 places에 같은 kakao_place_id가 있을 때만 값이 있다.
 * 삭제는 deletedAt만 채우고 행은 남긴다(포인트 내역이 이 퀘스트를 가리킨다). 시각은 모두 Clock(한국 시간)으로 서비스가 채운다
 * (BaseTimeEntity의 감사 기능은 시스템 시계를 쓰므로 쓰지 않는다. 하루 만들기 한도가 createdAt으로 센다).
 *
 * 상태를 바꾸는 모든 작업(참여, 취소, 내보내기, 인증, 수정, 삭제, 신고)은 이 행을 먼저 잠그고([com.bbolbbol.server.domain.userquest.service.UserQuestLocks.lockQuest],
 * 쓰기 트랜잭션에서만) 읽은 뒤 바꾼다.
 */
@Entity
@Table(name = "user_quests")
class UserQuest(
	@Column(name = "creator_id", nullable = false, updatable = false)
	val creatorId: Long,

	@Column(name = "place_id", updatable = false)
	val placeId: Long?,

	@Column(name = "kakao_place_id", nullable = false, length = 30, updatable = false)
	val kakaoPlaceId: String,

	@Column(name = "place_name", nullable = false, length = 100, updatable = false)
	val placeName: String,

	@Column(name = "place_address", nullable = false, updatable = false)
	val placeAddress: String,

	@Column(nullable = false, updatable = false)
	val lat: Double,

	@Column(nullable = false, updatable = false)
	val lng: Double,

	/** 도착을 인정하는 반경(m). places의 장소면 그 장소의 값, 새 장소면 100(공원, 유적지는 300). */
	@Column(name = "radius_m", nullable = false, updatable = false)
	val radiusM: Int,

	/** place_categories.code. 맞는 카테고리가 없는 장소(편의점 등)는 null이다. */
	@Column(name = "category_code", length = 30, updatable = false)
	val categoryCode: String?,

	@Column(nullable = false, length = 30)
	var title: String,

	@Column(nullable = false, length = 300)
	var description: String,

	/** 수행일(한국 시간). 이날 하루만 인증한다. 만든 뒤 바꾸지 않는다(참여자와의 약속). */
	@Column(name = "quest_date", nullable = false, updatable = false)
	val questDate: LocalDate,

	/** 모집 마감일(한국 시간, 이날까지 포함). 수행일과 같거나 앞이다. 참여, 참여 취소, 내보내기는 이날까지만 한다. */
	@Column(name = "recruit_until", nullable = false)
	var recruitUntil: LocalDate,

	/** 만든 사람을 포함한 정원(2~10). */
	@Column(nullable = false)
	var capacity: Int,

	/** 만든 사람의 연령대, 성별, 관심 카테고리를 다른 사용자에게 보여 줄지. */
	@Column(name = "show_creator_profile", nullable = false)
	var showCreatorProfile: Boolean,

	/** 6자리 초대 코드(헷갈리는 글자 0, O, 1, I 제외, 대문자). */
	@Column(name = "share_code", nullable = false, length = 6, updatable = false)
	val shareCode: String,

	@Column(name = "created_at", nullable = false, updatable = false)
	val createdAt: LocalDateTime,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null

	/** 수행일에 인증한 참여자가 2명이 된 시각(성공). null이면 아직 성공하지 않았다. */
	@Column(name = "succeeded_at")
	var succeededAt: LocalDateTime? = null

	/** 신고가 쌓여 숨긴 퀘스트. 숨긴 퀘스트는 참여자에게만 보인다. */
	@Column(nullable = false)
	var hidden: Boolean = false

	@Column(name = "report_count", nullable = false)
	var reportCount: Int = 0

	/** 삭제한 시각. 값이 있으면 누구에게도 보이지 않는다. */
	@Column(name = "deleted_at")
	var deletedAt: LocalDateTime? = null

	@Column(name = "updated_at", nullable = false)
	var updatedAt: LocalDateTime = createdAt
}
