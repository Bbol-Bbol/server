package com.bbolbbol.server.global.config.swagger

import com.bbolbbol.server.global.error.CommonErrorCode
import com.jayway.jsonpath.JsonPath
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpMethod
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** 실제로 만들어진 Swagger 문서(/v3/api-docs)를 읽어 공통 장치가 적용됐고 모든 API가 문서화됐는지 확인한다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiDocsTest {

	@Autowired
	lateinit var mvc: MockMvc

	private val docs: String by lazy {
		mvc.perform(get("/v3/api-docs")).andExpect(status().isOk).andReturn().response.getContentAsString(Charsets.UTF_8)
	}

	private fun <T> read(path: String): T = JsonPath.read(docs, path)

	private data class Op(val method: String, val path: String, val node: Map<String, Any?>) {
		val name get() = "${method.uppercase()} $path"
	}

	/** 테스트 코드에만 있는 예시 컨트롤러(TestSupportController, SecurityAndErrorResponseTest)의 경로는 뺀다. */
	@Suppress("UNCHECKED_CAST")
	private fun operations(): List<Op> {
		val paths: Map<String, Map<String, Any?>> = read("$.paths")
		return paths.filterKeys { path -> TEST_ONLY_PREFIXES.none { path.startsWith(it) } }
			.flatMap { (path, methods) ->
				methods.filterKeys { it in HTTP_METHODS }.map { (method, node) -> Op(method, path, node as Map<String, Any?>) }
			}
	}

	@Test
	@DisplayName("API 묶음은 정한 순서로 나오고 설명이 있다")
	fun tags() {
		val names: List<String> = read("$.tags[*].name")
		assertThat(names).startsWith(
			ApiTags.AUTH, ApiTags.USER, ApiTags.PLACE, ApiTags.QUEST, ApiTags.COMPLETION, ApiTags.POINT, ApiTags.RANKING, ApiTags.HEALTH,
			ApiTags.USER_QUEST, ApiTags.REVIEW,
		)
		assertThat(read<List<String>>("$.tags[0:10].description")).hasSize(10).allMatch { it.isNotBlank() }
	}

	@Test
	@DisplayName("상태 확인 API는 공개 API로 문서화된다")
	fun health() {
		assertThat(read<List<String>>("$.paths['/health'].get.tags")).containsExactly(ApiTags.HEALTH)
		assertThat(read<String>("$.paths['/health'].get.summary")).isEqualTo("서버 상태 확인")
		assertThat(read<List<Any>>("$.paths['/health'].get.security")).isEmpty()
		assertThat(read<Map<String, Any>>("$.paths['/health'].get.responses").keys).containsExactly("200")
	}

	@Test
	@DisplayName("로그인이 필요한 API에는 AUTH401 예시가 붙는다")
	fun unauthorized() {
		val example: Map<String, Any?> =
			read("$.paths['/users/me'].get.responses['401'].content['application/json'].examples['AUTH401'].value")
		assertThat(example)
			.containsEntry("success", false)
			.containsEntry("code", "AUTH401")
			.containsEntry("message", CommonErrorCode.UNAUTHORIZED.message)
	}

	@Test
	@DisplayName("에러 응답 스키마가 있고 공통 응답 필드에 설명이 붙는다")
	fun schemas() {
		assertThat(read<Map<String, Any>>("$.components.schemas.ErrorResponse.properties").keys)
			.contains("success", "code", "message", "data")
		assertThat(read<String>("$.components.schemas.ApiResponseMeResponse.properties.success.description")).isEqualTo("성공 여부")
	}

	@Test
	@DisplayName("응답의 Content-Type은 application/json으로 적히고, 사진 내려받기만 image/jpeg다")
	fun contentType() {
		assertThat(read<Map<String, Any>>("$.paths['/users/me'].get.responses['200'].content").keys)
			.containsExactly("application/json")
		assertThat(read<Map<String, Any>>("$.paths['/files/{directory}/{name}'].get.responses['200'].content").keys)
			.containsExactly("image/jpeg")
	}

	@Test
	@DisplayName("모든 API에 정한 묶음 하나와 요약, 설명이 있다")
	fun everyOperationDocumented() {
		val ops = operations()
		assertThat(ops).isNotEmpty()
		ops.forEach { op ->
			@Suppress("UNCHECKED_CAST")
			val tags = op.node["tags"] as List<String>
			assertThat(tags).describedAs(op.name).hasSize(1)
			assertThat(tags.single()).describedAs(op.name).isIn(ALL_TAGS)
			assertThat(op.node["summary"] as String?).describedAs(op.name).isNotBlank()
			assertThat(op.node["description"] as String?).describedAs(op.name).isNotBlank()
		}
	}

	@Test
	@DisplayName("문서의 자물쇠는 실제 보안 설정과 같다: 토큰 없이 부르면 자물쇠가 있는 API만 AUTH401이다")
	fun securityMatchesSecurityConfig() {
		operations().forEach { op ->
			val documentedPublic = (op.node["security"] as List<*>?)?.isEmpty() == true
			val url = op.path.replace(Regex("\\{[^}]+}"), "1")
			val response = mvc.perform(request(HttpMethod.valueOf(op.method.uppercase()), url)).andReturn().response
			if (documentedPublic) {
				assertThat(response.status).describedAs("${op.name}는 공개 API로 문서화됐다").isNotEqualTo(401)
			} else {
				assertThat(response.status).describedAs("${op.name}는 로그인이 필요한 API로 문서화됐다").isEqualTo(401)
				assertThat(response.getContentAsString(Charsets.UTF_8)).describedAs(op.name).contains("\"AUTH401\"")
			}
		}
	}

	@Test
	@DisplayName("201은 가입, 퀘스트 수락, 도착 인증, 사진 업로드, 사용자 퀘스트 만들기, 참여, 인증, 신고, 한줄평 쓰기, 사진, 신고에만 있고 그 API에는 200이 없다")
	fun createdResponses() {
		val created = operations().filter { (it.node["responses"] as Map<*, *>).containsKey("201") }
		assertThat(created.map { it.name }).containsExactlyInAnyOrder(
			"POST /auth/signup",
			"POST /users/me/profile-image",
			"POST /places/{placeId}/quest",
			"POST /places/{placeId}/completions",
			"POST /completions/{completionId}/photo",
			"POST /user-quests",
			"POST /user-quests/{userQuestId}/members",
			"POST /user-quests/{userQuestId}/verifications",
			"POST /user-quests/{userQuestId}/reports",
			"POST /completions/{completionId}/review",
			"POST /reviews/{reviewId}/photo",
			"POST /reviews/{reviewId}/reports",
		)
		created.forEach { assertThat((it.node["responses"] as Map<*, *>).keys).describedAs(it.name).doesNotContain("200") }
	}

	@Test
	@DisplayName("퀘스트 API는 퀘스트 묶음에 있고 수락은 PLACE404·COMPLETION409·QUEST409, 포기는 QUEST404 예시가 붙는다")
	fun questErrorCodes() {
		fun examples(method: String, status: String): Set<String> =
			read<Map<String, Any>>("$.paths['/places/{placeId}/quest'].$method.responses['$status'].content['application/json'].examples").keys

		assertThat(read<List<String>>("$.paths['/places/{placeId}/quest'].post.tags")).containsExactly(ApiTags.QUEST)
		assertThat(read<List<String>>("$.paths['/places/{placeId}/quest'].delete.tags")).containsExactly(ApiTags.QUEST)
		assertThat(read<List<String>>("$.paths['/users/me/quests'].get.tags")).containsExactly(ApiTags.QUEST)
		assertThat(examples("post", "404")).containsExactly("PLACE404")
		assertThat(examples("post", "409")).containsExactlyInAnyOrder("COMPLETION409", "QUEST409")
		assertThat(examples("delete", "404")).containsExactly("QUEST404")
		assertThat(read<Map<String, Any>>("$.paths['/users/me/quests'].get.responses").keys).containsExactly("200", "401")
	}

	@Test
	@DisplayName("사용자 퀘스트 장소 검색은 사용자 퀘스트 묶음에 있고 COMMON400, USERQUEST4291(호출 제한), KAKAO502 예시와 Notion과 다른 점이 붙는다")
	fun userQuestPlaceCandidates() {
		val base = "$.paths['/user-quests/place-candidates'].get"
		assertThat(read<List<String>>("$base.tags")).containsExactly(ApiTags.USER_QUEST)
		assertThat(read<Map<String, Any>>("$base.responses").keys).containsExactlyInAnyOrder("200", "400", "401", "429", "502")
		assertThat(read<Map<String, Any>>("$base.responses['400'].content['application/json'].examples").keys).containsExactly("COMMON400")
		assertThat(read<Map<String, Any>>("$base.responses['429'].content['application/json'].examples").keys).containsExactly("USERQUEST4291")
		assertThat(read<Map<String, Any>>("$base.responses['502'].content['application/json'].examples").keys).containsExactly("KAKAO502")
		assertThat(read<String>("$base.description")).contains("**Notion과 다른 점**")
	}

	@Test
	@DisplayName("사용자 퀘스트 만들기의 429에는 하루 한도(USERQUEST429)와 카카오 호출 제한(USERQUEST4291) 예시가 둘 다 붙는다")
	fun userQuestCreateTooManyRequests() {
		val base = "$.paths['/user-quests'].post"
		assertThat(read<Map<String, Any>>("$base.responses['429'].content['application/json'].examples").keys)
			.containsExactlyInAnyOrder("USERQUEST429", "USERQUEST4291")
	}

	@Test
	@DisplayName("인증 사진 업로드의 임무 필드는 쿼리가 아니라 multipart 본문의 폼 필드로 문서화되고 photo만 필수다")
	fun photoUploadMissionFormFields() {
		val base = "$.paths['/completions/{completionId}/photo'].post"
		assertThat(read<List<String>>("$base.parameters[*].name")).containsExactly("completionId")
		val schema = "$base.requestBody.content['multipart/form-data'].schema"
		assertThat(read<Map<String, Any>>("$schema.properties").keys).containsExactlyInAnyOrder("photo", "missionCode", "missionPassed")
		assertThat(read<List<String>>("$schema.required")).containsExactly("photo")
		assertThat(read<String>("$schema.properties.photo.format")).isEqualTo("binary")
		assertThat(read<String>("$schema.properties.missionCode.pattern")).isEqualTo("^[A-Z0-9_]{1,40}$")
		assertThat(read<List<String>>("$schema.properties.missionPassed.enum")).containsExactly("true", "false")
		assertThat(read<String>("$base.description")).contains("폼 필드", "`missionCode`", "`missionPassed`", "`missionBonusPoint`", "**Notion과 다른 점**")
		assertThat(read<Map<String, Any>>("$base.responses['400'].content['application/json'].examples").keys).contains("COMMON400")
	}

	@Test
	@DisplayName("장소 임무의 응답 필드와 포인트 종류(MISSION_BONUS)가 문서에 있다")
	fun missionResponseFieldsAndPointType() {
		assertThat(read<Map<String, Any>>("$.components.schemas.PhotoUploadResponse.properties").keys)
			.containsExactlyInAnyOrder("completionId", "photoUrl", "bonusPoint", "missionBonusPoint", "totalPoint")
		assertThat(read<Map<String, Any>>("$.components.schemas.CompletionResponse.properties").keys)
			.contains("photoBonusPoint", "photoDeadline", "missionBonusPoint", "missionDeadline")
		assertThat(read<String>("$.paths['/places/{placeId}/completions'].post.description")).contains("`missionBonusPoint`", "`missionDeadline`")
		val types: List<List<String>> = read("$.paths['/users/me/point-histories'].get.parameters[?(@.name == 'type')].schema.enum")
		assertThat(types.single()).containsExactly("QUEST_COMPLETE", "PHOTO_BONUS", "MISSION_BONUS", "USER_QUEST_BONUS")
		assertThat(read<String>("$.paths['/users/me/point-histories'].get.description")).contains("`MISSION_BONUS`")
	}

	@Test
	@DisplayName("활동 일지 줄에 장소 임무 칸(missionCode, missionPassed, missionBonusPoint)이 있고 Notion과 다른 점으로 설명된다")
	fun completionLogMissionFields() {
		assertThat(read<Map<String, Any>>("$.components.schemas.CompletionLogItem.properties").keys).containsExactlyInAnyOrder(
			"completionId", "placeId", "placeName", "category", "address", "earnedPoint", "photoUrl", "completedAt",
			"missionCode", "missionPassed", "missionBonusPoint",
		)
		// 임무 코드와 판정은 null일 수 있고(OpenAPI 3.1은 type에 "null"을 같이 적는다) 보너스는 항상 숫자다
		assertThat(read<List<String>>("$.components.schemas.CompletionLogItem.properties.missionCode.type")).containsExactlyInAnyOrder("string", "null")
		assertThat(read<List<String>>("$.components.schemas.CompletionLogItem.properties.missionPassed.type")).containsExactlyInAnyOrder("boolean", "null")
		assertThat(read<String>("$.components.schemas.CompletionLogItem.properties.missionBonusPoint.type")).isEqualTo("integer")
		val description = read<String>("$.paths['/users/me/completions'].get.description")
		assertThat(description).contains("`missionCode`", "`missionPassed`", "`missionBonusPoint`")
		assertThat(description.substringAfter("**Notion과 다른 점**", "")).contains("`missionCode`", "`missionPassed`", "`missionBonusPoint`")
	}

	private companion object {
		val TEST_ONLY_PREFIXES = listOf("/test-support", "/sample")
		val HTTP_METHODS = setOf("get", "post", "put", "patch", "delete")
		val ALL_TAGS = listOf(
			ApiTags.AUTH, ApiTags.USER, ApiTags.PLACE, ApiTags.QUEST, ApiTags.COMPLETION, ApiTags.POINT, ApiTags.RANKING, ApiTags.HEALTH,
			ApiTags.USER_QUEST, ApiTags.REVIEW,
		)
	}
}
