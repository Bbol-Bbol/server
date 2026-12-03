package com.bbolbbol.server.domain.userquest.service

/**
 * 카카오 장소의 카테고리(category_name, category_group_code)를 우리 장소 카테고리 코드로 옮긴다. 맞는 것이 없으면 null이다(편의점 등).
 * 검사 순서가 중요하다: 스터디카페는 카페(CE7)로도 분류되므로 먼저 본다. 장소 수집 스크립트(scripts/lib/collect-lib.mjs)의 accept 목록과
 * 같은 낱말을 쓰지만 그대로 옮기지는 않았다(그쪽은 CAFE의 빈 목록이 "모두 채택"이라는 뜻이라 여기서는 틀리다).
 */
object KakaoCategoryMapper {

	/** 카카오 카테고리 그룹 코드: 카페. */
	const val CAFE_GROUP_CODE = "CE7"

	private val MUSEUM_WORDS = listOf("박물관", "미술관")
	private val HERITAGE_WORDS = listOf("문화유적", "고궁", "사적", "유적")
	private val SHOPPING_WORDS = listOf("백화점", "쇼핑", "대형마트")

	fun map(categoryName: String, categoryGroupCode: String): String? = when {
		"스터디카페" in categoryName -> "STUDY_CAFE"
		categoryGroupCode == CAFE_GROUP_CODE -> "CAFE"
		"공원" in categoryName -> "PARK"
		"도서관" in categoryName -> "LIBRARY"
		"영화관" in categoryName -> "MOVIE"
		MUSEUM_WORDS.any { it in categoryName } -> "MUSEUM"
		HERITAGE_WORDS.any { it in categoryName } -> "HERITAGE"
		SHOPPING_WORDS.any { it in categoryName } -> "SHOPPING"
		else -> null
	}
}
