package com.bbolbbol.server.domain.auth

import com.bbolbbol.server.domain.auth.repository.InMemoryRefreshTokenStore
import com.bbolbbol.server.domain.auth.repository.RedisRefreshTokenStore
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.context.annotation.Profile
import org.springframework.core.env.Profiles
import org.springframework.core.env.StandardEnvironment
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.ValueOperations
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class RefreshTokenStoreTest {

	class MutableClock(var now: Instant = Instant.parse("2026-11-10T00:00:00Z")) : Clock() {
		override fun getZone(): ZoneId = ZoneId.of("Asia/Seoul")
		override fun withZone(zone: ZoneId): Clock = this
		override fun instant(): Instant = now
	}

	@Test
	@DisplayName("인메모리: 저장/조회/삭제, 사용자당 1개(덮어쓰기), TTL 지나면 만료")
	fun inMemory() {
		val clock = MutableClock()
		val store = InMemoryRefreshTokenStore(clock)
		store.save(1L, "h1", Duration.ofDays(14))
		assertThat(store.find(1L)).isEqualTo("h1")
		store.save(1L, "h2", Duration.ofDays(14))
		assertThat(store.find(1L)).isEqualTo("h2")
		assertThat(store.find(2L)).isNull()
		clock.now = clock.now.plus(Duration.ofDays(14)).minusSeconds(1)
		assertThat(store.find(1L)).isNotNull()
		clock.now = clock.now.plusSeconds(1)
		assertThat(store.find(1L)).isNull()
		store.save(3L, "h3", Duration.ofDays(14))
		store.delete(3L)
		assertThat(store.find(3L)).isNull()
	}

	@Test
	@Suppress("UNCHECKED_CAST")
	@DisplayName("Redis 구현: 키 refresh:{userId}, TTL 전달, 조회, 삭제")
	fun redis() {
		val redis = mock(StringRedisTemplate::class.java)
		val ops = mock(ValueOperations::class.java) as ValueOperations<String, String>
		`when`(redis.opsForValue()).thenReturn(ops)
		`when`(ops.get("refresh:5")).thenReturn("hash5")
		val store = RedisRefreshTokenStore(redis, MutableClock())

		store.save(5L, "hash5", Duration.ofDays(14))
		verify(ops).set("refresh:5", "hash5", Duration.ofDays(14))
		verify(redis).delete("refresh-recent:5") // 로그인으로 교체하면 유예 중인 옛 토큰도 버린다
		assertThat(store.find(5L)).isEqualTo("hash5")
		assertThat(store.find(6L)).isNull()
		store.delete(5L)
		verify(redis).delete(listOf("refresh:5", "refresh-recent:5"))
	}

	@Test
	@DisplayName("프로파일 선택: Redis는 local/test 제외 전부, 인메모리는 local/test만")
	fun profileExpressions() {
		val redisProfile = Profiles.of("!local & !test")
		val memoryProfile = Profiles.of("local | test")
		for (p in listOf("mysql", "prod", "")) {
			val env = StandardEnvironment()
			if (p.isNotEmpty()) env.setActiveProfiles(p)
			assertThat(env.acceptsProfiles(redisProfile)).isTrue()
			assertThat(env.acceptsProfiles(memoryProfile)).isFalse()
		}
		for (p in listOf("local", "test")) {
			val env = StandardEnvironment()
			env.setActiveProfiles(p)
			assertThat(env.acceptsProfiles(redisProfile)).isFalse()
			assertThat(env.acceptsProfiles(memoryProfile)).isTrue()
		}
		// 어노테이션이 위 표현식을 쓰는지 고정
		assertThat(RedisRefreshTokenStore::class.java.getAnnotation(Profile::class.java).value)
			.containsExactly("!local & !test")
		assertThat(InMemoryRefreshTokenStore::class.java.getAnnotation(Profile::class.java).value)
			.containsExactly("local | test")
	}
}
