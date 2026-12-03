package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.user.service.ForbiddenWordFilter
import com.bbolbbol.server.domain.userquest.UserQuestTestBase.Companion.PROFANITY
import com.bbolbbol.server.domain.userquest.service.UserQuestPolicy
import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.FieldError
import com.bbolbbol.server.global.error.ValidationErrors
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource

/**
 * 사용자 퀘스트 제목, 설명의 금칙어 검사(ForbiddenWordFilter.containsForbiddenWordInContent)와 USERQUEST4002의 필드 오류.
 * 닉네임 검사는 NicknameRulesTest가 그대로 고정한다. 낱말은 가짜 목록("가나" 등)으로 보고, 실제 목록은 욕설 하나([PROFANITY])만 데이터로 쓴다.
 */
class UserQuestForbiddenWordTest {

	@Test
	@DisplayName("제목, 설명은 공백과 줄바꿈으로 나눈 낱말마다 비교한다: 낱말 안의 기호는 지우지만 공백을 넘어 이어 붙이지 않는다. 닉네임 검사는 그대로 이어 붙인다")
	fun contentIsComparedPerToken() {
		val f = ForbiddenWordFilter(listOf("가나"))
		for (text in listOf("가나", "가나다 모임", "다가나", "가*나", "가-나 모임", "모임\n가나", "ＡＢ 가나")) {
			assertThat(f.containsForbiddenWordInContent(text)).describedAs(text).isTrue()
		}
		for (text in listOf("가 나", "다가 나무", "가\n나", "가\t나", "가　나", "가 나", "", "모임")) {
			assertThat(f.containsForbiddenWordInContent(text)).describedAs(text).isFalse()
			if (text.isNotBlank() && text != "모임") assertThat(f.containsForbiddenWord(text)).describedAs("닉네임 $text").isTrue()
		}
		assertThat(f.containsForbiddenWordInContent(null)).isFalse()
		// NFKC와 소문자 변환은 낱말 비교에도 그대로다
		val en = ForbiddenWordFilter(listOf("bad"))
		assertThat(en.containsForbiddenWordInContent("ＢＡＤ 퀘스트")).isTrue()
		assertThat(en.containsForbiddenWordInContent("b a d")).isFalse()
	}

	@Test
	@DisplayName("목록 파일의 # @nickname-only 구역 낱말은 닉네임에만 쓰고, # @all 뒤와 표시 없는 낱말은 둘 다에 쓴다")
	fun nicknameOnlySection() {
		val file = "# 머리말\n공통하나\n# @nickname-only\n사칭\n# 주석은 그대로 주석\n운영\n# @all\n공통둘\n"
		val f = ForbiddenWordFilter(ByteArrayResource(file.toByteArray(Charsets.UTF_8)))
		for (word in listOf("공통하나", "사칭", "운영", "공통둘")) assertThat(f.containsForbiddenWord(word)).describedAs("닉네임 $word").isTrue()
		assertThat(f.containsForbiddenWordInContent("공통하나 모임")).isTrue()
		assertThat(f.containsForbiddenWordInContent("공통둘")).isTrue()
		assertThat(f.containsForbiddenWordInContent("사칭 모임")).isFalse()
		assertThat(f.containsForbiddenWordInContent("운영 모임")).isFalse()
		assertThat(f.containsForbiddenWord("주석은")).isFalse()
	}

	@Test
	@DisplayName("실제 목록: 사칭 방지 낱말과 낱말 경계를 넘는 글자는 제목, 설명에서 통과하고 닉네임에서는 그대로 막힌다. 욕설은 둘 다 막힌다")
	fun realList() {
		val f = ForbiddenWordFilter(ClassPathResource("forbidden-words.txt"))
		for (text in listOf("도착하면 즉시 발도장 찍어요", "공원 관리자분께 허락받았어요", "Badminton 같이 쳐요", "다시 발견한 골목", "운영자 모집 아님")) {
			assertThat(f.containsForbiddenWordInContent(text)).describedAs(text).isFalse()
		}
		assertThat(f.containsForbiddenWord("관리자")).isTrue()
		assertThat(f.containsForbiddenWord("Badminton")).isTrue() // 닉네임은 전과 같다
		assertThat(f.containsForbiddenWordInContent("오늘 $PROFANITY")).isTrue()
		assertThat(f.containsForbiddenWord(PROFANITY)).isTrue()
	}

	@Test
	@DisplayName("USERQUEST4002는 걸린 칸마다 COMMON400과 같은 모양의 필드 오류를 담고 낱말은 알려 주지 않는다. 보내지 않은 칸(null)은 보지 않는다")
	fun fieldErrors() {
		val isForbidden = { text: String -> text.contains("금지") }
		fun errorsOf(title: String?, description: String?): List<FieldError> {
			var errors = emptyList<FieldError>()
			assertThatThrownBy { UserQuestPolicy.checkForbiddenWords(title, description, isForbidden) }
				.isInstanceOfSatisfying(BusinessException::class.java) {
					assertThat(it.errorCode.code).isEqualTo("USERQUEST4002")
					errors = (it.data as ValidationErrors).errors
				}
			return errors
		}
		assertThat(errorsOf("금지 모임", "괜찮음")).containsExactly(FieldError("title", "제목에 사용할 수 없는 단어가 들어 있습니다."))
		assertThat(errorsOf(null, "금지")).containsExactly(FieldError("description", "설명에 사용할 수 없는 단어가 들어 있습니다."))
		assertThat(errorsOf("금지", "금지").map { it.field }).containsExactly("title", "description")
		UserQuestPolicy.checkForbiddenWords("괜찮은 제목", null, isForbidden)
		UserQuestPolicy.checkForbiddenWords(null, null, isForbidden)
	}
}
