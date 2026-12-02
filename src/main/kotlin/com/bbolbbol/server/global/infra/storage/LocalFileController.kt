package com.bbolbbol.server.global.infra.storage

import com.bbolbbol.server.global.config.swagger.ApiTags
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.io.FileSystemResource
import org.springframework.core.io.Resource
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/**
 * storage.type=local 일 때만 있는 다운로드 라우트(개발용). 배포(S3)에서는 CDN이 대신한다.
 *
 * 보안 트레이드오프: 인증된 사용자(anyRequest().authenticated())만 받을 수 있고, 주소의 key가 UUID 난수라
 * 추측할 수 없다. 즉 "로그인한 사용자가 URL을 알아야" 볼 수 있다. 앱의 이미지 로더가 Authorization 헤더를
 * 붙여야 한다. 헤더 없이 쓰려면 files 경로 전체를 공개로 풀어야 하는데, 그러면 URL 유출 = 사진 공개가 된다.
 * 이미지는 항상 JPEG로 다시 인코딩해 저장하므로 Content-Type은 image/jpeg로 고정하고 nosniff를 붙인다.
 */
@Tag(name = ApiTags.COMPLETION)
@RestController
@ConditionalOnProperty(name = ["storage.type"], havingValue = "local", matchIfMissing = true)
class LocalFileController(private val storage: LocalFileStorage) {

	@Operation(
		summary = "사진 내려받기(인증 사진, 프로필 사진)",
		description = "올린 인증 사진이나 프로필 사진(JPEG)을 내려받습니다. 응답의 `photoUrl`이나 `profileImageUrl`(`/files/...`)에 서버 주소를 붙여 부르면 됩니다.\n\n" +
			"- 로그인이 필요합니다. 앱의 이미지 로더가 Authorization 헤더를 붙여야 합니다.\n" +
			"- 파일이 없거나 경로 형식이 다르면 본문 없이 HTTP 404입니다. 프로필 사진을 바꾸거나 지우면 옛 주소는 404가 됩니다.\n" +
			"- 사진 저장소가 local(`storage.type=local`, 개발용)일 때만 있는 경로입니다.\n\n" +
			"**Notion과 다른 점**: Notion에 없는 추가 API입니다.",
		responses = [
			ApiResponse(
				responseCode = "200",
				description = "JPEG 이미지",
				content = [Content(mediaType = MediaType.IMAGE_JPEG_VALUE, schema = Schema(type = "string", format = "binary"))],
			),
			ApiResponse(responseCode = "404", description = "파일이 없음(본문 없음)", content = [Content()]),
		],
	)
	@GetMapping("/files/{directory}/{name}")
	fun download(@PathVariable directory: String, @PathVariable name: String): ResponseEntity<Resource> {
		if (!KEY_PATTERN.matches("$directory/$name")) return ResponseEntity.notFound().build()
		val path = storage.find("$directory/$name") ?: return ResponseEntity.notFound().build()
		return ResponseEntity.ok()
			.contentType(MediaType.IMAGE_JPEG)
			.cacheControl(CacheControl.noStore())
			.header("X-Content-Type-Options", "nosniff")
			.body(FileSystemResource(path))
	}

	private companion object {
		val KEY_PATTERN = Regex("^[a-z]+/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}[.]jpg$")
	}
}
