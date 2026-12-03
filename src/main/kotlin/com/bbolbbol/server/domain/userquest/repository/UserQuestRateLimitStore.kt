package com.bbolbbol.server.domain.userquest.repository

import java.time.Duration

/**
 * 사용자 퀘스트의 카카오 호출 제한 카운터 포트(키 하나당 카운터, Redis 운영, 인메모리 local/test).
 * 고정 창 방식이다: 첫 호출 때 창이 시작되고 window가 지나면 카운터가 사라진다. auth의 LoginFailureStore와 같은 방식이지만
 * 도메인 경계를 넘지 않으려고 따로 둔다(키 접두어도 다르다).
 */
interface UserQuestRateLimitStore {

	/** 호출을 1 늘린다. 첫 호출이면 window 동안 유지되는 창을 시작한다. 늘어난 값을 돌려준다(원자적). */
	fun increment(key: String, window: Duration): Long
}
