package com.bbolbbol.server.domain.user.repository

import com.bbolbbol.server.domain.user.entity.User
import com.bbolbbol.server.domain.user.entity.UserStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

/** internal: 다른 도메인은 UserService만 쓴다. */
internal interface UserRepository : JpaRepository<User, Long> {

	fun findByEmail(email: String): User?

	/** 탈퇴하면 kakao_id를 비우므로 값이 있으면 활성 사용자다. */
	fun findByKakaoId(kakaoId: String): User?

	fun existsByEmail(email: String): Boolean

	fun existsByNicknameIgnoreCase(nickname: String): Boolean

	fun existsByIdAndStatus(id: Long, status: UserStatus): Boolean

	fun findAllByIdIn(ids: Collection<Long>): List<User>

	// ---- 프로필 색·사진: 엔티티에서는 읽기 전용이고 아래 전용 UPDATE로만 바꾼다(User.profileColor 설명 참고).
	// 수정 쿼리는 호출하는 쪽의 쓰기 트랜잭션 안에서 불러야 한다.

	/** 활성 사용자의 프로필 색만 바꾼다. 반환값 0이면 탈퇴했거나 없는 사용자다. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query(
		"update User u set u.profileColor = :color where u.id = :id " +
			"and u.status = com.bbolbbol.server.domain.user.entity.UserStatus.ACTIVE",
	)
	fun updateProfileColor(@Param("id") id: Long, @Param("color") color: String): Int

	/** 프로필 색을 지운다(탈퇴 처리용). 상태는 보지 않는다. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update User u set u.profileColor = null where u.id = :id")
	fun clearProfileColor(@Param("id") id: Long): Int

	/**
	 * 사용자 행을 잠그고 읽는다(SELECT ... FOR UPDATE). 프로필 사진 key를 바꾸는 흐름(올리기, 지우기, 탈퇴 정리)이
	 * 한 사용자에 대해 한 번에 하나씩만 돌게 한다. 반드시 쓰기 트랜잭션에서 부른다
	 * (읽기 전용 트랜잭션에서는 PostgreSQL이 거절하는데 H2는 통과시켜서 테스트가 잡지 못한다).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select u from User u where u.id = :id")
	fun findByIdForUpdate(@Param("id") id: Long): User?

	/** 프로필 사진 key를 바꾼다. 상태 확인과 옛 파일 정리는 [findByIdForUpdate]로 행을 잠근 호출 쪽이 한다. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update User u set u.profileImageKey = :key where u.id = :id")
	fun updateProfileImageKey(@Param("id") id: Long, @Param("key") key: String): Int

	/** 프로필 사진 key를 지운다(사진 지우기, 탈퇴 정리). [updateProfileImageKey]처럼 행을 잠근 호출 쪽이 부른다. */
	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update User u set u.profileImageKey = null where u.id = :id")
	fun clearProfileImageKey(@Param("id") id: Long): Int

	/** 탈퇴했는데 프로필 사진 key가 남은 사용자(탈퇴 정리가 끝나지 않은 사용자). 재정리 점검용. */
	@Query(
		"select u.id from User u where u.status = com.bbolbbol.server.domain.user.entity.UserStatus.WITHDRAWN " +
			"and u.profileImageKey is not null order by u.id",
	)
	fun findWithdrawnIdsWithProfileImage(): List<Long>
}
