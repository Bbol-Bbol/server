package com.bbolbbol.server.global.db

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource

/**
 * V704(한줄평을 방문에 묶기)가 이미 V703으로 쌓인 한줄평을 옮기는지 확인한다(H2, PostgreSQL 모드).
 * 스프링 컨텍스트와 상관없는 새 메모리 DB에 V703까지 적용하고 행을 넣은 뒤 나머지를 적용한다.
 * 예전 규칙(한 사람은 한 장소에 하나)으로 쓴 한줄평은 그 사람의 그 장소 첫 방문에 묶인다.
 */
class ReviewPerVisitMigrationTest {

	private val dataSource = DriverManagerDataSource(
		"jdbc:h2:mem:review-per-visit-migration;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
		"sa",
		"",
	)
	private val jdbc = JdbcTemplate(dataSource)

	private fun flyway(target: String?) = Flyway.configure()
		.dataSource(dataSource)
		.locations("classpath:db/migration")
		.cleanDisabled(false)
		.apply { if (target != null) target(target) }
		.load()

	private fun id(sql: String, vararg args: Any): Long = jdbc.queryForObject(sql, Long::class.java, *args)!!

	@Test
	@DisplayName("V704: 쌓여 있던 한줄평을 그 장소 첫 방문에 묶고, 그 뒤로는 방문마다 하나씩 쓸 수 있다")
	fun backfillsFirstVisit() {
		flyway(null).clean()
		flyway("703").migrate()

		jdbc.update("INSERT INTO users (login_type, status, created_at, updated_at) VALUES ('EMAIL', 'ACTIVE', NOW(), NOW())")
		val user = id("SELECT MAX(id) FROM users")
		val category = id("SELECT id FROM place_categories WHERE code = 'CAFE'")
		jdbc.update(
			"INSERT INTO places (category_id, name, address, lat, lng, kakao_place_id, kakao_place_url) VALUES (?, '카페', '서울', 37.5, 127.0, 'k-704', 'http://k')",
			category,
		)
		val place = id("SELECT MAX(id) FROM places")
		fun visit(day: Int): Long {
			jdbc.update(
				"INSERT INTO completions (user_id, place_id, completion_date, completed_at, first_visit, earned_point) VALUES (?, ?, ?, ?, ?, 100)",
				user, place, java.sql.Date.valueOf("2026-11-%02d".format(day)), java.sql.Timestamp.valueOf("2026-11-%02d 10:00:00".format(day)), day == 3,
			)
			return id("SELECT MAX(id) FROM completions")
		}
		val second = visit(5)
		val first = visit(3)
		jdbc.update(
			"INSERT INTO place_reviews (user_id, place_id, content, created_at, updated_at) VALUES (?, ?, '예전 한줄평', NOW(), NOW())",
			user, place,
		)

		flyway(null).migrate()

		assertThat(id("SELECT completion_id FROM place_reviews WHERE content = '예전 한줄평'")).isEqualTo(first)
		val insert = "INSERT INTO place_reviews (user_id, place_id, completion_id, content, created_at, updated_at) VALUES (?, ?, ?, ?, NOW(), NOW())"
		jdbc.update(insert, user, place, second, "재방문 한줄평")
		assertThrows<DataIntegrityViolationException> { jdbc.update(insert, user, place, second, "같은 방문 또") }
		assertThrows<DataIntegrityViolationException> { jdbc.update(insert, user, place, null, "방문 없음") }
		assertThrows<DataIntegrityViolationException> { jdbc.update(insert, user, place, Long.MAX_VALUE, "없는 방문") }

		flyway(null).clean()
	}
}
