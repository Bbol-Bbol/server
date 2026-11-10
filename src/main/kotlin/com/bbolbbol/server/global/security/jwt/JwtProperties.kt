package com.bbolbbol.server.global.security.jwt

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * application.yml의 jwt.* 값
 *
 * @param secret HMAC 서명 키
 */
@ConfigurationProperties(prefix = "jwt")
data class JwtProperties(
	val secret: String,
	val accessTokenExpiration: Duration = Duration.ofHours(1),
	val refreshTokenExpiration: Duration = Duration.ofDays(14),
)
