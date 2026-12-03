package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.repository.InMemoryUserQuestRateLimitStore
import com.bbolbbol.server.domain.userquest.repository.RedisUserQuestRateLimitStore
import com.bbolbbol.server.domain.userquest.service.UserQuestRateLimiter
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.support.MutableClockConfig.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Profile
import org.springframework.core.env.Profiles
import org.springframework.core.env.StandardEnvironment
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 카카오 호출 제한의 저장소와 제한기(DB, Spring 없이). API로 확인하는 것은 [UserQuestRateLimitApiTest]다. */
class UserQuestRateLimitTest {

	private fun accepts(clazz: Class<*>, vararg active: String): Boolean {
		val env = StandardEnvironment()
		if (active.isNotEmpty()) env.setActiveProfiles(*active)
		val expressions = clazz.getAnnotation(Profile::class.java)?.value ?: return true
		return env.acceptsProfiles(Profiles.of(*expressions))
	}

	@Test
	@DisplayName("저장소: 첫 호출부터 1분 창이 시작되고 창은 늘어나지 않으며, 창이 끝나면 다시 1부터 센다. 키마다 따로 센다")
	fun inMemoryWindow() {
		val clock = MutableClock()
		val store = InMemoryUserQuestRateLimitStore(clock)
		val window = Duration.ofMinutes(1)
		assertThat(store.increment("a", window)).isEqualTo(1)
		clock.setInstant(clock.instant().plusSeconds(59))
		assertThat(store.increment("a", window)).isEqualTo(2)
		assertThat(store.increment("b", window)).isEqualTo(1)
		clock.setInstant(clock.instant().plusSeconds(1)) // 첫 호출에서 정확히 1분
		assertThat(store.increment("a", window)).isEqualTo(1)
		assertThat(store.increment("b", window)).isEqualTo(2) // b의 창은 59초에 시작했다
	}

	@Test
	@DisplayName("저장소: 동시에 세어도 값이 빠지거나 겹치지 않는다(원자적)")
	fun inMemoryIsAtomic() {
		val store = InMemoryUserQuestRateLimitStore(MutableClock())
		val pool = Executors.newFixedThreadPool(8)
		val start = CountDownLatch(1)
		val seen = Collections.synchronizedList(mutableListOf<Long>())
		repeat(200) { pool.submit { start.await(); seen += store.increment("k", Duration.ofMinutes(1)) } }
		start.countDown()
		pool.shutdown()
		assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue()
		assertThat(seen.sorted()).isEqualTo((1L..200L).toList())
	}

	@Test
	@DisplayName("제한기: 장소 검색은 분당 30회, 카카오 장소 확인은 분당 10회까지 되고 그다음은 USERQUEST4291이다. 사용자와 종류마다 따로 센다")
	fun limiter() {
		val clock = MutableClock()
		val limiter = UserQuestRateLimiter(InMemoryUserQuestRateLimitStore(clock), placeSearchPerMinute = 30, placeVerifyPerMinute = 10)
		repeat(30) { limiter.reservePlaceSearch(1) }
		assertThatThrownBy { limiter.reservePlaceSearch(1) }
			.isInstanceOfSatisfying(BusinessException::class.java) {
				assertThat(it.errorCode.code).isEqualTo("USERQUEST4291")
				assertThat(it.errorCode.status.value()).isEqualTo(429)
			}
		limiter.reservePlaceSearch(2) // 다른 사용자
		repeat(10) { limiter.reservePlaceVerify(1) } // 같은 사용자라도 확인은 따로 센다
		assertThatThrownBy { limiter.reservePlaceVerify(1) }.isInstanceOf(BusinessException::class.java)
		clock.setInstant(clock.instant().plus(UserQuestRateLimiter.WINDOW))
		limiter.reservePlaceSearch(1)
		limiter.reservePlaceVerify(1)
	}

	@Test
	@DisplayName("인메모리 저장소는 local, test에서만, Redis 저장소는 그 밖에서만 만들어진다")
	fun profiles() {
		for (p in listOf("local", "test")) {
			assertThat(accepts(InMemoryUserQuestRateLimitStore::class.java, p)).`as`("in-memory $p").isTrue()
			assertThat(accepts(RedisUserQuestRateLimitStore::class.java, p)).`as`("redis $p").isFalse()
		}
		for (p in listOf("prod", "mysql")) {
			assertThat(accepts(InMemoryUserQuestRateLimitStore::class.java, p)).`as`("in-memory $p").isFalse()
			assertThat(accepts(RedisUserQuestRateLimitStore::class.java, p)).`as`("redis $p").isTrue()
		}
		assertThat(accepts(RedisUserQuestRateLimitStore::class.java)).`as`("redis no profile").isTrue()
	}
}
