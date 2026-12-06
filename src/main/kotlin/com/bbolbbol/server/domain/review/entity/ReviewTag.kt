package com.bbolbbol.server.domain.review.entity

/** 한줄평 키워드의 큰 분류. 선언 순서가 화면에 보이는 순서다. */
enum class ReviewTagGroup(val label: String) {
	MOOD("분위기"),
	COMPANION("함께 가기 좋은 사람"),
	ACTIVITY("즐길거리"),
	FACILITY("시설·편의"),
	SERVICE("사람·서비스"),
	TIP("방문 팁"),
}

/**
 * 한줄평에 고르는 키워드(좋은 말만). 이름(코드)이 place_review_tags.tag_code에 저장되므로
 * 문구(label)나 순서는 바꿔도 되지만, 코드를 지우거나 바꾸면 저장된 한줄평을 읽지 못한다. 새 키워드는 더하기만 한다.
 * 선언 순서가 분류 안에서 보이는 순서다.
 */
enum class ReviewTag(val group: ReviewTagGroup, val label: String) {
	// 분위기
	COZY(ReviewTagGroup.MOOD, "아늑해요"),
	QUIET(ReviewTagGroup.MOOD, "조용해요"),
	RELAXED(ReviewTagGroup.MOOD, "여유로워요"),
	LIVELY(ReviewTagGroup.MOOD, "활기차요"),
	SENTIMENTAL(ReviewTagGroup.MOOD, "감성적이에요"),
	TRADITIONAL(ReviewTagGroup.MOOD, "전통적인 멋이 있어요"),
	TRENDY(ReviewTagGroup.MOOD, "요즘 감성이에요"),
	EXOTIC(ReviewTagGroup.MOOD, "이국적이에요"),

	// 함께 가기 좋은 사람
	SOLO(ReviewTagGroup.COMPANION, "혼자 가기 좋아요"),
	FRIENDS(ReviewTagGroup.COMPANION, "친구와 가기 좋아요"),
	COUPLE(ReviewTagGroup.COMPANION, "연인과 가기 좋아요"),
	FAMILY(ReviewTagGroup.COMPANION, "가족과 가기 좋아요"),
	KIDS(ReviewTagGroup.COMPANION, "아이와 가기 좋아요"),
	PARENTS(ReviewTagGroup.COMPANION, "부모님과 가기 좋아요"),
	PET(ReviewTagGroup.COMPANION, "반려동물과 가기 좋아요"),

	// 즐길거리
	INFORMATIVE(ReviewTagGroup.ACTIVITY, "유익해요"),
	SIGHTS(ReviewTagGroup.ACTIVITY, "볼거리가 많아요"),
	HANDS_ON(ReviewTagGroup.ACTIVITY, "체험거리가 있어요"),
	PHOTO_SPOT(ReviewTagGroup.ACTIVITY, "사진 찍기 좋아요"),
	VIEW(ReviewTagGroup.ACTIVITY, "경치가 좋아요"),
	WALK(ReviewTagGroup.ACTIVITY, "산책하기 좋아요"),
	REST(ReviewTagGroup.ACTIVITY, "쉬어가기 좋아요"),

	// 시설·편의
	CLEAN(ReviewTagGroup.FACILITY, "깨끗해요"),
	SPACIOUS(ReviewTagGroup.FACILITY, "넓어요"),
	SEATING(ReviewTagGroup.FACILITY, "앉을 곳이 많아요"),
	RESTROOM(ReviewTagGroup.FACILITY, "화장실이 편해요"),
	TRANSIT(ReviewTagGroup.FACILITY, "대중교통으로 가기 편해요"),
	PARKING(ReviewTagGroup.FACILITY, "주차하기 편해요"),
	ACCESSIBLE(ReviewTagGroup.FACILITY, "휠체어·유모차로 다니기 편해요"),

	// 사람·서비스
	KIND(ReviewTagGroup.SERVICE, "친절해요"),
	GUIDE(ReviewTagGroup.SERVICE, "해설·안내가 좋아요"),
	VALUE(ReviewTagGroup.SERVICE, "가격이 착해요"),

	// 방문 팁
	MORNING(ReviewTagGroup.TIP, "아침에 가기 좋아요"),
	NIGHT(ReviewTagGroup.TIP, "야경이 예뻐요"),
	RAINY_DAY(ReviewTagGroup.TIP, "비 오는 날 가기 좋아요"),
	SEASONAL(ReviewTagGroup.TIP, "계절마다 매력이 달라요"),
	QUICK_STOP(ReviewTagGroup.TIP, "잠깐 들르기 좋아요"),
	LONG_STAY(ReviewTagGroup.TIP, "오래 머물기 좋아요"),
	;

	companion object {
		/** 한 한줄평에 고를 수 있는 최대 개수(분류 제한은 없다). 서비스가 확인한다. */
		const val MAX_PER_REVIEW = 5
	}
}
