package com.bbolbbol.server.global.config

import com.bbolbbol.server.global.config.swagger.ApiResponsesCustomizer
import com.bbolbbol.server.global.config.swagger.ApiTags
import com.bbolbbol.server.global.config.swagger.ErrorCodeCatalog
import com.bbolbbol.server.global.config.swagger.ErrorResponseDoc
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.tags.Tag
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springdoc.core.customizers.OperationCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Swagger UI: http://localhost:8080/swagger-ui.html
 * 오른쪽 위 Authorize 버튼에 access token을 넣으면 보호된 API도 호출해 볼 수 있음
 *
 * API마다 붙이는 표시(@Tag, @Operation, @ApiErrorCodes, @ApiCreated, @PublicApi)는 global/config/swagger에 설명이 있다.
 */
@Configuration
class SwaggerConfig {

	@Bean
	fun openApi(): OpenAPI =
		OpenAPI()
			.info(Info().title("뽈뽈 API").version("v1").description(DESCRIPTION))
			.components(
				Components().addSecuritySchemes(
					BEARER_AUTH,
					SecurityScheme()
						.type(SecurityScheme.Type.HTTP)
						.scheme("bearer")
						.bearerFormat("JWT"),
				),
			)
			.addSecurityItem(SecurityRequirement().addList(BEARER_AUTH))
			.tags(TAGS.map { (name, description) -> Tag().name(name).description(description) })

	/** API마다 성공 코드(201), 자물쇠, 에러 코드 예시를 정리한다. */
	@Bean
	fun apiResponsesCustomizer(): OperationCustomizer = ApiResponsesCustomizer(ErrorCodeCatalog())

	/** 에러 응답 예시가 가리키는 ErrorResponse 스키마를 등록한다. */
	@Bean
	fun errorResponseSchemaCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi ->
		val resolved = ModelConverters.getInstance(true).readAllAsResolvedSchema(ErrorResponseDoc::class.java)
		resolved.referencedSchemas.forEach { (name, schema) -> openApi.components.addSchemas(name, schema) }
	}

	companion object {
		private const val BEARER_AUTH = "bearerAuth"

		/** 화면에 나오는 API 묶음의 순서와 설명 */
		private val TAGS = listOf(
			ApiTags.AUTH to "가입, 로그인(이메일·카카오), 토큰 재발급, 로그아웃, 이메일 인증, 비밀번호 재설정, 중복 확인",
			ApiTags.USER to "내 정보, 닉네임 변경, 프로필, 온보딩, 회원 탈퇴",
			ApiTags.PLACE to "장소 카테고리, 주변 장소, 장소 상세, 추천 장소",
			ApiTags.QUEST to "퀘스트 수락, 포기, 진행 중인 퀘스트 목록",
			ApiTags.COMPLETION to "도착 인증과 포인트 적립, 인증 사진, 활동 일지",
			ApiTags.POINT to "내 포인트 요약, 포인트 내역, 기간별 활동 통계",
			ApiTags.RANKING to "사용자 포인트 랭킹, 인기 장소 랭킹, 연속 참여 랭킹",
			ApiTags.HEALTH to "서버 상태 확인",
			ApiTags.USER_QUEST to "사용자가 장소를 골라 퀘스트를 만들고 초대 코드로 공유하며, 수행일 당일 참여자 2명이 인증하면 성공하고 인증한 사람만 100점을 받는(성공 뒤 같은 날 인증도 100점) 기능(Notion에 없는 기능이고, Gray Area A1(장소 = 퀘스트)과 다르게 사용자가 직접 만드는 새 퀘스트 종류)",
			ApiTags.REVIEW to "도착 인증을 한 장소에 키워드(최대 3개)와 한 줄 후기, 사진(선택)을 남기고 장소별로 모아 보는 기능, 신고(3명이면 숨김)(Notion에 없는 기능)",
		)

		private val DESCRIPTION = """
			뽈뽈 서버 API입니다. 이 화면에서 요청·응답 모양, 입력 규칙, 에러 코드를 확인하고 바로 호출해 볼 수 있습니다.

			### 공통 응답 형식
			모든 응답은 `{ "success", "code", "message", "data" }` 모양입니다.
			- 성공: `success`가 true이고 `code`는 `COMMON200`입니다. 가입, 퀘스트 수락, 도착 인증, 사진 업로드, 사용자 퀘스트 만들기, 참여, 인증, 신고는 HTTP 201과 `COMMON201`입니다.
			- 실패: `success`가 false이고 `code`가 에러 코드입니다. 같은 HTTP 상태라도 코드로 원인을 구분합니다. 각 API의 응답 목록에서 코드별 예시를 볼 수 있습니다.
			- 입력값 오류(`COMMON400`)는 `data.errors`에 `{ field, reason }` 목록이 옵니다.
			- 예상하지 못한 서버 오류는 HTTP 500과 `COMMON500`입니다.

			### 로그인과 토큰
			1. `POST /auth/login`(이메일), `POST /auth/kakao`(카카오), `POST /auth/signup`(가입)의 응답에서 `accessToken`을 받습니다.
			2. 오른쪽 위 **Authorize**에 `accessToken`만 넣으면(앞에 `Bearer `를 붙이지 않음) 자물쇠가 있는 API를 호출할 수 있습니다. 앱은 `Authorization: Bearer {accessToken}` 헤더를 보냅니다.
			3. 토큰이 없거나 만료됐거나 탈퇴한 사용자의 토큰이면 `AUTH401`입니다. 기본 설정에서 access token은 1시간, refresh token은 14일 동안 쓸 수 있고, access token이 만료되면 `POST /auth/reissue`로 다시 받습니다.

			### 날짜와 시각
			- 시각은 한국 시간(Asia/Seoul)이고 시간대 표시 없이 `2026-11-19T15:20:00` 형식입니다. 날짜는 `2026-11-19` 형식입니다.
			- "오늘", "이번 주", "이번 달"은 한국 시간 기준이고, 한 주는 월요일에 시작합니다.

			### 목록 API
			- 응답에 `nextCursor`가 있는 목록은 그 값을 다음 요청의 `cursor`에 넣어 이어서 받습니다. `hasNext`가 false면 마지막입니다.

			### local 프로파일(개발용)
			- 데모 계정과 종로구 샘플 장소가 들어 있습니다(`docs/local-demo.md`).
			- 기본 설정에서는 토큰 없이 부르면 고정 사용자(id 1)로 처리됩니다. 끄려면 `BBOLBBOL_LOCAL_FIXED_USER_ID=`로 띄웁니다.
		""".trimIndent()
	}
}
