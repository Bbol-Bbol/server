package com.bbolbbol.server.support

import org.springframework.jdbc.core.ConnectionCallback
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 행 잠금(SELECT ... FOR UPDATE)이 제 일을 하는지 확인하는 테스트 도우미. 스레드 둘을 동시에 출발시켜 우연히 겹치기를 바라지 않고 겹침을 직접 만든다
 * (요청 하나가 몇 밀리초에 끝나면 잠금이 없어도 차례로 처리돼 통과할 수 있다).
 *
 * 1. [run]은 holder를 쓰기 트랜잭션 안에서 실행하고 커밋하지 않은 채 열어 둔다(holder가 잡은 잠금과 쓴 내용이 커밋 전 상태로 남는다).
 * 2. 그동안 다른 스레드에서 contender를 실행한다. 잠금이 제 일을 하면 contender는 holder의 잠금을 기다리며 멈춘다.
 *    멈춘 것은 DB가 알려 주는 대기 세션으로 안다(H2는 INFORMATION_SCHEMA.SESSIONS의 BLOCKER_ID, PostgreSQL은 pg_stat_activity의 Lock 대기).
 * 3. contender가 끝났거나 잠금을 기다리는 것이 확인되면 holder를 커밋한다(기다리던 contender는 이어서 끝난다).
 *
 * 기다리는 것을 확인하자마자 커밋하므로 contender가 잠금을 기다리는 시간은 몇 밀리초다. H2는 잠금을 기다리는 한도가 기본 1초라서,
 * 정해 둔 시간만큼 잠금을 붙잡는 방식은 느린 PC에서 흔들린다.
 * holder는 리포지토리를 직접 부르는 코드이고(이 도우미의 트랜잭션에 참여한다), contender는 서비스나 HTTP 요청처럼 자기 트랜잭션을 여는 코드다.
 */
class RowLockContention(private val jdbc: JdbcTemplate, private val tx: TransactionTemplate) {

	/** holder와 contender의 결과, 그리고 contender가 holder의 잠금을 기다렸는지. */
	class Outcome<A, B>(val holder: A, val contender: B, val contenderWaited: Boolean)

	fun <A, B> run(holder: () -> A, contender: () -> B): Outcome<A, B> {
		// 다른 테스트가 남긴 대기 세션이 있으면 "contender가 기다린다"는 판정이 틀리므로 시작 전에 없어야 한다
		check(waitingSessions() == 0) { "이미 잠금을 기다리는 세션이 있다(다른 테스트가 남긴 것)" }
		val holderHoldsLocks = CountDownLatch(1)
		val commitHolder = CountDownLatch(1)
		val contenderFinished = AtomicBoolean(false)
		val pool = Executors.newFixedThreadPool(2)
		try {
			val holderFuture = pool.submit<A> {
				tx.execute {
					val value = holder()
					holderHoldsLocks.countDown()
					check(commitHolder.await(60, TimeUnit.SECONDS)) { "holder가 커밋해도 된다는 신호를 받지 못했다" }
					value
				}
			}
			// holder가 예외로 끝나면 latch가 풀리지 않으므로 그 예외를 바로 드러낸다
			while (!holderHoldsLocks.await(50, TimeUnit.MILLISECONDS)) {
				if (holderFuture.isDone) holderFuture.get()
			}
			val contenderFuture = pool.submit<B> {
				try {
					contender()
				} finally {
					contenderFinished.set(true)
				}
			}
			val waited = awaitContenderSettled(contenderFinished)
			commitHolder.countDown()
			val a = holderFuture.get(60, TimeUnit.SECONDS)
			val b = contenderFuture.get(60, TimeUnit.SECONDS)
			return Outcome(a, b, waited)
		} finally {
			commitHolder.countDown()
			pool.shutdownNow()
		}
	}

	/** contender가 끝났거나(false) 잠금을 기다리는 것이 보일 때(true)까지 기다린다. 둘 다 아니면 실패한다. */
	private fun awaitContenderSettled(finished: AtomicBoolean): Boolean {
		val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
		while (System.nanoTime() < deadline) {
			if (finished.get()) return false
			if (waitingSessions() > 0) return true
			Thread.sleep(5)
		}
		throw AssertionError("contender가 끝나지도, 잠금을 기다리지도 않았다")
	}

	/** 다른 세션의 잠금 때문에 멈춰 있는 세션의 수. */
	private fun waitingSessions(): Int = jdbc.queryForObject(waitingSessionsSql, Int::class.java)!!

	private val waitingSessionsSql: String by lazy {
		val product = jdbc.execute(ConnectionCallback { it.metaData.databaseProductName }) ?: ""
		if (product.contains("PostgreSQL", ignoreCase = true)) {
			"SELECT COUNT(*) FROM pg_stat_activity WHERE datname = current_database() AND wait_event_type = 'Lock'"
		} else {
			"SELECT COUNT(*) FROM INFORMATION_SCHEMA.SESSIONS WHERE BLOCKER_ID IS NOT NULL"
		}
	}
}
