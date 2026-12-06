package com.bbolbbol.server.domain.userquest

import com.bbolbbol.server.domain.userquest.service.FranchiseCafePolicy
import com.bbolbbol.server.global.infra.kakao.KakaoPlaceDoc
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.core.io.ByteArrayResource
import org.springframework.core.io.ClassPathResource

/**
 * 프랜차이즈 카페 판정. 기준 파일(classpath:franchise-cafes.json)은 장소 수집 스크립트와 같은 파일이고,
 * 판정 결과도 스크립트의 franchiseInfo(scripts/lib/collect-lib.mjs, scripts/test/seoul-select.test.mjs의 예)와 같아야 한다.
 */
class FranchiseCafePolicyTest {

	private val policy = FranchiseCafePolicy(ClassPathResource("franchise-cafes.json"))

	private fun doc(name: String, categoryName: String, group: String = "CE7") =
		KakaoPlaceDoc("1", name, categoryName, group, "서울 종로구 1", "서울 종로구 로 1", 37.57, 126.98)

	@Test
	@DisplayName("이름 앞부분(공백 무시)에 목록 브랜드의 표기가 있으면 그 브랜드다")
	fun brandByName() {
		assertThat(policy.brandOf("스타벅스 광화문점", null)).isEqualTo("스타벅스")
		assertThat(policy.brandOf("이디야 종로3가점", null)).isEqualTo("이디야커피")
		assertThat(policy.brandOf("이디야커피 종각점", null)).isEqualTo("이디야커피")
		assertThat(policy.brandOf("메가커피 안국점", null)).isEqualTo("메가MGC커피")
		assertThat(policy.brandOf("메가MGC커피 종로점", null)).isEqualTo("메가MGC커피")
		assertThat(policy.brandOf("폴 바셋 광화문점", null)).isEqualTo("폴바셋")
		assertThat(policy.brandOf("어니언 안국", null)).isNull()
		assertThat(policy.brandOf("동네카페 스타벅스아님", null)).describedAs("앞부분만 본다").isNull()
	}

	@Test
	@DisplayName("카카오 분류 끝 마디: 목록 브랜드면 그 브랜드, 목록 밖이어도 3마디 이상이고 일반 하위 분류가 아니면 브랜드 후보다")
	fun brandByKakaoCategory() {
		assertThat(policy.brandOf("광화문점", "음식점 > 카페 > 커피전문점 > 투썸플레이스")).isEqualTo("투썸플레이스")
		assertThat(policy.brandOf("종로점", "음식점 > 카페 > 커피전문점 > 블루샥")).isEqualTo("블루샥")
		assertThat(policy.brandOf("종로점", "음식점 > 카페 > 설빙")).isEqualTo("설빙")
	}

	@Test
	@DisplayName("일반 하위 분류(목록 낱말이나 카페·전문점·찻집으로 끝남)와 2마디 이하 분류는 브랜드가 아니다")
	fun genericSegmentsAreNotBrands() {
		val generic = listOf(
			"음식점 > 카페 > 커피전문점", "음식점 > 카페 > 테마카페 > 북카페", "음식점 > 카페 > 한옥카페",
			"음식점 > 카페 > 생과일전문점", "음식점 > 카페 > 전통찻집", "음식점 > 카페 > 제과,베이커리", "음식점 > 카페",
		)
		for (category in generic) {
			assertThat(policy.brandOf("동네 가게", category)).describedAs(category).isNull()
		}
		assertThat(policy.brandOf("동네 가게", "")).isNull()
	}

	@Test
	@DisplayName("카페(뽈뽈 카테고리 CAFE)일 때만 프랜차이즈 카페다: 영화관 체인, 스터디카페 체인은 아니다")
	fun onlyCafeCategory() {
		assertThat(policy.isFranchiseCafe(doc("스타벅스 광화문점", "음식점 > 카페 > 커피전문점 > 스타벅스"))).isTrue()
		assertThat(policy.isFranchiseCafe(doc("광화문점", "음식점 > 카페 > 커피전문점 > 메가MGC커피"))).isTrue()
		assertThat(policy.isFranchiseCafe(doc("어니언 안국", "음식점 > 카페 > 커피전문점"))).isFalse()
		assertThat(policy.isFranchiseCafe(doc("메가박스 코엑스", "문화,예술 > 영화,영상 > 영화관 > 메가박스", "CT1"))).isFalse()
		assertThat(policy.isFranchiseCafe(doc("스타벅스 스터디", "음식점 > 카페 > 스터디카페"))).isFalse()
	}

	@Test
	@DisplayName("기준 파일의 브랜드 목록이 비었으면 시작할 때 실패한다(아무것도 거르지 못하는 채로 뜨지 않게)")
	fun emptyBrandsFailFast() {
		val empty = ByteArrayResource("""{"brands": [], "genericCafeSegments": [], "genericCafeSuffixes": []}""".toByteArray())
		assertThatThrownBy { FranchiseCafePolicy(empty) }.isInstanceOf(IllegalStateException::class.java)
	}
}
