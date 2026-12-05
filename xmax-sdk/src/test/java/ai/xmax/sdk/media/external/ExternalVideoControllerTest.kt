//
//  ExternalVideoControllerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.media.external

import ai.xmax.sdk.*
import ai.xmax.sdk.VideoSize
import ai.xmax.sdk.render.video.VideoRenderRegistry
import ai.xmax.sdk.service.media.MediaService
import android.widget.FrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExternalVideoControllerTest {
    private val media = object : MediaServicing by MediaService() {
        override val model = RealtimeModel.X2_1
        override fun resolveMediaSize(size: VideoSize, source: RealtimeMediaSource) = size
    }

    @Test
    fun `video only source needs no audio or preview implementation`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val video = mutableListOf<VideoFrame>()
        val audio = mutableListOf<AudioFrame>()
        val errors = mutableListOf<XmaxError>()
        val controller = ExternalVideoController(media, video::add, audio::add, errors::add)
        val source = VideoOnlySource()

        try {
            val stream = controller.create(source)
            val track = checkNotNull(stream.videoTrack)
            val sink = checkNotNull(source.sink)
            assertFalse(source.hasAudio)
            assertFalse(controller.hasAudio)
            assertEquals(track.videoFormat, sink.videoFormat)

            controller.setAudio(volume = 0.2f, muted = true)
            sink.pushVideo(ByteArray(16), 1)
            sink.pushAudio(ByteArray(960), 1)

            assertEquals(1, video.size)
            assertTrue(audio.isEmpty())

            controller.stop()
            controller.stop()
            assertNull(source.sink)
            assertEquals(1, source.stops)
            assertFalse(sink.isRequestingFrames)
            assertNull(VideoRenderRegistry.binding(track))

            sink.pushVideo(ByteArray(16), 2)
            sink.reportError(IllegalStateException("Source already unbound"))
            assertEquals(1, video.size)
            assertTrue(errors.isEmpty())
        } finally {
            controller.stop()
            Dispatchers.resetMain()
        }
    }

    @Test fun `stopping invalidates late frames and errors without owning player`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val video = mutableListOf<VideoFrame>()
            val audio = mutableListOf<AudioFrame>()
            val errors = mutableListOf<XmaxError>()
            val controller = ExternalVideoController(media, video::add, audio::add, errors::add)
            val first = Source()
            val stream = controller.create(first)
            assertNotNull(VideoRenderRegistry.binding(stream.videoTrack!!))
            val oldSink = first.sink!!
            oldSink.pushVideo(ByteArray(16), 1)
            assertEquals(1, video.size)
            assertTrue(oldSink.isRequestingFrames)
            val bytes = ByteArray(16) { 7 }
            oldSink.pushVideo(bytes, 2)
            bytes.fill(9)
            assertEquals(7.toByte(), video.last().planes.single().data.first())
            oldSink.pushVideo(bytes, 2) // duplicate timestamp
            oldSink.pushAudio(ByteArray(960), 3)
            assertEquals(2, video.size)
            assertEquals(1, audio.size)
            controller.stop()
            assertEquals(1, first.stops)
            assertNull(VideoRenderRegistry.binding(stream.videoTrack!!))
            assertFalse(oldSink.isRequestingFrames)
            controller.create(Source())
            oldSink.pushVideo(bytes, 4)
            oldSink.pushAudio(ByteArray(960), 4)
            oldSink.reportError(IllegalStateException("late"))
            assertEquals(2, video.size)
            assertEquals(1, audio.size)
            assertTrue(errors.isEmpty())
            controller.stop()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun `failed binding releases audio and allows retry`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val controller = ExternalVideoController(media, {}, {}, {})
            val broken = Source(fail = true)
            try { controller.create(broken); fail("Expected source failure") } catch (_: XmaxError) { }
            assertNull(controller.currentTrack)
            assertFalse(controller.hasAudio)
            assertEquals(1, broken.stops)
            assertFalse(broken.sink!!.isRequestingFrames)
            controller.create(Source())
            controller.stop()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun `default output preserves source frame rate and non bucket dimensions`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val controller = ExternalVideoController(MediaService(), {}, {}, {})
        try {
            for ((input, expected) in listOf(
                RealtimeVideoFormat(1080, 1920, 24) to RealtimeVideoFormat(1080, 1920, 24),
                RealtimeVideoFormat(1920, 1080, 30) to RealtimeVideoFormat(1920, 1080, 30),
                RealtimeVideoFormat(1280, 720, 24) to RealtimeVideoFormat(1280, 720, 24),
                RealtimeVideoFormat(3840, 2160, 30) to RealtimeVideoFormat(1920, 1080, 30),
            )) {
                val source = Source(videoFormat = input)
                val stream = controller.create(source)
                assertEquals(expected, stream.videoTrack!!.videoFormat)
                assertEquals(expected, source.sink!!.videoFormat)
                controller.stop()
            }
        } finally { controller.stop(); Dispatchers.resetMain() }
    }

    @Test
    fun `external source and requested output reject frame rates above 30 before binding`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val controller = ExternalVideoController(MediaService(), {}, {}, {})
        try {
            val format = RealtimeVideoFormat(1920, 1080, fps = 30)
            val highRate = format.copy(fps = 60)
            val highRateSource = Source(videoFormat = highRate)
            val normalSource = Source(videoFormat = format)

            for ((source, output) in listOf(highRateSource to null, highRateSource to format, normalSource to highRate)) {
                val error = runCatching { controller.create(source, output) }.exceptionOrNull() as XmaxError
                assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, error.code)
                assertNull(source.sink)
                assertNull(controller.currentTrack)
            }
            assertEquals(format, controller.create(normalSource).videoTrack?.videoFormat)
        } finally {
            controller.stop()
            Dispatchers.resetMain()
        }
    }

    @Test fun `explicit output controls dimensions fps and encoding settings`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val controller = ExternalVideoController(MediaService(), {}, {}, {})
        try {
            val source = Source(videoFormat = RealtimeVideoFormat(1080, 1920, 30))
            val requested = RealtimeVideoFormat(1080, 1920, 24, minimumBitrate = 800,
                maximumBitrate = 2000, encoderPreference = RealtimeVideoEncoderPreference.MAINTAIN_QUALITY)
            val stream = controller.create(source, requested)
            assertEquals(requested, stream.videoTrack!!.videoFormat)
            assertEquals(requested, source.sink!!.videoFormat)
        } finally { controller.stop(); Dispatchers.resetMain() }
    }

    @Test
    fun `external frame delivery uses the resolved media format instead of the model canvas`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val frames = mutableListOf<VideoFrame>()
        val errors = mutableListOf<XmaxError>()
        val controller = ExternalVideoController(MediaService(), frames::add, {}, errors::add)
        try {
            for ((input, expected) in listOf(
                RealtimeVideoFormat(1280, 720, 24) to RealtimeVideoFormat(1280, 720, 24),
                RealtimeVideoFormat(3840, 2160, 24) to RealtimeVideoFormat(1920, 1080, 24),
            )) {
                val source = Source(videoFormat = input)
                val local = controller.create(source)
                val sink = checkNotNull(source.sink)
                sink.pushVideo(ByteArray(input.width * input.height * 4), 1)
                val frame = frames.last()
                assertEquals(expected, local.videoTrack!!.videoFormat)
                assertEquals(expected, sink.videoFormat)
                assertEquals(expected.width, frame.format.width)
                assertEquals(expected.height, frame.format.height)
                assertEquals(1L, frame.timestampUs)
                assertTrue(errors.isEmpty())
                controller.stop()
            }
            assertEquals(2, frames.size)
        } finally { controller.stop(); Dispatchers.resetMain() }
    }

    @Test fun `external media upscales small original frames and does not require a camera bucket`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val frames = mutableListOf<VideoFrame>()
        val controller = ExternalVideoController(MediaService(RealtimeModel.X2_1), frames::add, {}, { throw it })
        try {
            val small = Source(videoFormat = RealtimeVideoFormat(200, 200, 30))
            val resolved = RealtimeVideoFormat(448, 448, 30)
            val local = controller.create(small)
            assertEquals(resolved, local.videoTrack!!.videoFormat)
            assertEquals(resolved, small.sink!!.videoFormat)
            small.sink!!.pushVideo(ByteArray(200 * 200 * 4), 1)
            assertEquals(448, frames.single().format.width)
            assertEquals(448, frames.single().format.height)
            assertEquals(1L, frames.single().timestampUs)
            assertEquals(RealtimeVideoFormat(200, 200, 30), small.videoFormat)
            controller.stop()
            val source = Source(videoFormat = RealtimeVideoFormat(1024, 1920, 30))
            assertEquals(source.videoFormat, controller.create(source).videoTrack!!.videoFormat)
            controller.stop()
            val requested = RealtimeVideoFormat(1080, 1920, 30)
            assertEquals(requested, controller.create(source, requested).videoTrack!!.videoFormat)
            assertEquals(requested, source.sink!!.videoFormat)
        } finally { controller.stop(); Dispatchers.resetMain() }
    }

    @Test fun `invalid explicit format is rejected before starting source`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val controller = ExternalVideoController(MediaService(), {}, {}, {})
        try {
            for (format in listOf(RealtimeVideoFormat(832, 1472, 0),
                RealtimeVideoFormat(0, 1472, 30), RealtimeVideoFormat(832, 1472, 30, maximumBitrate = -1))) {
                val source = Source()
                try { controller.create(source, format); fail("Expected invalid format") } catch (_: XmaxError) { }
                assertNull(source.sink)
                assertNull(controller.currentTrack)
            }
        } finally { controller.stop(); Dispatchers.resetMain() }
    }

    @Test
    fun `source failure reported during startup rejects binding and invalidates its sink`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val errors = mutableListOf<XmaxError>()
        val controller = ExternalVideoController(media, {}, {}, errors::add)
        var stopped = false
        var input: RealtimeExternalFrameSink? = null
        val source = object : RealtimeExternalVideoSource {
            override val videoFormat = RealtimeVideoFormat(2, 2, 30)
            override suspend fun start(sink: RealtimeExternalFrameSink) {
                input = sink
                sink.reportError(IllegalStateException("Capture unavailable"))
            }
            override suspend fun stop() { stopped = true }
        }
        try {
            assertTrue(runCatching { controller.create(source) }.exceptionOrNull() is XmaxError)
            assertTrue(stopped)
            assertFalse(checkNotNull(input).isRequestingFrames)
            assertEquals(1, errors.size)
            assertNull(controller.currentTrack)
        } finally {
            controller.stop()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `explicit processed format does not bypass validation of original source pixels`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val controller = ExternalVideoController(media, {}, {}, {})
        try {
            val source = Source(videoFormat = RealtimeVideoFormat(3, 2, 30))
            assertTrue(runCatching { controller.create(source, RealtimeVideoFormat(2, 2, 30)) }.isFailure)
            assertNull(source.sink)
        } finally {
            controller.stop()
            Dispatchers.resetMain()
        }
    }

    private class VideoOnlySource : RealtimeExternalVideoSource {
        override val videoFormat = RealtimeVideoFormat(2, 2, 30)
        var sink: RealtimeExternalFrameSink? = null
        var stops = 0

        override suspend fun start(sink: RealtimeExternalFrameSink) {
            this.sink = sink
        }

        override suspend fun stop() {
            sink = null
            stops++
        }
    }

    private class Source(
        private val fail: Boolean = false,
        override val videoFormat: RealtimeVideoFormat = RealtimeVideoFormat(2, 2, 30),
    ) : RealtimeExternalVideoSource {
        override val hasAudio = true
        var sink: RealtimeExternalFrameSink? = null
        var stops = 0
        override suspend fun start(sink: RealtimeExternalFrameSink) {
            this.sink = sink
            if (fail) error("prepare failed")
        }
        override suspend fun stop() { stops++ }
        override fun attachPreview(container: FrameLayout, contentMode: VideoContentMode) = Unit
        override fun detachPreview(container: FrameLayout) = Unit
        override fun setPreviewAudio(volume: Float, muted: Boolean) = Unit
    }
}
