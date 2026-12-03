package com.bbolbbol.server.global.seed

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** local 프로파일의 개발용 시드(V900+)를 검증한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class LocalSeedTest {

	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var mvc: MockMvc

	private fun count(sql: String): Int = jdbc.queryForObject(sql, Int::class.java)!!

	private fun login(email: String, pw: String): ResultActions =
		mvc.perform(
			post("/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""{"email":"$email","password":"$pw"}"""),
		)

	@Test
	@DisplayName("샘플 장소가 로드되고 기본 정합성을 만족한다")
	fun places() {
		val total = count("SELECT COUNT(*) FROM places")
		assertThat(total).isGreaterThanOrEqualTo(20)
		assertThat(count("SELECT COUNT(*) FROM places WHERE hot_type = 'CURATED'")).isGreaterThanOrEqualTo(10)
		assertThat(count("SELECT COUNT(*) FROM places p JOIN place_categories c ON c.id = p.category_id")).isEqualTo(total)
		assertThat(count("SELECT COUNT(*) FROM place_categories")).isEqualTo(8)
		assertThat(count("SELECT COUNT(*) FROM places WHERE radius_m > notify_radius_m OR radius_m <= 0")).isZero()
		// 종로구 시드(V900) 33곳은 이름으로 센다(12단계 보정으로 29곳은 카카오 실제 id). 모두 종로 사각형 안에 있다(청계광장은 주소가 중구지만 사각형 안).
		val jongno = SeedPlaces.JONGNO
		assertThat(count("SELECT COUNT(*) FROM places WHERE $jongno")).isEqualTo(33)
		assertThat(count("SELECT COUNT(DISTINCT name) FROM places WHERE $jongno")).isEqualTo(33)
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $jongno" +
					" AND (lat NOT BETWEEN 37.56 AND 37.62 OR lng NOT BETWEEN 126.94 AND 127.02)",
			),
		).isZero()
		// 보정하지 않은 4곳만 SAMPLE-NNN과 example.com 가짜 링크로 남고, 나머지는 카카오 링크다
		assertThat(count("SELECT COUNT(*) FROM places WHERE kakao_place_id LIKE 'SAMPLE-%'")).isEqualTo(4)
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $jongno AND kakao_place_id NOT LIKE 'SAMPLE-%'" +
					" AND kakao_place_url <> CONCAT('https://place.map.kakao.com/', kakao_place_id)",
			),
		).isZero()
		assertThat(count("SELECT COUNT(*) FROM places WHERE name = '경복궁'")).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM places WHERE reward_point = 150")).isGreaterThanOrEqualTo(2)
		// 보정은 주소·좌표·id·링크만 바꿨다. 추천 표시, 한옥 카페 포인트, 큰 반경, 행 순서(경복궁이 id 1)는 보정 전(dad4238)과 같다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $jongno AND hot_type = 'CURATED'")).isEqualTo(12)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $jongno AND reward_point = 150")).isEqualTo(2)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $jongno AND radius_m = 300")).isEqualTo(10)
		assertThat(count("SELECT id FROM places WHERE name = '경복궁'")).isEqualTo(1)
	}

	@Test
	@DisplayName("테스트 지역(동작구) 장소: 카카오 실제 id와 링크를 쓰고 동작구 주소와 사각형 안에 있으며 추천이 6곳이다")
	fun testAreaPlaces() {
		// 동작구 주소는 V902에만 있다(종로 시드는 종로·중구, 서울 시드 V903은 동작구를 뺀다)
		val testArea = SeedPlaces.DONGJAK
		assertThat(count("SELECT COUNT(*) FROM places WHERE $testArea")).isEqualTo(24)
		assertThat(count("SELECT COUNT(DISTINCT kakao_place_id) FROM places WHERE $testArea")).isEqualTo(24)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $testArea AND hot_type = 'CURATED'")).isEqualTo(6)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $testArea AND kakao_place_id LIKE 'SAMPLE-%'")).isZero()
		// 사각형은 수집 스크립트의 dongjak 지역(scripts/lib/collect-lib.mjs)과 같다
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $testArea" +
					" AND (lat NOT BETWEEN 37.47 AND 37.525 OR lng NOT BETWEEN 126.895 AND 126.99" +
					" OR kakao_place_url <> CONCAT('https://place.map.kakao.com/', kakao_place_id) OR reward_point IS NOT NULL)",
			),
		).isZero()
	}

	@Test
	@DisplayName("서울 장소(V903): 동작구를 뺀 서울 주소만 있고 종로·동작구 시드와 id·이름이 겹치지 않으며 추천과 포인트는 비어 있다")
	fun seoulPlaces() {
		val seoul = SeedPlaces.SEOUL
		// 2026-12-03 생성 3,682곳. 다시 만들어도 크게 줄지 않았는지 하한으로 본다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul")).isGreaterThan(3000)
		// 동작구 주소(지번이나 도로명)는 V902 24곳뿐이다
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE address LIKE '서울 동작구%' OR road_address LIKE '서울 동작구%'"),
		).isEqualTo(24)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul AND address NOT LIKE '서울 %'")).isZero()
		// id는 DB 전체에서 유일하고, 이름은 종로(V900, 위 places 테스트의 33곳)·동작구(V902) 시드와 겹치지 않는다
		assertThat(count("SELECT COUNT(*) - COUNT(DISTINCT kakao_place_id) FROM places")).isZero()
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE $seoul AND name IN (SELECT name FROM places WHERE ${SeedPlaces.DONGJAK})"),
		).isZero()
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $seoul" +
					" AND (kakao_place_url <> CONCAT('https://place.map.kakao.com/', kakao_place_id)" +
					" OR hot_type IS NOT NULL OR reward_point IS NOT NULL OR active <> TRUE)",
			),
		).isZero()
		// 유적은 궁 안 건물(종로 시드 궁 이름 + 공백), 부속 건물, 표지석(터·현장·장소)을 이름으로 뺐다
		val heritageNameRule = listOf("%터", "%현장", "%장소", "%정자각", "%비각", "%범종각", "%영각", "%홍살문", "%재실", "경복궁 %", "창덕궁 %", "덕수궁 %", "경희궁 %")
			.joinToString(" OR ") { "name LIKE '$it'" }
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $seoul" +
					" AND category_id = (SELECT id FROM place_categories WHERE code = 'HERITAGE') AND ($heritageNameRule)",
			),
		).isZero()
		// 사각형은 수집 스크립트의 seoul 지역(scripts/lib/collect-lib.mjs)과 같다
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE $seoul AND (lat NOT BETWEEN 37.424 AND 37.706 OR lng NOT BETWEEN 126.759 AND 127.189)"),
		).isZero()
		// 종로·동작구 밖에서도 주변 장소가 있다(강남역, 홍대입구역, 노원역에서 약 1km 사각형)
		for ((lat, lng) in listOf(37.4979 to 127.0276, 37.5572 to 126.9245, 37.6551 to 127.0613)) {
			assertThat(
				count("SELECT COUNT(*) FROM places WHERE lat BETWEEN ${lat - 0.009} AND ${lat + 0.009} AND lng BETWEEN ${lng - 0.011} AND ${lng + 0.011}"),
			).`as`("($lat, $lng) 근처").isGreaterThan(0)
		}
	}

	@Test
	@DisplayName("데모 계정이 문서의 비밀번호로 로그인된다")
	fun demoLogin() {
		for (email in listOf("demo1@example.com", "demo2@example.com", "demo4@example.com")) {
			login(email, DEMO_PW)
				.andExpect(status().isOk)
				.andExpect(jsonPath("$.data.accessToken").isNotEmpty)
				.andExpect(jsonPath("$.data.refreshToken").isNotEmpty)
		}
	}

	@Test
	@DisplayName("탈퇴 계정은 AUTH4011이고 계정 상태가 시드와 일치한다")
	fun withdrawn() {
		login("demo3@example.com", DEMO_PW)
			.andExpect(status().isUnauthorized)
			.andExpect(jsonPath("$.code").value("AUTH4011"))
		val demo1 = jdbc.queryForMap(
			"SELECT id, status, nickname, onboarding_completed FROM users WHERE email = 'demo1@example.com'",
		)
		assertThat((demo1["id"] as Number).toLong()).isEqualTo(1L)
		assertThat(demo1["status"]).isEqualTo("ACTIVE")
		assertThat(demo1["nickname"]).isNotNull
		assertThat(demo1["onboarding_completed"]).isEqualTo(true)
		assertThat(jdbc.queryForObject("SELECT status FROM users WHERE email = 'demo3@example.com'", String::class.java))
			.isEqualTo("WITHDRAWN")
		assertThat(count("SELECT COUNT(*) FROM users WHERE nickname IS NULL")).isEqualTo(1)
	}

	@Test
	@DisplayName("도착 인증 시드: demo1은 4건 1050점, demo4는 3건 750점이고 내역 합계와 일치하며 경복궁은 demo1이 방문한 적 없다")
	fun completionsSeed() {
		fun sum(email: String) = count(
			"SELECT COALESCE(SUM(h.point), 0) FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email = '$email'",
		)
		fun earned(email: String) = count(
			"SELECT COALESCE(SUM(c.earned_point), 0) FROM completions c JOIN users u ON u.id = c.user_id WHERE u.email = '$email'",
		)
		// V920의 demo 7건 + V921의 집계용 사용자(crowd) 종로 27건 + V922의 crowd 동작구 20건
		assertThat(count("SELECT COUNT(*) FROM completions")).isEqualTo(54)
		assertThat(count("SELECT COUNT(*) FROM point_histories")).isEqualTo(54)
		assertThat(sum("demo1@example.com")).isEqualTo(1050).isEqualTo(earned("demo1@example.com"))
		assertThat(sum("demo4@example.com")).isEqualTo(750).isEqualTo(earned("demo4@example.com"))
		assertThat(
			count(
				"SELECT COUNT(*) FROM completions c JOIN places p ON p.id = c.place_id JOIN users u ON u.id = c.user_id" +
					" WHERE u.email = 'demo1@example.com' AND p.name = '경복궁'",
			),
		).isZero()
		assertThat(count("SELECT COUNT(*) FROM completions WHERE completed_at >= CURRENT_TIMESTAMP")).isZero()
	}

	@Test
	@DisplayName("추천 시드: demo1(20대 남성)에게 모든 구역이 나오고, 집계용 계정도 로그인되며 점수가 내역과 일치한다")
	fun recommendationSeed() {
		assertThat(count("SELECT COUNT(*) FROM users WHERE email LIKE 'crowd%@example.com' AND age_group IS NOT NULL AND gender IS NOT NULL")).isEqualTo(12)
		login("crowd01@example.com", DEMO_PW).andExpect(status().isOk)
		assertThat(
			count("SELECT COALESCE(SUM(h.point), 0) FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email LIKE 'crowd%'"),
		).isEqualTo(
			count("SELECT COALESCE(SUM(c.earned_point), 0) FROM completions c JOIN users u ON u.id = c.user_id WHERE u.email LIKE 'crowd%'"),
		)
		// local에서는 토큰이 없으면 demo1(id 1)로 인증된다
		mvc.perform(get("/places/recommendations?lat=37.5796&lng=126.977"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.sections[*].type").value(org.hamcrest.Matchers.contains("AGE_GENDER", "INTEREST", "INTEREST", "AGE", "GENDER", "CURATED")))
			.andExpect(jsonPath("$.data.sections[0].title").value("20대 남성에게 인기"))
			.andExpect(jsonPath("$.data.sections[0].places[0].name").value("차마시는뜰(한옥 찻집)"))
			.andExpect(jsonPath("$.data.sections[0].places[0].badges[*].label").value(org.hamcrest.Matchers.contains("20대 남성 인기", "20대 인기", "남성 인기", "카페")))
	}

	@Test
	@DisplayName("동작구 추천 시드: 흑석동에서도 demo1에게 인기 구역이 나오고, 3km 안에 유적지가 없어 유적지 구역은 빠진다")
	fun dongjakRecommendationSeed() {
		// 중앙대 근처. 종로의 인기 장소(V921)는 반경 밖이라 동작구 인기 기록(V922)으로만 채워진다
		mvc.perform(get("/places/recommendations?lat=37.5050&lng=126.9570"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.sections[*].type").value(org.hamcrest.Matchers.contains("AGE_GENDER", "INTEREST", "AGE", "GENDER", "CURATED")))
			.andExpect(jsonPath("$.data.sections[0].title").value("20대 남성에게 인기"))
			.andExpect(jsonPath("$.data.sections[0].places[0].name").value("블루포트 중앙대학교점"))
			.andExpect(jsonPath("$.data.sections[0].places[0].badges[*].label").value(org.hamcrest.Matchers.contains("20대 남성 인기", "20대 인기", "남성 인기", "카페")))
			.andExpect(jsonPath("$.data.sections[1].title").value("카페 추천"))
	}

	companion object {
		const val DEMO_PW = "demo1234!"
	}
}
