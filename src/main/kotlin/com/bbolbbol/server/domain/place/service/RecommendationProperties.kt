package com.bbolbbol.server.domain.place.service

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * application.yml의 bbolbbol.recommendation.* 값. 추천 후보를 요청 좌표에서 얼마나 가까운 장소로 제한할지 정한다.
 *
 * @param radiusM 모든 구역의 기본 후보 반경(m)
 * @param fallbackRadiusM 어떤 구역이 [radiusM] 안에서 size개를 못 채우면 그 구역만 이 반경(m) 안에서 다시 고른다
 */
@ConfigurationProperties(prefix = "bbolbbol.recommendation")
data class RecommendationProperties(
	val radiusM: Int = 2000,
	val fallbackRadiusM: Int = 3000,
) {
	// 반경을 잘못 넣으면 추천이 조용히 비거나 보충이 안 되므로 서버 시작을 막음
	init {
		require(radiusM > 0) { "bbolbbol.recommendation.radius-m은 0보다 커야 함: $radiusM" }
		require(fallbackRadiusM >= radiusM) {
			"bbolbbol.recommendation.fallback-radius-m($fallbackRadiusM)은 radius-m($radiusM) 이상이어야 함"
		}
	}
}
