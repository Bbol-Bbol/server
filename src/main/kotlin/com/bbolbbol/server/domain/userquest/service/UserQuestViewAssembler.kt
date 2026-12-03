package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.user.service.PublicProfile
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.domain.userquest.dto.CreatorBrief
import com.bbolbbol.server.domain.userquest.dto.CreatorDetail
import com.bbolbbol.server.domain.userquest.dto.UserQuestDetail
import com.bbolbbol.server.domain.userquest.dto.UserQuestMemberItem
import com.bbolbbol.server.domain.userquest.dto.UserQuestSummary
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import org.springframework.stereotype.Component
import java.time.LocalDate

/**
 * 퀘스트 엔티티를 응답 DTO로 바꾼다. 참여자 수, 내 참여 상태, 만든 사람의 공개 프로필은 목록 전체를 한 번에 읽는다(N+1 없음).
 *
 * 만든 사람 정보: 닉네임은 늘 보이고(탈퇴했으면 "탈퇴한 사용자"), 연령대, 성별, 관심 카테고리는 퀘스트의 "내 정보 함께 보여주기"(showCreatorProfile)가
 * 켜져 있고 본인이 비공개(UNDISCLOSED)를 고르지 않았을 때만 보인다. 퀘스트에 복사해 두지 않고 볼 때마다 지금 값을 읽는다
 * (나중에 비공개로 바꾸면 바로 사라진다). 참여자의 온보딩 정보는 보여 주지 않는다.
 * 참여자 목록(닉네임, 인증 여부)은 그 퀘스트에 참여한 사람에게만 준다. 참여하지 않은 사람에게는 빈 배열이고 인원은 memberCount로만 알려 준다
 * (진행 중인 퀘스트를 반복해 읽는 것만으로 "누가 지금 그 장소에 와 있는지"를 알아내지 못하게 한다).
 */
@Component
class UserQuestViewAssembler(
	private val members: UserQuestMemberRepository,
	private val userQueryService: UserQueryService,
) {

	/** 목록의 줄들. origin(lat, lng)이 있으면 distance(m)를 채운다. */
	fun summaries(quests: List<UserQuest>, viewerId: Long, today: LocalDate, origin: Pair<Double, Double>? = null): List<UserQuestSummary> {
		if (quests.isEmpty()) return emptyList()
		val ids = quests.map { it.id!! }
		val counts = members.countByQuests(ids).associateBy { it.userQuestId }
		val mine = members.findByUserQuestIdInAndUserId(ids, viewerId).associateBy { it.userQuestId }
		val profiles = userQueryService.publicProfiles(quests.map { it.creatorId }, withInterests = false)
		return quests.map { q ->
			val me = mine[q.id!!]
			val memberCount = counts[q.id!!]?.total?.toInt() ?: 0
			UserQuestSummary(
				userQuestId = q.id!!,
				title = q.title,
				placeName = q.placeName,
				address = q.placeAddress,
				category = q.categoryCode,
				lat = q.lat,
				lng = q.lng,
				questDate = q.questDate,
				recruitUntil = q.recruitUntil,
				status = UserQuestPolicy.statusOf(q, today, memberCount).name,
				recruiting = UserQuestPolicy.isRecruiting(q, today),
				memberCount = memberCount,
				verifiedCount = counts[q.id!!]?.verified?.toInt() ?: 0,
				capacity = q.capacity,
				distance = origin?.let { Math.round(GeoDistance.haversineMeters(it.first, it.second, q.lat, q.lng)) },
				creator = brief(q, profiles.getValue(q.creatorId)),
				isMember = me != null,
				verified = me?.verified == true,
				rewardPoint = me?.rewardPoint ?: 0,
			)
		}
	}

	/** 퀘스트 상세. 참여자 목록은 참여한 순서(만든 사람이 첫 줄)이고 참여한 사람(만든 사람 포함)에게만 채워진다. */
	fun detail(quest: UserQuest, viewerId: Long, today: LocalDate): UserQuestDetail {
		val rows = members.findByUserQuestIdOrderByIdAsc(quest.id!!)
		val creatorProfile = userQueryService.publicProfiles(listOf(quest.creatorId), withInterests = true).getValue(quest.creatorId)
		val me = rows.firstOrNull { it.userId == viewerId }
		val shownRows = if (me != null) rows else emptyList()
		val names = userQueryService.displayNicknames(shownRows.map { it.userId })
		val viewerIsCreator = quest.creatorId == viewerId
		return UserQuestDetail(
			userQuestId = quest.id!!,
			title = quest.title,
			description = quest.description,
			placeName = quest.placeName,
			address = quest.placeAddress,
			lat = quest.lat,
			lng = quest.lng,
			radius = quest.radiusM,
			category = quest.categoryCode,
			placeId = quest.placeId,
			questDate = quest.questDate,
			recruitUntil = quest.recruitUntil,
			capacity = quest.capacity,
			memberCount = rows.size,
			verifiedCount = rows.count { it.verified },
			status = UserQuestPolicy.statusOf(quest, today, rows.size).name,
			recruiting = UserQuestPolicy.isRecruiting(quest, today),
			succeededAt = quest.succeededAt,
			shareCode = quest.shareCode,
			showCreatorProfile = quest.showCreatorProfile,
			creator = detailOf(quest, creatorProfile),
			members = shownRows.map {
				UserQuestMemberItem(
					userId = it.userId.takeIf { id -> viewerIsCreator || id == viewerId },
					nickname = names.getValue(it.userId),
					isCreator = it.creator,
					isMe = it.userId == viewerId,
					verified = it.verified,
				)
			},
			isCreator = viewerIsCreator,
			isMember = me != null,
			verified = me?.verified == true,
			myRewardPoint = me?.rewardPoint ?: 0,
			createdAt = quest.createdAt,
		)
	}

	private fun brief(quest: UserQuest, profile: PublicProfile): CreatorBrief {
		val shown = profile.takeIf { quest.showCreatorProfile }
		return CreatorBrief(
			nickname = profile.nickname,
			ageGroup = shown?.ageGroup,
			gender = shown?.gender,
		)
	}

	private fun detailOf(quest: UserQuest, profile: PublicProfile): CreatorDetail {
		val shown = profile.takeIf { quest.showCreatorProfile }
		return CreatorDetail(
			nickname = profile.nickname,
			ageGroup = shown?.ageGroup,
			gender = shown?.gender,
			interests = shown?.interests.orEmpty(),
		)
	}
}
