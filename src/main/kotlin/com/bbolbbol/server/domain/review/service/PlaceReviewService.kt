package com.bbolbbol.server.domain.review.service

import com.bbolbbol.server.domain.completion.exception.CompletionErrorCode
import com.bbolbbol.server.domain.completion.service.CompletionService
import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.review.dto.MyPlaceReview
import com.bbolbbol.server.domain.review.dto.PlaceReviewItem
import com.bbolbbol.server.domain.review.dto.PlaceReviewPage
import com.bbolbbol.server.domain.review.dto.ReviewTagCountItem
import com.bbolbbol.server.domain.review.dto.ReviewTagItem
import com.bbolbbol.server.domain.review.dto.WritableVisit
import com.bbolbbol.server.domain.review.entity.PlaceReview
import com.bbolbbol.server.domain.review.entity.ReviewTag
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.review.repository.ReviewTagCount
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.FileErrorCode
import com.bbolbbol.server.global.error.ValidationErrors
import com.bbolbbol.server.global.infra.storage.BytesMultipartFile
import com.bbolbbol.server.global.infra.storage.FileStorage
import com.bbolbbol.server.global.infra.storage.PhotoSanitizer
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.slf4j.LoggerFactory
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.time.Clock
import java.time.LocalDateTime

/**
 * 장소 한줄평 목록, 쓰기, 고치기, 지우기와 사진(선택, 한 장). 포인트는 주지 않는다.
 * 한줄평은 방문(도착 인증 기록) 하나에 하나다. 같은 장소를 여러 번 방문하면 그만큼 쓸 수 있고 예전 방문에도 나중에 쓸 수 있다.
 * 쓰기 검사 순서(명세에 없어 정한 값): 입력 오류 COMMON400 -> 금칙어 REVIEW4001 -> 방문 기록 없음 COMPLETION404
 * -> 내 방문이 아님 COMPLETION403 -> 이 방문에 이미 씀 REVIEW409.
 * 고치기는 입력 오류 -> 금칙어 -> 한줄평 없음 REVIEW404 -> 내 한줄평이 아님 REVIEW403 순서다(지우기, 사진은 뒤의 둘만).
 * 내용은 앞뒤 공백을 지우고, 빈칸만 있으면 없는 것(null)으로 본다. 키워드나 내용 중 하나는 있어야 한다.
 * 글자 수는 UTF-16 길이로 센다(이모지는 2칸). 앱(JavaScript의 length)과 H2 DB가 세는 방식과 같다.
 * 쓴 사람 정보(연령대, 성별, 관심 카테고리)는 한줄평마다 공개를 고른 것(shareProfile)에만 붙인다. 값은 저장하지 않고 목록을 읽을 때의 회원 정보를 쓴다.
 */
@Service
@Transactional(readOnly = true)
class PlaceReviewService(
	private val reviews: PlaceReviewRepository,
	private val placeQueryService: PlaceQueryService,
	private val completionService: CompletionService,
	private val userQueryService: UserQueryService,
	private val fileStorage: FileStorage,
	private val tx: TransactionTemplate,
	private val clock: Clock,
) {

	/**
	 * 장소별 한줄평 목록(최신순, id 커서). 검사 순서: size, cursor 오류 COMMON400 -> 장소 없음 PLACE404.
	 * 쓴 사람 프로필은 한 번에 읽고(N+1 없음), 키워드는 @BatchSize로 묶어 읽는다.
	 * 키워드 개수는 많은 순이고 같으면 키워드 순서(분류 순서, 분류 안 선언 순서)다.
	 */
	fun list(viewerId: Long, placeId: Long, cursor: Long?, size: Int?): PlaceReviewPage {
		val s = size ?: DEFAULT_SIZE
		val errors = mutableListOf<FieldError>()
		if (s < 1 || s > MAX_SIZE) errors += FieldError("size", "size는 1 이상 $MAX_SIZE 이하여야 합니다.")
		if (cursor != null && cursor < 1) errors += FieldError("cursor", "cursor는 1 이상이어야 합니다.")
		if (errors.isNotEmpty()) throw BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))
		placeQueryService.findSnapshot(placeId) ?: throw BusinessException(PlaceErrorCode.PLACE_NOT_FOUND)

		val rows = reviews.findPage(placeId, viewerId, cursor ?: Long.MAX_VALUE, Pageable.ofSize(s + 1))
		val hasNext = rows.size > s
		val pageRows = rows.take(s)
		val profiles = userQueryService.publicProfiles(pageRows.map { it.userId }, withInterests = false)
		val visits = completionService.findVisits(pageRows.map { it.completionId })
		val items = pageRows.map {
			val profile = profiles.getValue(it.userId)
			PlaceReviewItem(
				reviewId = it.id!!,
				nickname = profile.nickname,
				profileColor = profile.profileColor,
				profileImageUrl = profile.profileImageKey?.let(fileStorage::url),
				content = it.content,
				tags = ReviewTagItem.sorted(it.tags),
				photoUrl = photoUrlOf(it),
				visitedAt = visits.getValue(it.completionId).visitedAt,
				createdAt = it.createdAt,
				updatedAt = it.updatedAt,
				isMine = it.userId == viewerId,
				hidden = it.hidden,
			)
		}
		val tagCounts = reviews.countTagsByPlaceId(placeId)
			.sortedWith(compareByDescending<ReviewTagCount> { it.count }.thenBy { it.tag.ordinal })
			.map { ReviewTagCountItem(it.tag.name, it.tag.label, it.tag.group.name, it.count) }
		val writable = writableVisits(viewerId, placeId)
		return PlaceReviewPage(
			canWrite = writable.isNotEmpty(),
			writableVisits = writable,
			totalCount = reviews.countVisibleByPlaceId(placeId),
			tagCounts = tagCounts,
			items = items,
			nextCursor = if (hasNext) items.last().reviewId else null,
			hasNext = hasNext,
		)
	}

	/** 한줄평을 안 쓴 내 방문(최신순). */
	private fun writableVisits(userId: Long, placeId: Long): List<WritableVisit> {
		val visits = completionService.visitsAt(userId, placeId)
		if (visits.isEmpty()) return emptyList()
		val reviewed = reviews.findReviewedCompletionIds(visits.map { it.completionId }).toSet()
		return visits.filter { it.completionId !in reviewed }.map { WritableVisit(it.completionId, it.visitedAt) }
	}

	private fun visitedAtOf(review: PlaceReview): LocalDateTime =
		completionService.findVisit(review.completionId)!!.visitedAt

	/**
	 * 방문(completionId) 하나에 한줄평을 쓴다. 장소는 방문 기록의 장소다(그 뒤 장소가 닫혀도 쓸 수 있다).
	 * shareProfile은 이 한줄평에 내 정보(연령대, 성별, 관심 카테고리)를 함께 보일지다(기본은 공개 안 함).
	 */
	@Transactional
	fun write(
		userId: Long,
		completionId: Long,
		content: String?,
		tagCodes: Collection<String>?,
		shareProfile: Boolean = false,
	): MyPlaceReview {
		val input = validate(content, tagCodes)
		val visit = completionService.findVisit(completionId) ?: throw BusinessException(CompletionErrorCode.COMPLETION_NOT_FOUND)
		if (visit.userId != userId) throw BusinessException(CompletionErrorCode.NOT_MY_COMPLETION)
		if (reviews.existsByCompletionId(completionId)) throw BusinessException(ReviewErrorCode.ALREADY_WRITTEN)

		val now = LocalDateTime.now(clock)
		val review = PlaceReview(
			userId = userId,
			placeId = visit.placeId,
			completionId = completionId,
			content = input.content,
			tags = input.tags.toMutableSet(),
			createdAt = now,
			updatedAt = now,
			shareProfile = shareProfile,
		)
		val saved = try {
			reviews.saveAndFlush(review)
		} catch (e: DataIntegrityViolationException) {
			// 같은 방문에 동시에 두 번 보낸 경우: 방문 유니크에 걸린 쪽만 REVIEW409로 바꾸고 나머지 DB 오류는 그대로 둔다
			if (isDuplicateReview(e)) throw BusinessException(ReviewErrorCode.ALREADY_WRITTEN, cause = e)
			throw e
		}
		return MyPlaceReview.of(saved, null, visit.visitedAt)
	}

	/** 내 한줄평을 보낸 값으로 통째로 바꾼다. shareProfile도 같아서 빼면 false(공개 안 함)로 돌아간다. */
	@Transactional
	fun edit(
		userId: Long,
		reviewId: Long,
		content: String?,
		tagCodes: Collection<String>?,
		shareProfile: Boolean = false,
	): MyPlaceReview {
		val input = validate(content, tagCodes)
		val review = mine(userId, reviewId)
		review.edit(input.content, input.tags, LocalDateTime.now(clock), shareProfile)
		val saved = reviews.saveAndFlush(review)
		return MyPlaceReview.of(saved, photoUrlOf(saved), visitedAtOf(saved))
	}

	/**
	 * 한줄평 지우기. 사진이 있으면 파일도 지운다. 행을 먼저 지우고(flush) 파일은 트랜잭션의 마지막에 지운다:
	 * 파일 삭제가 실패하면 한줄평 삭제까지 되돌려져 다시 시도할 수 있다.
	 */
	@Transactional
	fun delete(userId: Long, reviewId: Long) {
		val review = mineForUpdate(userId, reviewId)
		val key = review.photoKey
		reviews.delete(review)
		reviews.flush()
		if (key != null) deleteFile(key)
	}

	/**
	 * 한줄평 사진 올리기(이미 있으면 바꾼다). 검사 순서: 한줄평 없음 REVIEW404 -> 내 한줄평이 아님 REVIEW403 -> FILE413(크기)
	 * -> FILE4001(이미지가 아님)·FILE503(디코딩 한도).
	 * 인증 사진과는 따로 저장한다(사진 보너스를 받으려면 앱이 인증 사진 업로드를 따로 부른다).
	 *
	 * - 파일은 디코딩해서 실제 이미지인지 확인하고 메타데이터(EXIF)를 버린 JPEG로 다시 저장한다([PhotoSanitizer]). 긴 변은 [PHOTO_MAX_SIDE]px 이하로 줄인다.
	 * - 정제(디코딩)는 트랜잭션 밖에서 한다. 새 파일을 먼저 저장하고, 쓰기 트랜잭션에서 행을 잠그고 key를 바꾼 뒤 옛 파일을 마지막에 지운다.
	 *   옛 파일 삭제가 실패하면 key 변경이 되돌려지고(옛 사진 그대로), 어떤 이유로든 실패하면 새 파일을 지운다(고아 파일 방지).
	 */
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	fun uploadPhoto(userId: Long, reviewId: Long, file: MultipartFile): MyPlaceReview {
		mine(userId, reviewId)
		if (file.size > PhotoSanitizer.MAX_BYTES) throw BusinessException(FileErrorCode.FILE_TOO_LARGE)
		val clean = PhotoSanitizer.sanitize(file.bytes, file.contentType, PHOTO_MAX_SIDE, FileErrorCode.PROCESSING_BUSY)
		val newKey = storeFile(clean)
		try {
			return tx.execute {
				val review = mineForUpdate(userId, reviewId)
				val oldKey = review.photoKey
				review.attachPhoto(newKey, LocalDateTime.now(clock))
				reviews.flush()
				if (oldKey != null) deleteFile(oldKey)
				MyPlaceReview.of(review, fileStorage.url(newKey), visitedAtOf(review))
			}!!
		} catch (e: Throwable) {
			try {
				fileStorage.delete(newKey)
			} catch (cleanup: Exception) {
				log.error("한줄평 사진 변경 실패 뒤 새 파일을 지우지 못했다(파일이 남는다): userId={}, {}", userId, cleanup.javaClass.simpleName)
			}
			throw e
		}
	}

	/** 한줄평 사진 지우기. 사진이 없어도 성공이고 여러 번 불러도 같다. 내용과 키워드는 그대로다. 없으면 REVIEW404, 남의 것이면 REVIEW403. */
	@Transactional
	fun deletePhoto(userId: Long, reviewId: Long) {
		val review = mineForUpdate(userId, reviewId)
		val key = review.photoKey ?: return
		review.detachPhoto(LocalDateTime.now(clock))
		reviews.flush()
		deleteFile(key)
	}

	private fun photoUrlOf(review: PlaceReview): String? = review.photoKey?.let(fileStorage::url)

	private fun storeFile(bytes: ByteArray): String =
		try {
			fileStorage.upload(BytesMultipartFile(bytes, "photo.jpg", "image/jpeg"), PHOTO_DIRECTORY)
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
	 * 한줄평 사진 파일을 저장하거나 지우다 난 저장소 오류(서버 오류라 응답은 COMMON500이다).
	 * 저장소 예외의 메시지에는 파일 경로(key)가 들어 있어 원인으로 붙이지 않고, 하던 일과 예외 종류만 담는다(로그에 key가 남지 않게).
	 */
	class StorageFailure internal constructor(action: String, original: Exception) :
		RuntimeException("한줄평 사진 파일 $action 실패: ${original.javaClass.simpleName}")

	private fun mine(userId: Long, reviewId: Long): PlaceReview =
		ownedBy(userId, reviews.findWithTagsById(reviewId))

	/** 쓰기 트랜잭션 안에서 행을 잠그고 읽는다(사진 바꾸기, 지우기). */
	private fun mineForUpdate(userId: Long, reviewId: Long): PlaceReview =
		ownedBy(userId, reviews.findByIdForUpdate(reviewId))

	/** 없으면 REVIEW404, 내 한줄평이 아니면 REVIEW403. 숨긴 한줄평도 쓴 사람은 고치고 지울 수 있다. */
	private fun ownedBy(userId: Long, review: PlaceReview?): PlaceReview {
		if (review == null) throw BusinessException(ReviewErrorCode.NOT_FOUND)
		if (review.userId != userId) throw BusinessException(ReviewErrorCode.NOT_MINE)
		return review
	}

	private data class Input(val content: String?, val tags: Set<ReviewTag>)

	/** 입력 검사(COMMON400) 뒤 금칙어 검사(REVIEW4001). 키워드는 중복을 하나로 친다. */
	private fun validate(content: String?, tagCodes: Collection<String>?): Input {
		val text = content?.trim()?.takeIf { it.isNotEmpty() }
		val codes = tagCodes.orEmpty().toSet()
		val errors = mutableListOf<FieldError>()

		if (text == null && codes.isEmpty()) {
			errors += FieldError("content", "키워드를 고르거나 한줄평을 써 주세요.")
		}
		if (text != null && text.length > MAX_CONTENT_LENGTH) {
			errors += FieldError("content", "한줄평은 ${MAX_CONTENT_LENGTH}자까지 쓸 수 있습니다.")
		}
		val known = ReviewTag.entries.associateBy { it.name }
		when {
			codes.any { it !in known } -> errors += FieldError("tags", "알 수 없는 키워드가 있습니다.")
			codes.size > ReviewTag.MAX_PER_REVIEW -> errors += FieldError("tags", "키워드는 ${ReviewTag.MAX_PER_REVIEW}개까지 고를 수 있습니다.")
		}
		if (errors.isNotEmpty()) throw BusinessException(CommonErrorCode.INVALID_INPUT, ValidationErrors(errors))

		if (userQueryService.containsForbiddenContentWord(text)) {
			throw BusinessException(
				ReviewErrorCode.FORBIDDEN_WORD,
				ValidationErrors(listOf(FieldError("content", "한줄평에 사용할 수 없는 단어가 들어 있습니다."))),
			)
		}
		return Input(text, codes.map { known.getValue(it) }.toSet())
	}

	companion object {
		private val log = LoggerFactory.getLogger(PlaceReviewService::class.java)

		/** 한줄평 사진의 저장 폴더(FileStorage). 주소는 `/files/reviews/....jpg`가 된다. */
		const val PHOTO_DIRECTORY = "reviews"

		/** 한줄평 사진은 긴 변이 이보다 크면 줄여서 저장한다(인증 사진과 같은 값). */
		const val PHOTO_MAX_SIDE = 1920

		/** 내용 최대 글자 수(UTF-16 길이, 이모지는 2칸). DB 칸(VARCHAR(100))과 같다. */
		const val MAX_CONTENT_LENGTH = 100

		const val DEFAULT_SIZE = 20
		const val MAX_SIZE = 50

		/** place_reviews의 방문(completion_id) 유니크 제약 이름(V703). H2와 PostgreSQL 모두 예외 메시지나 constraintName에 담긴다. */
		const val UNIQUE_CONSTRAINT = "uk_place_reviews_completion"

		/** 예외 원인 사슬에 방문 유니크 제약 이름이 있으면 true. */
		internal fun isDuplicateReview(e: Throwable): Boolean =
			generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.any {
				(it is ConstraintViolationException && it.constraintName.equals(UNIQUE_CONSTRAINT, ignoreCase = true)) ||
					it.message?.contains(UNIQUE_CONSTRAINT, ignoreCase = true) == true
			}
	}
}
