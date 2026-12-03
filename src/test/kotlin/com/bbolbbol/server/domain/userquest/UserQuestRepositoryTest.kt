package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.place.service.GeoDistance
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.entity.UserQuestLock
import com.bbolbbol.server.domain.userquest.entity.UserQuestMember
import com.bbolbbol.server.domain.userquest.entity.UserQuestReport
import com.bbolbbol.server.domain.userquest.entity.UserQuestReportReason
import com.bbolbbol.server.domain.userquest.repository.UserQuestLockRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestMemberRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestReportRepository
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.RowLockContention
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.Pageable
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * user_quests, user_quest_members, user_quest_reports, user_quest_lock 스키마(V701)와 엔티티, 리포지토리 확인(H2).
 * 컨텍스트가 뜨면 Hibernate validate(엔티티와 DDL 일치)도 통과한 것이다. 제약 위반을 실제로 일으키고 잠금 동시성을 보므로
 * 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 만든 데이터(와 그 사용자의 퀘스트)를 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
class UserQuestRepositoryTest {

	@Autowired lateinit var quests: UserQuestRepository
	@Autowired lateinit var members: UserQuestMemberRepository
	@Autowired lateinit var reports: UserQuestReportRepository
	@Autowired lateinit var locks: UserQuestLockRepository
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var tx: TransactionTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var creatorId = 0L
	private var otherId = 0L
	private var placeId = 0L
	private val day: LocalDate = LocalDate.of(2026, 11, 10)
	private val noon: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)
	private val codeSeq = AtomicInteger((System.nanoTime() % 1000).toInt())

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		creatorId = fx.user()
		otherId = fx.user()
		placeId = fx.place("CAFE", "퀘스트카페")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun code(): String = "T%05d".format(codeSeq.incrementAndGet() % 100000)

	private fun newQuest(
		creator: Long = creatorId,
		place: Long? = placeId,
		shareCode: String = code(),
		questDate: LocalDate = day.plusDays(2),
		recruitUntil: LocalDate = day.plusDays(1),
		capacity: Int = 4,
		lat: Double = 37.58,
		lng: Double = 126.98,
		createdAt: LocalDateTime = noon,
	) = UserQuest(
		creatorId = creator, placeId = place, kakaoPlaceId = "fx-kakao", placeName = "스냅숏 장소", placeAddress = "서울 종로구 스냅숏로 1",
		lat = lat, lng = lng, radiusM = 100, categoryCode = "CAFE", title = "테스트 퀘스트", description = "설명", questDate = questDate,
		recruitUntil = recruitUntil, capacity = capacity, showCreatorProfile = true, shareCode = shareCode, createdAt = createdAt,
	)

	private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

	private fun page(cursor: Long = Long.MAX_VALUE, today: LocalDate = day, box: GeoDistance.BoundingBox? = null) =
		quests.findPublicPage(
			cursor, today, box != null, box?.minLat ?: 0.0, box?.maxLat ?: 0.0, box?.minLng ?: 0.0, box?.maxLng ?: 0.0, Pageable.ofSize(50),
		)

	// ---- user_quests

	@Test
	@DisplayName("저장하면 id가 생기고 모든 컬럼이 그대로 들어가며 기본값(숨김 없음, 신고 0, 성공·삭제 없음, 수정 시각 = 생성 시각)이 채워진다")
	fun saveAndRead() {
		val saved = quests.saveAndFlush(newQuest(shareCode = "ABC234"))
		assertThat(saved.id).isNotNull()
		val db = jdbc.queryForMap("SELECT * FROM user_quests WHERE id = ?", saved.id)
		assertThat((db["creator_id"] as Number).toLong()).isEqualTo(creatorId)
		assertThat((db["place_id"] as Number).toLong()).isEqualTo(placeId)
		assertThat(db["kakao_place_id"]).isEqualTo("fx-kakao")
		assertThat(db["place_name"]).isEqualTo("스냅숏 장소")
		assertThat(db["place_address"]).isEqualTo("서울 종로구 스냅숏로 1")
		assertThat(db["lat"]).isEqualTo(37.58)
		assertThat(db["lng"]).isEqualTo(126.98)
		assertThat(db["radius_m"]).isEqualTo(100)
		assertThat(db["category_code"]).isEqualTo("CAFE")
		assertThat(db["title"]).isEqualTo("테스트 퀘스트")
		assertThat(db["description"]).isEqualTo("설명")
		assertThat(db["quest_date"].toString()).isEqualTo("2026-11-12")
		assertThat(db["recruit_until"].toString()).isEqualTo("2026-11-11")
		assertThat(db["capacity"]).isEqualTo(4)
		assertThat(db["show_creator_profile"]).isEqualTo(true)
		assertThat(db["share_code"]).isEqualTo("ABC234")
		assertThat(db["succeeded_at"]).isNull()
		assertThat(db["hidden"]).isEqualTo(false)
		assertThat(db["report_count"]).isEqualTo(0)
		assertThat(db["deleted_at"]).isNull()
		assertThat(db["created_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T12:00")
		assertThat(db["updated_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T12:00")

		val read = quests.findById(saved.id!!).orElseThrow()
		assertThat(read.shareCode).isEqualTo("ABC234")
		assertThat(read.hidden).isFalse()
		assertThat(read.updatedAt).isEqualTo(noon)
		assertThat(quests.findByShareCode("ABC234")?.id).isEqualTo(saved.id)
		assertThat(quests.findByShareCode("ZZZZZZ")).isNull()
		assertThat(quests.existsByShareCode("ABC234")).isTrue()
		assertThat(quests.existsByShareCode("ZZZZZZ")).isFalse()
	}

	@Test
	@DisplayName("장소를 고르지 않은 퀘스트(place_id, category_code가 null)도 저장된다")
	fun nullablePlaceAndCategory() {
		val saved = quests.saveAndFlush(
			UserQuest(
				creatorId = creatorId, placeId = null, kakaoPlaceId = "kakao-new", placeName = "새 장소", placeAddress = "서울 종로구 새로 1",
				lat = 37.57, lng = 126.97, radiusM = 100, categoryCode = null, title = "새 장소 퀘스트", description = "",
				questDate = day, recruitUntil = day, capacity = 2, showCreatorProfile = false, shareCode = code(), createdAt = noon,
			),
		)
		val read = quests.findById(saved.id!!).orElseThrow()
		assertThat(read.placeId).isNull()
		assertThat(read.categoryCode).isNull()
		assertThat(read.description).isEmpty()
		assertThat(read.showCreatorProfile).isFalse()
		assertThat(read.recruitUntil).isEqualTo(read.questDate)
	}

	@Test
	@DisplayName("초대 코드는 DB 유니크라 같은 코드는 제약 이름이 담긴 예외로 막힌다")
	fun shareCodeUnique() {
		quests.saveAndFlush(newQuest(shareCode = "DUP234"))
		val e = assertThrows<DataIntegrityViolationException> { quests.saveAndFlush(newQuest(shareCode = "DUP234")) }
		assertThat(e.message).containsIgnoringCase("uk_user_quests_share_code")
	}

	@Test
	@DisplayName("CHECK 제약: 정원은 2~10, 모집 마감일은 수행일보다 늦을 수 없다. 경계값(2, 10, 마감일 = 수행일)은 허용한다")
	fun checkConstraints() {
		for (bad in listOf(1, 11, 0, -1)) {
			assertThrows<DataIntegrityViolationException>("정원 $bad") { quests.saveAndFlush(newQuest(capacity = bad)) }
		}
		val e = assertThrows<DataIntegrityViolationException> { quests.saveAndFlush(newQuest(questDate = day, recruitUntil = day.plusDays(1))) }
		assertThat(e.message).containsIgnoringCase("ck_user_quests_recruit_until")
		quests.saveAndFlush(newQuest(capacity = 2))
		quests.saveAndFlush(newQuest(capacity = 10))
		quests.saveAndFlush(newQuest(questDate = day, recruitUntil = day))
	}

	@Test
	@DisplayName("FK: 없는 사용자나 없는 장소를 가리키는 퀘스트는 저장되지 않는다")
	fun foreignKeys() {
		assertThrows<DataIntegrityViolationException> { quests.saveAndFlush(newQuest(creator = 987654321L)) }
		assertThrows<DataIntegrityViolationException> { quests.saveAndFlush(newQuest(place = 987654321L)) }
	}

	@Test
	@DisplayName("하루 만들기 한도의 개수 세기: [시작, 끝) 구간만 세고 삭제한 퀘스트도 세며 다른 사람의 것은 세지 않는다")
	fun countCreatedBetween() {
		val from = LocalDate.of(2026, 11, 10).atStartOfDay()
		val to = from.plusDays(1)
		quests.saveAndFlush(newQuest(createdAt = from)) // 0시 정각: 포함
		quests.saveAndFlush(newQuest(createdAt = to.minusSeconds(1)).also { it.deletedAt = noon }) // 23:59:59, 삭제함: 포함
		quests.saveAndFlush(newQuest(createdAt = to)) // 다음 날 0시: 제외
		quests.saveAndFlush(newQuest(createdAt = from.minusSeconds(1))) // 전날 23:59:59: 제외
		quests.saveAndFlush(newQuest(creator = otherId, createdAt = noon)) // 다른 사람
		assertThat(quests.countCreatedBetween(creatorId, from, to)).isEqualTo(2)
		assertThat(quests.countCreatedBetween(otherId, from, to)).isEqualTo(1)
	}

	@Test
	@DisplayName("공개 목록 쿼리: 모집 중인 것만(삭제, 숨김, 성공, 모집 마감 지남을 빼고) id 내림차순이며 커서와 바운딩 박스가 적용된다")
	fun publicPage() {
		val open = quests.saveAndFlush(newQuest(recruitUntil = day))
		quests.saveAndFlush(newQuest().also { it.hidden = true })
		quests.saveAndFlush(newQuest().also { it.deletedAt = noon })
		quests.saveAndFlush(newQuest().also { it.succeededAt = noon })
		quests.saveAndFlush(newQuest(questDate = day.minusDays(1), recruitUntil = day.minusDays(5))) // 어제 수행일(끝남)
		quests.saveAndFlush(newQuest(questDate = day, recruitUntil = day.minusDays(1))) // 오늘 수행하지만 모집은 어제 끝남
		quests.saveAndFlush(newQuest(questDate = day.plusDays(2), recruitUntil = day.minusDays(1))) // 수행일 전이지만 모집이 끝남
		val far = quests.saveAndFlush(newQuest(lat = 37.70, lng = 127.20))

		assertThat(page().map { it.id }).containsExactly(far.id, open.id)
		assertThat(page(cursor = far.id!!).map { it.id }).containsExactly(open.id)
		assertThat(page(cursor = open.id!!)).isEmpty()
		// 모집 마감일(오늘)까지는 보이고 다음 날부터는 빠진다
		assertThat(page(today = day.plusDays(1)).map { it.id }).containsExactly(far.id)

		val box = GeoDistance.boundingBox(37.58, 126.98, 1000.0)
		assertThat(page(box = box).map { it.id }).containsExactly(open.id)
	}

	@Test
	@DisplayName("내 목록 쿼리: 만든 것과 참여한 것을 role로 가르고 삭제한 퀘스트는 빼며 숨긴 것, 끝난 것은 포함한다. activeOnly면 수행일이 지난 것과 모집에 실패한 것을 뺀다")
	fun findMine() {
		val mine = quests.saveAndFlush(newQuest())
		val joined = quests.saveAndFlush(newQuest(creator = otherId, questDate = day.minusDays(2), recruitUntil = day.minusDays(5)).also { it.hidden = true })
		val gone = quests.saveAndFlush(newQuest(creator = otherId).also { it.deletedAt = noon })
		val unrelated = quests.saveAndFlush(newQuest(creator = otherId))
		members.save(UserQuestMember(mine.id!!, creatorId, true, noon))
		members.save(UserQuestMember(joined.id!!, otherId, true, noon))
		members.save(UserQuestMember(joined.id!!, creatorId, false, noon))
		members.save(UserQuestMember(gone.id!!, otherId, true, noon))
		members.save(UserQuestMember(gone.id!!, creatorId, false, noon))
		members.save(UserQuestMember(unrelated.id!!, otherId, true, noon))

		fun ids(created: Boolean, joinedRole: Boolean, cursor: Long = Long.MAX_VALUE, active: Boolean = false, today: LocalDate = day) =
			quests.findMine(creatorId, cursor, created, joinedRole, active, today, 2L, Pageable.ofSize(10)).map { it.id }
		assertThat(ids(created = true, joinedRole = true)).containsExactly(joined.id, mine.id)
		assertThat(ids(created = true, joinedRole = false)).containsExactly(mine.id)
		assertThat(ids(created = false, joinedRole = true)).containsExactly(joined.id)
		assertThat(ids(created = false, joinedRole = false)).isEmpty()
		assertThat(ids(created = true, joinedRole = true, cursor = joined.id!!)).containsExactly(mine.id)

		// activeOnly: 수행일이 지난 것(joined)은 빠지고, 모집이 끝났는데 혼자 남은 것(모집 실패)도 빠진다. 둘 이상이면 수행일까지 남는다
		val failed = quests.saveAndFlush(newQuest(questDate = day.plusDays(1), recruitUntil = day.minusDays(1)))
		val closed = quests.saveAndFlush(newQuest(questDate = day.plusDays(1), recruitUntil = day.minusDays(1)))
		val todaySucceeded = quests.saveAndFlush(newQuest(questDate = day, recruitUntil = day).also { it.succeededAt = noon })
		members.save(UserQuestMember(failed.id!!, creatorId, true, noon))
		members.save(UserQuestMember(closed.id!!, creatorId, true, noon))
		members.save(UserQuestMember(closed.id!!, otherId, false, noon))
		members.save(UserQuestMember(todaySucceeded.id!!, creatorId, true, noon))
		assertThat(ids(created = true, joinedRole = true, active = true)).containsExactly(todaySucceeded.id, closed.id, mine.id)
		assertThat(ids(created = true, joinedRole = true)).containsExactly(todaySucceeded.id, closed.id, failed.id, joined.id, mine.id)
		// 다음 날에는 오늘 수행한(성공한) 퀘스트도 빠진다
		assertThat(ids(created = true, joinedRole = true, active = true, today = day.plusDays(1))).containsExactly(closed.id, mine.id)
	}

	@Test
	@DisplayName("탈퇴 정리용 쿼리: 만든 진행 중 퀘스트의 id는 삭제, 성공, 수행일 지남을 빼고 오름차순이다")
	fun findOpenIdsCreatedBy() {
		val a = quests.saveAndFlush(newQuest())
		val b = quests.saveAndFlush(newQuest(questDate = day, recruitUntil = day)) // 오늘 수행일: 아직 진행 중
		quests.saveAndFlush(newQuest().also { it.deletedAt = noon })
		quests.saveAndFlush(newQuest().also { it.succeededAt = noon })
		quests.saveAndFlush(newQuest(questDate = day.minusDays(1), recruitUntil = day.minusDays(3)))
		quests.saveAndFlush(newQuest(creator = otherId))
		assertThat(quests.findOpenIdsCreatedBy(creatorId, day)).containsExactly(a.id, b.id)
		assertThat(quests.findOpenIdsCreatedBy(creatorId, day.plusDays(1))).containsExactly(a.id)
	}

	// ---- user_quest_members

	@Test
	@DisplayName("참여자: 저장과 읽기, (퀘스트, 사용자) 유니크, 인증 정보와 보상 기본값, 내 참여 기록 조회")
	fun members() {
		val q = quests.saveAndFlush(newQuest())
		val creator = members.saveAndFlush(UserQuestMember(q.id!!, creatorId, true, noon))
		val joiner = members.saveAndFlush(UserQuestMember(q.id!!, otherId, false, noon.plusMinutes(5)))
		assertThat(creator.verified).isFalse()
		assertThat(creator.rewardPoint).isZero()
		assertThat(creator.rewardedAt).isNull()
		assertThat(creator.verifiedLat).isNull()

		val e = assertThrows<DataIntegrityViolationException> { members.saveAndFlush(UserQuestMember(q.id!!, otherId, false, noon)) }
		assertThat(e.message).containsIgnoringCase("uk_user_quest_members_quest_user")

		assertThat(members.findByUserQuestIdOrderByIdAsc(q.id!!).map { it.userId }).containsExactly(creatorId, otherId)
		assertThat(members.findByUserQuestIdAndUserId(q.id!!, otherId)?.id).isEqualTo(joiner.id)
		assertThat(members.findByUserQuestIdAndUserId(q.id!!, 987654321L)).isNull()
		assertThat(members.existsByUserQuestIdAndUserId(q.id!!, creatorId)).isTrue()
		assertThat(members.existsByUserQuestIdAndUserId(q.id!!, 987654321L)).isFalse()
		assertThat(members.findByUserQuestIdInAndUserId(listOf(q.id!!, 987654321L), otherId).map { it.userQuestId }).containsExactly(q.id)

		val found = members.findByUserQuestIdAndUserId(q.id!!, creatorId)!!
		found.verifiedAt = noon.plusHours(1)
		found.verifiedLat = 37.58
		found.verifiedLng = 126.98
		found.verifiedAccuracyM = 12.5
		found.rewardPoint = 100
		found.rewardedAt = noon.plusHours(1)
		members.saveAndFlush(found)
		val db = jdbc.queryForMap("SELECT * FROM user_quest_members WHERE id = ?", creator.id)
		assertThat(db["is_creator"]).isEqualTo(true)
		assertThat(db["verified_lat"]).isEqualTo(37.58)
		assertThat(db["verified_accuracy_m"]).isEqualTo(12.5)
		assertThat(db["reward_point"]).isEqualTo(100)
		assertThat(members.findByUserQuestIdAndUserId(q.id!!, creatorId)!!.verified).isTrue()
	}

	@Test
	@DisplayName("FK: 없는 퀘스트나 없는 사용자의 참여 기록은 저장되지 않는다")
	fun memberForeignKeys() {
		val q = quests.saveAndFlush(newQuest())
		assertThrows<DataIntegrityViolationException> { members.saveAndFlush(UserQuestMember(987654321L, creatorId, true, noon)) }
		assertThrows<DataIntegrityViolationException> { members.saveAndFlush(UserQuestMember(q.id!!, 987654321L, false, noon)) }
	}

	@Test
	@DisplayName("퀘스트별 참여자 수와 인증한 수는 한 번의 쿼리로 센다(참여자가 없는 퀘스트는 결과에 없다)")
	fun countByQuests() {
		val a = quests.saveAndFlush(newQuest())
		val b = quests.saveAndFlush(newQuest())
		val empty = quests.saveAndFlush(newQuest())
		members.save(UserQuestMember(a.id!!, creatorId, true, noon))
		members.save(UserQuestMember(a.id!!, otherId, false, noon).also { it.verifiedAt = noon })
		members.save(UserQuestMember(b.id!!, creatorId, true, noon))
		val rows = members.countByQuests(listOf(a.id!!, b.id!!, empty.id!!))
		assertThat(rows.associate { it.userQuestId to it.total }).containsExactlyInAnyOrderEntriesOf(mapOf(a.id!! to 2L, b.id!! to 1L))
		assertThat(rows.associate { it.userQuestId to it.verified }).containsExactlyInAnyOrderEntriesOf(mapOf(a.id!! to 1L, b.id!! to 0L))
		assertThat(members.countByUserQuestId(a.id!!)).isEqualTo(2L)
		assertThat(members.countByUserQuestId(empty.id!!)).isZero()
	}

	@Test
	@DisplayName("하루 1번 보너스 검사 쿼리: [시작, 끝) 구간에 점수를 받은 사용자만 돌려준다(점수를 못 받아 rewarded_at이 null인 사람은 제외)")
	fun rewardedBetween() {
		val a = quests.saveAndFlush(newQuest())
		val b = quests.saveAndFlush(newQuest())
		val from = day.atStartOfDay()
		val to = from.plusDays(1)
		members.save(UserQuestMember(a.id!!, creatorId, true, noon).also { it.rewardPoint = 100; it.rewardedAt = from })
		members.save(UserQuestMember(a.id!!, otherId, false, noon).also { it.rewardPoint = 0 }) // 완료 표시만(점수 없음)
		members.save(UserQuestMember(b.id!!, otherId, true, noon).also { it.rewardPoint = 100; it.rewardedAt = to }) // 다음 날 0시: 제외
		assertThat(members.findUserIdsRewardedBetween(listOf(creatorId, otherId), from, to)).containsExactly(creatorId)
		assertThat(members.findUserIdsRewardedBetween(listOf(creatorId, otherId), to, to.plusDays(1))).containsExactly(otherId)
		assertThat(members.findUserIdsRewardedBetween(listOf(otherId), from, to)).isEmpty()
	}

	@Test
	@DisplayName("탈퇴 정리용 쿼리: 참여 중인 진행 중 퀘스트(인증 여부와 상관없이)만 찾고, 좌표는 한 번 지우면 다시 불러도 0이다")
	fun cleanupQueries() {
		val unverified = quests.saveAndFlush(newQuest(creator = creatorId))
		val verified = quests.saveAndFlush(newQuest(creator = creatorId))
		val done = quests.saveAndFlush(newQuest(creator = creatorId).also { it.succeededAt = noon })
		val gone = quests.saveAndFlush(newQuest(creator = creatorId).also { it.deletedAt = noon })
		val mine = quests.saveAndFlush(newQuest(creator = otherId))
		members.save(UserQuestMember(unverified.id!!, otherId, false, noon))
		members.save(UserQuestMember(verified.id!!, otherId, false, noon).also {
			it.verifiedAt = noon; it.verifiedLat = 37.58; it.verifiedLng = 126.98; it.verifiedAccuracyM = 5.0
		})
		members.save(UserQuestMember(done.id!!, otherId, false, noon))
		members.save(UserQuestMember(gone.id!!, otherId, false, noon))
		members.save(UserQuestMember(mine.id!!, otherId, true, noon)) // 만든 사람은 제외

		// 인증 여부와 상관없이 진행 중인 퀘스트의 참여만 찾는다(성공한 것, 삭제한 것, 만든 퀘스트는 빠진다)
		assertThat(members.findOpenJoinedQuestIds(otherId, day)).containsExactly(unverified.id, verified.id)
		assertThat(members.findOpenJoinedQuestIds(otherId, day.plusDays(2))).containsExactly(unverified.id, verified.id) // 수행일까지는 진행 중
		assertThat(members.findOpenJoinedQuestIds(otherId, day.plusDays(3))).isEmpty() // 수행일이 지난 퀘스트는 기록으로 남긴다
		// @Modifying 쿼리는 쓰기 트랜잭션 안에서 부른다(서비스는 @Transactional이나 TransactionTemplate으로 감싼다)
		assertThat(tx.execute { members.anonymizeCoordinates(otherId) }).isEqualTo(1)
		assertThat(tx.execute { members.anonymizeCoordinates(otherId) }).isZero()
		val row = members.findByUserQuestIdAndUserId(verified.id!!, otherId)!!
		assertThat(row.verifiedLat).isNull()
		assertThat(row.verifiedLng).isNull()
		assertThat(row.verifiedAccuracyM).isNull()
		assertThat(row.verifiedAt).isEqualTo(noon) // 인증했다는 사실은 남는다
	}

	@Test
	@DisplayName("참여 행은 바뀐 컬럼만 UPDATE한다(@DynamicUpdate): 읽은 뒤 다른 쪽에서 지운 인증 좌표를 성공 처리의 저장이 되살리지 않는다")
	fun memberUpdateWritesOnlyChangedColumns() {
		val q = quests.saveAndFlush(newQuest(creator = creatorId))
		val saved = members.save(
			UserQuestMember(q.id!!, otherId, false, noon).also {
				it.verifiedAt = noon; it.verifiedLat = 37.58; it.verifiedLng = 126.98; it.verifiedAccuracyM = 5.0
			},
		)
		tx.executeWithoutResult {
			val loaded = members.findByUserQuestIdAndUserId(q.id!!, otherId)!! // 좌표가 있는 채로 읽는다
			// 퀘스트 행을 잠그지 않는 탈퇴 정리의 일괄 UPDATE가 그 사이에 좌표를 지운 것과 같다
			jdbc.update("UPDATE user_quest_members SET verified_lat = NULL, verified_lng = NULL, verified_accuracy_m = NULL WHERE id = ?", saved.id)
			loaded.rewardPoint = 100 // 성공 처리가 보너스를 기록한다
			loaded.rewardedAt = noon
			members.flush()
		}
		val row = jdbc.queryForMap("SELECT * FROM user_quest_members WHERE id = ?", saved.id)
		assertThat(row["verified_lat"]).describedAs("지운 좌표가 되살아나면 안 된다").isNull()
		assertThat(row["verified_lng"]).isNull()
		assertThat(row["verified_accuracy_m"]).isNull()
		assertThat((row["reward_point"] as Number).toInt()).isEqualTo(100)
		assertThat(row["rewarded_at"]).isNotNull()
		assertThat(row["verified_at"]).describedAs("인증했다는 사실은 그대로 남는다").isNotNull()
	}

	// ---- user_quest_reports

	@Test
	@DisplayName("신고: 저장과 읽기, 한 사람이 한 퀘스트를 한 번만(유니크), 사유는 enum 이름으로 저장된다")
	fun reports() {
		val q = quests.saveAndFlush(newQuest())
		reports.saveAndFlush(UserQuestReport(q.id!!, otherId, UserQuestReportReason.SPAM, noon))
		assertThat(reports.existsByUserQuestIdAndReporterId(q.id!!, otherId)).isTrue()
		assertThat(reports.existsByUserQuestIdAndReporterId(q.id!!, creatorId)).isFalse()
		assertThat(jdbc.queryForObject("SELECT reason FROM user_quest_reports WHERE user_quest_id = ?", String::class.java, q.id)).isEqualTo("SPAM")
		val e = assertThrows<DataIntegrityViolationException> {
			reports.saveAndFlush(UserQuestReport(q.id!!, otherId, UserQuestReportReason.OTHER, noon))
		}
		assertThat(e.message).containsIgnoringCase("uk_user_quest_reports_quest_reporter")
	}

	// ---- 잠금

	@Test
	@DisplayName("전역 잠금 표는 V701이 두 줄(성공 보너스 id 1, 만들기 한도 id 2) 넣어 두고, 쓰기 트랜잭션에서 잠글 수 있다")
	fun globalLockRows() {
		assertThat(count("SELECT COUNT(*) FROM user_quest_lock")).isEqualTo(2)
		assertThat(jdbc.queryForList("SELECT id FROM user_quest_lock ORDER BY id", Long::class.java))
			.containsExactly(UserQuestLock.REWARD_ID, UserQuestLock.CREATE_ID)
		assertThat(UserQuestLock.REWARD_ID).isEqualTo(1L)
		assertThat(UserQuestLock.CREATE_ID).isEqualTo(2L)
		assertThat(tx.execute { locks.lockById(UserQuestLock.REWARD_ID) }?.id).isEqualTo(UserQuestLock.REWARD_ID)
		assertThat(tx.execute { locks.lockById(UserQuestLock.CREATE_ID) }?.id).isEqualTo(UserQuestLock.CREATE_ID)
		assertThat(tx.execute { locks.lockById(987654321L) }).isNull()
	}

	@Test
	@DisplayName("퀘스트 행 잠금(findByIdForUpdate)은 다른 트랜잭션이 같은 퀘스트를 잠그는 것을 커밋할 때까지 막고, 없는 id는 null이다")
	fun questLockBlocksSecondTransaction() {
		val id = quests.saveAndFlush(newQuest()).id!!
		assertThat(tx.execute { quests.findByIdForUpdate(987654321L) }).isNull()

		// 첫 트랜잭션이 잠근 채 커밋하지 않은 동안 두 번째 트랜잭션이 같은 행을 잠그려 한다. 잠금이 없으면 두 번째가 기다리지 않고 바로 끝난다.
		// 기다리는지는 고정 시간 대기가 아니라 DB가 알려 주는 대기 세션으로 본다(RowLockContention: H2와 PostgreSQL 모두).
		val r = RowLockContention(jdbc, tx).run(
			holder = { quests.findByIdForUpdate(id)?.id },
			contender = { tx.execute { quests.findByIdForUpdate(id) }?.id },
		)
		assertThat(r.holder).isEqualTo(id)
		assertThat(r.contenderWaited).describedAs("두 번째 트랜잭션이 첫 트랜잭션의 잠금을 기다린다").isTrue()
		assertThat(r.contender).describedAs("첫 트랜잭션이 끝나면 잠근다").isEqualTo(id)
	}

	// ---- 테스트 정리 도우미

	@Test
	@DisplayName("DbFixture: cleanUp이 이 도우미의 사용자가 만들거나 참여한 퀘스트와 이 도우미의 장소를 가리키는 퀘스트를 FK 순서로 지운다")
	fun fixtureCleanUp() {
		val outsider = userService.createEmailUser("userquest-outsider@example.com", "x", "퀘스트외부인").id!!
		try {
			val mine = quests.saveAndFlush(newQuest())
			members.save(UserQuestMember(mine.id!!, creatorId, true, noon))
			members.save(UserQuestMember(mine.id!!, outsider, false, noon))
			reports.save(UserQuestReport(mine.id!!, outsider, UserQuestReportReason.OTHER, noon))
			// 이 도우미가 만들지 않은 사용자가 이 도우미의 장소로 만든 퀘스트, 이 도우미의 사용자가 참여한 남의 퀘스트
			val outsiders = quests.saveAndFlush(newQuest(creator = outsider))
			members.save(UserQuestMember(outsiders.id!!, outsider, true, noon))
			members.save(UserQuestMember(outsiders.id!!, otherId, false, noon))

			fx.cleanUp()

			assertThat(count("SELECT COUNT(*) FROM user_quests WHERE id IN (?, ?)", mine.id!!, outsiders.id!!)).isZero()
			assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id IN (?, ?)", mine.id!!, outsiders.id!!)).isZero()
			assertThat(count("SELECT COUNT(*) FROM user_quest_reports WHERE user_quest_id = ?", mine.id!!)).isZero()
			assertThat(count("SELECT COUNT(*) FROM places WHERE id = ?", placeId)).isZero()
			assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", creatorId)).isZero()
		} finally {
			jdbc.update("DELETE FROM user_quest_reports WHERE reporter_id = ?", outsider)
			jdbc.update("DELETE FROM user_quest_members WHERE user_id = ?", outsider)
			jdbc.update("DELETE FROM user_quests WHERE creator_id = ?", outsider)
			jdbc.update("DELETE FROM users WHERE id = ?", outsider)
		}
	}
}
