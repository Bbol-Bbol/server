package com.bbolbbol.server.domain.place.repository

import com.bbolbbol.server.domain.place.entity.Place
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.Optional

interface PlaceRepository : JpaRepository<Place, Long> {

	/**
	 * 바운딩 박스 안의 지금 열린 장소. category를 fetch join해 N+1을 피한다. allCategories가 true면 카테고리 필터 없음.
	 * "지금 열린 장소": 활성이고 today가 기간(available_from~available_until, 양 끝 포함) 안이다. 기간이 없는(null) 쪽은 제한이 없다.
	 * 기간 한정 장소(행사)는 기간 전과 후에 나오지 않는다. today는 인자 맨 뒤에 둔다(Clock의 오늘).
	 */
	@Query(
		"""
		select p from Place p join fetch p.category c
		where p.active = true
		  and (p.availableFrom is null or p.availableFrom <= :today)
		  and (p.availableUntil is null or p.availableUntil >= :today)
		  and p.lat between :minLat and :maxLat
		  and p.lng between :minLng and :maxLng
		  and (:allCategories = true or c.code in :categoryCodes)
		""",
	)
	fun findInBox(
		@Param("minLat") minLat: Double,
		@Param("maxLat") maxLat: Double,
		@Param("minLng") minLng: Double,
		@Param("maxLng") maxLng: Double,
		@Param("allCategories") allCategories: Boolean,
		@Param("categoryCodes") categoryCodes: Collection<String>,
		@Param("today") today: LocalDate,
	): List<Place>

	/** 지금 열린 장소 하나([findInBox]와 같은 조건). 없거나 비활성이거나 기간 밖이면 비어 있다. */
	@Query(
		"""
		select p from Place p join fetch p.category
		where p.id = :id and p.active = true
		  and (p.availableFrom is null or p.availableFrom <= :today)
		  and (p.availableUntil is null or p.availableUntil >= :today)
		""",
	)
	fun findOpenById(@Param("id") id: Long, @Param("today") today: LocalDate): Optional<Place>
}
