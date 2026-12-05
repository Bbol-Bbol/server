package com.bbolbbol.server.global.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

/**
 * @Scheduled 작업(탈퇴 후 정리 재시도 등)을 켠다.
 * bbolbbol.scheduling.enabled=false면 꺼진다.
 * 테스트 프로파일은 꺼 둬서 테스트 도중 예약 작업이 끼어들지 않게 한다.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = ["bbolbbol.scheduling.enabled"], havingValue = "true", matchIfMissing = true)
class SchedulingConfig
