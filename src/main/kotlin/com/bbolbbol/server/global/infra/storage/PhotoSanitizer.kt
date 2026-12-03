package com.bbolbbol.server.global.infra.storage

import com.bbolbbol.server.global.error.BusinessException
import com.bbolbbol.server.global.error.ErrorCode
import com.bbolbbol.server.global.error.FileErrorCode
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/**
 * 업로드 사진 검증과 정제. 선언된 Content-Type이 아니라 실제로 디코딩해서 이미지인지 확인하고,
 * 픽셀만 다시 JPEG로 인코딩해서 EXIF(GPS 위치, 기기 정보), ICC, 썸네일 같은 메타데이터를 모두 버린다.
 * 회전 정보(EXIF Orientation)는 버리기 전에 픽셀에 반영한다.
 *
 * 지원 형식은 JPEG, PNG뿐이다. 명세는 heic도 받는다고 했지만 JDK ImageIO에는 HEIC/WebP 디코더가 없어서
 * (라이브러리를 추가해야 한다) 이 구현은 FILE4001로 거절한다. 출력은 항상 JPEG(투명 PNG는 흰 배경에 합친다).
 *
 * 사진을 받는 도메인이 같이 쓰도록 global에 둔다. 동시 디코딩 한도([MAX_CONCURRENT_DECODES])는 힙을 지키는 값이라
 * 도메인마다 따로가 아니라 서버 전체에서 하나여야 한다. 긴 변 한도와 혼잡 에러 코드는 도메인마다 달라서 인자로 받는다.
 */
object PhotoSanitizer {

	const val MAX_BYTES = 10L * 1024 * 1024

	/**
	 * 디코딩 전에 헤더의 크기로 검사해서 거대한 이미지(decompression bomb)가 메모리를 먹지 못하게 한다.
	 * 1600만 화소(약 4600x3450)는 요즘 폰 카메라 기본 해상도(12MP)보다 크다.
	 * 이보다 큰 사진은 앱이 줄여서 올려야 한다(인증 사진 명세도 긴 변 1920px 권장).
	 *
	 * 디코드당 힙은 읽어 낸 화소 수로 정해진다. 긴 변이 maxSide의 2배 이상이면 건너뛰며 읽으므로, 가장 많이 드는 경우는 긴 변이
	 * 그 바로 아래인 정사각형이다(maxSide 1920이면 3839x3839). JDK 21에서 재 보면 JPEG는 약 50~64MB, 8비트 RGBA PNG는 약 64~96MB,
	 * 16비트 RGBA PNG는 화소당 8바이트라 약 130~190MB다. 이 계산은 한 변 한도([MAX_DIMENSION])가 같이 있어야 성립한다
	 * (화소 수만 보면 한 변이 아주 긴 이미지가 훨씬 많은 힙을 쓴다).
	 */
	const val MAX_PIXELS = 16_000_000L

	/**
	 * 한 변(너비, 높이)의 한도(px). 화소 수가 [MAX_PIXELS] 이하여도 한 변이 이보다 긴 이미지는 디코딩하지 않고 거절한다.
	 *
	 * JDK의 PNG 디코더는 건너뛰며 읽어도(subsampling) 행 버퍼를 원본 너비만큼 잡는다(PNGImageReader.decodePass. 16비트 RGBA면 너비 x 24바이트).
	 * 16,000,000 x 1짜리 16비트 RGBA PNG는 화소가 모두 0이면 파일이 약 120KB라 크기 한도와 화소 한도를 통과하는데, 디코딩에 힙을 약 370MB 쓴다
	 * (JDK 21 측정. 동시 디코딩 3개면 1.1GB). 반대로 1 x 16,000,000은 힙은 적게 쓰지만 줄 수만큼 도느라 4초쯤 permit을 쥔다.
	 * 한 변을 16,384로 막으면 행 버퍼는 최대 약 0.4MB이고, 같은 화소 수의 16,384 x 976은 약 7MB, 0.3초로 끝난다.
	 * 이 한도에 걸리는 것은 화소 한도 안에서는 다른 변이 976px 이하인(가로세로 비율 약 17:1 이상) 띠 모양뿐이라 보통 사진은 영향이 없다.
	 */
	const val MAX_DIMENSION = 16_384

	/** 동시에 디코딩할 수 있는 요청 수. 요청 스레드에서 동기로 돌리므로 힙(디코드당 사용량 x 개수, [MAX_PIXELS] 설명 참고)을 이 숫자로 제한한다. */
	const val MAX_CONCURRENT_DECODES = 3

	/** 테스트에서 permit을 점유해 동시성 한도를 확인한다. */
	internal val decodePermits = java.util.concurrent.Semaphore(MAX_CONCURRENT_DECODES)

	/** permit을 기다리는 최대 시간(ms). 짧게 기다려 순간적인 몰림은 흡수하고 계속 밀리면 호출한 쪽이 넘긴 혼잡 에러로 빠르게 실패한다. */
	@Volatile
	internal var acquireTimeoutMillis = 500L

	private const val JPEG_QUALITY = 0.85f

	private val ALLOWED_TYPES = setOf("image/jpeg", "image/jpg", "image/pjpeg", "image/png")
	private val ALLOWED_FORMATS = setOf("jpeg", "png")

	/**
	 * @param maxSide 긴 변이 이보다 크면(px) 비율을 지켜 줄인다. 사진의 쓰임새마다 달라서 호출하는 쪽이 정한다.
	 * @param busyError 동시 디코딩 한도([MAX_CONCURRENT_DECODES])가 차서 기다리다 포기할 때 던질 에러. 에러 코드가 API마다 달라서 호출하는 쪽이 정한다.
	 */
	fun sanitize(bytes: ByteArray, declaredContentType: String?, maxSide: Int, busyError: ErrorCode): ByteArray {
		require(maxSide > 0) { "maxSide는 1 이상이어야 합니다: $maxSide" }
		if (bytes.isEmpty()) throw invalid()
		if (bytes.size > MAX_BYTES) throw BusinessException(FileErrorCode.FILE_TOO_LARGE)
		val type = declaredContentType?.substringBefore(';')?.trim()?.lowercase()
		if (type == null || type !in ALLOWED_TYPES) throw invalid()

		val decoded = decode(bytes, maxSide, busyError)
		val oriented = if (decoded.format == "jpeg") applyOrientation(decoded.image, readExifOrientation(bytes)) else decoded.image
		return encodeJpeg(oriented)
	}

	private class Decoded(val image: BufferedImage, val format: String)

	private fun decode(bytes: ByteArray, maxSide: Int, busyError: ErrorCode): Decoded {
		try {
			ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
				val readers = ImageIO.getImageReaders(input)
				if (!readers.hasNext()) throw invalid()
				val reader = readers.next()
				try {
					val format = reader.formatName.lowercase()
					if (format !in ALLOWED_FORMATS) throw invalid()
					reader.setInput(input, true, true)
					// 헤더만 읽은 크기 검사: permit을 잡기 전, 디코딩 전에 거절한다. 화소 수와 한 변 길이를 둘 다 본다.
					val width = reader.getWidth(0)
					val height = reader.getHeight(0)
					if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION) throw invalid()
					if (width.toLong() * height > MAX_PIXELS) throw invalid()
					// 긴 변이 maxSide의 2배 이상이면 읽는 단계에서 건너뛰며 읽어(subsampling) 메모리를 줄인다.
					val step = maxOf(1, maxOf(width, height) / maxSide)
					val param = reader.defaultReadParam.apply { if (step > 1) setSourceSubsampling(step, step, 0, 0) }
					if (!decodePermits.tryAcquire(acquireTimeoutMillis, java.util.concurrent.TimeUnit.MILLISECONDS)) {
						throw BusinessException(busyError)
					}
					try {
						return Decoded(fitInto(reader.read(0, param), maxSide), format)
					} finally {
						decodePermits.release()
					}
				} finally {
					reader.dispose()
				}
			}
		} catch (e: BusinessException) {
			throw e
		} catch (e: Exception) {
			// 손상된 파일, CMYK 같은 지원하지 않는 JPEG 등 디코딩 실패는 모두 지원하지 않는 형식이다.
			throw invalid()
		}
	}

	/** RGB로 바꾸면서(투명은 흰 배경) 긴 변을 maxSide 이하로 줄인다. */
	private fun fitInto(src: BufferedImage, maxSide: Int): BufferedImage {
		val scale = minOf(1.0, maxSide.toDouble() / maxOf(src.width, src.height))
		val w = maxOf(1, (src.width * scale).toInt())
		val h = maxOf(1, (src.height * scale).toInt())
		val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
		val g = out.createGraphics()
		try {
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
			g.color = java.awt.Color.WHITE
			g.fillRect(0, 0, w, h)
			g.drawImage(src, 0, 0, w, h, null)
		} finally {
			g.dispose()
		}
		return out
	}

	private fun encodeJpeg(image: BufferedImage): ByteArray {
		val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
		try {
			val param = writer.defaultWriteParam.apply {
				compressionMode = ImageWriteParam.MODE_EXPLICIT
				compressionQuality = JPEG_QUALITY
			}
			val out = ByteArrayOutputStream()
			ImageIO.createImageOutputStream(out).use { ios ->
				writer.output = ios
				// 메타데이터를 null로 넘기면 JFIF 기본 헤더만 쓰고 원본의 EXIF는 쓰지 않는다.
				writer.write(null, IIOImage(image, null, null), param)
			}
			return out.toByteArray()
		} finally {
			writer.dispose()
		}
	}

	/** EXIF Orientation(1~8)을 픽셀에 반영한다. 1이거나 알 수 없으면 그대로. */
	internal fun applyOrientation(src: BufferedImage, orientation: Int): BufferedImage {
		if (orientation !in 2..8) return src
		val w = src.width
		val h = src.height
		val swap = orientation >= 5
		val out = BufferedImage(if (swap) h else w, if (swap) w else h, BufferedImage.TYPE_INT_RGB)
		for (y in 0 until h) {
			for (x in 0 until w) {
				val rgb = src.getRGB(x, y)
				when (orientation) {
					2 -> out.setRGB(w - 1 - x, y, rgb)
					3 -> out.setRGB(w - 1 - x, h - 1 - y, rgb)
					4 -> out.setRGB(x, h - 1 - y, rgb)
					5 -> out.setRGB(y, x, rgb)
					6 -> out.setRGB(h - 1 - y, x, rgb)
					7 -> out.setRGB(h - 1 - y, w - 1 - x, rgb)
					8 -> out.setRGB(y, w - 1 - x, rgb)
				}
			}
		}
		return out
	}

	/** JPEG APP1(Exif)의 IFD0에서 Orientation(0x0112)을 읽는다. 없거나 깨졌으면 1. */
	internal fun readExifOrientation(b: ByteArray): Int = runCatching {
		if (b.size < 4 || u8(b, 0) != 0xFF || u8(b, 1) != 0xD8) return@runCatching 1
		var i = 2
		while (i + 4 <= b.size) {
			if (u8(b, i) != 0xFF) { i++; continue }
			val marker = u8(b, i + 1)
			if (marker == 0xFF) { i++; continue }
			if (marker == 0xD9 || marker == 0xDA) return@runCatching 1
			if (marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue }
			val len = (u8(b, i + 2) shl 8) or u8(b, i + 3)
			if (marker == 0xE1 && len >= 16 && String(b, i + 4, 4, Charsets.ISO_8859_1) == "Exif") {
				return@runCatching parseTiffOrientation(b, i + 10)
			}
			i += 2 + len
		}
		1
	}.getOrDefault(1)

	private fun parseTiffOrientation(b: ByteArray, tiff: Int): Int {
		val little = when (String(b, tiff, 2, Charsets.ISO_8859_1)) {
			"II" -> true
			"MM" -> false
			else -> return 1
		}
		fun u16(p: Int) = if (little) u8(b, p) or (u8(b, p + 1) shl 8) else (u8(b, p) shl 8) or u8(b, p + 1)
		fun u32(p: Int) = if (little) u16(p) or (u16(p + 2) shl 16) else (u16(p) shl 16) or u16(p + 2)
		if (u16(tiff + 2) != 0x002A) return 1
		val ifd = tiff + u32(tiff + 4)
		val count = u16(ifd)
		for (k in 0 until count) {
			val entry = ifd + 2 + 12 * k
			if (u16(entry) == 0x0112) return u16(entry + 8).takeIf { it in 1..8 } ?: 1
		}
		return 1
	}

	private fun u8(b: ByteArray, p: Int) = b[p].toInt() and 0xFF

	private fun invalid() = BusinessException(FileErrorCode.INVALID_FILE)
}
