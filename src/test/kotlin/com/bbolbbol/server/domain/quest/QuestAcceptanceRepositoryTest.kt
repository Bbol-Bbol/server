package com.bbolbbol.server.domain.quest

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.quest.entity.QuestAcceptance
import com.bbolbbol.server.domain.quest.repository.QuestAcceptanceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.DbFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * quest_acceptances 스키마(V600)와 엔티티, 리포지토리 확인(H2). 컨텍스트가 뜨면 Hibernate validate(엔티티와 DDL 일치)도 통과한 것이다.
 * 제약 위반을 실제로 일으키므로 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 만든 데이터를 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
class QuestAcceptanceRepositoryTest {

	@Autowired lateinit var acceptances: QuestAcceptanceRepository
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var tx: TransactionTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private var userId = 0L
	private var placeId = 0L
	private val day: LocalDate = LocalDate.of(2026, 11, 10)
	private val noon: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		userId = fx.user()
		placeId = fx.place("CAFE", "수락카페")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun row(user: Long = userId, place: Long = placeId, at: LocalDateTime = noon) =
		QuestAcceptance(user, place, at.toLocalDate(), at)

	private fun count(sql: String, vararg args: Any): Int = jdbc.queryForObject(sql, Int::class.java, *args)!!

	@Test
	@DisplayName("저장하면 id가 생기고 사용자, 장소, 수락 날짜, 수락 시각이 그대로 들어간다")
	fun saveAndRead() {
		val saved = acceptances.saveAndFlush(row(at = LocalDateTime.of(2026, 11, 10, 23, 59, 30)))
		assertThat(saved.id).isNotNull()
		val db = jdbc.queryForMap("SELECT * FROM quest_acceptances WHERE id = ?", saved.id)
		assertThat((db["user_id"] as Number).toLong()).isEqualTo(userId)
		assertThat((db["place_id"] as Number).toLong()).isEqualTo(placeId)
		assertThat(db["accept_date"].toString()).isEqualTo("2026-11-10")
		assertThat(db["accepted_at"].toString().replace(' ', 'T')).startsWith("2026-11-10T23:59:30")
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, placeId, day)).isTrue()
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, placeId, day.plusDays(1))).isFalse()
	}

	@Test
	@DisplayName("DB 유니크 제약(user, place, date)이 같은 날 같은 장소의 중복 수락을 막고 제약 이름이 예외에 담긴다. 날짜, 장소, 사용자가 다르면 허용한다")
	fun uniqueConstraint() {
		acceptances.saveAndFlush(row())
		val e = assertThrows<DataIntegrityViolationException> { acceptances.saveAndFlush(row(at = noon.plusHours(3))) }
		assertThat(e.message).containsIgnoringCase("uk_quest_acceptances_user_place_date")

		acceptances.saveAndFlush(row(at = noon.plusDays(1)))
		acceptances.saveAndFlush(row(place = fx.place("CAFE", "다른카페")))
		acceptances.saveAndFlush(row(user = fx.user()))
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE place_id = ?", placeId)).isEqualTo(3)
	}

	@Test
	@DisplayName("없는 사용자나 없는 장소는 FK 위반이고 유니크 위반과 구분된다")
	fun foreignKeys() {
		val ghost = 987654321L
		val noUser = assertThrows<DataIntegrityViolationException> { acceptances.saveAndFlush(row(user = ghost)) }
		assertThat(noUser.message).containsIgnoringCase("fk_quest_acceptances_user")
		assertThat(noUser.message).doesNotContainIgnoringCase("uk_quest_acceptances_user_place_date")
		val noPlace = assertThrows<DataIntegrityViolationException> { acceptances.saveAndFlush(row(place = ghost)) }
		assertThat(noPlace.message).containsIgnoringCase("fk_quest_acceptances_place")
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ? OR place_id = ?", ghost, ghost)).isZero()
	}

	@Test
	@DisplayName("그날 수락 목록: 수락 시각 오름차순, 같으면 id순이고 다른 날짜와 다른 사용자의 기록은 빠진다")
	fun findOfDay() {
		val second = fx.place("CAFE", "둘째")
		val third = fx.place("PARK", "셋째")
		val late = acceptances.saveAndFlush(row(at = noon.plusHours(2)))
		val tieA = acceptances.saveAndFlush(row(place = second, at = noon))
		val tieB = acceptances.saveAndFlush(row(place = third, at = noon))
		acceptances.saveAndFlush(row(at = noon.minusDays(1))) // 어제 수락(만료)
		acceptances.saveAndFlush(row(user = fx.user(), at = noon.minusHours(1))) // 다른 사용자

		val found = acceptances.findByUserIdAndAcceptDateOrderByAcceptedAtAscIdAsc(userId, day)
		assertThat(found.map { it.id }).containsExactly(tieA.id, tieB.id, late.id)
		assertThat(found.map { it.placeId }).containsExactly(second, third, placeId)
		assertThat(found.first().acceptedAt).isEqualTo(noon)
		assertThat(found.first().acceptDate).isEqualTo(day)
		assertThat(acceptances.findByUserIdAndAcceptDateOrderByAcceptedAtAscIdAsc(userId, day.plusDays(1))).isEmpty()
	}

	@Test
	@DisplayName("요청한 장소 중 그날 수락한 장소 id만 돌려준다: 요청하지 않은 장소, 다른 날짜, 다른 사용자의 기록은 빠진다")
	fun findAcceptedPlaceIdsOfDay() {
		val second = fx.place("CAFE", "둘째")
		val expired = fx.place("PARK", "만료")
		val notAsked = fx.place("CAFE", "묻지않음")
		val strangers = fx.place("CAFE", "남의수락")
		acceptances.saveAndFlush(row())
		acceptances.saveAndFlush(row(place = second))
		acceptances.saveAndFlush(row(place = notAsked)) // 오늘 수락했지만 요청하지 않은 장소
		acceptances.saveAndFlush(row(place = expired, at = noon.minusDays(1))) // 어제 수락(만료)
		acceptances.saveAndFlush(row(user = fx.user(), place = strangers)) // 다른 사용자의 수락

		assertThat(acceptances.findAcceptedPlaceIds(userId, day, setOf(placeId, second, expired, strangers)))
			.containsExactlyInAnyOrder(placeId, second)
		assertThat(acceptances.findAcceptedPlaceIds(userId, day, listOf(expired, strangers))).isEmpty()
		assertThat(acceptances.findAcceptedPlaceIds(userId, day.minusDays(1), listOf(placeId, expired))).containsExactly(expired)
	}

	@Test
	@DisplayName("포기 삭제는 그날 그 장소의 한 건만 지우고 지운 행 수를 돌려준다. 지울 기록이 없으면 0이다")
	fun deleteAcceptance() {
		val other = fx.place("CAFE", "남는카페")
		val stranger = fx.user()
		acceptances.saveAndFlush(row())
		acceptances.saveAndFlush(row(at = noon.minusDays(1)))
		acceptances.saveAndFlush(row(place = other))
		acceptances.saveAndFlush(row(user = stranger))

		assertThat(tx.execute { acceptances.deleteAcceptance(userId, placeId, day) }).isEqualTo(1)
		assertThat(tx.execute { acceptances.deleteAcceptance(userId, placeId, day) }).isZero()
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, placeId, day)).isFalse()
		// 어제 기록, 다른 장소, 다른 사용자의 기록은 그대로다
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, placeId, day.minusDays(1))).isTrue()
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(userId, other, day)).isTrue()
		assertThat(acceptances.existsByUserIdAndPlaceIdAndAcceptDate(stranger, placeId, day)).isTrue()
		// 지운 뒤에는 같은 날 다시 넣을 수 있다
		acceptances.saveAndFlush(row(at = noon.plusHours(1)))
	}

	@Test
	@DisplayName("탈퇴 정리 삭제는 그 사용자의 기록을 날짜와 상관없이 모두 지우고 다른 사용자의 기록은 남긴다")
	fun deleteAllByUser() {
		val stranger = fx.user()
		acceptances.saveAndFlush(row())
		acceptances.saveAndFlush(row(at = noon.minusDays(3)))
		acceptances.saveAndFlush(row(place = fx.place("CAFE", "또다른카페")))
		acceptances.saveAndFlush(row(user = stranger))

		assertThat(tx.execute { acceptances.deleteAllByUser(userId) }).isEqualTo(3)
		assertThat(tx.execute { acceptances.deleteAllByUser(userId) }).isZero()
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ?", userId)).isZero()
		assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id = ?", stranger)).isEqualTo(1)
	}

	@Test
	@DisplayName("DbFixture: acceptance로 넣은 기록은 엔티티로 읽히고, cleanUp이 수락 기록을 먼저 지워 장소와 사용자 삭제가 FK에 걸리지 않는다")
	fun fixtureCleanUp() {
		val id = fx.acceptance(userId, placeId, LocalDateTime.of(2026, 11, 10, 9, 30))
		fx.completion(userId, placeId, noon)
		val entity = acceptances.findById(id).orElseThrow()
		assertThat(entity.userId).isEqualTo(userId)
		assertThat(entity.placeId).isEqualTo(placeId)
		assertThat(entity.acceptDate).isEqualTo(day)
		assertThat(entity.acceptedAt).isEqualTo(LocalDateTime.of(2026, 11, 10, 9, 30))

		// 이 도우미가 만들지 않은 사용자가 이 도우미의 장소를 수락한 경우도 정리된다
		val outsider = userService.createEmailUser("quest-outsider@example.com", "x", "수락외부인").id!!
		try {
			fx.acceptance(outsider, placeId, noon)
			fx.cleanUp()
			assertThat(count("SELECT COUNT(*) FROM quest_acceptances WHERE user_id IN (?, ?) OR place_id = ?", userId, outsider, placeId)).isZero()
			assertThat(count("SELECT COUNT(*) FROM places WHERE id = ?", placeId)).isZero()
			assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", userId)).isZero()
		} finally {
			jdbc.update("DELETE FROM quest_acceptances WHERE user_id = ?", outsider)
			jdbc.update("DELETE FROM users WHERE id = ?", outsider)
		}
	}
}
