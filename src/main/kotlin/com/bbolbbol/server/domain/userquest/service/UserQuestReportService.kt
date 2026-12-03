package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.userquest.entity.UserQuestReport
import com.bbolbbol.server.domain.userquest.entity.UserQuestReportReason
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.domain.userquest.repository.UserQuestReportRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 퀘스트 신고. 만든 사람이 아닌 사용자가 퀘스트마다 한 번씩 신고할 수 있고, [UserQuestPolicy.REPORT_HIDE_COUNT]명이 신고하면 퀘스트를 숨긴다
 * (숨긴 퀘스트는 참여자에게만 보인다). 쓰기 트랜잭션에서 퀘스트 행을 먼저 잠그고 검사하므로 동시에 신고가 몰려도 신고 수와 숨김이 맞는다.
 * 검사 순서: 퀘스트 USERQUEST404(읽기 규칙: 없음, 삭제, 참여자가 아닌 사람에게 숨김, 참여자가 아닌 사람에게 성공했거나 기간이 끝남) -> 만든 사람 USERQUEST4005
 * -> 이미 신고 USERQUEST4095. 볼 수 있는 퀘스트만 신고할 수 있다(참여자는 성공했거나 끝난 퀘스트도 신고할 수 있다).
 * 신고 수는 신고 기록을 세어서 정한다(저장한 값이 어긋나도 스스로 바로잡힌다).
 */
@Service
@Transactional(readOnly = true)
class UserQuestReportService(
	private val loader: UserQuestLoader,
	private val reports: UserQuestReportRepository,
	private val clock: Clock,
) {

	@Transactional
	fun report(userId: Long, id: Long, reason: UserQuestReportReason) {
		val quest = loader.readableForUpdate(id, userId, LocalDate.now(clock))
		if (quest.creatorId == userId) throw BusinessException(UserQuestErrorCode.CREATOR_NOT_ALLOWED)
		if (reports.existsByUserQuestIdAndReporterId(id, userId)) throw BusinessException(UserQuestErrorCode.ALREADY_REPORTED)
		val now: LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)
		reports.saveAndFlush(UserQuestReport(id, userId, reason, now))
		val total = reports.countByUserQuestId(id).toInt()
		quest.reportCount = total
		if (total >= UserQuestPolicy.REPORT_HIDE_COUNT) quest.hidden = true
		quest.updatedAt = now
	}
}
