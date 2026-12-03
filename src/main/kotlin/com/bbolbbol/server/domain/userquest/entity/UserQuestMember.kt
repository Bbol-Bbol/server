package com.bbolbbol.server.domain.userquest.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.DynamicUpdate
import java.time.LocalDateTime

/**
 * 사용자 퀘스트의 참여자. (user_quest_id, user_id)는 DB 유니크다. 만든 사람이 첫 참여자(creator=true)이고 취소할 수 없다.
 * 참여를 취소하거나 내보내면 행을 지운다.
 *
 * 인증 좌표와 정확도는 도착 인증처럼 기록하고(이상 징후 탐지용), 탈퇴하면 NULL로 지운다(completions의 결정 D4와 같다).
 * rewardPoint는 성공했을 때 받은 점수다(하루 1번 규칙으로 못 받았으면 0). rewardedAt은 점수를 받은 시각이고 못 받았으면 null이다.
 *
 * @DynamicUpdate: 바뀐 컬럼만 UPDATE한다. 탈퇴 정리의 좌표 지우기([com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository.anonymizeCoordinates])는
 * 퀘스트 행을 잠그지 않는 일괄 UPDATE라서 성공 처리(참여 행의 rewardPoint, rewardedAt을 고치는 트랜잭션)와 겹칠 수 있다. 성공 처리가 먼저 읽은 행을
 * 모든 컬럼으로 다시 쓰면 방금 지운 좌표가 되살아나므로, 고친 컬럼만 쓰게 해서 지운 좌표를 건드리지 않는다.
 */
@Entity
@DynamicUpdate
@Table(name = "user_quest_members")
class UserQuestMember(
	@Column(name = "user_quest_id", nullable = false, updatable = false)
	val userQuestId: Long,

	@Column(name = "user_id", nullable = false, updatable = false)
	val userId: Long,

	@Column(name = "is_creator", nullable = false, updatable = false)
	val creator: Boolean,

	@Column(name = "joined_at", nullable = false, updatable = false)
	val joinedAt: LocalDateTime,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null

	@Column(name = "verified_at")
	var verifiedAt: LocalDateTime? = null

	@Column(name = "verified_lat")
	var verifiedLat: Double? = null

	@Column(name = "verified_lng")
	var verifiedLng: Double? = null

	@Column(name = "verified_accuracy_m")
	var verifiedAccuracyM: Double? = null

	@Column(name = "reward_point", nullable = false)
	var rewardPoint: Int = 0

	@Column(name = "rewarded_at")
	var rewardedAt: LocalDateTime? = null

	val verified: Boolean get() = verifiedAt != null
}
