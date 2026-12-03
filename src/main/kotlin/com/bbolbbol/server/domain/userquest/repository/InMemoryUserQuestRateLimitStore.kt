package com.bbolbbol.server.domain.userquest.repository

import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** local, test 프로파일용 인메모리 구현. 창 만료는 Clock 기준이다. 끝난 창은 다음에 그 키를 셀 때나 창이 많이 쌓였을 때 지운다. */
@Component
@Profile("local | test")
class InMemoryUserQuestRateLimitStore(
	private val clock: Clock,
) : UserQuestRateLimitStore {

	private class Window(var count: Long, val endsAt: Instant)

	private val windows = HashMap<String, Window>()

	@Synchronized
	override fun increment(key: String, window: Duration): Long {
		val now = clock.instant()
		if (windows.size >= PURGE_THRESHOLD) windows.values.removeIf { !now.isBefore(it.endsAt) }
		val current = windows[key]?.takeIf { now.isBefore(it.endsAt) } ?: Window(0, now.plus(window)).also { windows[key] = it }
		current.count++
		return current.count
	}

	/** 테스트 정리용. */
	@Synchronized
	fun clearAll() = windows.clear()

	private companion object {
		const val PURGE_THRESHOLD = 10_000
	}
}
