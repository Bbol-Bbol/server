package com.bbolbbol.server.domain.user.service

import com.bbolbbol.server.domain.user.dto.ProfileColorPolicy
import com.bbolbbol.server.domain.user.entity.User
import com.bbolbbol.server.domain.user.entity.UserStatus
import com.bbolbbol.server.domain.user.exception.UserErrorCode
import com.bbolbbol.server.domain.user.repository.UserRepository
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.FileErrorCode
import com.bbolbbol.server.global.infra.storage.BytesMultipartFile
import com.bbolbbol.server.global.infra.storage.FileStorage
import com.bbolbbol.server.global.infra.storage.PhotoSanitizer
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.util.Locale

/**
 * 프로필(발바닥 아이콘의 바탕색, 프로필 사진) 변경. 아이콘 그림과 고를 수 있는 색 목록은 앱에 있고, 서버는 사용자가 고른 색 값 하나와
 * 올린 사진을 저장했다가 돌려준다.
 *
 * 프로필 컬럼은 엔티티 저장이 아니라 UserRepository의 전용 UPDATE로만 바꾼다. 닉네임 변경과 온보딩 저장은 읽어 둔 엔티티로
 * 사용자 행 전체를 다시 쓰므로, 앱이 프로필 화면에서 닉네임·색·사진을 같이 보내도 방금 바꾼 색과 사진이 옛 값으로 덮이지 않게 하려는 것이다.
 *
 * 프로필 사진은 파일을 FileStorage에 두고 그 key를 users.profile_image_key에 저장한다. key를 바꾸는 흐름은 셋(올리기, 지우기, 탈퇴 정리)이고
 * 모두 [changeImageKey] 한 루틴을 쓴다. 로그에는 파일 key를 남기지 않고 사용자 id와 예외 종류만 남긴다.
 */
@Service
class UserProfileService internal constructor(
	private val userRepository: UserRepository,
	private val fileStorage: FileStorage,
	private val tx: TransactionTemplate,
) {

	/** 재정리 점검 결과: 대상 사용자 수, 정리를 끝낸 수, 끝내지 못한 수. */
	data class CleanupSummary(val checked: Int, val cleaned: Int, val incomplete: Int)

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

	/** 저장 key로 클라이언트에 내려줄 사진 주소를 만든다. 사진이 없으면(key가 null) null. */
	fun imageUrl(key: String?): String? = key?.let(fileStorage::url)

	/**
	 * 프로필 사진 올리기. 이미 있으면 바꾼다. 새 사진의 주소(`/files/profiles/....jpg`)를 돌려준다.
	 * 검사 순서: FILE413(크기) -> FILE4001(형식, 이미지가 아님)·FILE503(디코딩 한도) -> USER404(탈퇴와 동시에 요청).
	 * 파트 누락과 서블릿 한도 초과는 컨트롤러 앞단(GlobalExceptionHandler)이 먼저 처리한다.
	 *
	 * - 파일은 디코딩해서 실제 이미지인지 확인하고 메타데이터(EXIF)를 버린 JPEG로 다시 저장한다([PhotoSanitizer]). 긴 변은 [IMAGE_MAX_SIDE]px 이하로 줄인다.
	 * - 정제(디코딩)는 트랜잭션 밖에서 한다. 오래 걸릴 수 있는 일을 DB 연결과 행 잠금을 잡은 채 하지 않는다.
	 * - 새 파일을 먼저 저장하고 key를 바꾼다. 저장한 뒤 어떤 이유로든 실패하면 새 파일을 지우고 예외를 다시 던진다(고아 파일 방지).
	 * - 사진을 바꾸면 주소가 바뀐다(key가 난수다). 앱의 사진 캐시가 주소 기준이라 맞는 동작이다.
	 */
	fun uploadImage(userId: Long, file: MultipartFile): String {
		if (file.size > PhotoSanitizer.MAX_BYTES) throw BusinessException(FileErrorCode.FILE_TOO_LARGE)
		val clean = PhotoSanitizer.sanitize(file.bytes, file.contentType, IMAGE_MAX_SIDE, FileErrorCode.PROCESSING_BUSY)
		val newKey = storeFile(clean)
		try {
			if (!changeImageKey(userId, UserStatus.ACTIVE, newKey)) throw BusinessException(UserErrorCode.USER_NOT_FOUND)
		} catch (e: Throwable) {
			try {
				fileStorage.delete(newKey)
			} catch (cleanup: Exception) {
				log.error("프로필 사진 변경 실패 뒤 새 파일을 지우지 못했다(파일이 남는다): userId={}, {}", userId, describe(cleanup))
			}
			throw e
		}
		return fileStorage.url(newKey)
	}

	/** 프로필 사진 지우기. 사진이 없어도 성공이고 여러 번 불러도 같다. 탈퇴와 동시에 요청하면 USER404. */
	fun deleteImage(userId: Long) {
		if (!changeImageKey(userId, UserStatus.ACTIVE, null)) throw BusinessException(UserErrorCode.USER_NOT_FOUND)
	}

	/**
	 * 탈퇴한 사용자의 프로필 사진 정리: 파일을 지우고 key를 뗀다. 정리했거나 지울 사진이 없었으면 true이고 여러 번 불러도 같다.
	 * 안전장치: 탈퇴한 사용자가 아니면(없는 사용자 포함) 아무것도 하지 않고 false다(실수로 활성 사용자의 사진을 지우지 않게).
	 * 파일 삭제에 실패하면 예외가 나고 key는 그대로 남아서 [cleanupWithdrawnUsers]가 다시 시도할 수 있다.
	 * 프로필 색은 탈퇴 트랜잭션(UserWithdrawalService)이 이미 지웠다.
	 */
	fun cleanupWithdrawn(userId: Long): Boolean {
		val done = changeImageKey(userId, UserStatus.WITHDRAWN, null)
		if (!done) log.warn("탈퇴하지 않은 사용자의 프로필 사진 정리 요청을 무시한다: userId={}", userId)
		return done
	}

	/**
	 * 재정리 점검(예약 실행은 하지 않는다): 탈퇴했는데 프로필 사진 key가 남은 사용자를 찾아 [cleanupWithdrawn]을 다시 실행한다.
	 * 탈퇴 이벤트를 처리하다 서버가 죽었거나 파일 삭제가 실패한 경우를 복구한다. 수동으로 부르거나, 주기 실행이 필요하면
	 * `@EnableScheduling`을 켜고 `@Scheduled` 메서드에서 부른다(기본으로는 꺼 둔다). 여러 번 불러도 결과가 같다.
	 */
	fun cleanupWithdrawnUsers(): CleanupSummary {
		val pending = userRepository.findWithdrawnIdsWithProfileImage()
		var cleaned = 0
		for (userId in pending) {
			try {
				if (cleanupWithdrawn(userId)) cleaned++
			} catch (e: Exception) {
				log.error("탈퇴 사용자의 프로필 사진 정리 실패(다음 점검 때 다시 시도): userId={}, {}", userId, describe(e))
			}
		}
		log.info("탈퇴 사용자 프로필 사진 정리 점검: 대상={}, 완료={}, 미완료={}", pending.size, cleaned, pending.size - cleaned)
		return CleanupSummary(pending.size, cleaned, pending.size - cleaned)
	}

	/**
	 * 프로필 사진 key를 바꾸는 세 흐름(올리기, 지우기, 탈퇴 정리)이 같이 쓰는 한 루틴. newKey가 null이면 key를 지운다.
	 * 쓰기 트랜잭션에서 사용자 행을 잠그고 -> 상태가 expected인지 확인하고 -> 옛 key를 읽고 -> key를 바꾸고 -> 옛 파일을 그 트랜잭션의 마지막에 지운다.
	 * 상태가 expected와 다르거나 없는 사용자면 아무것도 바꾸지 않고 false를 돌려준다.
	 *
	 * - 행 잠금으로 한 사용자의 key 변경이 한 번에 하나씩만 돈다. 기다린 쪽은 앞 요청이 커밋한 key를 옛 key로 읽으므로,
	 *   동시에 올려도 마지막 사진의 파일 하나만 남고 중간 파일은 다음 요청이 지운다. 탈퇴가 먼저 커밋되면 올리기는 상태 확인에서 걸린다.
	 * - 옛 파일을 마지막에 지우는 이유: 파일 삭제가 실패하면 key 변경까지 되돌려져 상태가 그대로 남고 다시 시도할 수 있다
	 *   (인증 사진 정리와 같은 원칙: 파일을 지운 뒤에만 key를 뗀다). 파일을 지운 뒤 커밋이 실패하는 드문 경우에는 key가 없는 파일을
	 *   가리키게 되는데, 그 주소는 404가 되고 다음 올리기·지우기·정리가 정상으로 되돌린다(없는 파일 삭제는 성공으로 본다).
	 * - 바깥 트랜잭션 안에서 부르면 안 된다. 잠금 조회가 이미 읽어 둔(옛 값의) 엔티티를 돌려줄 수 있고, 파일 삭제와 커밋의 순서를
	 *   이 메서드가 정할 수 없게 된다. 그래서 진행 중인 트랜잭션이 있으면 바로 실패한다.
	 */
	private fun changeImageKey(userId: Long, expected: UserStatus, newKey: String?): Boolean {
		check(!TransactionSynchronizationManager.isActualTransactionActive()) {
			"프로필 사진 key 변경은 진행 중인 트랜잭션 밖에서 불러야 합니다(행 잠금, key 변경, 파일 삭제를 이 메서드의 트랜잭션 하나로 묶습니다)."
		}
		return tx.execute {
			val user = lockUser(userId)
			if (user == null || user.status != expected) return@execute false
			val oldKey = user.profileImageKey
			when {
				newKey != null -> userRepository.updateProfileImageKey(userId, newKey)
				oldKey != null -> userRepository.clearProfileImageKey(userId)
			}
			if (oldKey != null) deleteFile(oldKey)
			true
		}
	}

	/**
	 * 사용자 행을 잠그고 읽는다. 쓰기 트랜잭션에서만 잠글 수 있다: PostgreSQL은 읽기 전용 트랜잭션이나 트랜잭션 밖의 FOR UPDATE를
	 * 거절하는데 H2는 통과시켜서, 트랜잭션 설정을 잘못 고치는 회귀를 H2로 도는 테스트가 못 잡는다. 그래서 잠그기 전에 직접 확인한다.
	 */
	private fun lockUser(userId: Long): User? {
		check(TransactionSynchronizationManager.isActualTransactionActive() && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
			"사용자 행 잠금은 쓰기 트랜잭션 안에서만 걸 수 있습니다(트랜잭션이 없거나 읽기 전용입니다)."
		}
		return userRepository.findByIdForUpdate(userId)
	}

	private fun storeFile(bytes: ByteArray): String =
		try {
			fileStorage.upload(BytesMultipartFile(bytes, "photo.jpg", "image/jpeg"), IMAGE_DIRECTORY)
		} catch (e: Exception) {
			throw StorageFailure("저장", e)
		}

	private fun deleteFile(key: String) {
		try {
			fileStorage.delete(key)
		} catch (e: Exception) {
			throw StorageFailure("삭제", e)
		}
	}

	/**
	 * 프로필 사진 파일을 저장하거나 지우다 난 저장소 오류(서버 오류라 응답은 COMMON500이다).
	 * 저장소 예외의 메시지에는 파일 경로(key)가 들어 있어서 그대로 올라가면 공통 예외 처리기가 로그에 남긴다.
	 * 그래서 저장소 예외(original)를 원인(cause)으로 붙이지 않고, 하던 일과 그 예외의 종류만 메시지에 담는다.
	 */
	class StorageFailure internal constructor(action: String, original: Exception) :
		RuntimeException("프로필 사진 파일 $action 실패: ${original.javaClass.simpleName}")

	companion object {
		private val log = LoggerFactory.getLogger(UserProfileService::class.java)

		/** 로그에 남길 예외 설명. 파일 key가 섞이지 않게 예외 종류만 쓰고, [StorageFailure]는 key 없는 메시지라 그대로 쓴다. */
		internal fun describe(e: Throwable): String = if (e is StorageFailure) e.message ?: e.javaClass.simpleName else e.javaClass.simpleName

		/** 프로필 사진의 저장 폴더(FileStorage). 주소는 `/files/profiles/....jpg`가 된다. */
		const val IMAGE_DIRECTORY = "profiles"

		/** 프로필 사진은 긴 변이 이보다 크면 줄여서 저장한다(작은 동그라미로만 쓰는 사진이다). */
		const val IMAGE_MAX_SIDE = 512
	}
}
