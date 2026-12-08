package com.bbolbbol.server.domain.place.repository

import com.bbolbbol.server.domain.place.entity.Place
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.Optional

/** 다른 도메인(completion, point)이 PlaceQueryService를 통해서만 쓰는 읽기 전용 조회. 카테고리를 fetch join한다. */
interface PlaceLookupRepository : Repository<Place, Long> {

	/**
	 * 활성 장소 하나. 기간(available_from~available_until)은 보지 않는다: 끝난 행사도 나온다.
	 * 지난 방문의 한줄평 목록처럼 "없어지지 않은 장소"면 되는 조회에만 쓴다. 인증, 수락, 퀘스트 만들기에는 [findOpenWithCategory]를 쓴다.
	 */
	@Query("select p from Place p join fetch p.category where p.id = :id and p.active = true")
	fun findActiveWithCategory(@Param("id") id: Long): Optional<Place>

	/** date에 열린 장소 하나: 활성이고 date가 기간(양 끝 포함) 안이다. 기간이 없는(null) 쪽은 제한이 없다. */
	@Query(
		"""
		select p from Place p join fetch p.category
		where p.id = :id and p.active = true
		  and (p.availableFrom is null or p.availableFrom <= :date)
		  and (p.availableUntil is null or p.availableUntil >= :date)
		""",
	)
	fun findOpenWithCategory(@Param("id") id: Long, @Param("date") date: LocalDate): Optional<Place>

	/** 비활성(폐업) 장소도 포함한다. 과거 기록의 장소 이름을 보여줘야 하기 때문이다. */
	@Query("select p from Place p join fetch p.category where p.id in :ids")
	fun findAllWithCategory(@Param("ids") ids: Collection<Long>): List<Place>

	/**
	 * (userquest 추가) 카카오 장소 id로 date에 열린 장소를 찾는다([findOpenWithCategory]와 같은 조건).
	 * kakao_place_id는 유니크라 id마다 최대 한 곳이다. ids는 비어 있으면 안 된다(호출하는 쪽이 거른다).
	 */
	@Query(
		"""
		select p from Place p join fetch p.category
		where p.kakaoPlaceId in :ids and p.active = true
		  and (p.availableFrom is null or p.availableFrom <= :date)
		  and (p.availableUntil is null or p.availableUntil >= :date)
		""",
	)
	fun findOpenByKakaoPlaceIds(@Param("ids") ids: Collection<String>, @Param("date") date: LocalDate): List<Place>

	@Query("select p.id from Place p where p.category.code = :code")
	fun findIdsByCategoryCode(@Param("code") code: String): List<Long>

	@Query("select count(c) > 0 from PlaceCategory c where c.code = :code")
	fun existsCategoryCode(@Param("code") code: String): Boolean
}
