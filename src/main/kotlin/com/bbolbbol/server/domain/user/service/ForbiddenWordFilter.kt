package com.bbolbbol.server.domain.user.service

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.Resource
import org.springframework.stereotype.Component
import java.text.Normalizer
import java.util.Locale

/**
 * 닉네임 금칙어 필터. 목록은 리소스 파일(기본 classpath:forbidden-words.txt)에서 읽음
 * 공백/특수문자를 제거하고 소문자로 맞춘 뒤 포함 여부를 검사해 우회 입력을 막음
 *
 * (userquest 추가) 사용자 퀘스트의 제목, 설명 검사([containsForbiddenWordInContent])도 같은 목록을 쓰되 두 가지가 다르다.
 * - 목록 파일에서 `# @nickname-only` 줄 아래(다음 `# @all` 줄 전까지)의 낱말(사칭 방지 낱말)은 닉네임에만 쓴다. 표시가 없는 낱말은 둘 다에 쓴다.
 * - 공백과 줄바꿈으로 나눈 낱말마다 비교한다(낱말 안의 기호는 지우지만 공백을 넘어 이어 붙이지 않는다). 긴 문장에서 낱말 경계를 넘어 걸리는 오탐을 줄인다.
 * 닉네임 검사([containsForbiddenWord])는 전과 같다.
 */
@Component
class ForbiddenWordFilter(words: List<String>, contentWords: List<String> = words) {

	@Autowired
	constructor(
		@Value("\${bbolbbol.nickname.forbidden-words-location:classpath:forbidden-words.txt}") resource: Resource,
	) : this(load(resource))

	private constructor(lists: WordLists) : this(lists.all, lists.content)

	private val words: List<String> = words.map(::normalize).filter { it.isNotEmpty() }

	private val contentWords: List<String> = contentWords.map(::normalize).filter { it.isNotEmpty() }

	fun containsForbiddenWord(text: String?): Boolean {
		if (text == null) return false
		val n = normalize(text)
		return words.any { n.contains(it) }
	}

	/** (userquest 추가) 사용자 퀘스트의 제목, 설명에 금칙어(닉네임 전용 낱말 제외)가 있는가. 공백과 줄바꿈을 넘어 이어 붙이지 않는다. null이면 false. */
	fun containsForbiddenWordInContent(text: String?): Boolean {
		if (text.isNullOrEmpty()) return false
		val tokens = Normalizer.normalize(text, Normalizer.Form.NFKC).split(SEPARATOR).map(::normalize).filter { it.isNotEmpty() }
		return tokens.any { token -> contentWords.any { token.contains(it) } }
	}

	/** 목록 파일에서 읽은 낱말: all은 닉네임용(전부), content는 제목, 설명용(닉네임 전용 구역 제외). */
	private class WordLists(val all: List<String>, val content: List<String>)

	companion object {
		private val NON_WORD = Regex("[^\\p{L}\\p{N}]")

		/** 제목, 설명을 낱말로 나누는 구분자: 공백류(줄바꿈, 탭, 유니코드 공백과 줄·문단 구분 문자 포함). */
		private val SEPARATOR = Regex("[\\s\\p{Z}]+")

		private const val NICKNAME_ONLY_MARK = "# @nickname-only"
		private const val ALL_MARK = "# @all"

		internal fun normalize(s: String): String =
			NON_WORD.replace(Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT), "")

		private fun load(resource: Resource): WordLists {
			val all = mutableListOf<String>()
			val content = mutableListOf<String>()
			var nicknameOnly = false
			resource.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
				.lines()
				.map { it.trim() }
				.forEach { line ->
					when {
						line == NICKNAME_ONLY_MARK -> nicknameOnly = true
						line == ALL_MARK -> nicknameOnly = false
						line.isEmpty() || line.startsWith("#") -> Unit
						else -> {
							all += line
							if (!nicknameOnly) content += line
						}
					}
				}
			return WordLists(all, content)
		}
	}
}
