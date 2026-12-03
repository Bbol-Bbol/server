package com.bbolbbol.server.domain.userquest.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.LocalDateTime

/** 퀘스트 신고 사유. 앱은 이 코드를 보낸다. */
enum class UserQuestReportReason {
	/** 광고, 도배 */
	SPAM,

	/** 욕설, 혐오 표현 */
	ABUSE,

	/** 그 밖의 부적절한 내용 */
	INAPPROPRIATE,

	/** 위험하거나 갈 수 없는 장소 */
	DANGEROUS_PLACE,

	OTHER,
}

/** 퀘스트 신고. (user_quest_id, reporter_id)는 DB 유니크라 한 사람이 한 퀘스트를 한 번만 신고한다. */
@Entity
@Table(name = "user_quest_reports")
class UserQuestReport(
	@Column(name = "user_quest_id", nullable = false, updatable = false)
	val userQuestId: Long,

	@Column(name = "reporter_id", nullable = false, updatable = false)
	val reporterId: Long,

	@Enumerated(EnumType.STRING)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@Column(name = "reason", nullable = false, updatable = false)
	val reason: UserQuestReportReason,

	@Column(name = "created_at", nullable = false, updatable = false)
	val createdAt: LocalDateTime,
) {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null
}
