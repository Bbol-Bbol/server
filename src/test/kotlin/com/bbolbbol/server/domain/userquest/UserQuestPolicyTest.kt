package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.dto.UserQuestCreateRequest
import com.bbolbbol.server.domain.userquest.dto.UserQuestUpdateRequest
import com.bbolbbol.server.domain.userquest.entity.UserQuest
import com.bbolbbol.server.domain.userquest.service.UserQuestPolicy
import com.bbolbbol.server.domain.userquest.service.UserQuestStatus
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.CommonErrorCode
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.time.LocalDate
import java.time.LocalDateTime

/** 사용자 퀘스트의 순수 규칙(상태, 모집 마감일과 수행일, 초대 코드, 입력 검증의 기본값). DB와 Spring이 필요 없다. */
class UserQuestPolicyTest {

	private val today = LocalDate.of(2026, 11, 10)

	private fun quest(questDate: LocalDate, recruitUntil: LocalDate, succeededAt: LocalDateTime? = null) = UserQuest(
		creatorId = 1, placeId = null, kakaoPlaceId = "k", placeName = "장소", placeAddress = "서울 종로구 1", lat = 37.5, lng = 126.9, radiusM = 100,
		categoryCode = null, title = "제목", description = "", questDate = questDate, recruitUntil = recruitUntil, capacity = 4, showCreatorProfile = true,
		shareCode = "ABC234", createdAt = LocalDateTime.of(2026, 11, 1, 0, 0),
	).also { it.succeededAt = succeededAt }

	@Test
	@DisplayName("상태: 마감까지 RECRUITING, 마감 뒤 수행일 전 CLOSED, 수행일 TODAY, 다음 날부터 ENDED. 성공하면 날짜와 무관하게 SUCCEEDED")
	fun status() {
		// 11-11까지 모집, 11-13 수행. 참여자 2명
		val q = quest(today.plusDays(3), today.plusDays(1))
		assertThat(UserQuestPolicy.statusOf(q, today, 2)).isEqualTo(UserQuestStatus.RECRUITING)
		assertThat(UserQuestPolicy.statusOf(q, today.plusDays(1), 2)).describedAs("마감 당일").isEqualTo(UserQuestStatus.RECRUITING)
		assertThat(UserQuestPolicy.statusOf(q, today.plusDays(2), 2)).isEqualTo(UserQuestStatus.CLOSED)
		assertThat(UserQuestPolicy.statusOf(q, today.plusDays(3), 2)).isEqualTo(UserQuestStatus.TODAY)
		assertThat(UserQuestPolicy.statusOf(q, today.plusDays(4), 2)).isEqualTo(UserQuestStatus.ENDED)
		val done = quest(today.plusDays(3), today.plusDays(1), succeededAt = LocalDateTime.of(2026, 11, 13, 10, 0))
		for (day in listOf(today, today.plusDays(3), today.plusDays(9))) {
			assertThat(UserQuestPolicy.statusOf(done, day, 2)).isEqualTo(UserQuestStatus.SUCCEEDED)
			assertThat(UserQuestPolicy.statusOf(done, day, 1)).describedAs("성공이 모집 실패보다 먼저").isEqualTo(UserQuestStatus.SUCCEEDED)
		}
	}

	@Test
	@DisplayName("모집 실패(CANCELLED): 마감이 지났는데 참여자가 만든 사람뿐이면 수행일 전, 당일, 지난 뒤 모두 CANCELLED이고 마감 당일까지는 아니다")
	fun cancelled() {
		val q = quest(today.plusDays(3), today.plusDays(1))
		assertThat(UserQuestPolicy.statusOf(q, today.plusDays(1), 1)).isEqualTo(UserQuestStatus.RECRUITING)
		for (day in listOf(today.plusDays(2), today.plusDays(3), today.plusDays(4))) {
			assertThat(UserQuestPolicy.statusOf(q, day, 1)).describedAs(day.toString()).isEqualTo(UserQuestStatus.CANCELLED)
			assertThat(UserQuestPolicy.isRecruitFailed(q, day, 1)).isTrue()
			assertThat(UserQuestPolicy.isRecruitFailed(q, day, 2)).isFalse()
		}
		// 마감 = 수행일이면 수행일 당일은 혼자여도 TODAY(아직 모집 중), 다음 날부터 모집 실패
		val sameDay = quest(today, today)
		assertThat(UserQuestPolicy.statusOf(sameDay, today, 1)).isEqualTo(UserQuestStatus.TODAY)
		assertThat(UserQuestPolicy.statusOf(sameDay, today.plusDays(1), 1)).isEqualTo(UserQuestStatus.CANCELLED)
		assertThat(UserQuestPolicy.statusOf(sameDay, today.plusDays(1), 2)).isEqualTo(UserQuestStatus.ENDED)
	}

	@Test
	@DisplayName("모집 기간은 마감일을 포함하고, 수행일은 그날 하루이며, 마감 = 수행일이면 수행일 당일은 TODAY이면서 모집 중이다")
	fun recruitingAndQuestDay() {
		val q = quest(today.plusDays(2), today)
		assertThat(UserQuestPolicy.isRecruiting(q, today.minusDays(1))).isTrue()
		assertThat(UserQuestPolicy.isRecruiting(q, today)).isTrue()
		assertThat(UserQuestPolicy.isRecruiting(q, today.plusDays(1))).isFalse()
		assertThat(UserQuestPolicy.isQuestDay(q, today.plusDays(1))).isFalse()
		assertThat(UserQuestPolicy.isQuestDay(q, today.plusDays(2))).isTrue()
		assertThat(UserQuestPolicy.isQuestDay(q, today.plusDays(3))).isFalse()
		assertThat(UserQuestPolicy.isPastQuestDay(q, today.plusDays(2))).isFalse()
		assertThat(UserQuestPolicy.isPastQuestDay(q, today.plusDays(3))).isTrue()
		val sameDay = quest(today, today)
		assertThat(UserQuestPolicy.statusOf(sameDay, today, 2)).isEqualTo(UserQuestStatus.TODAY)
		assertThat(UserQuestPolicy.isRecruiting(sameDay, today)).isTrue()
	}

	@Test
	@DisplayName("만들기 날짜: 수행일은 오늘~오늘+14일, 모집 마감일은 오늘~수행일(당일 마감 허용). 벗어나면 그 칸의 COMMON400이다")
	fun createDates() {
		fun errors(questDate: LocalDate?, recruitUntil: LocalDate?) = errorsOf {
			UserQuestPolicy.validateCreate(
				UserQuestCreateRequest(
					placeId = 7, kakaoPlaceId = null, placeName = null, lat = null, lng = null, title = "제목", description = null,
					questDate = questDate, recruitUntil = recruitUntil, capacity = 2, showCreatorProfile = null,
				),
				today,
			)
		}.map { it.field }
		assertThat(errors(today, today)).isEmpty()
		assertThat(errors(today.plusDays(14), today.plusDays(14))).isEmpty()
		assertThat(errors(today.plusDays(14), today)).isEmpty()
		assertThat(errors(today.plusDays(15), today)).containsExactly("questDate")
		assertThat(errors(today.minusDays(1), today.minusDays(1))).containsExactly("questDate", "recruitUntil")
		assertThat(errors(today.plusDays(3), today.plusDays(4))).describedAs("마감이 수행일보다 늦음").containsExactly("recruitUntil")
		assertThat(errors(today.plusDays(3), today.minusDays(1))).describedAs("마감이 어제").containsExactly("recruitUntil")
		assertThat(errors(null, null)).containsExactly("questDate", "recruitUntil")
	}

	@Test
	@DisplayName("수정 날짜: 모집 마감일은 오늘~수행일, 수행일(questDate)을 보내면 값과 상관없이 COMMON400이다")
	fun updateDates() {
		val q = quest(today.plusDays(3), today.plusDays(1))
		fun errors(recruitUntil: LocalDate? = null, questDate: LocalDate? = null) = errorsOf {
			UserQuestPolicy.validateUpdate(
				UserQuestUpdateRequest(title = null, description = null, recruitUntil = recruitUntil, capacity = null, showCreatorProfile = null, questDate = questDate),
				q,
				today,
			)
		}.map { it.field }
		assertThat(errors(recruitUntil = today)).isEmpty()
		assertThat(errors(recruitUntil = today.plusDays(3))).isEmpty()
		assertThat(errors(recruitUntil = today.plusDays(4))).containsExactly("recruitUntil")
		assertThat(errors(recruitUntil = today.minusDays(1))).containsExactly("recruitUntil")
		assertThat(errors(questDate = q.questDate)).containsExactly("questDate")
		assertThat(errors(recruitUntil = today, questDate = today.plusDays(5))).containsExactly("questDate")
	}

	@Test
	@DisplayName("초대 코드: 6자리, 헷갈리는 글자(0, O, 1, I)가 없는 대문자와 숫자 32자만 쓰고 겹치지 않게 만들어진다")
	fun shareCode() {
		val alphabet = UserQuestPolicy.SHARE_CODE_ALPHABET
		assertThat(alphabet).hasSize(32)
		assertThat(alphabet.toSet()).hasSize(32)
		assertThat(alphabet).doesNotContain("0", "O", "1", "I", "l", "o", "i")
		assertThat(alphabet).isEqualTo(alphabet.uppercase())
		val random = SecureRandom()
		val codes = (1..2000).map { UserQuestPolicy.newShareCode(random) }
		assertThat(codes).allMatch { it.length == UserQuestPolicy.SHARE_CODE_LENGTH && it.all { c -> c in alphabet } }
		assertThat(codes.toSet().size).describedAs("2000개를 만들어 거의 겹치지 않는다").isGreaterThan(1990)
		// 32자가 모두 나온다(한쪽으로 쏠리지 않는다)
		assertThat(codes.joinToString("").toSet()).hasSize(32)
	}

	@Test
	@DisplayName("초대 코드 입력 정리: 앞뒤 공백을 자르고 대문자로 바꾼다")
	fun normalizeShareCode() {
		assertThat(UserQuestPolicy.normalizeShareCode(" abc234 ")).isEqualTo("ABC234")
		assertThat(UserQuestPolicy.normalizeShareCode("aBc234")).isEqualTo("ABC234")
		assertThat(UserQuestPolicy.normalizeShareCode("ABC234")).isEqualTo("ABC234")
	}

	@Test
	@DisplayName("만들기 기본값: 설명이 없으면 빈 문자열, showCreatorProfile이 없으면 true, 제목과 설명은 앞뒤 공백을 자른다")
	fun createDefaults() {
		val v = UserQuestPolicy.validateCreate(
			UserQuestCreateRequest(
				placeId = 7, kakaoPlaceId = null, placeName = null, lat = 37.5, lng = 126.9, title = "  제목  ", description = null,
				questDate = today.plusDays(1), recruitUntil = today, capacity = 2, showCreatorProfile = null,
			),
			today,
		)
		assertThat(v.questDate).isEqualTo(today.plusDays(1))
		assertThat(v.recruitUntil).isEqualTo(today)
		assertThat(v.title).isEqualTo("제목")
		assertThat(v.description).isEmpty()
		assertThat(v.showCreatorProfile).isTrue()
		assertThat(v.placeId).isEqualTo(7)
		// placeId로 만들 때는 좌표 힌트를 버린다
		assertThat(v.lat).isNull()
		assertThat(v.lng).isNull()
		assertThat(v.kakaoPlaceId).isNull()
	}

	// ---- 보이지 않는 글자(G4)

	private fun createWith(title: String, description: String? = null) = UserQuestPolicy.validateCreate(
		UserQuestCreateRequest(
			placeId = 7, kakaoPlaceId = null, placeName = null, lat = null, lng = null, title = title, description = description,
			questDate = today.plusDays(1), recruitUntil = today, capacity = 2, showCreatorProfile = null,
		),
		today,
	)

	private fun updateWith(title: String? = null, description: String? = null) = UserQuestPolicy.validateUpdate(
		UserQuestUpdateRequest(title = title, description = description, recruitUntil = null, capacity = null, showCreatorProfile = null),
		quest(today.plusDays(2), today),
		today,
	)

	/** 검증 실패의 필드별 사유. 통과하면 빈 목록이다. */
	private fun errorsOf(block: () -> Unit): List<FieldError> =
		try {
			block()
			emptyList()
		} catch (e: BusinessException) {
			assertThat(e.errorCode).isEqualTo(CommonErrorCode.INVALID_INPUT)
			(e.data as ValidationErrors).errors
		}

	@Test
	@DisplayName("제목: 폭 없는 공백, 글자 순서 뒤집기 같은 형식 문자와 줄·문단 구분 문자, 한글 채움 문자는 만들기와 수정 모두 COMMON400(필드 title)이다")
	fun titleRejectsInvisibleCharacters() {
		val invisible = listOf(
			"​​", // 폭 없는 공백 2개: 길이 2라 예전에는 빈 제목으로 통과했다
			"가​나",
			"abc‮def", // 글자 순서 뒤집기
			"﻿제목", // BOM(폭 없는 줄바꿈 없는 공백)
			"제목 둘째 줄", // 줄 구분 문자
			"제목 둘째 문단", // 문단 구분 문자
			"ㅤㅤ", // 한글 호환 자모 채움 문자
			"가ᅟ나", "가ᅠ나", "가ﾠ나", // 초성·중성 채움, 반각 채움
		)
		for (title in invisible) {
			val reason = "제목에 줄바꿈이나 제어 문자, 보이지 않는 글자를 쓸 수 없습니다."
			assertThat(errorsOf { createWith(title) }).describedAs("만들기 %s", title.codePoints().toArray().joinToString { "U+%04X".format(it) })
				.containsExactly(FieldError("title", reason))
			assertThat(errorsOf { updateWith(title = title) }).describedAs("수정 %s", title.codePoints().toArray().joinToString { "U+%04X".format(it) })
				.containsExactly(FieldError("title", reason))
		}
	}

	@Test
	@DisplayName("제목: 보이는 글자가 2자 이상이어야 한다. 공백과 ZWJ, 결합 문자는 세지 않고, ZWJ로 이은 이모지는 쓸 수 있다")
	fun titleNeedsVisibleCharacters() {
		val tooFew = "제목은 보이는 글자로 ${UserQuestPolicy.TITLE_MIN}자 이상이어야 합니다."
		// ZWJ만 2개, 글자 하나와 ZWJ, 글자 하나와 결합 문자(변형 선택자, 결합 악센트)
		for (title in listOf("‍‍", "가‍", "가️", "á")) {
			assertThat(errorsOf { createWith(title) }).describedAs(title).containsExactly(FieldError("title", tooFew))
			assertThat(errorsOf { updateWith(title = title) }).describedAs(title).containsExactly(FieldError("title", tooFew))
		}
		// 가족 이모지(사람 3명을 ZWJ로 이음), 변형 선택자가 붙은 하트, 가운데 공백이 있는 두 글자는 통과한다
		for (title in listOf("👨‍👩‍👧 소풍", "❤️❤️", "가 나", "산책 👨‍👩‍👧")) {
			assertThat(errorsOf { createWith(title) }).describedAs(title).isEmpty()
			assertThat(errorsOf { updateWith(title = title) }).describedAs(title).isEmpty()
		}
		assertThat(createWith("👨‍👩‍👧 소풍").title).isEqualTo("👨‍👩‍👧 소풍")
	}

	@Test
	@DisplayName("설명: 형식 문자(폭 없는 공백, 글자 순서 뒤집기)와 한글 채움 문자는 COMMON400(필드 description)이고 줄바꿈, 탭, ZWJ로 이은 이모지는 쓸 수 있다")
	fun descriptionRejectsFormatCharacters() {
		val reason = "설명에 쓸 수 없는 제어 문자나 보이지 않는 글자가 있습니다(줄바꿈과 탭은 쓸 수 있습니다)."
		for (description in listOf("설명​입니다", "abc‮def", "설명ㅤ")) {
			assertThat(errorsOf { createWith("제목", description) }).describedAs(description).containsExactly(FieldError("description", reason))
			assertThat(errorsOf { updateWith(description = description) }).describedAs(description).containsExactly(FieldError("description", reason))
		}
		val ok = "첫 줄\n둘째 줄\r\n\t들여쓰기 👨‍👩‍👧 ❤️"
		assertThat(createWith("제목", ok).description).isEqualTo(ok)
		assertThat(updateWith(description = ok).description).isEqualTo(ok)
	}
}
