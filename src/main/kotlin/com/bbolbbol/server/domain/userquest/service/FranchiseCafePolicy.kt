package com.bbolbbol.server.domain.userquest.service

import com.bbolbbol.server.global.infra.kakao.KakaoPlaceDoc
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.Resource
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.Locale

/**
 * 대형 프랜차이즈 카페 판정(퀘스트 장소 범위 결정: 프랜차이즈 카페는 퀘스트 장소가 아니다).
 *
 * 기준은 리소스 파일(기본 classpath:franchise-cafes.json)에서 읽는다. 장소 수집 스크립트(scripts/lib/collect-lib.mjs)도 같은 파일을 읽으므로
 * 브랜드를 더하거나 뺄 때는 그 파일만 고친다. 판정 방식도 스크립트의 franchiseInfo와 같다(카카오 분류 기준, --franchise-basis category):
 * 1) 이름(공백 무시, 소문자) 앞부분이나 카카오 분류 끝 마디 앞부분이 목록 브랜드의 표기와 맞으면 그 브랜드다.
 * 2) 목록에 없어도 카카오 분류가 3마디 이상이고 끝 마디가 일반 하위 분류(목록 낱말이거나 정해진 끝 글자로 끝남)가 아니면 브랜드 후보로 본다.
 * 프랜차이즈 카페는 뽈뽈 카테고리가 카페(CAFE)인 장소만이다. 영화관, 스터디카페 체인은 거르지 않는다.
 */
@Component
class FranchiseCafePolicy(
	@Value("\${bbolbbol.franchise-cafes-location:classpath:franchise-cafes.json}") resource: Resource,
) {

	private class Brand(val name: String, val aliases: List<String>)

	private val brands: List<Brand>
	private val genericSegments: Set<String>
	private val genericSuffixes: List<String>

	init {
		val root: JsonNode = resource.inputStream.use { JsonMapper.builder().build().readTree(it) }
		brands = items(root.path("brands")).map { b -> Brand(b.path("brand").asString(), strings(b.path("aliases")).map(::compact)) }
		genericSegments = strings(root.path("genericCafeSegments")).toSet()
		genericSuffixes = strings(root.path("genericCafeSuffixes"))
		check(brands.isNotEmpty()) { "프랜차이즈 카페 기준 파일에 브랜드가 없습니다: ${resource.description}" }
		check(brands.all { it.name.isNotBlank() && it.aliases.isNotEmpty() && it.aliases.none(String::isEmpty) }) {
			"프랜차이즈 카페 기준 파일의 브랜드에 이름이나 표기가 비어 있습니다: ${resource.description}"
		}
	}

	/** 카카오 장소가 프랜차이즈 카페(뽈뽈 카테고리 CAFE이고 브랜드가 있음)인가. */
	fun isFranchiseCafe(doc: KakaoPlaceDoc): Boolean =
		KakaoCategoryMapper.map(doc.categoryName, doc.categoryGroupCode) == CAFE && brandOf(doc.name, doc.categoryName) != null

	/** 이름과 카카오 분류(category_name)로 본 브랜드 이름. 프랜차이즈가 아니면 null. 카테고리(카페인지)는 보지 않는다. */
	fun brandOf(name: String, kakaoCategory: String?): String? {
		val compactName = compact(name)
		val segments = kakaoCategory?.takeIf { it.isNotBlank() }?.split(">")?.map { it.trim() }.orEmpty()
		val last = segments.lastOrNull().orEmpty()
		val compactLast = compact(last)
		brands.firstOrNull { brand ->
			brand.aliases.any { compactName.startsWith(it) || (compactLast.isNotEmpty() && compactLast.startsWith(it)) }
		}?.let { return it.name }
		return if (segments.size >= 3 && last.isNotEmpty() && !isGeneric(last)) last else null
	}

	private fun isGeneric(segment: String): Boolean = segment in genericSegments || genericSuffixes.any { segment.endsWith(it) }

	private companion object {
		const val CAFE = "CAFE"
		val WHITESPACE = Regex("\\s+")

		/** 스크립트의 compact와 같다: 공백을 모두 빼고 소문자로. */
		fun compact(s: String): String = WHITESPACE.replace(s, "").lowercase(Locale.ROOT)

		/** JSON 배열의 원소들(배열이 아니거나 없으면 빈 목록). */
		fun items(array: JsonNode): List<JsonNode> = if (array.isArray) (0 until array.size()).map { array.get(it) } else emptyList()

		fun strings(array: JsonNode): List<String> = items(array).map { it.asString() }
	}
}
