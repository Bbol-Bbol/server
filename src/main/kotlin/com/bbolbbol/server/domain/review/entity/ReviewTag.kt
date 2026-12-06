package com.bbolbbol.server.domain.review.entity

/** 한줄평 키워드의 큰 분류. 선언 순서가 화면에 보이는 순서다. */
enum class ReviewTagGroup(val label: String) {
	MOOD("분위기"),
	COMPANION("누구랑 가요"),
	ACTIVITY("즐길거리"),
	FACILITY("시설·편의"),
	SERVICE("사람·서비스"),
	TIP("방문 팁"),
}

/**
 * 한줄평에 고르는 키워드(좋은 말만). 이름(코드)이 place_review_tags.tag_code에 저장되므로
 * 문구(label)나 순서는 바꿔도 되지만, 코드를 지우거나 바꾸면 저장된 한줄평을 읽지 못한다. 새 키워드는 더하기만 한다.
 * 선언 순서가 분류 안에서 보이는 순서다. 문구는 칩으로 보이므로 공백 빼고 5글자 이내로 짧게 쓴다(큰 분류가 맥락을 준다).
 */
enum class ReviewTag(val group: ReviewTagGroup, val label: String) {
	// 분위기
	COZY(ReviewTagGroup.MOOD, "아늑해요"),
	QUIET(ReviewTagGroup.MOOD, "조용해요"),
	RELAXED(ReviewTagGroup.MOOD, "여유로워요"),
	LIVELY(ReviewTagGroup.MOOD, "활기차요"),
	SENTIMENTAL(ReviewTagGroup.MOOD, "감성있어요"),
	TRADITIONAL(ReviewTagGroup.MOOD, "고즈넉해요"),
	TRENDY(ReviewTagGroup.MOOD, "힙해요"),
	UNIQUE(ReviewTagGroup.MOOD, "색달라요"),

	// 누구랑 가요
	SOLO(ReviewTagGroup.COMPANION, "혼자"),
	FRIENDS(ReviewTagGroup.COMPANION, "친구"),
	COUPLE(ReviewTagGroup.COMPANION, "연인"),
	FAMILY(ReviewTagGroup.COMPANION, "가족"),
	KIDS(ReviewTagGroup.COMPANION, "아이"),
	PARENTS(ReviewTagGroup.COMPANION, "부모님"),
	PET(ReviewTagGroup.COMPANION, "반려동물"),

	// 즐길거리
	INFORMATIVE(ReviewTagGroup.ACTIVITY, "배울거리"),
	SIGHTS(ReviewTagGroup.ACTIVITY, "볼거리"),
	HANDS_ON(ReviewTagGroup.ACTIVITY, "체험거리"),
	PHOTO_SPOT(ReviewTagGroup.ACTIVITY, "사진 명소"),
	VIEW(ReviewTagGroup.ACTIVITY, "뷰 맛집"),
	WALK(ReviewTagGroup.ACTIVITY, "산책 코스"),
	REST(ReviewTagGroup.ACTIVITY, "쉬어가기"),

	// 시설·편의
	CLEAN(ReviewTagGroup.FACILITY, "깨끗해요"),
	SPACIOUS(ReviewTagGroup.FACILITY, "넓어요"),
	SEATING(ReviewTagGroup.FACILITY, "자리 넉넉"),
	RESTROOM(ReviewTagGroup.FACILITY, "화장실 깔끔"),
	TRANSIT(ReviewTagGroup.FACILITY, "교통 편리"),
	PARKING(ReviewTagGroup.FACILITY, "주차 편리"),
	ACCESSIBLE(ReviewTagGroup.FACILITY, "배리어프리"),

	// 사람·서비스
	KIND(ReviewTagGroup.SERVICE, "친절해요"),
	GUIDE(ReviewTagGroup.SERVICE, "해설 알참"),
	VALUE(ReviewTagGroup.SERVICE, "착한 가격"),

	// 방문 팁
	MORNING(ReviewTagGroup.TIP, "아침 추천"),
	NIGHT(ReviewTagGroup.TIP, "야경 명소"),
	RAINY_DAY(ReviewTagGroup.TIP, "비 오는 날"),
	SEASONAL(ReviewTagGroup.TIP, "사계절 매력"),
	QUICK_STOP(ReviewTagGroup.TIP, "잠깐 들르기"),
	LONG_STAY(ReviewTagGroup.TIP, "오래 머물기"),
	;

	companion object {
		/** 한 한줄평에 고를 수 있는 최대 개수(분류 제한은 없다). 목록 화면에 다 보이도록 3개로 정했다. 서비스가 확인한다. */
		const val MAX_PER_REVIEW = 3
	}
}
