package com.bbolbbol.server

import jakarta.annotation.PostConstruct
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration
import java.util.TimeZone

// UserDetailsServiceAutoConfiguration 제외: JWT로 인증하므로 Spring 기본 로그인 계정(임시 비밀번호)이 필요 없음
@SpringBootApplication(exclude = [UserDetailsServiceAutoConfiguration::class])
@ConfigurationPropertiesScan
class ServerApplication {

	// 하루의 기준은 한국 시간 0시
	@PostConstruct
	fun setTimeZone() {
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"))
	}
}

fun main(args: Array<String>) {
	runApplication<ServerApplication>(*args)
}
