package com.bbolbbol.server.infra.pg

import com.bbolbbol.server.domain.completion.service.CompletionService
import com.bbolbbol.server.domain.quest.service.QuestService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.time.LocalDate

/**
 * 실제 PostgreSQL에서만 확인할 수 있는 동작(opt-in). 환경변수 BBOL_IT_PG=true일 때만 돈다.
 * 접속: BBOL_IT_PG_URL(예: jdbc:postgresql://localhost:5432/bbol_test), BBOL_IT_PG_USER, BBOL_IT_PG_PASSWORD.
 * 임시 테이블(TEMP)만 만들고 연결을 닫으면 사라지므로 어떤 스키마에도 흔적이 남지 않는다.
 */
@EnabledIfEnvironmentVariable(named = "BBOL_IT_PG", matches = "true")
class PostgresSpecificIT {

	private fun <T> withConn(block: (Connection) -> T): T =
		DriverManager.getConnection(
			System.getenv("BBOL_IT_PG_URL") ?: "jdbc:postgresql://localhost:5432/bbol_test",
			System.getenv("BBOL_IT_PG_USER"),
			System.getenv("BBOL_IT_PG_PASSWORD"),
		).use(block)

	@Test
	@DisplayName("실제 PostgreSQL의 유니크 위반 예외를 Spring이 변환한 뒤에도 제약 이름으로 중복을 식별한다")
	fun realUniqueViolationIsDetectedByConstraintName() {
		withConn { c ->
			c.createStatement().use {
				it.execute(
					"create temp table t_completions (user_id bigint, place_id bigint, completion_date date, " +
						"constraint uk_completions_user_place_date unique (user_id, place_id, completion_date))",
				)
				it.execute("insert into t_completions values (1, 1, date '2026-11-14')")
			}
			val ex = try {
				c.createStatement().use { it.execute("insert into t_completions values (1, 1, date '2026-11-14')") }
				error("유니크 위반이 나야 한다")
			} catch (e: SQLException) {
				e
			}
			assertThat(ex.sqlState).describedAs("PostgreSQL의 unique_violation SQLSTATE").isEqualTo("23505")
			assertThat(ex.message).contains("duplicate key value violates unique constraint \"uk_completions_user_place_date\"")
			val translated = SQLErrorCodeSQLExceptionTranslator().translate("insert", "insert into t", ex)!!
			assertThat(translated).isInstanceOf(org.springframework.dao.DataIntegrityViolationException::class.java)
			assertThat(CompletionService.isDuplicateCompletion(translated)).isTrue()
		}
	}

	@Test
	@DisplayName("실제 PostgreSQL의 퀘스트 수락 유니크 위반도 Spring이 변환한 뒤에 제약 이름으로 중복을 식별한다")
	fun realQuestAcceptanceUniqueViolationIsDetectedByConstraintName() {
		withConn { c ->
			c.createStatement().use {
				it.execute(
					"create temp table t_quest_acceptances (user_id bigint, place_id bigint, accept_date date, " +
						"constraint uk_quest_acceptances_user_place_date unique (user_id, place_id, accept_date))",
				)
				it.execute("insert into t_quest_acceptances values (1, 1, date '2026-11-30')")
			}
			val ex = try {
				c.createStatement().use { it.execute("insert into t_quest_acceptances values (1, 1, date '2026-11-30')") }
				error("유니크 위반이 나야 한다")
			} catch (e: SQLException) {
				e
			}
			assertThat(ex.sqlState).describedAs("PostgreSQL의 unique_violation SQLSTATE").isEqualTo("23505")
			assertThat(ex.message).contains("duplicate key value violates unique constraint \"uk_quest_acceptances_user_place_date\"")
			val translated = SQLErrorCodeSQLExceptionTranslator().translate("insert", "insert into t", ex)!!
			assertThat(translated).isInstanceOf(org.springframework.dao.DataIntegrityViolationException::class.java)
			assertThat(QuestService.isDuplicateAcceptance(translated)).isTrue()
		}
	}

	@Test
	@DisplayName("NULL이 들어간 유니크 컬럼(email, nickname, kakao_id, photo_key 모양)은 NULL 여러 행을 허용하고 값은 하나만 허용한다")
	fun nullableUniqueAllowsManyNulls() {
		withConn { c ->
			c.createStatement().use {
				it.execute("create temp table t_u (id serial primary key, email text, constraint uk_t_u_email unique (email))")
				it.execute("insert into t_u(email) values (null), (null), (null)")
				it.execute("insert into t_u(email) values ('a@b.c')")
			}
			val dup = try {
				c.createStatement().use { it.execute("insert into t_u(email) values ('a@b.c')") }
				false
			} catch (e: SQLException) {
				e.sqlState == "23505"
			}
			assertThat(dup).isTrue()
		}
	}

	@Test
	@DisplayName("coalesce(sum(int),0)는 bigint로, count는 bigint로 돌아온다(JDBC getObject 타입)")
	fun aggregateTypes() {
		withConn { c ->
			c.createStatement().use {
				it.execute("create temp table t_p (earned int)")
				it.execute("insert into t_p values (300), (50)")
				val rs = it.executeQuery(
					"select coalesce(sum(earned), 0) s, count(*) n, coalesce(sum(case when earned > 100 then 1 else 0 end), 0) b from t_p",
				)
				rs.next()
				assertThat(rs.getObject("s")).isInstanceOf(java.lang.Long::class.java)
				assertThat(rs.getObject("n")).isInstanceOf(java.lang.Long::class.java)
				assertThat(rs.getObject("b")).describedAs("sum(int)는 bigint").isInstanceOf(java.lang.Long::class.java)
				val empty = it.executeQuery("select coalesce(sum(earned), 0) s from t_p where earned > 1000")
				empty.next()
				assertThat(empty.getLong("s")).isEqualTo(0L)
			}
		}
	}

	@Test
	@DisplayName("시퀀스는 유니크 위반으로 실패한 INSERT에서도 값을 소모한다(id에 구멍이 생기는 것이 정상)")
	fun identityGapsAfterFailedInsert() {
		withConn { c ->
			c.createStatement().use {
				it.execute("create temp table t_g (id bigint generated by default as identity primary key, k int unique)")
				it.execute("insert into t_g(k) values (1)")
				try { it.execute("insert into t_g(k) values (1)") } catch (_: SQLException) {}
				it.execute("insert into t_g(k) values (2)")
				val rs = it.executeQuery("select max(id) from t_g")
				rs.next()
				assertThat(rs.getLong(1)).describedAs("실패한 INSERT가 id 2를 소모해서 마지막 id는 3").isEqualTo(3L)
			}
		}
	}

	@Test
	@DisplayName("기간 한정 장소(V705): DATE 컬럼과 LocalDate 인자의 비교가 양 끝 날짜를 포함하고, 기간이 없는(NULL) 쪽은 제한이 없다")
	fun eventPeriodDateComparison() {
		withConn { c ->
			c.createStatement().use {
				it.execute("create temp table t_places_period (name varchar(100), active boolean not null, available_from date, available_until date)")
				it.execute(
					"insert into t_places_period values " +
						"('일반', true, null, null), " +
						"('행사', true, date '2026-12-12', date '2026-12-25'), " +
						"('시작만', true, date '2026-12-12', null), " +
						"('끝만', true, null, date '2026-12-25'), " +
						"('취소', false, date '2026-12-12', date '2026-12-25')",
				)
			}
			// PlaceRepository.findInBox의 "지금 열린 장소" 조건과 같은 모양. 정렬은 DB 기본 정렬 규칙(en_US.utf8은 한글을 가나다순으로 두지 않음)과 무관하게 글자 코드 순서로
			val sql = "select name from t_places_period where active = true " +
				"and (available_from is null or available_from <= ?) and (available_until is null or available_until >= ?) order by name collate \"C\""
			fun openOn(date: LocalDate): List<String> = c.prepareStatement(sql).use { ps ->
				ps.setObject(1, date)
				ps.setObject(2, date)
				ps.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.getString(1)) } }
			}
			assertThat(openOn(LocalDate.of(2026, 12, 11))).containsExactly("끝만", "일반")
			assertThat(openOn(LocalDate.of(2026, 12, 12))).containsExactly("끝만", "시작만", "일반", "행사")
			assertThat(openOn(LocalDate.of(2026, 12, 25))).containsExactly("끝만", "시작만", "일반", "행사")
			assertThat(openOn(LocalDate.of(2026, 12, 26))).containsExactly("시작만", "일반")
		}
	}

	@Test
	@DisplayName("실서버 행사 시드(05-events.sql) 모양의 INSERT … SELECT … WHERE NOT EXISTS는 두 번 돌려도 한 줄이고, 형을 적은 NULL과 DATE가 그대로 들어간다")
	fun eventSeedInsertIsIdempotent() {
		withConn { c ->
			c.createStatement().use {
				it.execute(
					"create temp table t_place_categories (id bigint generated by default as identity primary key, code varchar(30) not null unique, " +
						"name varchar(30) not null, reward_point int not null)",
				)
				it.execute("insert into t_place_categories (code, name, reward_point) values ('EVENT', '행사', 500)")
				it.execute(
					"create temp table t_places (id bigint generated by default as identity primary key, category_id bigint not null, " +
						"name varchar(100) not null, address varchar(255) not null, road_address varchar(255), phone varchar(30), " +
						"lat double precision not null, lng double precision not null, radius_m int not null default 100, " +
						"notify_radius_m int not null default 200, reward_point int, kakao_place_id varchar(30) not null unique, " +
						"kakao_place_url varchar(255) not null, hot_type varchar(20), active boolean not null default true, " +
						"available_from date, available_until date, image_url varchar(500))",
				)
				// scripts/lib/events-lib.mjs의 toDeploySql이 만드는 문장과 같은 모양(표 이름만 임시 표)
				val insert = "INSERT INTO t_places (category_id, name, address, road_address, phone, lat, lng, radius_m, notify_radius_m, reward_point, " +
					"kakao_place_id, kakao_place_url, hot_type, active, available_from, available_until, image_url) " +
					"SELECT (SELECT id FROM t_place_categories WHERE code = 'EVENT'), '겨울 축제', '서울 종로구 광화문광장 북측', CAST(NULL AS VARCHAR), " +
					"CAST(NULL AS VARCHAR), 37.5718478584908, 126.976168275947, 300, 500, CAST(NULL AS INTEGER), 'SEOUL-EVENT-1', " +
					"'https://culture.seoul.go.kr/culture/culture/cultureEvent/view.do?cultcode=1&menuNo=200010', 'CURATED', TRUE, " +
					"DATE '2026-12-11', DATE '2027-01-10', CAST(NULL AS VARCHAR) " +
					"WHERE NOT EXISTS (SELECT 1 FROM t_places WHERE kakao_place_id = 'SEOUL-EVENT-1')"
				assertThat(it.executeUpdate(insert)).describedAs("처음에는 한 줄이 들어간다").isEqualTo(1)
				assertThat(it.executeUpdate(insert)).describedAs("두 번째에는 들어가지 않는다").isEqualTo(0)

				val rs = it.executeQuery(
					"select count(*) over () n, reward_point, road_address, image_url, available_from, available_until, lat, radius_m from t_places",
				)
				rs.next()
				assertThat(rs.getInt("n")).isEqualTo(1)
				assertThat(rs.getObject("reward_point")).isNull()
				assertThat(rs.getObject("road_address")).isNull()
				assertThat(rs.getObject("image_url")).isNull()
				assertThat(rs.getObject("available_from", LocalDate::class.java)).isEqualTo(LocalDate.of(2026, 12, 11))
				assertThat(rs.getObject("available_until", LocalDate::class.java)).isEqualTo(LocalDate.of(2027, 1, 10))
				assertThat(rs.getDouble("lat")).isEqualTo(37.5718478584908)
				assertThat(rs.getInt("radius_m")).isEqualTo(300)
			}
		}
	}
}
