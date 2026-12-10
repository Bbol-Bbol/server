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
 * V706(한줄평에 쓴 사람 정보 공개 여부 칸 추가)이 이미 쌓인 한줄평을 모두 "공개 안 함"으로 두는지 확인한다(H2, PostgreSQL 모드).
 * 스프링 컨텍스트와 상관없는 새 메모리 DB에 V704까지 적용하고 행을 넣은 뒤 나머지를 적용한다.
 */
class ReviewShareProfileMigrationTest {

	private val dataSource = DriverManagerDataSource(
		"jdbc:h2:mem:review-share-profile-migration;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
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

	private fun shared(content: String): Boolean =
		jdbc.queryForObject("SELECT share_profile FROM place_reviews WHERE content = ?", Boolean::class.java, content)!!

	@Test
	@DisplayName("V706: 쌓여 있던 한줄평은 공개 안 함(FALSE)이 되고, 그 뒤로는 칸을 빼면 FALSE, NULL은 넣을 수 없다")
	fun existingReviewsAreNotShared() {
		flyway(null).clean()
		flyway("704").migrate()

		jdbc.update("INSERT INTO users (login_type, status, created_at, updated_at) VALUES ('EMAIL', 'ACTIVE', NOW(), NOW())")
		val user = id("SELECT MAX(id) FROM users")
		val category = id("SELECT id FROM place_categories WHERE code = 'CAFE'")
		jdbc.update(
			"INSERT INTO places (category_id, name, address, lat, lng, kakao_place_id, kakao_place_url) VALUES (?, '카페', '서울', 37.5, 127.0, 'k-706', 'http://k')",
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
		jdbc.update(
			"INSERT INTO place_reviews (user_id, place_id, completion_id, content, created_at, updated_at) VALUES (?, ?, ?, '예전 한줄평', NOW(), NOW())",
			user, place, visit(3),
		)

		flyway(null).migrate()

		assertThat(shared("예전 한줄평")).isFalse()
		jdbc.update(
			"INSERT INTO place_reviews (user_id, place_id, completion_id, content, created_at, updated_at) VALUES (?, ?, ?, '칸 없이', NOW(), NOW())",
			user, place, visit(4),
		)
		assertThat(shared("칸 없이")).isFalse()
		val withColumn = "INSERT INTO place_reviews (user_id, place_id, completion_id, content, share_profile, created_at, updated_at) VALUES (?, ?, ?, ?, ?, NOW(), NOW())"
		jdbc.update(withColumn, user, place, visit(5), "공개", true)
		assertThat(shared("공개")).isTrue()
		val nullVisit = visit(6)
		assertThrows<DataIntegrityViolationException> { jdbc.update(withColumn, user, place, nullVisit, "NULL은 안 됨", null) }

		flyway(null).clean()
	}
}
