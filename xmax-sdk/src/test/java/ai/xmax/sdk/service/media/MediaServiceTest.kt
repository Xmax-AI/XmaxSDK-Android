//
//  MediaServiceTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.service.media

import ai.xmax.sdk.RealtimeModel
import ai.xmax.sdk.RealtimeMediaSource
import ai.xmax.sdk.VideoSize
import ai.xmax.sdk.VideoSizeBounds
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import org.junit.Assert.*
import org.junit.Test

class MediaServiceTest {
    @Test
    fun `generation canvas selects nearest aspect without changing media input`() {
        val service = MediaService(RealtimeModel.X2_1)
        for (size in listOf(VideoSize(1920, 1080), VideoSize(1280, 720), VideoSize(3840, 2160))) {
            assertEquals(VideoSize(1920, 1080), service.resolveGenerationSize(size))
            assertEquals(VideoSize(1080, 1920), service.resolveGenerationSize(VideoSize(size.height, size.width)))
        }
        assertEquals(VideoSize(1536, 1152), service.resolveGenerationSize(VideoSize(640, 480)))
        assertEquals(VideoSize(1152, 1536), service.resolveGenerationSize(VideoSize(480, 640)))
        assertEquals(VideoSize(1408, 1408), service.resolveGenerationSize(VideoSize(640, 640)))
        assertEquals(VideoSize(1152, 1536), service.resolveGenerationSize(VideoSize(1200, 1500)))
        assertEquals(VideoSize(1152, 1536), service.resolveGenerationSize(VideoSize(1156, 1536)))
        assertEquals(VideoSize(1080, 1920), service.resolveGenerationSize(VideoSize(1024, 1920)))
        assertEquals(VideoSize(1920, 1080), service.resolveGenerationSize(VideoSize(1920, 1024)))
        service.model.supportedVideoFormats.map { VideoSize(it.width, it.height) }.forEach {
            assertEquals(it, service.resolveGenerationSize(it))
        }
        assertThrows(XmaxError::class.java) { service.resolveGenerationSize(VideoSize(0, 1080)) }
    }

    @Test
    fun `Flash limits media area and selects its own generation canvases`() {
        val model = RealtimeModel.X2_1_FLASH
        val service = MediaService(model)

        for (format in model.supportedVideoFormats) {
            val canvas = VideoSize(format.width, format.height)
            val input = VideoSize(format.width * 2, format.height * 2)
            for (source in listOf(RealtimeMediaSource.IMAGE, RealtimeMediaSource.VIDEO, RealtimeMediaSource.EXTERNAL)) {
                val resolved = service.resolveMediaSize(input, source)
                assertTrue(resolved.width.toLong() * resolved.height <= model.maximumInputPixels)
                assertEquals(input.width.toLong() * resolved.height, input.height.toLong() * resolved.width)
                assertEquals(canvas, service.resolveGenerationSize(resolved))
            }
        }

        val error = assertThrows(XmaxError::class.java) {
            service.resolveMediaSize(VideoSize(1920, 1080), RealtimeMediaSource.CAMERA)
        }
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
    }

    @Test fun `camera preserves only the declared buckets`() {
        RealtimeModel.entries.forEach { model ->
            val service = MediaService(model)
            model.supportedVideoFormats.map { VideoSize(it.width, it.height) }.forEach { assertEquals(it, service.resolveMediaSize(it, RealtimeMediaSource.CAMERA)) }
            val format = model.defaultCameraVideoFormat
            assertEquals(VideoSize(format.width, format.height), service.resolveMediaSize(VideoSize(format.width, format.height), RealtimeMediaSource.CAMERA))
            listOf(VideoSize(832, 1472), VideoSize(1920, 1024), VideoSize(1024, 1920), VideoSize(512, 960),
                VideoSize(2048, 3840), VideoSize(1120, 1120), VideoSize(0, 1920)).forEach { size ->
                val error = assertThrows(XmaxError::class.java) { service.resolveMediaSize(size, RealtimeMediaSource.CAMERA) }
                assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
            }
        }
    }

    @Test
    fun `non camera media respects area bounds without requiring a model bucket`() {
        val cases = listOf(
            VideoSize(3840, 2160) to VideoSize(1920, 1080),
            VideoSize(2160, 3840) to VideoSize(1080, 1920),
            VideoSize(8000, 6000) to VideoSize(1664, 1248),
            VideoSize(6000, 8000) to VideoSize(1248, 1664),
            VideoSize(1280, 1707) to VideoSize(1252, 1672),
            VideoSize(1707, 1280) to VideoSize(1672, 1252),
            VideoSize(1000, 500) to VideoSize(1000, 500),
            VideoSize(1004, 600) to VideoSize(1004, 600),
            VideoSize(1001, 1000) to VideoSize(1000, 1000),
            VideoSize(1001, 600) to VideoSize(1000, 600),
        )
        val model = RealtimeModel.X2_1
        val service = MediaService(model)
        for (source in listOf(RealtimeMediaSource.IMAGE, RealtimeMediaSource.VIDEO, RealtimeMediaSource.EXTERNAL)) {
            for ((input, expected) in cases) {
                val actual = service.resolveMediaSize(input, source)
                assertEquals(expected, actual)
                assertTrue(actual.width.toLong() * actual.height <= model.maximumInputPixels)
                assertTrue(actual.width.toLong() * actual.height >= model.minimumInputPixels)
                assertEquals(0, actual.width % 4)
                assertEquals(0, actual.height % 4)
                assertTrue(actual.width <= input.width && actual.height <= input.height)
                assertEquals(actual, service.resolveTargetSize(actual, VideoSizeBounds(actual.width.toFloat(), actual.height.toFloat())))
            }
        }
    }

    @Test
    fun `small media is upscaled to the input minimum for every non camera source`() {
        val cases = listOf(
            VideoSize(400, 752) to VideoSize(400, 752),
            VideoSize(752, 400) to VideoSize(752, 400),
            VideoSize(512, 960) to VideoSize(512, 960),
            VideoSize(640, 480) to VideoSize(640, 480),
            VideoSize(640, 640) to VideoSize(640, 640),
            VideoSize(256, 480) to VideoSize(352, 660),
            VideoSize(200, 200) to VideoSize(448, 448),
            VideoSize(1, 1) to VideoSize(448, 448),
        )
        for (model in listOf(RealtimeModel.X2_1, RealtimeModel.X2_1_FLASH)) {
            val service = MediaService(model)
            for (source in listOf(RealtimeMediaSource.IMAGE, RealtimeMediaSource.VIDEO, RealtimeMediaSource.EXTERNAL)) {
                for ((original, expected) in cases) {
                    val resolved = service.resolveMediaSize(original, source)
                    assertEquals(expected, resolved)
                    assertEquals(0, resolved.width % 4)
                    assertEquals(0, resolved.height % 4)
                    assertTrue(resolved.width.toLong() * resolved.height in model.minimumInputPixels.toLong()..model.maximumInputPixels.toLong())
                    assertEquals(original.width.toLong() * resolved.height, original.height.toLong() * resolved.width)
                }
                assertEquals(VideoSize(1000, 500), service.resolveMediaSize(VideoSize(1001, 500), source))
                assertEquals(VideoSize(512, 1000), service.resolveMediaSize(VideoSize(512, 1000), source))
            }
        }
    }

    @Test
    fun `alignment preserves area bounds near the minimum when exact aspect cannot fit`() {
        for (model in listOf(RealtimeModel.X2_1, RealtimeModel.X2_1_FLASH)) {
            val service = MediaService(model)
            for (source in listOf(RealtimeMediaSource.IMAGE, RealtimeMediaSource.VIDEO, RealtimeMediaSource.EXTERNAL)) {
                for (original in listOf(VideoSize(1001, 199), VideoSize(999, 200), VideoSize(1000, 200))) {
                    for (size in listOf(original, VideoSize(original.height, original.width))) {
                        val resolved = service.resolveMediaSize(size, source)
                        assertTrue(resolved.width.toLong() * resolved.height in model.minimumInputPixels.toLong()..model.maximumInputPixels.toLong())
                        assertEquals(0, resolved.width % 4)
                        assertEquals(0, resolved.height % 4)
                        val ratioError = kotlin.math.abs(resolved.width.toDouble() * size.height / (resolved.height.toDouble() * size.width) - 1)
                        assertTrue(ratioError < 0.01)
                    }
                }
            }
        }
    }

    @Test
    fun `extreme aspects and alignment boundaries remain within model area limits`() {
        val cases = listOf(VideoSize(1, 200001), VideoSize(447, 448), VideoSize(999, 501),
            VideoSize(1449, 1450), VideoSize(65535, 65537), VideoSize(Int.MAX_VALUE, 4))
        for (model in RealtimeModel.entries) {
            val service = MediaService(model)
            for (original in cases) {
                for (size in listOf(original, VideoSize(original.height, original.width))) {
                    val resolved = service.resolveMediaSize(size, RealtimeMediaSource.EXTERNAL)
                    assertEquals(0, resolved.width % 4)
                    assertEquals(0, resolved.height % 4)
                    assertTrue(resolved.width.toLong() * resolved.height in model.minimumInputPixels.toLong()..model.maximumInputPixels.toLong())
                }
            }
        }
    }

    @Test
    fun `upscaled media does not impose the input minimum on returned dimensions`() {
        val service = MediaService()
        val media = service.resolveMediaSize(VideoSize(200, 200), RealtimeMediaSource.VIDEO)
        val target = service.resolveTargetSize(media, VideoSizeBounds(media.width / 2f, media.height / 2f))
        assertEquals(VideoSize(448, 448), media)
        assertEquals(VideoSize(224, 224), target)
        assertTrue(target.width.toLong() * target.height < service.model.minimumInputPixels)
    }

    @Test
    fun `target preserves exact aspect within bounds without upscaling`() {
        val service = MediaService()
        assertEquals(VideoSize(720, 1280), service.resolveTargetSize(VideoSize(720, 1280), VideoSizeBounds(800f, 1600f)))
        assertEquals(VideoSize(432, 768), service.resolveTargetSize(VideoSize(720, 1280), VideoSizeBounds(600f, 800f)))
        assertEquals(VideoSize(800, 1500), service.resolveTargetSize(VideoSize(1024, 1920), VideoSizeBounds(819.2f, 1536f)))
        assertEquals(VideoSize(640, 1200), service.resolveTargetSize(VideoSize(1024, 1920), VideoSizeBounds(665.6f, 1248f)))
        assertEquals(VideoSize(800, 600), service.resolveTargetSize(VideoSize(802, 600), VideoSizeBounds(802f, 600f)))
    }

    @Test
    fun `invalid input and sub alignment target dimensions fail before media allocation`() {
        val service = MediaService()
        for (edge in listOf(-1, 0)) {
            for (size in listOf(VideoSize(edge, 600), VideoSize(600, edge))) {
                for (source in RealtimeMediaSource.entries) {
                    assertThrows(XmaxError::class.java) { service.resolveMediaSize(size, source) }
                }
            }
        }
        for (edge in listOf(-1, 0, 1, 2, 3)) {
            for (size in listOf(VideoSize(edge, 600), VideoSize(600, edge))) {
                assertThrows(XmaxError::class.java) { service.resolveTargetSize(size, VideoSizeBounds(720f, 1280f)) }
            }
        }
        for (edge in listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f, -1f, 3f)) {
            for (bounds in listOf(VideoSizeBounds(edge, 1280f), VideoSizeBounds(720f, edge))) {
                assertThrows(XmaxError::class.java) { service.resolveTargetSize(VideoSize(720, 1280), bounds) }
            }
        }
    }
}
