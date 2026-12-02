package com.bbolbbol.server.domain.user

import com.bbolbbol.server.domain.place.repository.PlaceCategoryRepository
import com.bbolbbol.server.domain.place.repository.PlaceRepository
import com.bbolbbol.server.domain.user.entity.AgeGroup
import com.bbolbbol.server.domain.user.entity.Gender
import com.bbolbbol.server.domain.user.repository.UserRepository
import com.bbolbbol.server.domain.user.service.UserService
import com.bbolbbol.server.support.DbFixture
import com.bbolbbol.server.support.RowLockContention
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
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * users의 프로필 컬럼(V700)과 전용 UPDATE, 행 잠금 조회 확인(H2). 컨텍스트가 뜨면 Hibernate validate(엔티티와 DDL 일치)도 통과한 것이다.
 * 제약 위반과 잠금 대기를 실제로 일으키므로 테스트 트랜잭션을 쓰지 않고 [DbFixture]가 만든 사용자를 지운다.
 */
@SpringBootTest
@ActiveProfiles("test")
class UserProfileRepositoryTest {

	// UserRepository가 internal이라 공개 프로퍼티로 둘 수 없다
	@Autowired private lateinit var users: UserRepository
	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var tx: TransactionTemplate
	@Autowired lateinit var userService: UserService
	@Autowired lateinit var places: PlaceRepository
	@Autowired lateinit var categories: PlaceCategoryRepository

	private lateinit var fx: DbFixture
	private lateinit var contention: RowLockContention
	private var userId = 0L

	@BeforeEach
	fun setUp() {
		fx = DbFixture(jdbc, userService, places, categories)
		contention = RowLockContention(jdbc, tx)
		userId = fx.user("프로필주인")
	}

	@AfterEach
	fun cleanUp() = fx.cleanUp()

	private fun column(id: Long, name: String): Any? = jdbc.queryForMap("SELECT $name FROM users WHERE id = ?", id)[name]

	private fun color(id: Long = userId) = column(id, "profile_color") as String?

	private fun imageKey(id: Long = userId) = column(id, "profile_image_key") as String?

	private fun setColor(id: Long, value: String): Int = tx.execute { users.updateProfileColor(id, value) }

	private fun setImageKey(id: Long, value: String): Int = tx.execute { users.updateProfileImageKey(id, value) }

	/** 다른 요청이 한 일을 흉내 낸다: 다른 스레드에서 자기 트랜잭션으로 실행하고 끝날 때까지 기다린다. */
	private fun <T> inOtherThread(block: () -> T): T {
		val pool = Executors.newSingleThreadExecutor()
		try {
			return pool.submit<T> { block() }.get(30, TimeUnit.SECONDS)
		} finally {
			pool.shutdownNow()
		}
	}

	@Test
	@DisplayName("새 사용자는 프로필 색과 사진 key가 NULL이고 엔티티로도 null로 읽힌다")
	fun newUserHasNoProfile() {
		assertThat(color()).isNull()
		assertThat(imageKey()).isNull()
		val user = users.findById(userId).orElseThrow()
		assertThat(user.profileColor).isNull()
		assertThat(user.profileImageKey).isNull()
	}

	@Test
	@DisplayName("색 UPDATE는 활성 사용자의 한 행만 바꾼다: 탈퇴했거나 없는 사용자는 0행이고 다른 사용자와 다른 컬럼은 그대로다")
	fun updateColorOnlyForActiveUser() {
		val other = fx.user("다른사람")
		val withdrawn = fx.user("떠난사람", withdrawn = true)
		val before = jdbc.queryForMap("SELECT email, nickname, status, onboarding_completed, profile_image_key FROM users WHERE id = ?", userId)

		assertThat(setColor(userId, "#DCEAFF")).isEqualTo(1)
		assertThat(color()).isEqualTo("#DCEAFF")
		assertThat(users.findById(userId).orElseThrow().profileColor).isEqualTo("#DCEAFF")
		// 다시 바꾸는 데 제한이 없다
		assertThat(setColor(userId, "#FFE4B5")).isEqualTo(1)
		assertThat(color()).isEqualTo("#FFE4B5")

		assertThat(setColor(withdrawn, "#DCEAFF")).isZero()
		assertThat(color(withdrawn)).isNull()
		assertThat(setColor(987654321L, "#DCEAFF")).isZero()

		assertThat(color(other)).isNull()
		assertThat(jdbc.queryForMap("SELECT email, nickname, status, onboarding_completed, profile_image_key FROM users WHERE id = ?", userId))
			.isEqualTo(before)
	}

	@Test
	@DisplayName("색 지우기는 상태와 상관없이 그 사용자의 색만 NULL로 만든다(탈퇴 처리용)")
	fun clearColor() {
		val other = fx.user("다른사람")
		setColor(userId, "#DCEAFF")
		setColor(other, "#FFE4B5")
		jdbc.update("UPDATE users SET status = 'WITHDRAWN' WHERE id = ?", userId)

		assertThat(tx.execute { users.clearProfileColor(userId) }).isEqualTo(1)
		assertThat(color()).isNull()
		assertThat(color(other)).isEqualTo("#FFE4B5")
		assertThat(tx.execute { users.clearProfileColor(987654321L) }).isZero()
	}

	@Test
	@DisplayName("엔티티 저장은 프로필 컬럼을 쓰지 않는다: 먼저 읽어 둔 엔티티로 닉네임을 바꿔 저장해도 그 사이 넣은 색과 사진 key가 남는다")
	fun staleEntitySaveKeepsColorAndKey() {
		// 닉네임 변경(UserService.changeNickname)과 같은 모양: 트랜잭션 없이 읽은 엔티티를 고쳐 saveAndFlush 한다
		val stale = users.findById(userId).orElseThrow()
		assertThat(stale.profileColor).isNull()
		setColor(userId, "#DCEAFF")
		setImageKey(userId, KEY_A)

		stale.changeNickname("바뀐닉네임", NOW)
		users.saveAndFlush(stale)

		assertThat(column(userId, "nickname")).isEqualTo("바뀐닉네임")
		assertThat(color()).isEqualTo("#DCEAFF")
		assertThat(imageKey()).isEqualTo(KEY_A)
	}

	@Test
	@DisplayName("반대 방향도 같다: 값이 있을 때 읽어 둔 엔티티를 저장해도 그 사이 바꾸거나 지운 값이 옛 값으로 되돌아가지 않는다")
	fun staleEntitySaveDoesNotRestoreOldValues() {
		setColor(userId, "#DCEAFF")
		setImageKey(userId, KEY_A)
		val stale = users.findById(userId).orElseThrow()
		assertThat(stale.profileColor).isEqualTo("#DCEAFF")
		assertThat(stale.profileImageKey).isEqualTo(KEY_A)

		setColor(userId, "#FFE4B5")
		tx.execute { users.clearProfileImageKey(userId) }
		stale.changeNickname("또바뀐닉", NOW)
		users.saveAndFlush(stale)

		assertThat(column(userId, "nickname")).isEqualTo("또바뀐닉")
		assertThat(color()).isEqualTo("#FFE4B5")
		assertThat(imageKey()).isNull()
	}

	@Test
	@DisplayName("트랜잭션 안에서 읽은 엔티티도 같다: 온보딩 저장처럼 읽고 고쳐 저장하는 사이에 다른 요청이 넣은 색과 사진 key가 남는다")
	fun managedEntitySaveKeepsColorAndKey() {
		tx.execute {
			val user = users.findById(userId).orElseThrow()
			inOtherThread {
				setColor(userId, "#DCEAFF")
				setImageKey(userId, KEY_A)
			}
			user.applyOnboarding(AgeGroup.TWENTIES, Gender.FEMALE)
			user.completeOnboarding()
			users.saveAndFlush(user)
		}

		assertThat(column(userId, "age_group")).isEqualTo("TWENTIES")
		assertThat(color()).isEqualTo("#DCEAFF")
		assertThat(imageKey()).isEqualTo(KEY_A)
	}

	@Test
	@DisplayName("사진 key 쓰기와 지우기는 그 사용자만 바꾸고 엔티티로 읽힌다. 없는 사용자는 0행이다")
	fun writeAndClearImageKey() {
		val other = fx.user("다른사람")
		setImageKey(other, KEY_B)

		assertThat(setImageKey(userId, KEY_A)).isEqualTo(1)
		assertThat(imageKey()).isEqualTo(KEY_A)
		assertThat(users.findById(userId).orElseThrow().profileImageKey).isEqualTo(KEY_A)
		assertThat(setImageKey(987654321L, "profiles/no-such-user.jpg")).isZero()

		assertThat(tx.execute { users.clearProfileImageKey(userId) }).isEqualTo(1)
		assertThat(imageKey()).isNull()
		assertThat(users.findById(userId).orElseThrow().profileImageKey).isNull()
		assertThat(imageKey(other)).isEqualTo(KEY_B)
		assertThat(tx.execute { users.clearProfileImageKey(987654321L) }).isZero()
	}

	@Test
	@DisplayName("같은 사진 key를 두 사용자에게 넣으면 유니크 위반이고 제약 이름이 예외에 담긴다. NULL은 여러 사용자가 가질 수 있다")
	fun imageKeyIsUnique() {
		val other = fx.user("다른사람")
		assertThat(imageKey()).isNull()
		assertThat(imageKey(other)).isNull()

		setImageKey(userId, KEY_A)
		val e = assertThrows<DataIntegrityViolationException> { setImageKey(other, KEY_A) }
		assertThat(e.message).containsIgnoringCase("uk_users_profile_image_key")
		assertThat(imageKey(other)).isNull()
		// 같은 사용자에게 같은 key를 다시 넣는 것은 위반이 아니다
		assertThat(setImageKey(userId, KEY_A)).isEqualTo(1)
	}

	@Test
	@DisplayName("잠금 조회는 쓰기 트랜잭션에서 그 사용자의 지금 값을 읽고, 없는 사용자는 null이다")
	fun findForUpdateReadsCurrentRow() {
		setColor(userId, "#DCEAFF")
		setImageKey(userId, KEY_A)

		val read = tx.execute {
			val user = users.findByIdForUpdate(userId)!!
			Triple(user.id, user.profileColor, user.profileImageKey)
		}
		assertThat(read).isEqualTo(Triple(userId, "#DCEAFF", KEY_A))
		assertThat(tx.execute { users.findByIdForUpdate(987654321L) }).isNull()
	}

	@Test
	@DisplayName("잠금 조회는 행을 잠근다: 다른 트랜잭션의 잠금 조회는 앞 트랜잭션이 끝날 때까지 기다렸다가 그 트랜잭션이 커밋한 값을 읽는다")
	fun findForUpdateSerializesSameUser() {
		val r = contention.run(
			holder = {
				users.findByIdForUpdate(userId)
				users.updateProfileImageKey(userId, KEY_A)
			},
			contender = { tx.execute { users.findByIdForUpdate(userId)!!.profileImageKey } },
		)
		assertThat(r.contenderWaited).describedAs("두 번째 잠금 조회가 첫 트랜잭션의 잠금을 기다렸다").isTrue()
		assertThat(r.contender).describedAs("기다린 쪽은 앞 트랜잭션이 커밋한 key를 읽는다").isEqualTo(KEY_A)
	}

	@Test
	@DisplayName("잠금은 그 사용자의 행에만 걸린다: 다른 사용자의 잠금 조회와 UPDATE는 기다리지 않는다")
	fun findForUpdateDoesNotBlockOtherUsers() {
		val other = fx.user("다른사람")
		val r = contention.run(
			holder = { users.findByIdForUpdate(userId) },
			contender = {
				tx.execute {
					users.findByIdForUpdate(other)
					users.updateProfileImageKey(other, KEY_B)
				}
			},
		)
		assertThat(r.contenderWaited).describedAs("다른 사용자의 행은 잠기지 않았다").isFalse()
		assertThat(r.contender).isEqualTo(1)
		assertThat(imageKey(other)).isEqualTo(KEY_B)
	}

	@Test
	@DisplayName("재정리 대상 조회: 탈퇴했고 사진 key가 남은 사용자만 id순으로 나온다")
	fun withdrawnUsersWithImage() {
		val withdrawnWithImage = fx.user("탈퇴사진", withdrawn = true)
		val anotherWithdrawnWithImage = fx.user("탈퇴사진2", withdrawn = true)
		val withdrawnWithoutImage = fx.user("탈퇴만", withdrawn = true)
		setImageKey(userId, KEY_A) // 활성 사용자의 사진은 대상이 아니다
		setImageKey(withdrawnWithImage, KEY_B)
		setImageKey(anotherWithdrawnWithImage, KEY_C)

		// 다른 테스트 클래스가 남긴 사용자가 있어도 흔들리지 않게 이 테스트가 만든 사용자만 본다
		val mine = setOf(userId, withdrawnWithImage, anotherWithdrawnWithImage, withdrawnWithoutImage)
		assertThat(users.findWithdrawnIdsWithProfileImage().filter { it in mine })
			.containsExactly(withdrawnWithImage, anotherWithdrawnWithImage)

		tx.execute { users.clearProfileImageKey(withdrawnWithImage) }
		assertThat(users.findWithdrawnIdsWithProfileImage().filter { it in mine }).containsExactly(anotherWithdrawnWithImage)
	}

	private companion object {
		val NOW: LocalDateTime = LocalDateTime.of(2026, 11, 10, 12, 0)
		const val KEY_A = "profiles/11111111-1111-4111-8111-111111111111.jpg"
		const val KEY_B = "profiles/22222222-2222-4222-8222-222222222222.jpg"
		const val KEY_C = "profiles/33333333-3333-4333-8333-333333333333.jpg"
	}
}
