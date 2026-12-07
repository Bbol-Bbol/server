package com.bbolbbol.server.domain.auth.service

import com.bbolbbol.server.domain.auth.exception.AuthErrorCode
import com.bbolbbol.server.domain.auth.repository.LoginFailureStore
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * NOT IN SPEC: 명세에 없는 로그인 시도 제한(AUTH429). 두 가지를 함께 센다. 둘 중 하나라도 넘으면 그 창이 끝날 때까지 막는다.
 * - IP별: 1분 안에 maxFailures번(기본 10) 실패. 한 곳에서 여러 계정을 두드리는 것을 막는다.
 * - 계정(이메일)별: 15분 안에 maxAccountFailures번(기본 30) 실패. IP를 바꿔 가며 한 계정을 노리는 것을 막는다.
 * 실패만 센다: 성공한 시도는 자기 몫(선점한 1회)만 되돌리고, 앞선 실패는 지우지 않는다.
 *
 * 주의(나중에 직접 만들 때):
 * - IP는 호출하는 쪽이 서블릿 remoteAddr만으로 넘긴다. X-Forwarded-For는 클라이언트가 마음대로 쓸 수 있어서 믿지 않는다.
 *   그 결과 리버스 프록시 뒤에서는 모든 사용자가 프록시 IP 하나로 보여 서로를 잠글 수 있다. 배포 구조가 정해지면
 *   신뢰할 프록시 목록과 함께 다시 정해야 한다.
 * - 계정별 제한은 남이 일부러 틀려서 그 계정을 15분 동안 잠글 수 있다는 대가가 있다(계정 잠금 DoS). 그래서 IP보다 넉넉하게 두고,
 *   잠금은 영구가 아니라 창이 끝나면 풀린다. 잠긴 계정에 대한 시도는 비밀번호를 검사하지 않으므로 그 IP의 실패로 세지 않는다.
 * - 계정 키는 정규화한 이메일(trim + lowercase)이라 표기를 바꿔 피할 수 없다. 없는 이메일도 똑같이 세서 존재 여부가 드러나지 않는다.
 * - IPv6는 /64 단위로 묶지 않으면 한 사용자가 주소를 바꿔 가며 우회할 수 있다.
 */
@Component
class LoginRateLimiter(
	private val store: LoginFailureStore,
	@Value("\${bbolbbol.auth.login-max-failures:10}") private val maxFailures: Int,
	@Value("\${bbolbbol.auth.login-max-account-failures:30}") private val maxAccountFailures: Int,
) {

	/**
	 * 비밀번호 검사 "전에" IP와 계정 몫으로 시도 1회씩을 원자적으로 선점한다. 늘어난 값이 한도를 넘으면 AUTH429(맞는 비밀번호도 거절).
	 * 확인 후 기록하는 방식(check, then record)은 BCrypt가 도는 동안 동시 요청이 모두 통과해서 우회된다.
	 * 성공하면 recordSuccess가 이 선점만 되돌리므로 결과적으로 실패만 센다(창 안에서 한도만큼 실패까지 허용, 그다음 시도부터 거절).
	 * IP에서 막히면 계정은 건드리지 않고, 계정에서 막히면 IP 몫을 되돌린다(비밀번호를 검사하지 않은 시도이므로).
	 */
	fun reserveAttempt(ip: String, email: String) {
		if (store.increment(ip, WINDOW) > maxFailures) throw BusinessException(AuthErrorCode.TOO_MANY_LOGIN_ATTEMPTS)
		if (store.increment(accountKey(email), ACCOUNT_WINDOW) > maxAccountFailures) {
			store.release(ip)
			throw BusinessException(AuthErrorCode.TOO_MANY_LOGIN_ATTEMPTS)
		}
	}

	/** 성공한 시도는 세지 않는다: [reserveAttempt]로 선점한 1회씩만 되돌린다. 앞선 실패는 창이 끝날 때까지 남는다. */
	fun recordSuccess(ip: String, email: String) {
		store.release(ip)
		store.release(accountKey(email))
	}

	/** IP 키와 겹치지 않도록 접두사를 붙인다. */
	private fun accountKey(email: String) = ACCOUNT_PREFIX + UserService.normalizeEmail(email)

	companion object {
		val WINDOW: Duration = Duration.ofMinutes(1)
		val ACCOUNT_WINDOW: Duration = Duration.ofMinutes(15)
		private const val ACCOUNT_PREFIX = "email:"
	}
}
