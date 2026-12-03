package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.service.KakaoCategoryMapper
import com.bbolbbol.server.domain.userquest.service.UserQuestPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class KakaoCategoryMapperTest {

	private fun map(categoryName: String, group: String = "") = KakaoCategoryMapper.map(categoryName, group)

	@Test
	@DisplayName("카카오 카테고리를 뽈뽈 카테고리 8가지로 옮긴다")
	fun mapsEveryCategory() {
		val cases = listOf(
			Triple("음식점 > 카페 > 커피전문점", "CE7", "CAFE"),
			Triple("서비스,산업 > 스터디카페", "", "STUDY_CAFE"),
			Triple("여행 > 공원 > 도시근린공원", "", "PARK"),
			Triple("교육,학문 > 도서관 > 공공도서관", "", "LIBRARY"),
			Triple("문화,예술 > 영화,영상 > 영화관 > 멀티플렉스", "CT1", "MOVIE"),
			Triple("문화,예술 > 박물관 > 역사박물관", "CT1", "MUSEUM"),
			Triple("문화,예술 > 미술관", "CT1", "MUSEUM"),
			Triple("여행 > 관광,명소 > 문화유적 > 사적", "AT4", "HERITAGE"),
			Triple("여행 > 관광,명소 > 고궁", "AT4", "HERITAGE"),
			Triple("여행 > 관광,명소 > 유적", "", "HERITAGE"),
			Triple("가정,생활 > 백화점", "MT1", "SHOPPING"),
			Triple("가정,생활 > 쇼핑몰", "", "SHOPPING"),
			Triple("가정,생활 > 대형마트", "MT1", "SHOPPING"),
		)
		for ((name, group, expected) in cases) {
			assertThat(map(name, group)).describedAs("$name / $group").isEqualTo(expected)
		}
	}

	@Test
	@DisplayName("스터디카페는 카페 그룹(CE7)으로도 분류되지만 스터디카페로 옮긴다(스터디카페를 먼저 본다)")
	fun studyCafeBeatsCafeGroup() {
		assertThat(map("음식점 > 카페 > 스터디카페", "CE7")).isEqualTo("STUDY_CAFE")
		assertThat(map("음식점 > 카페 > 커피전문점", "CE7")).isEqualTo("CAFE")
	}

	@Test
	@DisplayName("카페 그룹 코드가 있으면 카테고리 경로의 다른 낱말보다 먼저 카페로 본다")
	fun cafeGroupCodeFirst() {
		assertThat(map("여행 > 공원 > 카페", "CE7")).isEqualTo("CAFE")
		assertThat(map("여행 > 공원 > 카페", "")).isEqualTo("PARK")
	}

	@Test
	@DisplayName("맞는 카테고리가 없으면 null이다(편의점, 음식점, 병원, 빈 값)")
	fun unknownIsNull() {
		assertThat(map("가정,생활 > 편의점", "CS2")).isNull()
		assertThat(map("음식점 > 한식 > 칼국수", "FD6")).isNull()
		assertThat(map("의료,건강 > 병원", "HP8")).isNull()
		assertThat(map("")).isNull()
	}

	@Test
	@DisplayName("새 장소의 인증 반경: 공원과 유적지는 300m, 그 밖과 카테고리 없음은 100m")
	fun newPlaceRadius() {
		assertThat(UserQuestPolicy.newPlaceRadius("PARK")).isEqualTo(300)
		assertThat(UserQuestPolicy.newPlaceRadius("HERITAGE")).isEqualTo(300)
		for (code in listOf("CAFE", "STUDY_CAFE", "LIBRARY", "MOVIE", "MUSEUM", "SHOPPING")) {
			assertThat(UserQuestPolicy.newPlaceRadius(code)).describedAs(code).isEqualTo(100)
		}
		assertThat(UserQuestPolicy.newPlaceRadius(null)).isEqualTo(100)
	}

	@Test
	@DisplayName("서울 판정: 지번 주소나 도로명 주소가 서울로 시작하면 서울이다")
	fun seoul() {
		assertThat(UserQuestPolicy.isInSeoul("서울 종로구 세종로 1", "")).isTrue()
		assertThat(UserQuestPolicy.isInSeoul("", "서울 종로구 사직로 161")).isTrue()
		assertThat(UserQuestPolicy.isInSeoul("서울특별시 종로구 세종로 1", "")).isTrue()
		assertThat(UserQuestPolicy.isInSeoul("경기 광명시 철산동 1", "경기 광명시 철산로 1")).isFalse()
		assertThat(UserQuestPolicy.isInSeoul("부산 해운대구 우동", "부산 해운대구 해운대해변로 1")).isFalse()
		assertThat(UserQuestPolicy.isInSeoul("", "")).isFalse()
		assertThat(UserQuestPolicy.isInSeoul("경기 성남시 서울대로 1", "")).isFalse()
	}
}
