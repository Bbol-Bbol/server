package com.bbolbbol.server.domain.user.service

import com.bbolbbol.server.domain.user.dto.ProfileColorPolicy
import com.bbolbbol.server.domain.user.exception.UserErrorCode
import com.bbolbbol.server.domain.user.repository.UserRepository
import com.bbolbbol.server.global.error.BusinessException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.Locale

/**
 * 프로필(발바닥 아이콘의 바탕색) 변경. 아이콘 그림과 고를 수 있는 색 목록은 앱에 있고, 서버는 사용자가 고른 색 값 하나를 저장했다가 돌려준다.
 *
 * 프로필 컬럼은 엔티티 저장이 아니라 UserRepository의 전용 UPDATE로만 바꾼다. 닉네임 변경과 온보딩 저장은 읽어 둔 엔티티로
 * 사용자 행 전체를 다시 쓰므로, 앱이 프로필 화면에서 닉네임과 색을 같이 보내도 방금 바꾼 색이 옛 값으로 덮이지 않게 하려는 것이다.
 */
@Service
class UserProfileService internal constructor(
	private val userRepository: UserRepository,
) {

	/**
	 * 프로필 색을 바꾸고 저장된 값(대문자)을 돌려준다. 형식(`#RRGGBB`)이 틀린 요청은 요청 검증(ProfileUpdateRequest)이 COMMON400으로 거른다.
	 * 활성 사용자의 색만 바꾸는 UPDATE 한 문장이라, 탈퇴와 동시에 요청하면(또는 없는 사용자면) 바뀐 행이 없어 USER404다.
	 */
	@Transactional
	fun changeColor(userId: Long, color: String): String {
		// 요청 검증을 거치지 않고 이 메서드를 직접 부르는 실수로 형식이 아닌 값이 저장되지 않게 한 번 더 막는다(메시지에 값은 넣지 않는다)
		require(ProfileColorPolicy.isValidFormat(color)) { ProfileColorPolicy.FORMAT_MESSAGE }
		val normalized = color.uppercase(Locale.ROOT)
		if (userRepository.updateProfileColor(userId, normalized) == 0) throw BusinessException(UserErrorCode.USER_NOT_FOUND)
		return normalized
	}
}
