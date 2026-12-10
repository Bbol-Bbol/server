package com.bbolbbol.server.domain.place.entity

import com.bbolbbol.server.global.common.BaseTimeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.LocalDate

@Entity
@Table(name = "places")
class Place(
	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "category_id", nullable = false)
	val category: PlaceCategory,

	@Column(nullable = false, length = 100)
	val name: String,

	@Column(nullable = false)
	val address: String,

	@Column(name = "road_address")
	val roadAddress: String?,

	@Column(length = 30)
	val phone: String?,

	/** 위도. PostGIS 도입 전까지 평범한 DOUBLE 컬럼이다. */
	@Column(nullable = false)
	val lat: Double,

	@Column(nullable = false)
	val lng: Double,

	@Column(name = "radius_m", nullable = false)
	val radiusM: Int = 100,

	@Column(name = "notify_radius_m", nullable = false)
	val notifyRadiusM: Int = 200,

	/** null이면 카테고리 기본 점수를 쓴다(장소 값이 카테고리 값을 덮는다, 쟁점 7 가정). */
	@Column(name = "reward_point")
	val rewardPoint: Int? = null,

	@Column(name = "kakao_place_id", nullable = false, length = 30, unique = true)
	val kakaoPlaceId: String,

	@Column(name = "kakao_place_url", nullable = false)
	val kakaoPlaceUrl: String,

	/** 뽈뽈 추천이면 CURATED, 아니면 null. */
	@Enumerated(EnumType.STRING)
	@Column(name = "hot_type", length = 20)
	val hotType: HotType? = null,

	@Column(nullable = false)
	val active: Boolean = true,

	/** 기간 한정 장소(행사)가 열리는 첫날(그날 포함, 한국 날짜). null이면 시작 제한이 없다. 일반 장소는 null이다. */
	@Column(name = "available_from")
	val availableFrom: LocalDate? = null,

	/** 기간 한정 장소(행사)가 열리는 마지막 날(그날 포함). null이면 끝 제한이 없다. 일반 장소는 null이다. */
	@Column(name = "available_until")
	val availableUntil: LocalDate? = null,

	/** 상세에 보여 줄 대표 이미지의 외부 주소(행사 포스터). 없으면 null. */
	@Column(name = "image_url", length = 500)
	val imageUrl: String? = null,
) : BaseTimeEntity() {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	val id: Long? = null

	/**
	 * 그날 열린 장소인가: 활성이고 date가 기간(availableFrom~availableUntil, 양 끝 포함) 안이다. 기간이 없는 쪽은 제한이 없다.
	 * 저장소 조회(PlaceRepository.findInBox 등)의 "지금 열린 장소" 조건과 같은 규칙이다.
	 */
	fun isOpenOn(date: LocalDate): Boolean {
		val from = availableFrom
		val until = availableUntil
		return active && (from == null || !from.isAfter(date)) && (until == null || !until.isBefore(date))
	}

	/** 첫 방문 기준 점수: 장소 값이 있으면 그것, 없으면 카테고리 기본 점수. */
	fun effectiveRewardPoint(): Int = RewardPolicy.effective(rewardPoint, category.rewardPoint)
}
