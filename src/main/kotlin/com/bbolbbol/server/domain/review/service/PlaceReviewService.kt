package com.bbolbbol.server.domain.review.service

import com.bbolbbol.server.domain.completion.service.CompletionService
import com.bbolbbol.server.domain.place.exception.PlaceErrorCode
import com.bbolbbol.server.domain.place.service.PlaceQueryService
import com.bbolbbol.server.domain.review.dto.MyPlaceReview
import com.bbolbbol.server.domain.review.entity.PlaceReview
import com.bbolbbol.server.domain.review.entity.ReviewTag
import com.bbolbbol.server.domain.review.exception.ReviewErrorCode
import com.bbolbbol.server.domain.review.repository.PlaceReviewRepository
import com.bbolbbol.server.domain.user.service.UserQueryService
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * 장소 한줄평 쓰기, 고치기, 지우기. 포인트는 주지 않는다.
 * 쓰기 검사 순서(명세에 없어 정한 값): 입력 오류 COMMON400 -> 금칙어 REVIEW4001 -> 장소 없음 PLACE404
 * -> 그 장소 인증 기록 없음 REVIEW4031 -> 이미 씀 REVIEW409. 고치기는 입력 오류 -> 금칙어 -> 내 한줄평 없음 REVIEW404 순서다.
 * 쓴 뒤에는 인증 기록을 다시 보지 않는다(고치기, 지우기는 인증 기록과 상관없다).
 * 내용은 앞뒤 공백을 지우고, 빈칸만 있으면 없는 것(null)으로 본다. 키워드나 내용 중 하나는 있어야 한다.
 * 글자 수는 UTF-16 길이로 센다(이모지는 2칸). 앱(JavaScript의 length)과 H2 DB가 세는 방식과 같다.
 */
@Service
@Transactional(readOnly = true)
class PlaceReviewService(
	private val reviews: PlaceReviewRepository,
	private val placeQueryService: PlaceQueryService,
	private val completionService: CompletionService,
	private val userQueryService: UserQueryService,
	private val clock: Clock,
) {

	@Transactional
	fun write(userId: Long, placeId: Long, content: String?, tagCodes: Collection<String>?): MyPlaceReview {
		val input = validate(content, tagCodes)
		placeQueryService.findSnapshot(placeId) ?: throw BusinessException(PlaceErrorCode.PLACE_NOT_FOUND)
		if (!completionService.hasVisited(userId, placeId)) throw BusinessException(ReviewErrorCode.NOT_VISITED)
		if (reviews.findByUserIdAndPlaceId(userId, placeId) != null) throw BusinessException(ReviewErrorCode.ALREADY_WRITTEN)

		val now = LocalDateTime.now(clock)
		val review = PlaceReview(
			userId = userId,
			placeId = placeId,
			content = input.content,
			tags = input.tags.toMutableSet(),
			createdAt = now,
			updatedAt = now,
		)
		val saved = try {
			reviews.saveAndFlush(review)
		} catch (e: DataIntegrityViolationException) {
			// 같은 사람이 동시에 두 번 보낸 경우: (user, place) 유니크에 걸린 쪽만 REVIEW409로 바꾸고 나머지 DB 오류는 그대로 둔다
			if (isDuplicateReview(e)) throw BusinessException(ReviewErrorCode.ALREADY_WRITTEN, cause = e)
			throw e
		}
		return MyPlaceReview.of(saved)
	}

	@Transactional
	fun edit(userId: Long, placeId: Long, content: String?, tagCodes: Collection<String>?): MyPlaceReview {
		val input = validate(content, tagCodes)
		val review = mine(userId, placeId)
		review.edit(input.content, input.tags, LocalDateTime.now(clock))
		return MyPlaceReview.of(reviews.saveAndFlush(review))
	}

	@Transactional
	fun delete(userId: Long, placeId: Long) {
		reviews.delete(mine(userId, placeId))
	}

	private fun mine(userId: Long, placeId: Long): PlaceReview =
		reviews.findByUserIdAndPlaceId(userId, placeId) ?: throw BusinessException(ReviewErrorCode.NOT_FOUND)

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
		/** 내용 최대 글자 수(UTF-16 길이, 이모지는 2칸). DB 칸(VARCHAR(100))과 같다. */
		const val MAX_CONTENT_LENGTH = 100

		/** place_reviews의 (user, place) 유니크 제약 이름(V703). H2와 PostgreSQL 모두 예외 메시지나 constraintName에 담긴다. */
		const val UNIQUE_CONSTRAINT = "uk_place_reviews_user_place"

		/** 예외 원인 사슬에 (user, place) 유니크 제약 이름이 있으면 true. */
		internal fun isDuplicateReview(e: Throwable): Boolean =
			generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.any {
				(it is ConstraintViolationException && it.constraintName.equals(UNIQUE_CONSTRAINT, ignoreCase = true)) ||
					it.message?.contains(UNIQUE_CONSTRAINT, ignoreCase = true) == true
			}
	}
}
