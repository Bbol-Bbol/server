package com.bbolbbol.server.domain.completion

import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.completion.service.CompletionCardService
import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.support.DbFixture
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDateTime

/** 인증 카드 계산(H2). 숫자는 모두 그 인증 시점 기준이라 뒤에 생긴 인증이 바꾸지 않는다. */
@SpringBootTest
@ActiveProfiles("test")
class CompletionCardServiceTest {

	@Autowired lateinit var cardService: CompletionCardService
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun at(text: String): LocalDateTime = LocalDateTime.parse(text)

	@Test
	@DisplayName("첫 방문 카드: 장소, 시각, 받은 점수(사진 보너스 포함), 닉네임과 몇 번째인지를 담는다")
	fun firstVisitCard() {
		val me = fx.user("카드러")
		val palace = fx.place("HERITAGE", "궁")
		val cid = fx.completion(me, palace, at("2026-11-10T14:10:00"), point = 300, photoBonusAt = at("2026-11-10T14:20:00"))

		val card = cardService.card(me, cid)

		assertThat(card.completionId).isEqualTo(cid)
		assertThat(card.photoUrl).isNull()
		assertThat(card.place.placeId).isEqualTo(palace)
		assertThat(card.place.name).startsWith("궁")
		assertThat(card.place.category).isEqualTo("HERITAGE")
		assertThat(card.place.categoryName).isEqualTo("유적지")
		assertThat(card.place.district).isEqualTo("종로구")
		assertThat(card.visitedAt).isEqualTo(at("2026-11-10T14:10:00"))
		assertThat(card.isFirstVisit).isTrue()
		assertThat(card.visitNumber).isEqualTo(1)
		assertThat(card.earnedPoint).isEqualTo(350)
		assertThat(card.nickname).isEqualTo("카드러")
		assertThat(card.myCompletionNumber).isEqualTo(1)
		assertThat(card.myPlaceNumber).isEqualTo(1)
		assertThat(card.categoryVisitNumber).isEqualTo(1)
		assertThat(card.streakDays).isEqualTo(1)
		assertThat(card.placeVisitorNumber).isEqualTo(1)
	}

	@Test
	@DisplayName("몇 번째인지는 그 인증 시점까지만 센다: 뒤에 한 인증은 앞 카드의 숫자를 바꾸지 않는다")
	fun countsAsOfCompletion() {
		val me = fx.user()
		val cafe = fx.place("CAFE", "카페")
		val park = fx.place("PARK", "공원")
		val heritage = fx.place("HERITAGE", "궁")
		fx.completion(me, cafe, at("2026-11-08T10:00:00"))
		fx.completion(me, park, at("2026-11-08T11:00:00"))
		val target = fx.completion(me, cafe, at("2026-11-09T10:00:00"), point = 50, firstVisit = false)
		// 뒤에 한 인증(세지 않아야 한다)
		fx.completion(me, heritage, at("2026-11-09T12:00:00"))
		fx.completion(me, cafe, at("2026-11-10T10:00:00"), point = 50, firstVisit = false)

		val card = cardService.card(me, target)

		assertThat(card.isFirstVisit).isFalse()
		assertThat(card.visitNumber).isEqualTo(2)
		assertThat(card.earnedPoint).isEqualTo(50)
		assertThat(card.myCompletionNumber).isEqualTo(3)
		assertThat(card.myPlaceNumber).isEqualTo(2)
		assertThat(card.categoryVisitNumber).isEqualTo(2)
		assertThat(card.streakDays).isEqualTo(2)
	}

	@Test
	@DisplayName("같은 시각의 인증은 id 순서로 센다")
	fun sameInstantOrderedById() {
		val me = fx.user()
		val a = fx.place("CAFE", "가")
		val b = fx.place("CAFE", "나")
		val first = fx.completion(me, a, at("2026-11-10T10:00:00"))
		val second = fx.completion(me, b, at("2026-11-10T10:00:00"))

		assertThat(cardService.card(me, first).myCompletionNumber).isEqualTo(1)
		assertThat(cardService.card(me, second).myCompletionNumber).isEqualTo(2)
	}

	@Test
	@DisplayName("연속 일수는 인증한 날부터 거슬러 이어진 날 수이고, 하루 빠지면 끊긴다")
	fun streakUntilCompletionDate() {
		val me = fx.user()
		val p = fx.place("PARK", "공원")
		fx.completion(me, p, at("2026-11-05T10:00:00"))
		fx.completion(me, p, at("2026-11-07T10:00:00"), firstVisit = false)
		fx.completion(me, p, at("2026-11-08T10:00:00"), firstVisit = false)
		val target = fx.completion(me, p, at("2026-11-09T10:00:00"), firstVisit = false)
		fx.completion(me, p, at("2026-11-10T10:00:00"), firstVisit = false)

		assertThat(cardService.card(me, target).streakDays).isEqualTo(3)
	}

	@Test
	@DisplayName("장소의 몇 번째 뽈뽈러인지는 내 첫 방문까지 이 장소를 인증한 서로 다른 사람 수다(재방문 카드도 같다)")
	fun placeVisitorNumberUsesMyFirstVisit() {
		val me = fx.user()
		val other1 = fx.user()
		val other2 = fx.user()
		val p = fx.place("MUSEUM", "박물관")
		fx.completion(other1, p, at("2026-11-08T09:00:00"))
		fx.completion(other1, p, at("2026-11-09T09:00:00"), firstVisit = false)
		val mine = fx.completion(me, p, at("2026-11-09T10:00:00"))
		fx.completion(other2, p, at("2026-11-09T11:00:00"))
		val revisit = fx.completion(me, p, at("2026-11-10T10:00:00"), firstVisit = false)

		assertThat(cardService.card(me, mine).placeVisitorNumber).isEqualTo(2)
		assertThat(cardService.card(me, revisit).placeVisitorNumber).isEqualTo(2)
	}

	@Test
	@DisplayName("사진을 올렸으면 photoUrl이 /files/ 경로다")
	fun photoUrlWhenUploaded() {
		val me = fx.user()
		val p = fx.place("CAFE", "카페")
		val cid = fx.completion(me, p, at("2026-11-10T10:00:00"))
		jdbc.update("UPDATE completions SET photo_key = 'completions/card-test.jpg' WHERE id = ?", cid)

		assertThat(cardService.card(me, cid).photoUrl).endsWith("/files/completions/card-test.jpg")
	}

	@Test
	@DisplayName("없는 인증은 COMPLETION404, 남의 인증은 COMPLETION403")
	fun errors() {
		val me = fx.user()
		val other = fx.user()
		val p = fx.place("CAFE", "카페")
		val others = fx.completion(other, p, at("2026-11-10T10:00:00"))

		assertThatThrownBy { cardService.card(me, Long.MAX_VALUE) }
			.isInstanceOfSatisfying(BusinessException::class.java) {
				assertThat(it.errorCode).isEqualTo(CompletionErrorCode.COMPLETION_NOT_FOUND)
			}
		assertThatThrownBy { cardService.card(me, others) }
			.isInstanceOfSatisfying(BusinessException::class.java) {
				assertThat(it.errorCode).isEqualTo(CompletionErrorCode.NOT_MY_COMPLETION)
			}
	}
}
