package com.bbolbbol.server.support

import com.bbolbbol.server.domain.place.entity.HotType
import com.bbolbbol.server.domain.place.entity.Place
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * 통계/랭킹/사진/퀘스트 테스트용 데이터 도우미. 완료 기록과 포인트 내역, 퀘스트 수락 기록을 시각을 지정해서 DB에 직접 넣는다
 * (API 흐름은 Clock 한 개만 쓰므로 과거 시각 데이터를 만들기 어렵다). [cleanUp]이 만든 것만 지운다.
 */
class DbFixture(
	private val jdbc: JdbcTemplate,
	private val userService: UserService,
	private val places: PlaceRepository,
	private val categories: PlaceCategoryRepository,
) {
	private val users = mutableListOf<Long>()
	private val placeIds = mutableListOf<Long>()
	private val seq = AtomicInteger((System.nanoTime() % 100000).toInt())

	/** 온보딩을 마친 활성 사용자(기본). */
	fun user(nickname: String? = null, onboarded: Boolean = true, withdrawn: Boolean = false): Long {
		val n = seq.incrementAndGet()
		val id = userService.createEmailUser("fx$n@example.com", "x", nickname ?: "fx$n").id!!
		users += id
		jdbc.update("UPDATE users SET onboarding_completed = ? WHERE id = ?", onboarded, id)
		if (withdrawn) jdbc.update("UPDATE users SET status = 'WITHDRAWN', withdrawn_at = CURRENT_TIMESTAMP WHERE id = ?", id)
		return id
	}

	/**
	 * 사용자의 온보딩 정보(연령대, 성별, 관심 카테고리 코드들)를 DB에 직접 넣는다. null은 "아직 입력 안 함"이고,
	 * 예전에 저장된 비공개 값은 "UNDISCLOSED"로 넣는다(API는 이 값을 새로 받지 않는다). 관심 카테고리는 준 순서가 온보딩 순서다.
	 */
	fun onboarding(userId: Long, ageGroup: String?, gender: String?, interests: List<String> = emptyList()) {
		jdbc.update("UPDATE users SET age_group = ?, gender = ? WHERE id = ?", ageGroup, gender, userId)
		jdbc.update("DELETE FROM user_interests WHERE user_id = ?", userId)
		interests.forEachIndexed { i, code ->
			jdbc.update("INSERT INTO user_interests (user_id, category_code, sort_order) VALUES (?, ?, ?)", userId, code, i)
		}
	}

	/**
	 * 장소 하나. availableFrom, availableUntil을 주면 기간 한정 장소(행사)다(양 끝 포함, 한쪽만 줄 수도 있다).
	 * hot은 뽈뽈 추천 여부, imageUrl은 상세의 대표 이미지 주소다.
	 */
	fun place(
		category: String = "CAFE",
		name: String = "장소",
		reward: Int? = null,
		active: Boolean = true,
		availableFrom: LocalDate? = null,
		availableUntil: LocalDate? = null,
		hot: HotType? = null,
		imageUrl: String? = null,
	): Long {
		val n = seq.incrementAndGet()
		val c = categories.findAll().first { it.code == category }
		val place = places.saveAndFlush(
			Place(
				category = c, name = "$name$n", address = "서울 종로구 $name$n", roadAddress = null, phone = null,
				lat = 37.58, lng = 126.98, radiusM = 100, notifyRadiusM = 200, rewardPoint = reward,
				kakaoPlaceId = "fx-$n", kakaoPlaceUrl = "https://example.com/fx$n", hotType = hot, active = active,
				availableFrom = availableFrom, availableUntil = availableUntil, imageUrl = imageUrl,
			),
		)
		return place.id!!.also { placeIds += it }
	}

	/**
	 * [at](한국 시간)에 한 인증과 QUEST_COMPLETE 내역을 넣는다. photoBonusAt이 있으면 그 시각에 PHOTO_BONUS(50)도 넣는다.
	 * 반환값은 completion id. (user, place, 날짜)가 겹치면 DB 유니크에 걸리니 날짜나 장소를 다르게 줘야 한다.
	 */
	fun completion(
		userId: Long,
		placeId: Long,
		at: LocalDateTime,
		point: Int = 100,
		firstVisit: Boolean = true,
		photoBonusAt: LocalDateTime? = null,
	): Long {
		jdbc.update(
			"INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point, lat, lng, accuracy_m) " +
				"VALUES (?, ?, ?, ?, ?, ?, 37.58, 126.98, 5.0)",
			userId, placeId, at.toLocalDate(), at, firstVisit, point,
		)
		val id = jdbc.queryForObject(
			"SELECT id FROM completions WHERE user_id = ? AND place_id = ? AND completion_date = ?",
			Long::class.java, userId, placeId, at.toLocalDate(),
		)!!
		jdbc.update(
			"INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at) VALUES (?, ?, ?, 'QUEST_COMPLETE', ?, ?)",
			userId, id, placeId, point, at,
		)
		if (photoBonusAt != null) {
			jdbc.update(
				"INSERT INTO point_histories (user_id, completion_id, place_id, type, point, earned_at) VALUES (?, ?, ?, 'PHOTO_BONUS', 50, ?)",
				userId, id, placeId, photoBonusAt,
			)
		}
		return id
	}

	/**
	 * [at](한국 시간)에 한 퀘스트 수락을 넣는다. 수락 날짜는 [at]의 날짜다. 반환값은 수락 기록 id.
	 * (user, place, 날짜)가 겹치면 DB 유니크에 걸리니 날짜나 장소를 다르게 줘야 한다.
	 */
	fun acceptance(userId: Long, placeId: Long, at: LocalDateTime): Long {
		jdbc.update(
			"INSERT INTO quest_acceptances (user_id, place_id, accept_date, accepted_at) VALUES (?, ?, ?, ?)",
			userId, placeId, at.toLocalDate(), at,
		)
		return jdbc.queryForObject(
			"SELECT id FROM quest_acceptances WHERE user_id = ? AND place_id = ? AND accept_date = ?",
			Long::class.java, userId, placeId, at.toLocalDate(),
		)!!
	}

	/**
	 * 사용자 퀘스트 한 줄을 직접 넣는다(성공 보너스 포인트 내역이 가리키는 용도, 시간을 지정하려고 API 대신 쓴다). 만든 사람의 참여 기록도 함께 넣는다.
	 * category가 null이면 카테고리 없는 장소의 퀘스트다. 반환값은 퀘스트 id. [cleanUp]이 지운다(만든 사람이 이 도우미의 사용자일 때).
	 */
	fun userQuest(
		creatorId: Long,
		title: String = "퀘스트",
		category: String? = "CAFE",
		at: LocalDateTime = LocalDateTime.of(2026, 11, 10, 9, 0),
	): Long {
		val n = seq.incrementAndGet()
		val categoryLiteral = if (category == null) "NULL" else "'$category'" // 테스트 상수만 받는다
		jdbc.update(
			"INSERT INTO user_quests (creator_id, place_id, kakao_place_id, place_name, place_address, lat, lng, radius_m, category_code, title, " +
				"description, quest_date, recruit_until, capacity, show_creator_profile, share_code, created_at, updated_at) " +
				"VALUES (?, NULL, ?, '장소', '서울 종로구 장소', 37.58, 126.98, 100, $categoryLiteral, ?, '', ?, ?, 4, TRUE, ?, ?, ?)",
			creatorId, "fx-uq-$n", title, at.toLocalDate(), at.toLocalDate(), "F%05d".format(n % 100000), at, at,
		)
		val id = jdbc.queryForObject("SELECT id FROM user_quests WHERE share_code = ?", Long::class.java, "F%05d".format(n % 100000))!!
		jdbc.update(
			"INSERT INTO user_quest_members (user_quest_id, user_id, is_creator, joined_at) VALUES (?, ?, TRUE, ?)", id, creatorId, at,
		)
		return id
	}

	/** [at](한국 시간)에 받은 사용자 퀘스트 성공 보너스(USER_QUEST_BONUS) 내역을 넣는다. 완료 기록과 장소는 없다. 반환값은 내역 id. */
	fun userQuestBonus(userId: Long, userQuestId: Long, at: LocalDateTime, point: Int = 100): Long {
		jdbc.update(
			"INSERT INTO point_histories (user_id, completion_id, place_id, user_quest_id, type, point, earned_at) " +
				"VALUES (?, NULL, NULL, ?, 'USER_QUEST_BONUS', ?, ?)",
			userId, userQuestId, point, at,
		)
		return jdbc.queryForObject(
			"SELECT id FROM point_histories WHERE user_id = ? AND user_quest_id = ? AND type = 'USER_QUEST_BONUS'",
			Long::class.java, userId, userQuestId,
		)!!
	}

	/**
	 * FK 순서대로 지운다: 사용자 퀘스트(userquest)와 수락 기록(quest_acceptances), 포인트 내역, 완료 기록을 먼저 지워야 장소와 사용자를 지울 수 있다.
	 * 사용자 퀘스트는 이 도우미의 사용자가 만들었거나 참여, 신고한 것과 이 도우미의 장소를 가리키는 것을 지운다.
	 */
	fun cleanUp() {
		for (id in users) {
			UserQuestTestCleanup.deleteInvolving(jdbc, id)
			jdbc.update("DELETE FROM place_review_reports WHERE reporter_id = ?", id)
			jdbc.update("DELETE FROM place_reviews WHERE user_id = ?", id)
			jdbc.update("DELETE FROM quest_acceptances WHERE user_id = ?", id)
			jdbc.update("DELETE FROM point_histories WHERE user_id = ?", id)
			jdbc.update("DELETE FROM completions WHERE user_id = ?", id)
		}
		// 이 도우미가 만들지 않은 사용자(API로 가입한 사용자)가 이 도우미의 장소를 수락했거나 퀘스트로 골랐을 수도 있다
		for (id in placeIds) UserQuestTestCleanup.deleteForPlace(jdbc, id)
		for (id in placeIds) jdbc.update("DELETE FROM place_reviews WHERE place_id = ?", id)
		for (id in placeIds) jdbc.update("DELETE FROM quest_acceptances WHERE place_id = ?", id)
		for (id in placeIds) jdbc.update("DELETE FROM places WHERE id = ?", id)
		for (id in users) jdbc.update("DELETE FROM users WHERE id = ?", id)
		users.clear()
		placeIds.clear()
	}
}
