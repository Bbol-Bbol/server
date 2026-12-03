package com.bbolbbol.server.global.infra.kakao

import com.bbolbbol.server.global.error.BusinessException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class FakeKakaoLocalClientTest {

	private val client = FakeKakaoLocalClient()

	private fun names(docs: List<KakaoPlaceDoc>) = docs.map { it.name }

	@Test
	@DisplayName("이름에 검색어가 들어 있는 장소를 찾는다(공백과 대소문자는 무시)")
	fun searchByName() {
		assertThat(names(client.searchKeyword("경복궁"))).containsExactly("경복궁")
		assertThat(names(client.searchKeyword("  경 복 궁 "))).containsExactly("경복궁")
		assertThat(names(client.searchKeyword("스타벅스"))).containsExactly("스타벅스 중앙대점")
		assertThat(names(client.searchKeyword("도서관"))).contains("정독도서관", "중앙대학교 서울캠퍼스 중앙도서관")
		assertThat(client.searchKeyword("없는장소이름")).isEmpty()
		assertThat(client.searchKeyword("   ")).isEmpty()
	}

	@Test
	@DisplayName("카테고리 경로에 검색어가 들어 있어도 찾는다(공원 검색)")
	fun searchByCategory() {
		val parks = names(client.searchKeyword("공원"))
		assertThat(parks).contains("마로니에공원(대학로)", "사육신공원", "서울숲")
	}

	@Test
	@DisplayName("좌표를 주면 가까운 순으로 정렬하고, 반경까지 주면 그 안만 돌려준다")
	fun searchByDistance() {
		// 경복궁 근처에서 "카페": 광화문 가짜 카페가 어니언 안국보다 가깝다
		val near = client.searchKeyword("카페", lat = 37.5796, lng = 126.977)
		assertThat(names(near)).startsWith("뽈뽈 테스트 카페 광화문점")
		val distances = near.map { distance(37.5796, 126.977, it) }
		assertThat(distances).isSorted()

		val within = client.searchKeyword("카페", lat = 37.5796, lng = 126.977, radiusM = 1000)
		assertThat(names(within)).contains("뽈뽈 테스트 카페 광화문점").doesNotContain("스타벅스 중앙대점")
		assertThat(within.all { distance(37.5796, 126.977, it) <= 1000 }).isTrue()
	}

	@Test
	@DisplayName("거리순이 아니면(sortByDistance=false) 반경 안만 남기고 고정 데이터 순서를 그대로 둔다")
	fun searchWithinRadiusWithoutSorting() {
		val all = client.searchKeyword("카페")
		val within = client.searchKeyword("카페", lat = 37.5665, lng = 126.978, radiusM = 20_000, sortByDistance = false)
		// 서울시청에서 20km 밖인 장소가 없으므로 순서와 내용이 좌표 없이 찾은 것과 같다
		assertThat(names(within)).isEqualTo(names(all))
		val near = client.searchKeyword("카페", lat = 37.5796, lng = 126.977, radiusM = 1000, sortByDistance = false)
		assertThat(near.all { distance(37.5796, 126.977, it) <= 1000 }).isTrue()
		assertThat(names(near)).isEqualTo(names(all).filter { it in names(near) })
	}

	@Test
	@DisplayName("size는 1~15로 맞추고 그만큼만 돌려준다")
	fun sizeIsClamped() {
		assertThat(client.searchKeyword("카페", size = 1)).hasSize(1)
		assertThat(client.searchKeyword("카페", size = 0)).hasSize(1)
		assertThat(client.searchKeyword("카페", size = 100).size).isLessThanOrEqualTo(15)
	}

	@Test
	@DisplayName("특수 검색어 DEV-KAKAO-DOWN은 카카오 장애(KAKAO502)를 일으킨다")
	fun downQuery() {
		assertThatThrownBy { client.searchKeyword(FakeKakaoLocalClient.DOWN_QUERY) }
			.isInstanceOfSatisfying(BusinessException::class.java) { assertThat(it.errorCode.code).isEqualTo("KAKAO502") }
		assertThatThrownBy { client.searchKeyword("  ${FakeKakaoLocalClient.DOWN_QUERY} ") }.isInstanceOf(BusinessException::class.java)
	}

	@Test
	@DisplayName("고정 데이터: id가 겹치지 않고, 서울 장소와 서울 밖 장소, 편의점, 스터디카페가 모두 들어 있다")
	fun fixedData() {
		val docs = FakeKakaoLocalClient.DOCS
		assertThat(docs.map { it.id }).doesNotHaveDuplicates()
		assertThat(docs.any { !it.address.startsWith("서울") }).describedAs("서울 밖 장소").isTrue()
		assertThat(docs.any { it.address.startsWith("서울") && it.id.startsWith("FAKE-") }).describedAs("시드에 없는 서울 장소").isTrue()
		assertThat(docs.any { it.address.startsWith("서울 종로구") && !it.id.startsWith("FAKE-") }).describedAs("종로 시드 장소").isTrue()
		assertThat(docs.none { it.id.startsWith("SAMPLE-") }).describedAs("보정 전 샘플 id가 남지 않음").isTrue()
		assertThat(docs.any { it.categoryName.contains("편의점") }).isTrue()
		assertThat(docs.any { it.categoryName.contains("스터디카페") }).isTrue()
		assertThat(docs.all { it.name.length <= 100 && it.id.length <= 30 }).isTrue()
	}

	private fun distance(lat: Double, lng: Double, doc: KakaoPlaceDoc): Double {
		val p1 = Math.toRadians(lat)
		val p2 = Math.toRadians(doc.lat)
		val a = Math.sin((p2 - p1) / 2).let { it * it } +
			Math.cos(p1) * Math.cos(p2) * Math.sin(Math.toRadians(doc.lng - lng) / 2).let { it * it }
		return 2 * 6_371_000.0 * Math.asin(Math.min(1.0, Math.sqrt(a)))
	}
}
