package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.userquest.dto.UserQuestDetail
import com.bbolbbol.server.domain.userquest.dto.UserQuestListResponse
import com.bbolbbol.server.domain.userquest.dto.UserQuestRole
import com.bbolbbol.server.domain.userquest.dto.UserQuestUpdateRequest
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.exception.UserQuestErrorCode
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 사용자 퀘스트의 조회, 수정, 삭제. user_quests는 이 도메인(userquest)의 서비스만 읽고 쓴다(만들기는 [UserQuestCreationService],
 * 참여와 인증은 [UserQuestParticipationService], 신고는 [UserQuestReportService]).
 *
 * 보이는 퀘스트(읽기): 삭제하지 않았고, 숨겼거나 성공했거나 수행일이 지났거나 모집에 실패한 퀘스트는 참여자(만든 사람 포함)에게만 보인다([UserQuestLoader]).
 * 공개 목록에는 모집 중(오늘 <= 모집 마감일)이고 성공하지 않은 퀘스트만 나온다. 아이디나 초대 코드로 읽을 때는 위의 보임 규칙을 따른다(참여자가 아니면 USERQUEST404).
 * 참여하지 않은 사람에게는 참여자 목록도 주지 않는다([UserQuestViewAssembler]). 수정과 삭제는 퀘스트 행을 먼저 잠그고(쓰기 트랜잭션) 검사하며,
 * 이 쓰기 경로는 성공했거나 끝난 퀘스트도 열어서 상태에 맞는 에러(USERQUEST4094, USERQUEST4008, USERQUEST4007)를 돌려준다.
 */
@Service
@Transactional(readOnly = true)
class UserQuestService(
	private val quests: UserQuestRepository,
	private val members: UserQuestMemberRepository,
	private val loader: UserQuestLoader,
	private val assembler: UserQuestViewAssembler,
	private val userQueryService: UserQueryService,
	private val clock: Clock,
) {

	fun detail(userId: Long, id: Long): UserQuestDetail {
		val today = today()
		return assembler.detail(loader.visible(id, userId, today), userId, today)
	}

	fun detailByCode(userId: Long, shareCode: String): UserQuestDetail {
		val today = today()
		return assembler.detail(loader.visibleByShareCode(shareCode, userId, today), userId, today)
	}

	/**
	 * 공개 목록: 최신순(id 내림차순) 커서. 좌표를 주면 반경(m) 안만 읽고 distance를 채운다.
	 * 반경 필터를 메모리에서만 하면 커서와 hasNext가 틀어지므로, SQL에서 바운딩 박스로 거른 뒤 정확한 거리(haversine)로 한 번 더 거르면서
	 * 한 쪽(size + 1)이 찰 때까지 다음 행을 이어서 읽는다(최대 [MAX_SCAN_ROUNDS]번). 끝까지 못 채우고 멈추면 hasNext는 true이고 nextCursor는 마지막으로 읽은 행이다.
	 */
	fun list(userId: Long, lat: Double?, lng: Double?, radius: Int?, cursor: Long?, size: Int?): UserQuestListResponse {
		val cond = UserQuestPolicy.validateList(lat, lng, radius, cursor, size)
		val today = today()
		val box = if (cond.lat != null && cond.lng != null) GeoDistance.boundingBox(cond.lat, cond.lng, cond.radius.toDouble()) else null

		val matched = ArrayList<UserQuest>()
		var after = cond.cursor
		var exhausted = false
		for (round in 1..MAX_SCAN_ROUNDS) {
			val rows = quests.findPublicPage(
				after, today, box != null, box?.minLat ?: 0.0, box?.maxLat ?: 0.0, box?.minLng ?: 0.0, box?.maxLng ?: 0.0,
				Pageable.ofSize(cond.size + 1),
			)
			for (q in rows) {
				if (cond.lat == null || cond.lng == null || GeoDistance.haversineMeters(cond.lat, cond.lng, q.lat, q.lng) <= cond.radius) matched += q
			}
			if (rows.size <= cond.size) {
				exhausted = true
				break
			}
			after = rows.last().id!!
			if (matched.size > cond.size) break
		}

		val full = matched.size > cond.size
		val page = if (full) matched.take(cond.size) else matched
		val hasNext = full || !exhausted
		val nextCursor = if (!hasNext) null else if (full) page.last().id else after
		val origin = if (cond.lat != null && cond.lng != null) cond.lat to cond.lng else null
		return UserQuestListResponse(assembler.summaries(page, userId, today, origin), nextCursor, hasNext)
	}

	/**
	 * 내가 만들었거나 참여한 퀘스트(끝난 것, 숨긴 것 포함, 삭제한 것 제외)를 최신순 커서로. role로 만든 것과 참여한 것을 가른다.
	 * active가 true면 아직 할 일이 남은 것만(수행일이 오늘이거나 그 뒤이고 모집 실패가 아닌 것. 수행일 당일에 성공한 것 포함) 준다.
	 */
	fun myList(userId: Long, role: UserQuestRole?, active: Boolean, cursor: Long?, size: Int?): UserQuestListResponse {
		val (after, s) = UserQuestPolicy.validateMine(cursor, size)
		val today = today()
		val rows = quests.findMine(
			userId, after, includeCreated = role != UserQuestRole.JOINED, includeJoined = role != UserQuestRole.CREATED,
			activeOnly = active, today = today, minMembers = UserQuestPolicy.MIN_SUCCESS_MEMBERS.toLong(), Pageable.ofSize(s + 1),
		)
		val hasNext = rows.size > s
		val page = rows.take(s)
		return UserQuestListResponse(assembler.summaries(page, userId, today), if (hasNext) page.last().id else null, hasNext)
	}

	/**
	 * 수정(만든 사람만): 제목, 설명, 정원, 정보 공개 여부는 모집 중, 모집 마감, 오늘 수행(성공 전)일 때, 모집 마감일은 모집 중일 때만 바꾼다. 수행일은 못 바꾼다.
	 * 검사 순서: 퀘스트 USERQUEST404 -> 만든 사람 USERQUEST403 -> 성공함 USERQUEST4094 -> 수행일 지남이나 모집 실패 USERQUEST4008
	 * -> 모집 마감일을 보냈는데 모집이 끝남 USERQUEST4007 -> 입력 COMMON400(수행일을 보냄 포함) -> 금칙어 USERQUEST4002 -> 정원이 지금 인원보다 적음 USERQUEST4004.
	 */
	@Transactional
	fun update(userId: Long, id: Long, request: UserQuestUpdateRequest): UserQuestDetail {
		val quest = loader.visibleForUpdate(id, userId)
		if (quest.creatorId != userId) throw BusinessException(UserQuestErrorCode.CREATOR_ONLY)
		val now = now()
		val today = now.toLocalDate()
		if (quest.succeededAt != null) throw BusinessException(UserQuestErrorCode.ALREADY_SUCCEEDED)
		val memberCount = members.countByUserQuestId(id).toInt()
		if (UserQuestPolicy.isPastQuestDay(quest, today) || UserQuestPolicy.isRecruitFailed(quest, today, memberCount)) {
			throw BusinessException(UserQuestErrorCode.QUEST_CLOSED)
		}
		if (request.recruitUntil != null && !UserQuestPolicy.isRecruiting(quest, today)) throw BusinessException(UserQuestErrorCode.RECRUIT_CLOSED)

		val input = UserQuestPolicy.validateUpdate(request, quest, today)
		UserQuestPolicy.checkForbiddenWords(input.title, input.description, userQueryService::containsForbiddenContentWord)
		if (input.capacity != null && input.capacity < memberCount) {
			throw BusinessException(UserQuestErrorCode.CAPACITY_BELOW_MEMBERS)
		}
		input.title?.let { quest.title = it }
		input.description?.let { quest.description = it }
		input.recruitUntil?.let { quest.recruitUntil = it }
		input.capacity?.let { quest.capacity = it }
		input.showCreatorProfile?.let { quest.showCreatorProfile = it }
		quest.updatedAt = now
		return assembler.detail(quest, userId, today)
	}

	/** 삭제(만든 사람만): deleted_at만 채우고 행은 남긴다(포인트 내역이 가리킨다). 어떤 상태의 퀘스트든 삭제할 수 있다. */
	@Transactional
	fun delete(userId: Long, id: Long) {
		val quest = loader.visibleForUpdate(id, userId)
		if (quest.creatorId != userId) throw BusinessException(UserQuestErrorCode.CREATOR_ONLY)
		val now = now()
		quest.deletedAt = now
		quest.updatedAt = now
	}

	private fun now(): LocalDateTime = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS)

	private fun today(): LocalDate = LocalDate.now(clock)

	private companion object {
		/** 반경 필터 때문에 한 쪽을 채우려고 이어서 읽는 최대 횟수. */
		const val MAX_SCAN_ROUNDS = 5
	}
}
