package com.bbolbbol.server.global.seed

import com.bbolbbol.server.domain.user.service.ForbiddenWordFilter
import com.bbolbbol.server.domain.userquest.repository.UserQuestRepository
import com.bbolbbol.server.global.infra.kakao.FakeKakaoLocalClient
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate

/**
 * local 프로파일의 개발용 시드(V900+)를 검증한다.
 * 개발 PC의 환경변수에 카카오 REST 키가 있어도 실제 카카오를 부르지 않도록(키와 검색어가 밖으로 나가지 않게) 키를 비운다(ProfileGuardTest와 같은 방식).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
@TestPropertySource(properties = ["KAKAO_REST_API_KEY="])
class LocalSeedTest {

	@Autowired lateinit var jdbc: JdbcTemplate
	@Autowired lateinit var mvc: MockMvc
	@Autowired lateinit var json: JsonMapper
	@Autowired lateinit var quests: UserQuestRepository
	@Autowired lateinit var clock: Clock
	@Autowired lateinit var forbiddenWords: ForbiddenWordFilter

	/** demo1과 demo4(V901, V920). V940이 랭킹 확인용 계정의 기록을 더하므로 이 둘의 기록은 따로 가려서 센다. */
	private val demoOneAndFour = "(SELECT id FROM users WHERE email IN ('demo1@example.com', 'demo4@example.com'))"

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
		// Notion 명세의 8개에 행사(EVENT, V705)를 더해 9개다
		assertThat(count("SELECT COUNT(*) FROM place_categories")).isEqualTo(9)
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
		// 보정은 주소·좌표·id·링크만 바꿨다. 한옥 카페 포인트, 큰 반경, 행 순서(경복궁이 id 1)는 보정 전(dad4238)과 같다.
		// 추천은 V900의 12곳에 V904(17단계 보상 차등)가 사적 4곳(창경궁, 경희궁, 운현궁, 성균관)과 주요 공원 1곳(탑골공원)을 더해 17곳이다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $jongno AND hot_type = 'CURATED'")).isEqualTo(17)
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
					" OR kakao_place_url <> CONCAT('https://place.map.kakao.com/', kakao_place_id))",
			),
		).isZero()
		// 포인트는 V902에서 모두 비어 있었고, V904(17단계 보상 차등)가 스터디카페 5곳을 100점, 주요 공원인 사육신공원을 200점으로 바꿨다
		assertThat(
			jdbc.queryForList("SELECT name FROM places WHERE $testArea AND reward_point = 100 ORDER BY name", String::class.java),
		).containsExactly("랭스터디카페 노량진점", "사계스터디카페 중앙대점", "스터디하랑 상도점", "카공족 노량진1호점", "카공족 중앙대정문점")
		assertThat(jdbc.queryForList("SELECT name FROM places WHERE $testArea AND reward_point = 200", String::class.java)).containsExactly("사육신공원")
		assertThat(count("SELECT COUNT(*) FROM places WHERE $testArea AND reward_point IS NOT NULL")).isEqualTo(6)
		// 동작구 시드는 숨기지 않는다(카페·스터디카페 상한은 V903 안에서만 줄인다). 비활성은 프랜차이즈 카페 5곳 그대로다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $testArea AND active = FALSE")).isEqualTo(5)
	}

	@Test
	@DisplayName("대형 프랜차이즈 카페는 퀘스트 장소가 아니다: 종로·동작구 시드에 남은 6곳은 비활성이고 활성 카페 중에는 없다")
	fun franchiseCafesInactive() {
		// 대형 프랜차이즈 카페 제외 결정. 행을 지우지 않고 비활성으로 둔다(V920~V940이 장소 이름으로 조인하고, 인증 기록은 남긴다)
		val brands = listOf(
			"스타벅스", "투썸", "이디야", "메가MGC커피", "메가커피", "컴포즈커피", "빽다방", "할리스", "폴바셋", "커피빈",
			"파스쿠찌", "엔제리너스", "탐앤탐스", "더벤티", "매머드", "공차", "블루보틀",
		)
		val franchise = brands.joinToString(" OR ", "(", ")") { "REPLACE(p.name, ' ', '') LIKE '$it%'" }
		val cafes = "places p JOIN place_categories c ON c.id = p.category_id WHERE c.code = 'CAFE' AND $franchise"
		assertThat(count("SELECT COUNT(*) FROM $cafes AND p.active = TRUE")).isZero()
		val jongnoOrDongjak = "p.id IN (SELECT id FROM places WHERE ${SeedPlaces.JONGNO} OR ${SeedPlaces.DONGJAK})"
		assertThat(count("SELECT COUNT(*) FROM $cafes AND p.active = FALSE AND $jongnoOrDongjak")).isEqualTo(6)
	}

	@Test
	@DisplayName("서울 장소(V903): 동작구를 뺀 서울 주소만 있고 종로·동작구 시드와 id·이름이 겹치지 않으며, 추천·포인트·숨김은 V904가 바꾼 곳에만 있다")
	fun seoulPlaces() {
		val seoul = SeedPlaces.SEOUL
		// 2026-12-03 생성 3,682곳. 다시 만들어도 크게 줄지 않았는지 하한으로 본다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul")).isGreaterThan(3000)
		// 동작구 주소(지번이나 도로명)는 행사 시드(V905)를 빼면 V902 24곳뿐이다
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE (address LIKE '서울 동작구%' OR road_address LIKE '서울 동작구%') AND NOT (${SeedPlaces.EVENT})"),
		).isEqualTo(24)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul AND address NOT LIKE '서울 %'")).isZero()
		// id는 DB 전체에서 유일하고, 이름은 종로(V900, 위 places 테스트의 33곳)·동작구(V902) 시드와 겹치지 않는다
		assertThat(count("SELECT COUNT(*) - COUNT(DISTINCT kakao_place_id) FROM places")).isZero()
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE $seoul AND name IN (SELECT name FROM places WHERE ${SeedPlaces.DONGJAK})"),
		).isZero()
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE $seoul AND kakao_place_url <> CONCAT('https://place.map.kakao.com/', kakao_place_id)"),
		).isZero()
		// V903은 추천·포인트가 비고 모두 활성이었다. V904(17단계 장소 거르기·보상 차등)가 바꾼 뒤의 값이다(scripts/tune-places.mjs의 2026-12-09 리포트와 같다):
		// 숨김 1,614곳(아직 열지 않은 5곳 포함), 추천 86곳(사적 4 + 주요 공원 82), 포인트는 500(사적 4)·400(시도 지정 3)·200(주요 공원 82)·100(남은 스터디카페 69)뿐이다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul AND active = FALSE")).isEqualTo(1614)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul AND hot_type IS NOT NULL")).isEqualTo(86)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul AND hot_type IS NOT NULL AND hot_type <> 'CURATED'")).isZero()
		assertThat(
			jdbc.queryForList("SELECT reward_point, COUNT(*) AS n FROM places WHERE $seoul AND reward_point IS NOT NULL GROUP BY reward_point ORDER BY reward_point")
				.associate { (it["reward_point"] as Number).toInt() to (it["n"] as Number).toInt() },
		).isEqualTo(mapOf(100 to 69, 200 to 82, 400 to 3, 500 to 4))
		// 숨긴 곳에는 포인트와 추천을 주지 않았다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $seoul AND active = FALSE AND (reward_point IS NOT NULL OR hot_type IS NOT NULL)")).isZero()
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
	@DisplayName("장소 거르기·보상 차등(V904): 작은도서관이 없고 카페는 4분의 1쯤이며, 사적 500·시도 지정 400·주요 공원 200·스터디카페 100점이고 데모 기록이 걸린 장소는 숨기지 않았다")
	fun tunedPlaces() {
		fun activeOf(code: String) = count("SELECT COUNT(*) FROM places p JOIN place_categories c ON c.id = p.category_id WHERE p.active = TRUE AND c.code = '$code'")
		val active = count("SELECT COUNT(*) FROM places WHERE active = TRUE")
		// 행사(V905) 38곳을 뺀 3,739곳 중 원래 비활성 6곳(프랜차이즈 카페)과 V904가 숨긴 1,614곳을 뺀 2,119곳이 남는다. 행사까지 치면 2,157곳이다
		val notEvent = "NOT (${SeedPlaces.EVENT})"
		assertThat(count("SELECT COUNT(*) FROM places WHERE $notEvent")).isEqualTo(3739)
		assertThat(count("SELECT COUNT(*) FROM places WHERE active = TRUE AND $notEvent")).isEqualTo(2119)
		assertThat(active).isEqualTo(2157)
		assertThat(count("SELECT COUNT(*) FROM places WHERE active = FALSE")).isEqualTo(1620)
		// 작은도서관: 이름에 "작은도서관"(공백 무시)이 있는 활성 도서관은 없다. 도서관 688곳 중 작은도서관 367곳과 아직 열지 않은 1곳을 숨겨 320곳이 남는다
		assertThat(
			count(
				"SELECT COUNT(*) FROM places p JOIN place_categories c ON c.id = p.category_id " +
					"WHERE c.code = 'LIBRARY' AND p.active = TRUE AND REPLACE(p.name, ' ', '') LIKE '%작은도서관%'",
			),
		).isZero()
		assertThat(activeOf("LIBRARY")).isEqualTo(320)
		// 카페는 1km 칸마다 1곳(숨김 예외 2곳 포함 545곳)이라 활성 장소의 40%에서 26% 아래로 줄고, 스터디카페는 3km 칸마다 1곳이라 74곳이 남는다
		assertThat(activeOf("CAFE")).isEqualTo(545)
		assertThat(activeOf("CAFE") * 100 / active).isLessThan(26)
		assertThat(activeOf("STUDY_CAFE")).isEqualTo(74)
		// 그 밖의 분류는 아직 열지 않은 곳만 숨겼다(공원 835곳 중 1, 박물관 156곳 중 2, 쇼핑센터 60곳 중 1)
		for ((code, total) in mapOf("PARK" to 834, "HERITAGE" to 44, "MUSEUM" to 154, "MOVIE" to 89, "SHOPPING" to 59)) {
			assertThat(activeOf(code)).describedAs(code).isEqualTo(total)
		}

		// 점수(활성 장소): 사적 500점 11곳, 시도 지정 400점 5곳, 주요 공원 200점 86곳, 한옥 카페 150점 2곳(V900 그대로), 스터디카페 100점 74곳
		assertThat(
			jdbc.queryForList("SELECT reward_point, COUNT(*) AS n FROM places WHERE active = TRUE AND reward_point IS NOT NULL GROUP BY reward_point ORDER BY reward_point")
				.associate { (it["reward_point"] as Number).toInt() to (it["n"] as Number).toInt() },
		).isEqualTo(mapOf(100 to 74, 150 to 2, 200 to 86, 400 to 5, 500 to 11))
		assertThat(jdbc.queryForList("SELECT name FROM places WHERE reward_point = 500 ORDER BY name", String::class.java))
			.containsExactly("경복궁", "경희궁", "구 러시아공사관", "덕수궁", "서울 남현동 요지", "성균관", "양천고성지", "운현궁", "종묘", "창경궁", "창덕궁")
		assertThat(jdbc.queryForList("SELECT name FROM places WHERE reward_point = 400 ORDER BY name", String::class.java))
			.containsExactly("보신각", "월산대군이정태실", "조계사", "홍건익가옥", "황학정")
		// 500점은 모두 유적지, 200점은 모두 공원, 100점은 모두 스터디카페다(남은 스터디카페는 빠짐없이 100점)
		fun codesOf(point: Int) = jdbc.queryForList(
			"SELECT DISTINCT c.code FROM places p JOIN place_categories c ON c.id = p.category_id WHERE p.reward_point = $point", String::class.java,
		)
		assertThat(codesOf(500)).containsExactly("HERITAGE")
		assertThat(codesOf(400)).containsExactly("HERITAGE")
		assertThat(codesOf(200)).containsExactly("PARK")
		assertThat(codesOf(100)).containsExactly("STUDY_CAFE")
		// 뽈뽈 추천: V900 12 + V902 6에 사적 8곳과 주요 공원 83곳을 더해 109곳(행사 38곳은 따로 센다). 500점과 200점 장소는 모두 추천이고 400점·100점은 추천을 새로 받지 않았다
		assertThat(count("SELECT COUNT(*) FROM places WHERE hot_type = 'CURATED' AND $notEvent")).isEqualTo(109)
		assertThat(count("SELECT COUNT(*) FROM places WHERE reward_point IN (500, 200) AND (hot_type IS NULL OR hot_type <> 'CURATED')")).isZero()
		assertThat(count("SELECT COUNT(*) FROM places WHERE hot_type = 'CURATED' AND active = FALSE")).isZero()
		// 이름의 "근린"·"도시자연"만 다른 주요 공원도 붙였다(공공데이터 "여의도근린공원" = 카카오 "여의도공원")
		assertThat(count("SELECT COUNT(*) FROM places WHERE name IN ('여의도공원', '선유도공원', '탑골공원', '효창공원') AND reward_point = 200 AND hot_type = 'CURATED'")).isEqualTo(4)
		// 아직 열지 않은 곳(이름의 괄호 안에 "예정")은 5곳이고 모두 숨겼다. 점수와 추천도 주지 않았다
		assertThat(jdbc.queryForList("SELECT name FROM places WHERE name LIKE '%(%예정)'", String::class.java)).containsExactlyInAnyOrder(
			"온수근린공원 (2026년 12월 예정)", "신세계백화점 수서역점(2029년예정)", "증권박물관 (2028년 4월 예정)",
			"국립한국문학관 (2027년 4월 예정)", "서울시립김병주도서관 (2027년 9월 예정)",
		)
		assertThat(count("SELECT COUNT(*) FROM places WHERE name LIKE '%(%예정)' AND active = TRUE")).isZero()
		assertThat(count("SELECT COUNT(*) FROM places WHERE name LIKE '%(%예정)' AND (reward_point IS NOT NULL OR hot_type IS NOT NULL)")).isZero()

		// 데모 기록(도착 인증, 파티 퀘스트)이 걸린 장소는 숨기지 않았다. 비활성은 전부터 비활성인 샘플 프랜차이즈 카페뿐이다
		assertThat(
			jdbc.queryForList(
				"SELECT DISTINCT p.name FROM places p WHERE p.active = FALSE AND (p.id IN (SELECT place_id FROM completions) " +
					"OR p.id IN (SELECT place_id FROM user_quests WHERE place_id IS NOT NULL))",
				String::class.java,
			),
		).containsExactly("스타벅스 종로 일대 매장(샘플)")
		// 숨김 예외 목록(scripts/tune-keep.json)의 7곳은 모두 활성이다. 카페이마와 반쥴은 예외가 아니면 카페 상한에 걸린다
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE active = TRUE AND name IN ('카페이마', '반쥴', '어니언 안국(한옥 카페)', '차마시는뜰(한옥 찻집)', " +
					"'블루포트 중앙대학교점', '스노우플라워 중앙대본점', '카공족 중앙대정문점')",
			),
		).isEqualTo(7)

		// API에서도 경복궁은 500점이다(장소 값이 카테고리 기본 300을 덮는다)
		mvc.perform(get("/places/1"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.name").value("경복궁"))
			.andExpect(jsonPath("$.data.rewardPoint").value(500))
	}

	@Test
	@DisplayName("행사 장소(V905): 서울시 문화행사 38곳이 EVENT 카테고리, 기간, 포스터, 뽈뽈 추천으로 들어가고 기존 장소와 이름·id가 겹치지 않으며 같은 좌표의 행사는 하나뿐이다")
	fun eventPlaces() {
		val event = SeedPlaces.EVENT
		// 2026-12-09 생성 38곳(축제 10 + 무료 전시 28). scripts/collect-events.mjs의 리포트와 같다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event")).isEqualTo(38)
		assertThat(
			count("SELECT COUNT(*) FROM places p JOIN place_categories c ON c.id = p.category_id WHERE c.code = 'EVENT'"),
		).isEqualTo(38)
		assertThat(
			count("SELECT COUNT(*) FROM places p JOIN place_categories c ON c.id = p.category_id WHERE c.code = 'EVENT' AND NOT (p.$event)"),
		).isZero()
		assertThat(jdbc.queryForObject("SELECT reward_point FROM place_categories WHERE code = 'EVENT'", Int::class.java)).isEqualTo(500)
		// 점수는 비우고(카테고리 기본 500점) 모두 활성인 뽈뽈 추천이다
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event AND (reward_point IS NOT NULL OR active = FALSE OR hot_type IS NULL OR hot_type <> 'CURATED')")).isZero()
		// 기간: 시작일과 종료일이 모두 있고 뒤집히지 않았으며, 만든 날(2026-12-09)부터 2026-12-31 사이에 하루라도 열린다
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $event AND (available_from IS NULL OR available_until IS NULL OR available_from > available_until" +
					" OR available_until < DATE '2026-12-09' OR available_from > DATE '2026-12-31')",
			),
		).isZero()
		// 행사가 아닌 장소에는 기간과 이미지가 없다
		assertThat(
			count("SELECT COUNT(*) FROM places WHERE NOT ($event) AND (available_from IS NOT NULL OR available_until IS NOT NULL OR image_url IS NOT NULL)"),
		).isZero()
		// 축제 10곳은 인증 반경 300m·알림 500m, 전시 28곳은 100m·200m
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event AND radius_m = 300 AND notify_radius_m = 500")).isEqualTo(10)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event AND radius_m = 100 AND notify_radius_m = 200")).isEqualTo(28)
		// 링크는 카카오가 아니라 서울문화포털 행사 상세이고(255자 이하), 포스터도 같은 사이트 주소다(500자 이하)
		assertThat(
			count(
				"SELECT COUNT(*) FROM places WHERE $event AND (kakao_place_url NOT LIKE 'https://culture.seoul.go.kr/%cultcode=%'" +
					" OR kakao_place_url NOT LIKE CONCAT('%cultcode=', SUBSTRING(kakao_place_id, 13), '&%'))",
			),
		).isZero()
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event AND (image_url IS NULL OR image_url NOT LIKE 'https://culture.seoul.go.kr/%')")).isZero()
		// 좌표는 서울 범위 안이다(scripts/lib/events-lib.mjs의 EVENT_BOUNDS)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event AND (lat NOT BETWEEN 37.4 AND 37.72 OR lng NOT BETWEEN 126.7 AND 127.2)")).isZero()
		// 이름은 다른 장소와도, 행사끼리도 겹치지 않는다(데모 시드 V920~V940이 장소를 이름으로 찾는다)
		assertThat(count("SELECT COUNT(*) FROM places WHERE $event AND name IN (SELECT name FROM places WHERE NOT ($event))")).isZero()
		assertThat(count("SELECT COUNT(*) - COUNT(DISTINCT name) FROM places WHERE $event")).isZero()
		// 같은 자리(좌표 10m 안)의 행사는 종료일이 늦은 것 하나만 넣었다(scripts/lib/events-lib.mjs의 SAME_SPOT_METERS). 원본에서 겹친 것은 좌표가 똑같은 4쌍이다:
		// 한강플플(160378 남김, 160394 뺌), 구립증산도서관(160391, 160430), 마포 갤러리(160468, 160428), DDP(160365, 160366)
		assertThat(
			count("SELECT COUNT(*) FROM places a JOIN places b ON a.id < b.id AND a.lat = b.lat AND a.lng = b.lng WHERE a.$event AND b.$event"),
		).isZero()
		assertThat(
			jdbc.queryForList(
				"SELECT kakao_place_id FROM places WHERE kakao_place_id IN ('SEOUL-EVENT-160378', 'SEOUL-EVENT-160394', 'SEOUL-EVENT-160391'," +
					" 'SEOUL-EVENT-160430', 'SEOUL-EVENT-160468', 'SEOUL-EVENT-160428', 'SEOUL-EVENT-160365', 'SEOUL-EVENT-160366')",
				String::class.java,
			),
		).containsExactlyInAnyOrder("SEOUL-EVENT-160378", "SEOUL-EVENT-160391", "SEOUL-EVENT-160468", "SEOUL-EVENT-160365")
		assertThat(
			jdbc.queryForList("SELECT name FROM places WHERE $event AND radius_m = 300 ORDER BY available_from, available_until, id", String::class.java),
		).containsExactly(
			"[마포문화재단] 제11회 마포 M 클래식 축제", "[강서구] 2026 마곡위시빌리지", "2026 서울갤러리에서 만난 산타마을",
			"[서울시] 2026 서울라이트 광화문 [윤슬 : 시간의 수면]", "[미래한강본부] 2026 한강플플 크리스마스 캔디케인", "[서울시청] 서울광장 스케이트장",
			"2026 전세대 희망나눔축제", "[미래한강본부] 2026 한강페스티벌-겨울 [Hangang River Festival-Winter]",
			"2026 삼청각 새로운 판을 열다! [K-POP 댄스 페스티벌]", "2026 제야의 종 타종행사",
		)
		// 행사에는 데모 기록(도착 인증, 수락, 파티 퀘스트, 한줄평)이 걸려 있지 않다
		for (table in listOf("completions", "quest_acceptances", "user_quests", "place_reviews")) {
			assertThat(count("SELECT COUNT(*) FROM $table WHERE place_id IN (SELECT id FROM places WHERE $event)")).describedAs(table).isZero()
		}

		// 카테고리 목록에 행사가 나온다
		mvc.perform(get("/place-categories"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.categories[?(@.code == 'EVENT')].name").value(org.hamcrest.Matchers.contains("행사")))
		// 상세는 오늘(한국 날짜)이 기간 안인 행사만 열린다. 실제 날짜로 도는 테스트라 행사마다 기간을 보고 기대값을 정한다
		val today = LocalDate.now(clock)
		val rows = jdbc.queryForList("SELECT id, available_from, available_until, image_url FROM places WHERE $event ORDER BY id")
		for (row in rows) {
			val id = (row["id"] as Number).toLong()
			val from = (row["available_from"] as java.sql.Date).toLocalDate()
			val until = (row["available_until"] as java.sql.Date).toLocalDate()
			val result = mvc.perform(get("/places/$id"))
			if (today.isBefore(from) || today.isAfter(until)) {
				result.andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("PLACE404"))
			} else {
				result.andExpect(status().isOk)
					.andExpect(jsonPath("$.data.category").value("EVENT"))
					.andExpect(jsonPath("$.data.rewardPoint").value(500))
					.andExpect(jsonPath("$.data.hotType").value("CURATED"))
					.andExpect(jsonPath("$.data.availableFrom").value(from.toString()))
					.andExpect(jsonPath("$.data.availableUntil").value(until.toString()))
					.andExpect(jsonPath("$.data.imageUrl").value(row["image_url"] as String))
					.andExpect(jsonPath("$.data.badges[0].type").value("EVENT"))
					.andExpect(jsonPath("$.data.badges[0].label").value("${until.monthValue}/${until.dayOfMonth}까지"))
			}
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
	@DisplayName("도착 인증 시드: demo1은 4건 1350점, demo4는 3건 1050점이고 내역 합계와 일치하며 경복궁은 demo1이 방문한 적 없다")
	fun completionsSeed() {
		fun sum(email: String) = count(
			"SELECT COALESCE(SUM(h.point), 0) FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email = '$email'",
		)
		fun earned(email: String) = count(
			"SELECT COALESCE(SUM(c.earned_point), 0) FROM completions c JOIN users u ON u.id = c.user_id WHERE u.email = '$email'",
		)
		// V920의 demo 7건 + V921의 집계용 사용자(crowd) 종로 27건 + V922의 crowd 동작구 20건 + V940의 랭킹 확인용 계정(demo5~demo12) 55건
		assertThat(count("SELECT COUNT(*) FROM completions")).isEqualTo(109)
		// 인증마다 한 줄(109) + V940의 사진 보너스 4줄과 사용자 퀘스트 성공 보너스 3줄
		assertThat(count("SELECT COUNT(*) FROM point_histories")).isEqualTo(116)
		// demo1과 demo4의 기록은 V920 그대로다
		assertThat(count("SELECT COUNT(*) FROM completions WHERE user_id IN $demoOneAndFour")).isEqualTo(7)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_id IN $demoOneAndFour")).isEqualTo(7)
		// 경복궁과 창덕궁이 V904에서 500점이 되어(첫 방문 500, 재방문 250) demo1은 1050 -> 1350, demo4는 750 -> 1050이다
		assertThat(sum("demo1@example.com")).isEqualTo(1350).isEqualTo(earned("demo1@example.com"))
		assertThat(sum("demo4@example.com")).isEqualTo(1050).isEqualTo(earned("demo4@example.com"))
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

	@Test
	@DisplayName("방문자 통계 시드(V950): 차마시는뜰 상세에 방문자 5명의 구성과 한줄평 키워드가 나온다")
	fun visitorStatsSeed() {
		val placeId = jdbc.queryForObject("SELECT id FROM places WHERE name = '차마시는뜰(한옥 찻집)'", Long::class.java)
		// local에서는 토큰이 없으면 demo1(id 1)로 인증된다
		mvc.perform(get("/places/$placeId"))
			.andExpect(status().isOk)
			.andExpect(jsonPath("$.data.visitorStats.visitorCount").value(5))
			.andExpect(jsonPath("$.data.visitorStats.minVisitorsForStats").value(5))
			.andExpect(jsonPath("$.data.visitorStats.demographics.topGroup.label").value("20대 남성"))
			.andExpect(jsonPath("$.data.visitorStats.demographics.topGroup.ratio").value(80))
			.andExpect(jsonPath("$.data.visitorStats.demographics.ageRatios[*].ageGroup").value(org.hamcrest.Matchers.contains("TWENTIES", "FORTIES")))
			.andExpect(jsonPath("$.data.visitorStats.demographics.ageRatios[*].ratio").value(org.hamcrest.Matchers.contains(80, 20)))
			.andExpect(jsonPath("$.data.visitorStats.demographics.genderRatios[*].ratio").value(org.hamcrest.Matchers.contains(80, 20)))
			.andExpect(jsonPath("$.data.visitorStats.demographics.visitorInterests[*].category").value(org.hamcrest.Matchers.contains("CAFE", "HERITAGE", "PARK")))
			.andExpect(jsonPath("$.data.visitorStats.demographics.visitorInterests[*].ratio").value(org.hamcrest.Matchers.contains(80, 40, 20)))
			.andExpect(jsonPath("$.data.visitorStats.topKeywords[*].name").value(org.hamcrest.Matchers.contains("고즈넉해요", "아늑해요", "조용해요")))
			.andExpect(jsonPath("$.data.visitorStats.topKeywords[*].count").value(org.hamcrest.Matchers.contains(4, 3, 3)))
	}

	// ---- 사용자 퀘스트 시드(V930)

	private fun token(email: String): String =
		json.readTree(login(email, DEMO_PW).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8))
			.at("/data/accessToken").asString()

	private fun data(path: String, token: String): JsonNode =
		json.readTree(mvc.perform(get(path).header("Authorization", "Bearer $token")).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8))
			.at("/data")

	@Test
	@DisplayName("사용자 퀘스트 시드(V930): 퀘스트 5개(모집 중 3, 오늘 수행 1, 끝남 1), 날짜 규칙, 초대 코드 형식, 참여와 인증 기록, 장소 연결, 포인트 내역 없음")
	fun userQuestsSeed() {
		// V940이 성공한 퀘스트(RNKB27)를 하나 더하므로, V930의 퀘스트 5개는 초대 코드로 가려서 본다(RNKB27은 아래 succeededQuestSeed가 확인한다)
		val v930 = "('GBGJ23', 'JDLB45', 'KHMC67', 'SCHJ89', 'BCHG34')"
		val v930Quests = "(SELECT id FROM user_quests WHERE share_code IN $v930)"
		assertThat(count("SELECT COUNT(*) FROM user_quests")).isEqualTo(6)
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE share_code IN $v930")).isEqualTo(5)
		// V930의 퀘스트에는 성공, 삭제, 숨김, 신고가 없다
		assertThat(
			count(
				"SELECT COUNT(*) FROM user_quests WHERE share_code IN $v930 AND " +
					"(succeeded_at IS NOT NULL OR deleted_at IS NOT NULL OR hidden = TRUE OR report_count <> 0)",
			),
		).isZero()
		// 날짜 규칙: 모집 마감일은 수행일과 같거나 앞이다. 수행일이 지난 것은 BCHG34(끝남)와 RNKB27(어제 성공)뿐이고, 모집이 끝난 채 수행일 전인 것은 없다
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE recruit_until > quest_date")).isZero()
		assertThat(jdbc.queryForList("SELECT share_code FROM user_quests WHERE quest_date < CURRENT_DATE ORDER BY share_code", String::class.java))
			.containsExactly("BCHG34", "RNKB27")
		assertThat(jdbc.queryForList("SELECT share_code FROM user_quests WHERE quest_date = CURRENT_DATE", String::class.java)).containsExactly("KHMC67")
		assertThat(jdbc.queryForList("SELECT share_code FROM user_quests WHERE recruit_until >= CURRENT_DATE ORDER BY share_code", String::class.java))
			.containsExactly("GBGJ23", "JDLB45", "SCHJ89")
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE quest_date > DATEADD('DAY', 14, CURRENT_DATE)")).isZero()
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE capacity < 2 OR capacity > 10")).isZero()
		// 시드 퀘스트는 모두 어제 이전에 만든 것이다. 하루 만들기 한도(3개)는 오늘 만든 퀘스트를 세므로, 서버를 켠 날 demo1과 demo4도 3개를 모두 만들 수 있다
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE created_at >= CAST(LOCALTIMESTAMP AS DATE)")).describedAs("오늘 만든 시드 퀘스트").isZero()
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE joined_at >= CAST(LOCALTIMESTAMP AS DATE)")).describedAs("오늘 참여한 시드 기록").isZero()
		assertThat(count("SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE m.joined_at < q.created_at")).isZero()
		val todayStart = LocalDate.now(clock).atStartOfDay()
		for (email in listOf("demo1@example.com", "demo4@example.com")) {
			val userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!
			assertThat(quests.countCreatedBetween(userId, todayStart, todayStart.plusDays(1))).describedAs("$email 이 오늘 만든 퀘스트 수(서비스가 한도로 세는 값)").isZero()
		}
		val codes = jdbc.queryForList("SELECT share_code FROM user_quests", String::class.java).filterNotNull()
		assertThat(codes).doesNotHaveDuplicates()
		assertThat(codes).allMatch { Regex("^[A-HJ-NP-Z2-9]{6}$").matches(it) } // 0, O, 1, I가 없는 6자리

		// demo1, demo4에는 도착 인증 시드의 포인트 내역(7줄)만 있고 사용자 퀘스트 보너스는 없다. V930의 퀘스트에도 포인트 내역이 없다
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_id IN $demoOneAndFour")).isEqualTo(7)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id IS NOT NULL AND user_id IN $demoOneAndFour")).isZero()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id IN $v930Quests")).isZero()

		// 참여자: 만든 사람이 첫 참여자이고, 광화문 카페와 북촌 골목 퀘스트에는 demo1이 더 참여해 있다. 인증한 사람은 광화문 카페 퀘스트의 demo4뿐이다(오늘 = 수행일)
		assertThat(
			count(
				"SELECT COUNT(*) FROM user_quests q JOIN user_quest_members m ON m.user_quest_id = q.id AND m.user_id = q.creator_id AND m.is_creator = TRUE " +
					"WHERE q.share_code IN $v930",
			),
		).isEqualTo(5)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id IN $v930Quests")).isEqualTo(7)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'BCHG34'")).isEqualTo(2)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'KHMC67'")).isEqualTo(2)
		val verified = jdbc.queryForList(
			"SELECT u.email, q.share_code, m.verified_lat, m.verified_lng, m.verified_accuracy_m FROM user_quest_members m " +
				"JOIN users u ON u.id = m.user_id JOIN user_quests q ON q.id = m.user_quest_id WHERE m.verified_at IS NOT NULL AND q.share_code IN $v930",
		)
		assertThat(verified).hasSize(1)
		assertThat(verified[0]["email"]).isEqualTo("demo4@example.com")
		assertThat(verified[0]["share_code"]).isEqualTo("KHMC67")
		assertThat(verified[0]["verified_lat"]).isNotNull()
		assertThat(verified[0]["verified_accuracy_m"]).isNotNull()
		assertThat(
			count(
				"SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE m.verified_at IS NOT NULL AND " +
					"q.share_code = 'KHMC67' AND CAST(m.verified_at AS DATE) = q.quest_date AND m.verified_at <= LOCALTIMESTAMP",
			),
		).describedAs("인증 시각은 수행일(오늘) 안이고 지금보다 앞이다").isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_quest_id IN $v930Quests AND (reward_point <> 0 OR rewarded_at IS NOT NULL)")).isZero()

		// 장소: 뽈뽈 장소로 만든 퀘스트 4개는 places와 같은 kakao_place_id를 스냅숏으로 갖고, 새 장소 1개는 place_id가 없고 places에 없다
		assertThat(
			count(
				"SELECT COUNT(*) FROM user_quests q JOIN places p ON p.id = q.place_id WHERE q.share_code IN $v930 AND " +
					"p.kakao_place_id = q.kakao_place_id AND p.lat = q.lat AND p.lng = q.lng",
			),
		).isEqualTo(4)
		assertThat(count("SELECT COUNT(*) FROM user_quests WHERE place_id IS NULL AND kakao_place_id = 'FAKE-1001'")).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM places WHERE kakao_place_id = 'FAKE-1001'")).isZero()
	}

	@Test
	@DisplayName("사용자 퀘스트 시드를 API로 읽는다: demo1은 공개 목록(모집 중) 3개를 보고, 만든 사람이 끈 정보는 가려지며, 오늘 수행·끝남 상태와 진행 중 목록(active)이 맞다")
	fun userQuestsSeedThroughApi() {
		val demo1 = token("demo1@example.com")
		val list = data("/user-quests", demo1)
		val items = list.at("/items").toList()
		// 최근에 만든 순(id 내림차순)이고 시드는 북촌 골목, 경복궁, 정독도서관, 서촌 시장, 광화문 카페 순으로 넣었다.
		// 모집이 끝난 광화문 카페(오늘 수행)와 북촌 골목(끝남)은 공개 목록에 없다
		assertThat(items.map { it.at("/title").asString() })
			.containsExactly("서촌 시장 구경", "정독도서관 조용히 책 읽기", "경복궁 같이 산책")
		assertThat(items.map { it.at("/status").asString() }).containsOnly("RECRUITING")
		assertThat(items.map { it.at("/recruiting").asBoolean() }).containsOnly(true)
		assertThat(items.map { it.at("/isMember").asBoolean() }).containsExactly(false, true, false)
		val byTitle = items.associateBy { it.at("/title").asString() }
		// demo4(추천 시드 V921의 30대 여성)의 퀘스트에는 연령대와 성별이 보이고, 내 정보 공개를 끈 퀘스트에는 닉네임만 보인다
		assertThat(byTitle.getValue("경복궁 같이 산책").at("/creator/ageGroup").asString()).isEqualTo("THIRTIES")
		assertThat(byTitle.getValue("경복궁 같이 산책").at("/creator/gender").asString()).isEqualTo("FEMALE")
		assertThat(byTitle.getValue("서촌 시장 구경").at("/creator/ageGroup").isNull).isTrue()
		assertThat(byTitle.getValue("서촌 시장 구경").at("/creator/gender").isNull).isTrue()
		assertThat(byTitle.getValue("서촌 시장 구경").at("/creator/nickname").asString()).isEqualTo("종로탐험가")
		assertThat(byTitle.getValue("정독도서관 조용히 책 읽기").at("/creator/ageGroup").asString()).isEqualTo("TWENTIES")

		// 초대 코드로 찾아 상세를 본다(대소문자 무시): 관심 카테고리는 상세에서만 보인다
		val detail = data("/user-quests/codes/gbgj23", demo1)
		assertThat(detail.at("/creator/interests").toList().map { it.asString() }).containsExactly("PARK")
		assertThat(detail.at("/isMember").asBoolean()).isFalse()
		assertThat(detail.at("/radius").asInt()).isEqualTo(300) // 경복궁의 인증 반경

		// 광화문 카페 퀘스트: 오늘이 수행일이고 demo4는 인증했고 demo1은 아직이다(demo1이 인증하면 두 번째 인증이라 성공)
		val cafe = data("/user-quests/codes/KHMC67", demo1)
		assertThat(cafe.at("/status").asString()).isEqualTo("TODAY")
		assertThat(cafe.at("/recruiting").asBoolean()).isFalse()
		assertThat(cafe.at("/memberCount").asInt()).isEqualTo(2)
		assertThat(cafe.at("/verifiedCount").asInt()).isEqualTo(1)
		assertThat(cafe.at("/questDate").asString()).isEqualTo(LocalDate.now(clock).toString())
		assertThat(cafe.at("/members").toList().map { it.at("/nickname").asString() }).containsExactly("종로탐험가", "뽈뽈이")
		assertThat(cafe.at("/members").toList().map { it.at("/verified").asBoolean() }).containsExactly(true, false)
		assertThat(cafe.at("/placeId").isNull).isTrue()

		// 내 퀘스트: 참여한 것과 만든 것. 끝난 북촌 골목 퀘스트는 기본 목록에는 있고 진행 중 목록(active=true)에는 없다
		val mine = data("/users/me/user-quests", demo1).at("/items").toList()
		assertThat(mine.map { it.at("/title").asString() }).containsExactly("광화문 카페 같이 인증", "정독도서관 조용히 책 읽기", "북촌 골목 사진 산책")
		assertThat(mine.map { it.at("/status").asString() }).containsExactly("TODAY", "RECRUITING", "ENDED")
		val active = data("/users/me/user-quests?active=true", demo1).at("/items").toList()
		assertThat(active.map { it.at("/title").asString() }).containsExactly("광화문 카페 같이 인증", "정독도서관 조용히 책 읽기")
		assertThat(data("/users/me/user-quests?role=CREATED", demo1).at("/items").size()).isEqualTo(1)
		assertThat(data("/users/me/user-quests?role=JOINED", demo1).at("/items").size()).isEqualTo(2)
		assertThat(data("/user-quests/place-candidates?query=경복궁", demo1).at("/candidates/0/kakaoPlaceId").asString()).isEqualTo("18619553")

		// 가짜 카카오의 시드 장소(FAKE- 아닌 서울 장소)는 kakao_place_id로 시드 장소와 이어져야 "이미 있는 장소" 시연이 된다
		val seeded = FakeKakaoLocalClient.DOCS.filter { it.address.startsWith("서울") && !it.id.startsWith("FAKE-") }
		assertThat(seeded).isNotEmpty
		seeded.forEach {
			assertThat(count("SELECT COUNT(*) FROM places WHERE kakao_place_id = '${it.id}' AND name = '${it.name}'"))
				.describedAs("가짜 카카오 ${it.name}(${it.id})가 시드 장소와 이어짐").isEqualTo(1)
		}
	}

	// ---- 랭킹 확인용 계정(V940)

	/** 며칠 전(ago)에 받은 도착 인증 점수(quest)와 횟수(count), 사진 보너스와 사용자 퀘스트 성공 보너스(bonus). */
	private data class Day(val ago: Int, val quest: Int, val count: Int, val bonus: Int)

	/** 계정 하나의 시드 계획. 기간 안의 점수와 횟수는 며칠 전(ago)이 maxAgo 이하인 날을 더한 값이다. */
	private class Plan(val nickname: String, val days: List<Day>) {
		fun point(maxAgo: Int): Int = days.filter { it.ago <= maxAgo }.sumOf { it.quest + it.bonus }

		fun count(maxAgo: Int): Int = days.filter { it.ago <= maxAgo }.sumOf { it.count }
	}

	private data class Ranked(val rank: Int, val nickname: String, val point: Int, val completionCount: Int)

	/**
	 * V940(demo5~demo12)과 V920(demo1, demo4)의 계획. 시드를 바꾸면 이 표도 같이 바꾼다.
	 * 점수는 V904(17단계 보상 차등)를 적용한 값이다: 사적인 궁·종묘·성균관 500(재방문 250), 보신각 400, 주요 공원인 낙산공원·마로니에공원·탑골공원 200.
	 */
	private val plans: Map<String, Plan> = mapOf(
		"demo1@example.com" to Plan("뽈뽈이", listOf(Day(2, 300, 1, 0), Day(3, 250, 1, 0), Day(6, 300, 1, 0), Day(9, 500, 1, 0))),
		"demo4@example.com" to Plan("종로탐험가", listOf(Day(5, 250, 1, 0), Day(8, 300, 1, 0), Day(12, 500, 1, 0))),
		"demo5@example.com" to Plan("북촌산책러", listOf(Day(0, 300, 1, 0), Day(1, 200, 1, 0), Day(2, 100, 1, 0), Day(3, 100, 1, 0), Day(4, 100, 1, 0), Day(5, 100, 1, 0), Day(6, 200, 1, 0), Day(9, 250, 1, 0), Day(21, 500, 1, 50), Day(40, 500, 1, 0))),
		"demo6@example.com" to Plan("인사동고양이", listOf(Day(0, 500, 3, 0), Day(3, 300, 1, 0), Day(8, 100, 1, 0), Day(22, 300, 1, 0), Day(41, 300, 1, 0))),
		"demo7@example.com" to Plan("광화문러너", listOf(Day(0, 100, 1, 0), Day(1, 200, 2, 100), Day(2, 500, 1, 0), Day(4, 100, 1, 0), Day(7, 300, 1, 0), Day(12, 300, 1, 0), Day(25, 500, 1, 0))),
		"demo8@example.com" to Plan("한옥카페덕후", listOf(Day(0, 300, 2, 0), Day(1, 100, 1, 100), Day(2, 100, 1, 0), Day(6, 300, 1, 50), Day(10, 300, 1, 0), Day(23, 300, 1, 0))),
		"demo9@example.com" to Plan("서촌탐방가", listOf(Day(0, 100, 1, 0), Day(2, 200, 2, 0), Day(5, 200, 1, 0), Day(8, 100, 1, 0), Day(15, 100, 1, 0))),
		"demo10@example.com" to Plan("궁궐수집가", listOf(Day(0, 500, 1, 0), Day(1, 500, 1, 100), Day(8, 500, 1, 50), Day(9, 250, 1, 0), Day(10, 500, 1, 0), Day(13, 500, 1, 0), Day(20, 300, 1, 0), Day(45, 500, 1, 0))),
		"demo11@example.com" to Plan("도서관메이트", listOf(Day(1, 300, 1, 50), Day(3, 300, 1, 0), Day(6, 300, 1, 0), Day(14, 300, 1, 0), Day(30, 300, 1, 0))),
		"demo12@example.com" to Plan("종로뚜벅이", listOf(Day(5, 200, 1, 0), Day(11, 200, 1, 0), Day(14, 200, 1, 0), Day(33, 400, 1, 0))),
	)

	private val rankingAccounts = (5..12).map { "demo$it@example.com" }

	private fun userIdsByEmail(): Map<String, Long> =
		jdbc.queryForList("SELECT id, email FROM users")
			.associate { (it["email"] as String) to (it["id"] as Number).toLong() }

	/** 포인트 내역 줄(ago, type, point)을 며칠 전별 [Day]로 묶는다. */
	private fun daysOf(rows: List<Map<String, Any?>>): List<Day> =
		rows.groupBy { (it["ago"] as Number).toInt() }.toSortedMap().map { (ago, list) ->
			val quest = list.filter { it["type"] == "QUEST_COMPLETE" }
			val bonus = list.filter { it["type"] != "QUEST_COMPLETE" }
			Day(ago, quest.sumOf { (it["point"] as Number).toInt() }, quest.size, bonus.sumOf { (it["point"] as Number).toInt() })
		}

	/** 추천 시드(V921, V922)의 집계용 계정(crowd01~12)도 최근 기록이 있어 랭킹에 함께 나온다. 그 기록을 DB에서 읽어 계획으로 만든다. */
	private fun crowdPlans(today: LocalDate): Map<String, Plan> =
		jdbc.queryForList(
			"SELECT u.email AS email, u.nickname AS nickname, DATEDIFF('DAY', CAST(h.earned_at AS DATE), CAST(? AS DATE)) AS ago, h.type AS type, h.point AS point " +
				"FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email LIKE 'crowd%@example.com'",
			today,
		).groupBy { it["email"] as String }
			.mapValues { (_, rows) -> Plan(rows.first()["nickname"] as String, daysOf(rows)) }

	/** 오늘 기준으로 기간에 드는 날이 며칠 전까지인가: 일간 0, 주간은 월요일부터(월요일이면 0), 월간은 1일부터(1일이면 0). */
	private fun maxAgoOf(period: String, today: LocalDate): Int = when (period) {
		"DAY" -> 0
		"WEEK" -> today.dayOfWeek.value - 1
		else -> today.dayOfMonth - 1
	}

	/**
	 * 계획에서 구한 기간별 기대 순위(표준 경쟁 순위: 점수가 같으면 같은 순위, 표시 순서는 점수, 도착 인증 횟수, 가입 순서(id)).
	 * [plans]는 기본이 demo 계정의 계획이고, 실제 API와 비교할 때는 추천 시드의 집계용 계정(crowd)을 더한다.
	 */
	private fun expectedRanking(period: String, today: LocalDate, plans: Map<String, Plan> = this.plans, idOf: (String) -> Long): List<Ranked> {
		val maxAgo = maxAgoOf(period, today)
		val sorted = plans.entries
			.map { Triple(it.key, it.value.point(maxAgo), it.value.count(maxAgo)) }
			.filter { it.second > 0 }
			.sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third }.thenBy { idOf(it.first) })
		var previousPoint = -1
		var previousRank = 0
		return sorted.mapIndexed { i, (email, point, count) ->
			val rank = if (point == previousPoint) previousRank else i + 1
			previousPoint = point
			previousRank = rank
			Ranked(rank, plans.getValue(email).nickname, point, count)
		}
	}

	private fun apiRanking(period: String, token: String): JsonNode = data("/rankings/users?period=$period&size=100", token)

	private fun rankedOf(ranking: JsonNode): List<Ranked> = ranking.at("/rankings").toList().map {
		Ranked(it.at("/rank").asInt(), it.at("/nickname").asString(), it.at("/point").asInt(), it.at("/completionCount").asInt())
	}

	@Test
	@DisplayName("랭킹 확인용 계정 demo5~demo12: 문서의 비밀번호로 로그인되고 온보딩을 마친 ACTIVE 계정이다. 닉네임은 서로 다르고 규칙과 금칙어를 지키며, 연령대와 성별이 다양하고 일부는 비공개다")
	fun rankingAccounts() {
		for (email in rankingAccounts) {
			login(email, DEMO_PW)
				.andExpect(status().isOk)
				.andExpect(jsonPath("$.data.accessToken").isNotEmpty)
		}
		val users = rankingAccounts.map {
			jdbc.queryForMap("SELECT id, nickname, status, onboarding_completed, login_type, age_group, gender FROM users WHERE email = ?", it)
		}
		// 랭킹 동점의 표시 순서는 가입 순서(id)다. id는 추천 시드의 집계용 계정(crowd01~12) 다음이고 demo5부터 차례로 하나씩 늘어난다
		val accountIds = users.map { (it["id"] as Number).toLong() }
		assertThat(accountIds).isEqualTo((0 until rankingAccounts.size).map { accountIds.first() + it })
		assertThat(accountIds.first()).isGreaterThan(jdbc.queryForObject("SELECT MAX(id) FROM users WHERE email LIKE 'crowd%@example.com'", Long::class.java))
		assertThat(users.map { it["status"] }).containsOnly("ACTIVE")
		assertThat(users.map { it["onboarding_completed"] }).containsOnly(true)
		assertThat(users.map { it["login_type"] }).containsOnly("EMAIL")

		// 닉네임: 2~10자의 한글, 영문, 숫자이고 금칙어가 없으며 다른 계정(demo1~demo4)과도 겹치지 않는다
		val nicknames = users.map { it["nickname"] as String }
		assertThat(nicknames).doesNotHaveDuplicates()
		assertThat(nicknames).allMatch { Regex("^[가-힣a-zA-Z0-9]{2,10}$").matches(it) }
		assertThat(nicknames).noneMatch { forbiddenWords.containsForbiddenWord(it) }
		assertThat(count("SELECT COUNT(DISTINCT nickname) FROM users WHERE nickname IS NOT NULL")).isEqualTo(count("SELECT COUNT(*) FROM users WHERE nickname IS NOT NULL"))

		// 온보딩 값: 연령대와 성별이 다양하고, 연령대를 비공개로 고른 계정과 성별을 비공개로 고른 계정이 있다
		assertThat(users.map { it["age_group"] }.toSet()).containsExactlyInAnyOrder("TEENS", "TWENTIES", "THIRTIES", "FORTIES", "FIFTIES_PLUS", "UNDISCLOSED")
		assertThat(users.map { it["gender"] }.toSet()).containsExactlyInAnyOrder("MALE", "FEMALE", "UNDISCLOSED")
		assertThat(users.count { it["age_group"] == "UNDISCLOSED" || it["gender"] == "UNDISCLOSED" }).isBetween(1, 2)
		for (email in rankingAccounts) {
			val codes = jdbc.queryForList(
				"SELECT i.category_code FROM user_interests i JOIN users u ON u.id = i.user_id WHERE u.email = ? ORDER BY i.sort_order", String::class.java, email,
			)
			assertThat(codes).describedAs(email).hasSizeBetween(2, 3).doesNotHaveDuplicates()
			for (code in codes) assertThat(count("SELECT COUNT(*) FROM place_categories WHERE code = '$code'")).describedAs("$email $code").isEqualTo(1)
		}
		val onboarding = data("/users/me/onboarding", token("demo5@example.com"))
		assertThat(onboarding.at("/onboardingCompleted").asBoolean()).isTrue()
		assertThat(onboarding.at("/ageGroup").asString()).isEqualTo("TWENTIES")
		assertThat(onboarding.at("/gender").asString()).isEqualTo("FEMALE")
		assertThat(onboarding.at("/interests").toList().map { it.asString() }).containsExactly("HERITAGE", "CAFE")

		// 비밀번호 해시는 V901의 demo1과 같은 값을 그대로 쓴다(새 해시를 만들지 않았다)
		assertThat(jdbc.queryForList("SELECT DISTINCT password_hash FROM users WHERE email IN ('demo1@example.com', ${rankingAccounts.joinToString { "'$it'" }})", String::class.java)).hasSize(1)
	}

	@Test
	@DisplayName("랭킹 시드의 도착 인증과 포인트 내역: 며칠 전별 점수, 횟수, 보너스가 계획과 같고 첫 방문 표시, 점수 규칙, 날짜가 맞으며 미래 시각이 없다")
	fun rankingSeedMatchesPlan() {
		val today = LocalDate.now(clock)
		for ((email, plan) in plans) {
			val rows = jdbc.queryForList(
				"SELECT DATEDIFF('DAY', CAST(h.earned_at AS DATE), CAST(? AS DATE)) AS ago, h.type AS type, h.point AS point " +
					"FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email = ?",
				today, email,
			)
			assertThat(daysOf(rows)).describedAs(email).isEqualTo(plan.days)
		}

		// 첫 방문 표시: 같은 사용자가 같은 장소를 더 이른 날에 방문한 적이 없을 때만 첫 방문이다
		val earlier = "EXISTS (SELECT 1 FROM completions o WHERE o.user_id = c.user_id AND o.place_id = c.place_id AND o.completion_date < c.completion_date)"
		assertThat(count("SELECT COUNT(*) FROM completions c WHERE (c.first_visit AND $earlier) OR (NOT c.first_visit AND NOT $earlier)")).describedAs("첫 방문 표시").isZero()
		assertThat(count("SELECT COUNT(*) FROM completions WHERE completion_date <> CAST(completed_at AS DATE)")).describedAs("인증 날짜").isZero()
		assertThat(count("SELECT COUNT(*) FROM completions WHERE completed_at > LOCALTIMESTAMP")).describedAs("미래 시각의 인증").isZero()
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE earned_at > LOCALTIMESTAMP")).describedAs("미래 시각의 포인트").isZero()
		// 점수 규칙: 첫 방문은 장소 보상 전액(장소에 값이 없으면 카테고리 값), 재방문은 절반(내림)이고 도착 인증마다 QUEST_COMPLETE 한 줄이 같은 점수로 있다
		assertThat(
			count(
				"SELECT COUNT(*) FROM completions c JOIN places p ON p.id = c.place_id JOIN place_categories k ON k.id = p.category_id " +
					"WHERE c.earned_point <> CASE WHEN c.first_visit THEN COALESCE(p.reward_point, k.reward_point) ELSE COALESCE(p.reward_point, k.reward_point) / 2 END",
			),
		).describedAs("도착 인증 점수 규칙").isZero()
		assertThat(
			count(
				"SELECT COUNT(*) FROM completions c WHERE (SELECT COUNT(*) FROM point_histories h " +
					"WHERE h.completion_id = c.id AND h.type = 'QUEST_COMPLETE' AND h.point = c.earned_point) <> 1",
			),
		).describedAs("도착 인증마다 QUEST_COMPLETE 한 줄").isZero()
		// 사진 보너스: 첫 방문 4건, 50점, 인증 20분 뒤(마감은 인증 후 1시간)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE type = 'PHOTO_BONUS'")).isEqualTo(4)
		assertThat(
			count(
				"SELECT COUNT(*) FROM point_histories h JOIN completions c ON c.id = h.completion_id WHERE h.type = 'PHOTO_BONUS' " +
					"AND (h.point <> 50 OR c.first_visit = FALSE OR h.earned_at <= c.completed_at OR h.earned_at > DATEADD('HOUR', 1, c.completed_at))",
			),
		).describedAs("사진 보너스 규칙").isZero()
	}

	@Test
	@DisplayName("랭킹 확인용 계정의 누적 점수는 고정값이고 포인트 요약 API와 일치하며, 오늘 받은 점수는 오늘 기록과 같다")
	fun rankingAccountTotals() {
		val expectedTotals = mapOf(
			"demo5@example.com" to 2400, "demo6@example.com" to 1500, "demo7@example.com" to 2100, "demo8@example.com" to 1550,
			"demo9@example.com" to 700, "demo10@example.com" to 3700, "demo11@example.com" to 1550, "demo12@example.com" to 1000,
		)
		for ((email, total) in expectedTotals) {
			val plan = plans.getValue(email)
			assertThat(plan.point(Int.MAX_VALUE)).describedAs("$email 계획의 합계").isEqualTo(total)
			val points = data("/users/me/points", token(email))
			assertThat(points.at("/totalPoint").asInt()).describedAs("$email 누적 점수").isEqualTo(total)
			assertThat(points.at("/todayPoint").asInt()).describedAs("$email 오늘 점수").isEqualTo(plan.point(0))
			assertThat(points.at("/completionCount").asInt()).describedAs("$email 도착 인증 수").isEqualTo(plan.count(Int.MAX_VALUE))
		}
	}

	@Test
	@DisplayName("일간, 주간, 월간 랭킹이 시드 계획대로 나온다(순위, 닉네임, 점수, 도착 인증 횟수, 내 순위). 기간이 같으면 같고 다르면 서로 다르다")
	fun rankingsFollowThePlan() {
		val today = LocalDate.now(clock)
		val ids = userIdsByEmail()
		val demo1 = token("demo1@example.com")
		val api = listOf("DAY", "WEEK", "MONTH").associateWith { apiRanking(it, demo1) }

		// 기간의 시작과 끝(포함): 일간 오늘, 주간 월요일~일요일, 월간 1일~말일
		val weekStart = today.minusDays((today.dayOfWeek.value - 1).toLong())
		assertThat(api.getValue("DAY").at("/startDate").asString()).isEqualTo(today.toString())
		assertThat(api.getValue("DAY").at("/endDate").asString()).isEqualTo(today.toString())
		assertThat(api.getValue("WEEK").at("/startDate").asString()).isEqualTo(weekStart.toString())
		assertThat(api.getValue("WEEK").at("/endDate").asString()).isEqualTo(weekStart.plusDays(6).toString())
		assertThat(api.getValue("MONTH").at("/startDate").asString()).isEqualTo(today.withDayOfMonth(1).toString())
		assertThat(api.getValue("MONTH").at("/endDate").asString()).isEqualTo(today.withDayOfMonth(today.lengthOfMonth()).toString())

		val everyone = plans + crowdPlans(today)
		assertThat(everyone).hasSize(plans.size + 12)
		for (period in listOf("DAY", "WEEK", "MONTH")) {
			val expected = expectedRanking(period, today, everyone) { ids.getValue(it) }
			assertThat(rankedOf(api.getValue(period))).describedAs("$period 순위(오늘 $today)").isEqualTo(expected)

			// 내 순위(demo1): 기간에 점수가 없으면 me가 null이고 목록에도 isMe가 없다
			val me = api.getValue(period).at("/me")
			val mine = expected.firstOrNull { it.nickname == "뽈뽈이" }
			val flagged = api.getValue(period).at("/rankings").toList().filter { it.at("/isMe").asBoolean() }.map { it.at("/nickname").asString() }
			if (mine == null) {
				assertThat(me.isNull).describedAs("$period me").isTrue()
				assertThat(flagged).isEmpty()
			} else {
				assertThat(me.at("/rank").asInt()).isEqualTo(mine.rank)
				assertThat(me.at("/nickname").asString()).isEqualTo("뽈뽈이")
				assertThat(me.at("/point").asInt()).isEqualTo(mine.point)
				assertThat(me.at("/completionCount").asInt()).isEqualTo(mine.completionCount)
				assertThat(flagged).containsExactly("뽈뽈이")
			}
		}

		// 기간이 같으면 순위도 같고(월요일의 주간 = 일간, 1일의 월간 = 일간) 다르면 서로 다르다. 월요일이나 1일이어도 틀리지 않는다.
		val day = rankedOf(api.getValue("DAY"))
		val week = rankedOf(api.getValue("WEEK"))
		val month = rankedOf(api.getValue("MONTH"))
		val weekDays = maxAgoOf("WEEK", today)
		val monthDays = maxAgoOf("MONTH", today)
		if (weekDays == 0) assertThat(week).describedAs("월요일의 주간").isEqualTo(day) else assertThat(week).describedAs("주간과 일간").isNotEqualTo(day)
		if (monthDays == 0) assertThat(month).describedAs("1일의 월간").isEqualTo(day) else assertThat(month).describedAs("월간과 일간").isNotEqualTo(day)
		if (weekDays == monthDays) assertThat(month).describedAs("기간이 같은 월간과 주간").isEqualTo(week) else assertThat(month).describedAs("월간과 주간").isNotEqualTo(week)
	}

	@Test
	@DisplayName("시드 계획은 어느 날 서버를 켜도 세 순위의 관계가 같다: 기간이 같으면 순위도 같고 다르면 서로 다르며, 일간은 6명, 주간과 월간은 6명 이상이고, 13일 이후 월간에서는 demo1, demo4가 중간에 있다")
	fun rankingPlanHoldsOnEveryDate() {
		val idOf = { email: String -> email.removePrefix("demo").substringBefore('@').toLong() }
		var date = LocalDate.of(2026, 1, 1)
		while (!date.isAfter(LocalDate.of(2027, 12, 31))) {
			val note = "$date(${date.dayOfWeek})"
			val day = expectedRanking("DAY", date, idOf = idOf)
			val week = expectedRanking("WEEK", date, idOf = idOf)
			val month = expectedRanking("MONTH", date, idOf = idOf)
			assertThat(day).describedAs("$note 일간").hasSize(6)
			assertThat(week.size).describedAs("$note 주간 인원").isGreaterThanOrEqualTo(6)
			assertThat(month.size).describedAs("$note 월간 인원").isGreaterThanOrEqualTo(6)
			val weekDays = maxAgoOf("WEEK", date)
			val monthDays = maxAgoOf("MONTH", date)
			if (weekDays == 0) assertThat(week).describedAs("$note 월요일의 주간").isEqualTo(day) else assertThat(week).describedAs("$note 주간과 일간").isNotEqualTo(day)
			if (monthDays == 0) assertThat(month).describedAs("$note 1일의 월간").isEqualTo(day) else assertThat(month).describedAs("$note 월간과 일간").isNotEqualTo(day)
			if (weekDays == monthDays) assertThat(month).describedAs("$note 같은 기간").isEqualTo(week) else assertThat(month).describedAs("$note 월간과 주간").isNotEqualTo(week)
			if (date.dayOfMonth >= 13) {
				for (name in listOf("뽈뽈이", "종로탐험가")) {
					val index = month.indexOfFirst { it.nickname == name }
					assertThat(index).describedAs("$note 월간의 $name").isGreaterThan(0).isLessThan(month.size - 1)
				}
			}
			date = date.plusDays(1)
		}
	}

	@Test
	@DisplayName("보너스(사진 보너스 50점, 어제 성공한 퀘스트의 성공 보너스 100점)는 랭킹 점수에 들어가고 도착 인증 횟수에는 들어가지 않는다")
	fun bonusesCountInRankingScoreButNotInCompletionCount() {
		val today = LocalDate.now(clock)
		val to = today.plusDays(1).atStartOfDay()
		val demo1 = token("demo1@example.com")
		for (period in listOf("DAY", "WEEK", "MONTH")) {
			val maxAgo = maxAgoOf(period, today)
			val from = today.minusDays(maxAgo.toLong()).atStartOfDay()
			val items = apiRanking(period, demo1).at("/rankings").toList().associateBy { it.at("/nickname").asString() }
			for (email in listOf("demo7@example.com", "demo8@example.com", "demo10@example.com")) {
				fun sum(type: String): Int = jdbc.queryForObject(
					"SELECT COALESCE(SUM(h.point), 0) FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email = ? AND h.type = ? AND h.earned_at >= ? AND h.earned_at < ?",
					Int::class.java, email, type, from, to,
				)!!
				val questBonus = sum("USER_QUEST_BONUS")
				// 퀘스트는 어제 성공했으므로 어제가 기간에 드는 주간, 월간(월요일, 1일이 아닌 날)에만 보너스가 들어간다
				assertThat(questBonus).describedAs("$period $email 성공 보너스").isEqualTo(if (maxAgo >= 1) 100 else 0)
				val item = items.getValue(plans.getValue(email).nickname)
				assertThat(item.at("/point").asInt()).describedAs("$period $email 점수").isEqualTo(sum("QUEST_COMPLETE") + sum("PHOTO_BONUS") + questBonus)
				val questCount = jdbc.queryForObject(
					"SELECT COUNT(*) FROM point_histories h JOIN users u ON u.id = h.user_id WHERE u.email = ? AND h.type = 'QUEST_COMPLETE' AND h.earned_at >= ? AND h.earned_at < ?",
					Int::class.java, email, from, to,
				)!!
				assertThat(item.at("/completionCount").asInt()).describedAs("$period $email 도착 인증 횟수").isEqualTo(questCount)
			}
		}

		// 포인트 내역 API: 성공 보너스는 퀘스트를 가리키고(completionId, placeId 없음) 이름은 퀘스트 제목이다
		val bonus = data("/users/me/point-histories?type=USER_QUEST_BONUS", token("demo10@example.com")).at("/histories").toList()
		assertThat(bonus).hasSize(1)
		assertThat(bonus[0].at("/type").asString()).isEqualTo("USER_QUEST_BONUS")
		assertThat(bonus[0].at("/point").asInt()).isEqualTo(100)
		assertThat(bonus[0].at("/completionId").isNull).isTrue()
		assertThat(bonus[0].at("/placeId").isNull).isTrue()
		assertThat(bonus[0].at("/userQuestId").asLong()).isEqualTo(jdbc.queryForObject("SELECT id FROM user_quests WHERE share_code = 'RNKB27'", Long::class.java))
		assertThat(bonus[0].at("/placeName").asString()).isEqualTo("광화문광장 저녁 러닝")
		assertThat(bonus[0].at("/category").asString()).isEqualTo("PARK")
		val photoBonus = data("/users/me/point-histories?type=PHOTO_BONUS", token("demo11@example.com")).at("/histories").toList()
		assertThat(photoBonus.map { it.at("/point").asInt() }).containsExactly(50)
		assertThat(photoBonus[0].at("/placeName").asString()).isEqualTo("정독도서관")
	}

	@Test
	@DisplayName("랭킹 시드의 성공한 사용자 퀘스트(RNKB27): demo7이 만들고 demo8, demo10이 참여해 어제(수행일) 모두 인증하고 100점씩 받았다. demo1, demo4는 없고 하루 만들기 한도에 세지 않으며 참여자에게만 보인다")
	fun succeededQuestSeed() {
		val today = LocalDate.now(clock)
		val quest = jdbc.queryForMap(
			"SELECT q.title, q.capacity, q.hidden, q.deleted_at, u.email AS creator_email, " +
				"DATEDIFF('DAY', CAST(q.succeeded_at AS DATE), CAST(? AS DATE)) AS succeeded_ago, DATEDIFF('DAY', CAST(q.created_at AS DATE), CAST(? AS DATE)) AS created_ago " +
				"FROM user_quests q JOIN users u ON u.id = q.creator_id WHERE q.share_code = 'RNKB27'",
			today, today,
		)
		assertThat(quest["title"]).isEqualTo("광화문광장 저녁 러닝")
		assertThat(quest["creator_email"]).isEqualTo("demo7@example.com")
		assertThat(quest["capacity"]).isEqualTo(4)
		assertThat(quest["hidden"]).isEqualTo(false)
		assertThat(quest["deleted_at"]).isNull()
		assertThat((quest["succeeded_ago"] as Number).toInt()).describedAs("어제 성공").isEqualTo(1)
		assertThat((quest["created_ago"] as Number).toInt()).describedAs("어제보다 이전에 만듦").isGreaterThanOrEqualTo(2)

		val members = jdbc.queryForList(
			"SELECT u.email AS email, m.is_creator AS is_creator, m.reward_point AS reward_point FROM user_quest_members m " +
				"JOIN users u ON u.id = m.user_id JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'RNKB27' ORDER BY m.id",
		)
		assertThat(members.map { it["email"] }).containsExactly("demo7@example.com", "demo8@example.com", "demo10@example.com")
		assertThat(members.map { it["is_creator"] }).containsExactly(true, false, false)
		assertThat(members.map { (it["reward_point"] as Number).toInt() }).containsOnly(100)
		// 모두 수행일(어제)에 인증했고(좌표와 정확도가 있다) 두 번째 인증이 성공 시각이다. 보너스를 받은 시각은 성공 시각과 자기 인증 시각 가운데 늦은 것이다
		// (먼저 인증한 둘은 성공할 때, 성공 뒤에 인증한 셋째는 인증할 때 받았다)
		assertThat(
			count(
				"SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'RNKB27' AND " +
					"(m.verified_at IS NULL OR m.verified_lat IS NULL OR m.verified_accuracy_m IS NULL OR CAST(m.verified_at AS DATE) <> q.quest_date " +
					"OR m.rewarded_at <> GREATEST(q.succeeded_at, m.verified_at))",
			),
		).isZero()
		assertThat(count("SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'RNKB27' AND m.verified_at = q.succeeded_at")).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'RNKB27' AND m.verified_at < q.succeeded_at")).isEqualTo(1)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members m JOIN user_quests q ON q.id = m.user_quest_id WHERE q.share_code = 'RNKB27' AND m.verified_at > q.succeeded_at")).isEqualTo(1)
		// 보너스 줄: 퀘스트를 가리키고 도착 인증, 장소는 없다. 성공 보너스는 이 3줄뿐이고 demo1, demo4에는 없다
		assertThat(
			count(
				"SELECT COUNT(*) FROM point_histories h JOIN user_quests q ON q.id = h.user_quest_id WHERE q.share_code = 'RNKB27' AND h.type = 'USER_QUEST_BONUS' " +
					"AND h.point = 100 AND h.completion_id IS NULL AND h.place_id IS NULL",
			),
		).isEqualTo(3)
		assertThat(count("SELECT COUNT(*) FROM point_histories WHERE user_quest_id IS NOT NULL")).isEqualTo(3)
		assertThat(count("SELECT COUNT(*) FROM user_quest_members WHERE user_id IN $demoOneAndFour AND user_quest_id IN (SELECT id FROM user_quests WHERE share_code = 'RNKB27')")).isZero()
		// 하루 만들기 한도: 새 계정 모두 오늘 만든 퀘스트가 없다
		val todayStart = today.atStartOfDay()
		for ((email, id) in userIdsByEmail()) {
			if (email in rankingAccounts) assertThat(quests.countCreatedBetween(id, todayStart, todayStart.plusDays(1))).describedAs(email).isZero()
		}

		// API: 참여자(demo7, demo8)는 SUCCEEDED 상세와 내 점수를 보고, 참여하지 않은 demo1은 성공한 퀘스트라 404다
		val asCreator = data("/user-quests/codes/RNKB27", token("demo7@example.com"))
		assertThat(asCreator.at("/status").asString()).isEqualTo("SUCCEEDED")
		assertThat(asCreator.at("/isCreator").asBoolean()).isTrue()
		assertThat(asCreator.at("/myRewardPoint").asInt()).isEqualTo(100)
		assertThat(asCreator.at("/members").toList().map { it.at("/nickname").asString() }).containsExactly("광화문러너", "한옥카페덕후", "궁궐수집가")
		assertThat(asCreator.at("/members").toList().map { it.at("/verified").asBoolean() }).containsOnly(true)
		assertThat(asCreator.at("/placeName").asString()).isEqualTo("광화문광장")
		val asMember = data("/user-quests/codes/RNKB27", token("demo8@example.com"))
		assertThat(asMember.at("/isMember").asBoolean()).isTrue()
		assertThat(asMember.at("/myRewardPoint").asInt()).isEqualTo(100)
		mvc.perform(get("/user-quests/codes/RNKB27").header("Authorization", "Bearer ${token("demo1@example.com")}"))
			.andExpect(status().isNotFound)
			.andExpect(jsonPath("$.code").value("USERQUEST404"))
	}

	@Test
	@DisplayName("연속 참여 랭킹도 시드대로 나온다: 북촌산책러가 7일 연속으로 1위이고 같은 일수는 같은 순위이며, demo1은 최근 이틀 안에 인증하지 않아 순위에 없다")
	fun streakRankingFollowsPlan() {
		val streaks = data("/rankings/streaks?size=50", token("demo1@example.com"))
		val actual = streaks.at("/rankings").toList().map { Triple(it.at("/rank").asInt(), it.at("/nickname").asString(), it.at("/streakDays").asInt()) }
		// 추천 시드의 집계용 계정 가운데 어제 인증한 crowd05(서촌기록가)도 1일로 나온다. 같은 일수에서는 가장 긴 연속 일수(crowd05는 2일)가 먼저다
		assertThat(actual).containsExactly(
			Triple(1, "북촌산책러", 7), Triple(2, "광화문러너", 3), Triple(2, "한옥카페덕후", 3), Triple(4, "궁궐수집가", 2),
			Triple(5, "서촌기록가", 1), Triple(5, "인사동고양이", 1), Triple(5, "서촌탐방가", 1), Triple(5, "도서관메이트", 1),
		)
		assertThat(streaks.at("/me").isNull).isTrue()
	}

	companion object {
		const val DEMO_PW = "demo1234!"
	}
}
