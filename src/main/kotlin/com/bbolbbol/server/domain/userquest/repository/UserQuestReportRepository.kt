package com.bbolbbol.server.domain.userquest.repository

import com.bbolbbol.server.domain.userquest.entity.UserQuestReport
import org.springframework.data.jpa.repository.JpaRepository

interface UserQuestReportRepository : JpaRepository<UserQuestReport, Long> {

	fun existsByUserQuestIdAndReporterId(userQuestId: Long, reporterId: Long): Boolean

	/** 이 퀘스트에 쌓인 신고 수. */
	fun countByUserQuestId(userQuestId: Long): Long
}
