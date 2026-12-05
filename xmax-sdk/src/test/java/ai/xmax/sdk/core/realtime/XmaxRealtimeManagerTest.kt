//
//  XmaxRealtimeManagerTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.support.agoraRoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.media.MediaControlling
import ai.xmax.sdk.media.interaction.InteractionFrame
import ai.xmax.sdk.render.RenderControlling
import ai.xmax.sdk.render.RenderController
import ai.xmax.sdk.stream.StreamController
import ai.xmax.sdk.stream.room.RoomController
import ai.xmax.sdk.stream.room.RoomHeartbeat
import ai.xmax.sdk.stream.room.RtcManagingCall
import ai.xmax.sdk.stream.room.RtcManagingStub
import ai.xmax.sdk.service.realtime.*
import ai.xmax.sdk.service.media.MediaService
import ai.xmax.sdk.stream.StreamControlling
import ai.xmax.sdk.stream.encoding.EncodingBitratePolicy
import ai.xmax.sdk.stream.quality.QualityController
import ai.xmax.sdk.stream.quality.QualityHistory
import ai.xmax.sdk.stream.quality.QualityVideoFormat
import ai.xmax.sdk.foundation.rtc.RtcQualityLevel
import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class XmaxRealtimeManagerTest {
    private val frontCamera = RealtimeCamera.Position(CameraPosition.FRONT)

    @Test
    fun `generation resolves canvas through the shared injected media service`() = runTest {
        val requestedSizes = mutableListOf<VideoSize>()
        val service = object : MediaServicing by MediaService() {
            override fun resolveGenerationSize(size: VideoSize): VideoSize {
                requestedSizes += size
                return VideoSize(1408, 1408)
            }
        }
        val f = Fixture(StandardTestDispatcher(testScheduler), mediaService = service)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("shared service"))

        assertSame(service, f.components.mediaService)
        assertEquals(listOf(VideoSize(format.width, format.height)), requestedSizes)
        assertEquals(VideoSize(1408, 1408), f.stream.startedFormats.single().let { VideoSize(it.width, it.height) })
        f.manager.close()
    }

    @Test
    fun `errors emitted by released media during close do not affect the next stream`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.listen()
        f.manager.createLocalCameraStream(format, frontCamera)
        f.media.onStop = {
            f.components.errorManager.forward(
                XmaxError(XmaxErrorCode.MEDIA_ERROR, "Released capture failed"),
                XmaxRealtimeLifecycleManager.TerminationScope.ALL,
            )
        }
        f.manager.close()
        runCurrent()
        assertTrue(f.errors.isEmpty())
        f.media.onStop = {}
        f.manager.createLocalCameraStream(format, frontCamera)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertNotNull(f.media.currentTrack)
        f.manager.close()
    }

    @Test
    fun `camera ratio updates use the selected model and preserve track and encoding settings`() = runTest {
        val model = RealtimeModel.X2_1_FLASH
        val f = Fixture(
            StandardTestDispatcher(testScheduler),
            mediaService = MediaService(model),
            configuration = RealtimeConfiguration(model = model),
        )
        assertNull(f.manager.currentCameraFormat)
        val initial = RealtimeVideoFormat(
            width = 704,
            height = 1_280,
            fps = 24,
            minimumBitrate = 1_500,
            maximumBitrate = 3_000,
            encoderPreference = RealtimeVideoEncoderPreference.MAINTAIN_QUALITY,
        )
        f.media.reportPreviewReadyOnCreate = false
        val local = f.manager.createLocalCameraStream(initial, RealtimeCamera.Position(CameraPosition.BACK))
        val ratio = RealtimeCameraRatio.RATIO_16_9
        val updated = initial.copy(width = 1_280, height = 704)
        val preparingError = runCatching { f.manager.updateCameraFormat(videoFormat = ratio) }.exceptionOrNull()
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, (preparingError as XmaxError).code)
        f.media.registeredCameraPreviewReadyListener!!.onCameraPreviewReady()

        f.manager.updateCameraFormat(videoFormat = ratio)
        assertEquals(updated, f.manager.currentCameraFormat)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertEquals(CameraPosition.BACK, local.videoTrack!!.position)

        val unsupported = runCatching { f.manager.updateCameraFormat(initial.copy(width = 720, height = 1280)) }.exceptionOrNull()
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, (unsupported as XmaxError).code)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(updated, f.manager.currentCameraFormat)

        f.manager.connect(local)
        val connected = runCatching { f.manager.updateCameraFormat(initial) }.exceptionOrNull()
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, (connected as XmaxError).code)
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertEquals(updated, f.manager.currentCameraFormat)
        f.manager.close()
        assertNull(f.manager.currentCameraFormat)
    }

    @Test
    fun `unknown model uses the X21 camera defaults and keeps the requested model ID`() = runTest {
        val configuration = RealtimeConfiguration(model = "future-model")
        val f = Fixture(StandardTestDispatcher(testScheduler), configuration = configuration)
        val local = f.manager.createLocalCameraStream()

        assertEquals(RealtimeModel.X2_1.defaultCameraVideoFormat, local.videoTrack?.videoFormat)
        f.manager.connect(local)
        assertEquals("future-model", f.session.requestedModelId)
        f.manager.close()
    }

    @Test
    fun `default camera uses x21 format and ratio updates preserve preview`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream()
        val expected = RealtimeVideoFormat(1080, 1920, 30)
        assertEquals(expected, f.manager.currentCameraFormat)
        assertEquals(CameraPosition.FRONT, local.videoTrack?.cameraDevice?.position)
        f.manager.updateCameraFormat(videoFormat = RealtimeCameraRatio.RATIO_1_1)
        assertEquals(expected.copy(width = 1_408, height = 1_408), f.manager.currentCameraFormat)
        assertSame(local.videoTrack, f.media.currentTrack)
        val previous = local.videoTrack!!.videoFormat
        f.media.createError = XmaxError(XmaxErrorCode.RTC_ERROR, "configuration failed")
        assertTrue(runCatching { f.manager.updateCameraFormat(expected.copy(width = 1920, height = 1080)) }.isFailure)
        assertEquals(previous, local.videoTrack.videoFormat)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        f.manager.close()

        f.media.createError = null
        f.manager.createLocalImageStream(byteArrayOf(1))
        assertNull(f.manager.currentCameraFormat)
        val image = runCatching { f.manager.updateCameraFormat(expected) }.exceptionOrNull()
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, (image as XmaxError).code)
        f.manager.close()
    }

    @Test
    fun `camera ratios resolve to each model's dimensions and default frame rate`() = runTest {
        val expectedSizes = mapOf(
            RealtimeModel.X2_1 to mapOf(
                RealtimeCameraRatio.RATIO_16_9 to VideoSize(1_920, 1_080),
                RealtimeCameraRatio.RATIO_9_16 to VideoSize(1_080, 1_920),
                RealtimeCameraRatio.RATIO_1_1 to VideoSize(1_408, 1_408),
                RealtimeCameraRatio.RATIO_3_4 to VideoSize(1_152, 1_536),
                RealtimeCameraRatio.RATIO_4_3 to VideoSize(1_536, 1_152),
            ),
            RealtimeModel.X2_1_FLASH to mapOf(
                RealtimeCameraRatio.RATIO_16_9 to VideoSize(1_280, 704),
                RealtimeCameraRatio.RATIO_9_16 to VideoSize(704, 1_280),
                RealtimeCameraRatio.RATIO_1_1 to VideoSize(960, 960),
                RealtimeCameraRatio.RATIO_3_4 to VideoSize(768, 1_024),
                RealtimeCameraRatio.RATIO_4_3 to VideoSize(1_024, 768),
            ),
        )
        for (model in RealtimeModel.entries) {
            for (ratio in RealtimeCameraRatio.entries) {
                val size = expectedSizes.getValue(model).getValue(ratio)
                val format = RealtimeVideoFormat(size.width, size.height, model.defaultFrameRate)
                val f = Fixture(
                    StandardTestDispatcher(testScheduler),
                    mediaService = MediaService(model),
                    configuration = RealtimeConfiguration(model = model),
                )
                val stream = f.manager.createLocalCameraStream(
                    videoFormat = ratio,
                    camera = RealtimeCamera.Device("back"),
                )

                assertEquals(format, stream.videoTrack?.videoFormat)
                assertEquals("back", stream.videoTrack?.cameraDevice?.id)
                assertEquals(format, f.manager.currentCameraFormat)
                assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
                f.manager.close()
            }
        }
    }

    @Test
    fun `quality controls reject idle and connected states without terminating media`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        assertNull(f.manager.uplinkQualityLevel)
        assertNull(f.manager.downlinkQualityLevel)
        val idleError = runCatching { f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L1) }.exceptionOrNull()
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, (idleError as XmaxError).code)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val connectedError = runCatching { f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L1) }.exceptionOrNull()
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, (connectedError as XmaxError).code)
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
        assertNull(f.manager.uplinkQualityLevel)
        assertNull(f.manager.downlinkQualityLevel)
    }

    @Test
    fun `manual quality changes preserve media task and independent direction history`() = runTest {
        val history = QualityHistory(now = { 1000L })
        history.write(false, 2)
        history.write(true, 2)
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityHistory = history)
        val input = RealtimeVideoFormat(1080, 1920, 30)
        val local = f.manager.createLocalCameraStream(input, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        val taskId = f.manager.currentState.taskId
        assertEquals(RealtimeQualityLevel.L2, f.manager.uplinkQualityLevel)
        assertEquals(RealtimeQualityLevel.L2, f.manager.downlinkQualityLevel)
        f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L5)
        assertEquals(RealtimeVideoFormat(540, 960, 16), f.stream.encoderFormats.last())
        assertEquals(RealtimeQualityLevel.L5, f.manager.uplinkQualityLevel)
        assertEquals(RealtimeQualityLevel.L2, f.manager.downlinkQualityLevel)
        f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L1)
        assertEquals(RealtimeVideoFormat(1080, 1920, 24), f.stream.downlinkUpdates.single())
        assertEquals(RealtimeQualityLevel.L1, f.manager.downlinkQualityLevel)
        assertEquals(input, local.videoTrack?.videoFormat)
        assertEquals(taskId, f.manager.currentState.taskId)
        assertEquals(1, f.stream.startedFormats.size)
        assertEquals(5, history.read(false))
        assertEquals(1, history.read(true))
        assertTrue(f.session.closed.isEmpty())
        f.manager.disconnect()
        assertNull(f.manager.uplinkQualityLevel)
        assertNull(f.manager.downlinkQualityLevel)
        f.manager.startGeneration(local, RealtimeContext("again"))
        assertEquals(RealtimeQualityLevel.L5, f.manager.uplinkQualityLevel)
        assertEquals(RealtimeQualityLevel.L1, f.manager.downlinkQualityLevel)
        f.manager.close()
    }

    @Test
    fun `failed manual adjustments do not publish new levels or history`() = runTest {
        val history = QualityHistory(now = { 1000L })
        history.write(false, 2)
        history.write(true, 2)
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityHistory = history)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        f.stream.encoderError = IllegalStateException("encoder failed")
        assertTrue(runCatching { f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L3) }.isFailure)
        f.stream.downlinkError = IllegalStateException("signal failed")
        assertTrue(runCatching { f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L3) }.isFailure)
        assertEquals(RealtimeQualityLevel.L2, f.manager.uplinkQualityLevel)
        assertEquals(RealtimeQualityLevel.L2, f.manager.downlinkQualityLevel)
        assertEquals(2, history.read(false))
        assertEquals(2, history.read(true))
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    @Test
    fun `disconnect cancels manual signal before committing tier and rejects overlapping adjustment`() = runTest {
        val history = QualityHistory(now = { 1000L })
        history.write(false, 2)
        history.write(true, 2)
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityHistory = history)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        f.stream.downlinkBarrier = CompletableDeferred()
        val adjustment = async { runCatching { f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L3) } }
        runCurrent()
        assertEquals(RealtimeQualityLevel.L2, f.manager.downlinkQualityLevel)
        assertTrue(runCatching { f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L3) }.isFailure)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        f.manager.disconnect()
        assertTrue(adjustment.await().exceptionOrNull() is CancellationException)
        f.stream.downlinkBarrier?.complete(Unit)
        runCurrent()
        assertTrue(f.stream.downlinkUpdates.isEmpty())
        assertEquals(2, history.read(true))
        assertNull(f.manager.downlinkQualityLevel)
        assertNull(f.manager.uplinkQualityLevel)
        f.manager.close()
    }

    @Test
    fun `manual quality choice does not disable later automatic changes`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L1)
        f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L1)
        advanceTimeBy(4000)
        repeat(3) {
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
            advanceTimeBy(1000)
        }
        assertEquals(RealtimeQualityLevel.L2, f.manager.uplinkQualityLevel)
        assertEquals(RealtimeQualityLevel.L2, f.manager.downlinkQualityLevel)
        f.manager.close()
    }

    @Test
    fun `network video supports manual downlink but has no local uplink quality`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.media.networkVideoReference = RealtimeReferenceVideo("https://example.test/video.mp4")
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        assertNull(f.manager.uplinkQualityLevel)
        assertTrue(runCatching { f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L1) }.isFailure)
        f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L5)
        assertEquals(RealtimeQualityLevel.L5, f.manager.downlinkQualityLevel)
        assertTrue(f.stream.encoderFormats.isEmpty())
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        f.manager.close()
    }

    @Test
    fun `local image and video keep input baseline while generation uses a separate model canvas`() = runTest {
        val cases = listOf(RealtimeVideoFormat(1280, 720, 24), RealtimeVideoFormat(720, 1280, 30))
            .flatMap { input -> listOf(input to true, input to false) }
        for ((input, isVideo) in cases) {
            val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
            f.media.imageFormat = input
            val local = f.manager.createLocalImageStream(byteArrayOf(1))
            f.media.isLocalVideo = isVideo
            f.media.isLocalImage = !isVideo
            f.stream.confirmation.complete(Unit)
            f.manager.startGeneration(local, RealtimeContext("first"))
            val taskId = f.manager.currentState.taskId
            val canvas = if (input.width > input.height) input.copy(width = 1920, height = 1080) else input.copy(width = 1080, height = 1920)
            val initialTarget = if (input.width > input.height) RealtimeVideoFormat(1152, 648, 24) else RealtimeVideoFormat(648, 1152, 24)
            assertEquals(input, local.videoTrack?.videoFormat)
            assertEquals(canvas, f.stream.startedFormats.single())
            assertEquals(listOf(false), f.stream.startedPadding)
            assertEquals(initialTarget, f.stream.encoderFormats.last())
            assertEquals(initialTarget, f.stream.startedTargets.single())
            assertEquals(input, f.media.interactionFormat)
            repeat(3) {
                advanceTimeBy(1000)
                f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.BAD))
                runCurrent()
            }
            val l3 = if (input.width > input.height) RealtimeVideoFormat(960, 540, 24) else RealtimeVideoFormat(540, 960, 24)
            assertEquals(l3, f.stream.encoderFormats.last())
            assertEquals(l3, f.stream.downlinkUpdates.single())
            f.manager.startGeneration(RealtimeContext("second"))
            assertEquals(taskId, f.manager.currentState.taskId)
            assertEquals(listOf(canvas), f.stream.updatedFormats)
            assertEquals(listOf(false), f.stream.updatedPadding)
            assertEquals(input, local.videoTrack?.videoFormat)
            assertEquals(l3, f.stream.downlinkUpdates.last())
            assertEquals(canvas, f.stream.startedFormats.single())
            f.manager.close()
        }
    }

    @Test
    fun `live and server video inputs use the same aspect based padding`() = runTest {
        for (network in listOf(false, true)) {
            val f = Fixture(StandardTestDispatcher(testScheduler))
            val local = f.manager.createLocalCameraStream(format, frontCamera)
            if (network) f.media.networkVideoReference = RealtimeReferenceVideo("https://example.test/video.mp4")
            f.stream.confirmation.complete(Unit)
            f.manager.startGeneration(local, RealtimeContext("first"))
            f.manager.startGeneration(RealtimeContext("second"))
            assertEquals(listOf(true), f.stream.startedPadding)
            assertEquals(listOf(true), f.stream.updatedPadding)
            val canvas = format.copy(width = 1080, height = 1920)
            assertEquals(listOf(canvas), f.stream.startedFormats)
            assertEquals(listOf(canvas), f.stream.updatedFormats)
            f.manager.close()
        }
    }

    /** Legacy gameplay dimensions use video sizing without coupling output dimensions to model buckets. */
    @Test
    fun `server video maps arbitrary input ratios with and without adaptive quality`() = runTest {
        val cases = listOf(
            Triple(RealtimeVideoFormat(704, 1280, 30), 1080 to 1920, true),
            Triple(RealtimeVideoFormat(1280, 720, 30), 1920 to 1080, false),
            Triple(RealtimeVideoFormat(1200, 1500, 30), 1152 to 1536, true),
            Triple(RealtimeVideoFormat(1408, 1408, 30), 1408 to 1408, false),
        )
        for (adaptive in listOf(false, true)) {
            for ((input, dimensions, contain) in cases) {
                val f = Fixture(
                    StandardTestDispatcher(testScheduler),
                    configuration = RealtimeConfiguration(isAdaptiveQualityEnabled = adaptive),
                )
                f.media.imageFormat = input
                val local = f.manager.createLocalImageStream(byteArrayOf(1))
                f.media.networkVideoReference = RealtimeReferenceVideo("https://example.test/driver.mp4")
                f.stream.confirmation.complete(Unit)
                f.manager.startGeneration(local, RealtimeContext("first"))
                val target = f.stream.startedTargets.single()!!
                val taskId = f.manager.currentState.taskId
                val canvas = input.copy(width = dimensions.first, height = dimensions.second)

                assertEquals(input, local.videoTrack?.videoFormat)
                assertEquals(listOf(canvas), f.stream.startedFormats)
                assertEquals(listOf(contain), f.stream.startedPadding)
                assertEquals(input.width.toLong() * target.height, input.height.toLong() * target.width)
                if (!adaptive) assertEquals(input.copy(fps = 24), target)

                f.manager.startGeneration(RealtimeContext("second"))
                assertEquals(taskId, f.manager.currentState.taskId)
                assertEquals(listOf(canvas), f.stream.updatedFormats)
                assertEquals(listOf(contain), f.stream.updatedPadding)
                f.manager.close()
            }
        }
    }

    @Test
    fun `image video and external input share canvas selection and aspect based padding`() = runTest {
        val cases = listOf(
            Triple(RealtimeVideoFormat(1200, 1600, 30), 1152 to 1536, false),
            Triple(RealtimeVideoFormat(1280, 720, 24), 1920 to 1080, false),
            Triple(RealtimeVideoFormat(1080, 1920, 30), 1080 to 1920, false),
            Triple(RealtimeVideoFormat(1920, 1080, 30), 1920 to 1080, false),
            Triple(RealtimeVideoFormat(1408, 1408, 30), 1408 to 1408, false),
            Triple(RealtimeVideoFormat(1152, 1536, 30), 1152 to 1536, false),
            Triple(RealtimeVideoFormat(1536, 1152, 30), 1536 to 1152, false),
            Triple(RealtimeVideoFormat(1200, 1500, 30), 1152 to 1536, true),
            Triple(RealtimeVideoFormat(1156, 1536, 30), 1152 to 1536, true),
            Triple(RealtimeVideoFormat(1024, 1920, 30), 1080 to 1920, true),
            Triple(RealtimeVideoFormat(1920, 1024, 30), 1920 to 1080, true),
        )
        for (source in listOf(RealtimeMediaSource.IMAGE, RealtimeMediaSource.VIDEO, RealtimeMediaSource.EXTERNAL)) {
            for ((input, dimensions, contain) in cases) {
                val f = Fixture(StandardTestDispatcher(testScheduler))
                f.media.imageFormat = input
                val local = if (source == RealtimeMediaSource.EXTERNAL) {
                    f.manager.createExternalVideoStream(ExternalSource(input))
                } else {
                    f.media.isLocalImage = source == RealtimeMediaSource.IMAGE
                    f.media.isLocalVideo = source == RealtimeMediaSource.VIDEO
                    f.manager.createLocalImageStream(byteArrayOf(1))
                }
                f.stream.confirmation.complete(Unit)
                f.manager.startGeneration(local, RealtimeContext("first"))
                val taskId = f.manager.currentState.taskId
                val canvas = input.copy(width = dimensions.first, height = dimensions.second)

                val initialUplink = QualityVideoFormat.resolve(input, 2, false)
                assertEquals(RealtimeQualityLevel.L2, f.manager.uplinkQualityLevel)
                assertEquals(RealtimeQualityLevel.L2, f.manager.downlinkQualityLevel)
                assertEquals(initialUplink, f.stream.encoderFormats.last())
                assertEquals(initialUplink.copy(fps = 24), f.stream.startedTargets.single())
                assertEquals(listOf(canvas), f.stream.startedFormats)
                assertEquals(listOf(contain), f.stream.startedPadding)

                f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L5)
                val uplink = f.stream.encoderFormats.last()
                assertTrue(uplink.width.toLong() * uplink.height >= RealtimeModel.X2_1.minimumInputPixels)
                f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L5)
                val downlink = f.stream.downlinkUpdates.single()
                assertTrue(downlink.width <= input.width / 2 && downlink.height <= input.height / 2)
                f.manager.startGeneration(RealtimeContext("second"))

                assertEquals(taskId, f.manager.currentState.taskId)
                assertEquals(input, local.videoTrack?.videoFormat)
                assertEquals(input, f.media.interactionFormat)
                assertEquals(listOf(canvas), f.stream.updatedFormats)
                assertEquals(listOf(contain), f.stream.updatedPadding)
                assertEquals(listOf(canvas), f.stream.startedFormats)
                assertEquals(listOf(downlink), f.stream.downlinkUpdates)
                f.manager.close()
            }
        }
    }

    @Test
    fun `camera buckets retain capture and generation sizes while quality changes transport only`() = runTest {
        for (input in RealtimeModel.X2_1.supportedVideoFormats) {
            val f = Fixture(StandardTestDispatcher(testScheduler))
            val local = f.manager.createLocalCameraStream(input, frontCamera)
            f.stream.confirmation.complete(Unit)
            f.manager.startGeneration(local, RealtimeContext("first"))
            f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L5)
            f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L5)
            f.manager.startGeneration(RealtimeContext("second"))

            assertEquals(input, local.videoTrack?.videoFormat)
            assertEquals(input, f.media.interactionFormat)
            assertEquals(listOf(input), f.stream.startedFormats)
            assertEquals(listOf(input), f.stream.updatedFormats)
            assertEquals(listOf(false), f.stream.startedPadding)
            assertEquals(listOf(false), f.stream.updatedPadding)
            assertTrue(f.stream.encoderFormats.last().width.toLong() * f.stream.encoderFormats.last().height >= RealtimeModel.X2_1.minimumInputPixels)
            f.manager.close()
        }
    }

    @Test
    fun `automatic tiers are restored after disconnect`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        repeat(3) {
            advanceTimeBy(1000)
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
        }
        assertEquals(RealtimeVideoFormat(528, 960, 24), f.stream.downlinkUpdates.last())
        f.manager.startGeneration(RealtimeContext("second"))
        f.manager.disconnect()
        f.manager.startGeneration(local, RealtimeContext("again"))
        assertEquals(RealtimeVideoFormat(528, 960, 24), f.stream.encoderFormats.last())
        assertEquals(RealtimeVideoFormat(528, 960, 24), f.stream.startedTargets.last())
        f.manager.close()
    }

    @Test
    fun `automatic tiers survive manager recreation and expire after one hour`() = runTest {
        var now = 1_000L
        val entries = mutableMapOf<String, QualityHistory.Entry>()
        fun history() = QualityHistory(readValue = { entries[it] }, writeValue = { key, entry -> entries[key] = entry }, now = { now })
        val first = Fixture(StandardTestDispatcher(testScheduler), qualityHistory = history(), qualityNow = { testScheduler.currentTime })
        val firstLocal = first.manager.createLocalCameraStream(format, frontCamera)
        first.stream.confirmation.complete(Unit)
        first.manager.startGeneration(firstLocal, RealtimeContext("first"))
        repeat(3) {
            advanceTimeBy(1000)
            first.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
        }
        assertEquals(RealtimeVideoFormat(528, 960, 24), first.stream.encoderFormats.last())
        assertEquals(RealtimeVideoFormat(528, 960, 24), first.stream.downlinkUpdates.single())
        first.manager.close()

        val second = Fixture(StandardTestDispatcher(testScheduler), qualityHistory = history())
        val local = second.manager.createLocalCameraStream(format, frontCamera)
        second.stream.confirmation.complete(Unit)
        second.manager.startGeneration(local, RealtimeContext("restored"))
        assertEquals(RealtimeVideoFormat(528, 960, 24), second.stream.encoderFormats.last())
        assertEquals(RealtimeVideoFormat(528, 960, 24), second.stream.startedTargets.last())
        second.manager.disconnect()
        now += 60 * 60 * 1000L
        second.manager.startGeneration(local, RealtimeContext("expired"))
        assertEquals(RealtimeVideoFormat(616, 1120, 24), second.stream.encoderFormats.last())
        assertEquals(RealtimeVideoFormat(616, 1120, 24), second.stream.startedTargets.last())
        assertEquals(RealtimeQualityLevel.L2, second.manager.uplinkQualityLevel)
        assertEquals(RealtimeQualityLevel.L2, second.manager.downlinkQualityLevel)
        second.manager.close()
    }

    @Test
    fun `disabled adaptation keeps manual control but restarts each connection at L1`() = runTest {
        for (network in listOf(false, true)) {
            val history = QualityHistory(now = { 1_000L })
            history.write(downlink = false, level = 2)
            history.write(downlink = true, level = 4)
            val f = Fixture(
                StandardTestDispatcher(testScheduler),
                qualityHistory = history,
                qualityNow = { testScheduler.currentTime },
                configuration = RealtimeConfiguration(isAdaptiveQualityEnabled = false),
            )
            val input = f.manager.configuration.model.defaultCameraVideoFormat
            val local = f.manager.createLocalCameraStream(input, frontCamera)
            if (network) f.media.networkVideoReference = RealtimeReferenceVideo("https://example.test/video.mp4")
            f.manager.setNetworkQualityListener { }
            f.stream.confirmation.complete(Unit)
            f.manager.startGeneration(local, RealtimeContext("first"))

            assertEquals(if (network) null else RealtimeQualityLevel.L1, f.manager.uplinkQualityLevel)
            assertEquals(RealtimeQualityLevel.L1, f.manager.downlinkQualityLevel)
            assertEquals(input.copy(fps = 24), f.stream.startedTargets.last())
            assertNull(f.stream.adaptiveListener)
            assertNotNull(f.stream.registeredNetworkQualityListener)

            if (!network) f.manager.setUplinkQualityLevel(RealtimeQualityLevel.L3)
            f.manager.setDownlinkQualityLevel(RealtimeQualityLevel.L5)
            f.manager.startGeneration(RealtimeContext("updated"))
            assertEquals(if (network) null else RealtimeQualityLevel.L3, f.manager.uplinkQualityLevel)
            assertEquals(RealtimeQualityLevel.L5, f.manager.downlinkQualityLevel)
            assertNull(f.stream.adaptiveListener)
            assertEquals(2, history.read(downlink = false))
            assertEquals(4, history.read(downlink = true))

            f.manager.disconnect()
            f.manager.startGeneration(local, RealtimeContext("reconnected"))
            assertEquals(if (network) null else RealtimeQualityLevel.L1, f.manager.uplinkQualityLevel)
            assertEquals(RealtimeQualityLevel.L1, f.manager.downlinkQualityLevel)
            assertEquals(input.copy(fps = 24), f.stream.startedTargets.last())
            assertNull(f.stream.adaptiveListener)
            assertNotNull(f.stream.registeredNetworkQualityListener)
            f.manager.close()
        }
    }

    @Test
    fun `adaptive uplink and downlink use original baselines without public listeners`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val input = RealtimeVideoFormat(1080, 1920, 30)
        val local = f.manager.createLocalCameraStream(input, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        val taskId = f.manager.currentState.taskId
        assertEquals(input, local.videoTrack?.videoFormat)
        assertEquals(input, f.stream.startedFormats.single())
        assertEquals(RealtimeVideoFormat(972, 1728, 24), f.stream.encoderFormats.last())
        assertEquals(RealtimeVideoFormat(972, 1728, 24), f.stream.startedTargets.single())
        assertNull(f.stream.registeredNetworkQualityListener)

        repeat(3) {
            advanceTimeBy(1000)
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.POOR))
            runCurrent()
        }
        assertEquals(RealtimeVideoFormat(792, 1408, 24), f.stream.encoderFormats.last())
        assertTrue(f.stream.downlinkUpdates.isEmpty())
        repeat(3) {
            advanceTimeBy(1000)
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.POOR, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
        }
        assertEquals(listOf(RealtimeVideoFormat(792, 1408, 24)), f.stream.downlinkUpdates)
        assertEquals(input, local.videoTrack?.videoFormat)
        assertEquals(taskId, f.manager.currentState.taskId)
        f.manager.startGeneration(RealtimeContext("second"))
        assertEquals(listOf("second"), f.stream.updatedPrompts)
        assertEquals(1, f.stream.startedFormats.size)
        assertEquals(taskId, f.manager.currentState.taskId)
        f.manager.close()
        assertNull(f.stream.adaptiveListener)
    }

    @Test
    fun `queued samples are invalidated by foreground actions and disconnect`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        val listener = checkNotNull(f.stream.adaptiveListener)
        val poor = RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.BAD)
        repeat(2) {
            advanceTimeBy(1000)
            listener(poor)
            runCurrent()
        }
        val configurations = f.stream.encoderFormats.size
        advanceTimeBy(1000)
        listener(poor)
        val update = async(start = CoroutineStart.UNDISPATCHED) { f.manager.startGeneration(RealtimeContext("second")) }
        update.await()
        runCurrent()
        assertEquals(configurations, f.stream.encoderFormats.size)
        assertTrue(f.stream.downlinkUpdates.isEmpty())
        advanceTimeBy(1000)
        listener(poor)
        val stop = async(start = CoroutineStart.UNDISPATCHED) { f.manager.disconnect() }
        stop.await()
        runCurrent()
        repeat(3) {
            advanceTimeBy(1000)
            listener(poor)
            runCurrent()
        }
        assertTrue(f.stream.downlinkUpdates.isEmpty())
        assertEquals(configurations, f.stream.encoderFormats.size)
    }

    @Test
    fun `reference update preempts suspended adaptive signal without disconnect`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        val taskId = f.manager.currentState.taskId
        f.stream.downlinkBarrier = CompletableDeferred()
        repeat(3) {
            advanceTimeBy(1000)
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.POOR, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
        }
        f.manager.startGeneration(RealtimeContext("second"))
        f.stream.downlinkBarrier?.complete(Unit)
        runCurrent()
        assertTrue(f.stream.downlinkUpdates.isEmpty())
        assertEquals(listOf("second"), f.stream.updatedPrompts)
        assertEquals(taskId, f.manager.currentState.taskId)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    @Test
    fun `failed downlink adjustment preserves generation and stored tier`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        f.stream.downlinkError = IllegalStateException("signal failed")
        repeat(3) {
            advanceTimeBy(1000)
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.POOR, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
        }
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertTrue(f.session.closed.isEmpty())
        f.manager.disconnect()
        f.manager.startGeneration(local, RealtimeContext("retry"))
        assertEquals(f.stream.startedTargets.first(), f.stream.startedTargets.last())
        f.manager.close()
    }

    @Test
    fun `network video adapts downlink only and reuses successful history`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler), qualityNow = { testScheduler.currentTime })
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.media.networkVideoReference = RealtimeReferenceVideo("https://example.test/video.mp4")
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        repeat(3) {
            advanceTimeBy(1000)
            f.stream.adaptiveListener?.invoke(RealtimeNetworkQuality(RealtimeNetworkQualityLevel.BAD, RealtimeNetworkQualityLevel.BAD))
            runCurrent()
        }
        assertTrue(f.stream.encoderFormats.isEmpty())
        assertEquals(listOf(RealtimeVideoFormat(528, 960, 24)), f.stream.downlinkUpdates)
        f.manager.disconnect()
        f.manager.startGeneration(local, RealtimeContext("again"))
        assertEquals(f.stream.downlinkUpdates.single(), f.stream.startedTargets.last())
        assertEquals(format.copy(width = 1080, height = 1920), f.stream.startedFormats.last())
        f.manager.close()
    }

    @Test fun `listener updates do not wait for camera creation`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        f.media.cameraStartBarrier = gate
        val camera = async { f.manager.createLocalCameraStream(format, frontCamera) }
        runCurrent()
        val local = UplinkVideoStatisticsListener { }
        val remote = DownlinkVideoStatisticsListener { }
        val network = RealtimeNetworkQualityListener { }
        val performance = RealtimePerformanceAlarmListener { }
        val registration = async(start = CoroutineStart.UNDISPATCHED) {
            f.manager.setUplinkVideoStatisticsListener(local)
            f.manager.setDownlinkVideoStatisticsListener(remote)
            f.manager.setNetworkQualityListener(network)
            f.manager.setPerformanceAlarmListener(performance)
        }
        try {
            assertTrue(registration.isCompleted)
            assertFalse(registration.isCancelled)
            assertFalse(camera.isCompleted)
            assertSame(local, f.stream.registeredUplinkStatisticsListener)
            assertSame(remote, f.stream.registeredDownlinkStatisticsListener)
            assertSame(network, f.stream.registeredNetworkQualityListener)
            assertSame(performance, f.stream.registeredPerformanceAlarmListener)
        } finally {
            gate.complete(Unit)
        }
        registration.await()
        camera.await()
        f.manager.close()
    }

    @Test fun `listener updates during close remain on shared components for the next stream`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.setUplinkVideoStatisticsListener { }
        f.manager.setDownlinkVideoStatisticsListener { }
        val gate = CompletableDeferred<Unit>()
        f.media.stopBarrier = gate
        val closing = async { f.manager.close() }
        runCurrent()
        assertFalse(closing.isCompleted)
        val remote = DownlinkVideoStatisticsListener { }
        val network = RealtimeNetworkQualityListener { }
        val performance = RealtimePerformanceAlarmListener { }
        val registration = async(start = CoroutineStart.UNDISPATCHED) {
            f.manager.setUplinkVideoStatisticsListener(null)
            f.manager.setDownlinkVideoStatisticsListener(remote)
            f.manager.setNetworkQualityListener(network)
            f.manager.setPerformanceAlarmListener(performance)
        }
        try {
            assertTrue(registration.isCompleted)
            assertFalse(registration.isCancelled)
            assertNull(f.stream.registeredUplinkStatisticsListener)
            assertSame(remote, f.stream.registeredDownlinkStatisticsListener)
            assertSame(network, f.stream.registeredNetworkQualityListener)
            assertSame(performance, f.stream.registeredPerformanceAlarmListener)
        } finally {
            gate.complete(Unit)
        }
        registration.await()
        closing.await()
        f.manager.createLocalCameraStream(format, frontCamera)
        assertNull(f.stream.registeredUplinkStatisticsListener)
        assertSame(remote, f.stream.registeredDownlinkStatisticsListener)
        assertSame(network, f.stream.registeredNetworkQualityListener)
        assertSame(performance, f.stream.registeredPerformanceAlarmListener)

        f.manager.setDownlinkVideoStatisticsListener(null)
        f.manager.setNetworkQualityListener(null)
        f.manager.setPerformanceAlarmListener(null)
        f.manager.close()
        f.manager.createLocalCameraStream(format, frontCamera)
        assertNull(f.stream.registeredUplinkStatisticsListener)
        assertNull(f.stream.registeredDownlinkStatisticsListener)
        assertNull(f.stream.registeredNetworkQualityListener)
        assertNull(f.stream.registeredPerformanceAlarmListener)
        f.manager.close()
    }

    @Test fun `listener registration and clearing never start media or create a connection`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val f = Fixture(dispatcher)
        val manager = f.manager
        manager.setUplinkVideoStatisticsListener { }
        manager.setDownlinkVideoStatisticsListener { }
        manager.setNetworkQualityListener { }
        manager.setPerformanceAlarmListener { }
        manager.close()
        manager.setUplinkVideoStatisticsListener(null)
        manager.setDownlinkVideoStatisticsListener(null)
        manager.setNetworkQualityListener(null)
        manager.setPerformanceAlarmListener(null)
        assertEquals(0, f.media.cameraStartCount)
        assertEquals(0, f.session.count)
        assertNull(f.media.currentTrack)
    }

    /**
     * 模拟 XLab 的两个并行 Effect：监听注册无需与媒体初始化共用页面的串行门。
     * 相机重建不应结束监听 Effect；只有页面退出才注销监听并释放媒体。
     */
    @Test fun `independent page registration survives concurrent camera initialization and recreation`() = runTest {
        for (listenersFirst in listOf(true, false)) {
            val f = Fixture(StandardTestDispatcher(testScheduler))
            val operationMutex = Mutex()
            val localListener = UplinkVideoStatisticsListener { }
            val remoteListener = DownlinkVideoStatisticsListener { }
            var previewReady = false
            var cleanupCount = 0

            fun registerListeners() = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    f.manager.setUplinkVideoStatisticsListener(localListener)
                    f.manager.setDownlinkVideoStatisticsListener(remoteListener)
                    f.manager.setNetworkQualityListener { }
                    f.manager.setStateListener {
                        previewReady = it.connectionState == RealtimeConnectionState.READY
                    }
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        operationMutex.withLock {
                            cleanupCount++
                            f.manager.setStateListener(null)
                            f.manager.setUplinkVideoStatisticsListener(null)
                            f.manager.setDownlinkVideoStatisticsListener(null)
                            f.manager.setNetworkQualityListener(null)
                            f.manager.close()
                        }
                    }
                }
            }

            fun prepareCamera() = launch(start = CoroutineStart.UNDISPATCHED) {
                operationMutex.withLock {
                    f.manager.close()
                    f.manager.setLocalAudioVolume(0.45f)
                    f.manager.createLocalCameraStream(format, frontCamera)
                }
            }

            val listeners: Job
            val camera: Job
            if (listenersFirst) {
                listeners = registerListeners()
                camera = prepareCamera()
            } else {
                camera = prepareCamera()
                listeners = registerListeners()
            }
            camera.join()
            runCurrent()
            assertTrue(listeners.isActive)
            assertTrue(previewReady)
            assertNotNull(f.media.currentTrack)
            assertEquals(0, cleanupCount)

            prepareCamera().join()
            runCurrent()
            assertTrue(listeners.isActive)
            assertTrue(previewReady)
            assertSame(localListener, f.stream.registeredUplinkStatisticsListener)
            assertSame(remoteListener, f.stream.registeredDownlinkStatisticsListener)
            assertEquals(0, cleanupCount)

            listeners.cancelAndJoin()
            assertEquals(1, cleanupCount)
            assertNull(f.media.currentTrack)
            assertNull(f.stream.registeredUplinkStatisticsListener)
            assertNull(f.stream.registeredDownlinkStatisticsListener)
        }
    }

    @Test fun `network generation completes through real connection signal and frame readiness pipeline`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val media = MediaStub()
        val rtc = RtcManagingStub()
        val session = SessionStub()
        val firstFrame = CompletableDeferred<Unit>()
        val render = object : RenderControlling by RenderStub() {
            override suspend fun waitUntilRemoteFrameReady() { firstFrame.await() }
        }
        val stream = ai.xmax.sdk.stream.StreamController(
            rtcManager = rtc,
            qualityController = QualityController(rtc, callbackScope = backgroundScope, now = { testScheduler.currentTime }),
            roomController = ai.xmax.sdk.stream.room.RoomController(rtc,
                ai.xmax.sdk.stream.room.RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope)),
            generationScope = backgroundScope, renderDispatcher = dispatcher,
        )
        val manager = XmaxRealtimeManager(
            RealtimeConfiguration(),
            managerComponents(media, stream, render, session, dispatcher),
            dispatcher,
            qualityNow = { testScheduler.currentTime },
        )
        val local = manager.createLocalImageStream(byteArrayOf(1))
        media.networkVideoReference = RealtimeReferenceVideo("https://example.test/driver.mp4")
        manager.setRemoteAudioVolume(1f)
        var completions = 0
        media.networkVideoFinishHandler = {
            assertEquals(RealtimeConnectionState.GENERATING, manager.currentState.connectionState)
            completions++
        }
        val start = async { manager.startGeneration(local, RealtimeContext("style", "reference-image"), faceRestoration = true) }
        runCurrent()
        val signal = rtc.roomMessages.map { org.json.JSONObject(it) }.single { it.optString("event") == "start" }
        assertEquals(media.networkVideoReference!!.path, signal.getJSONObject("params").getString("ref_video_path"))
        assertTrue(signal.getJSONObject("params").getBoolean("face_replace"))
        assertEquals("contain", signal.getJSONObject("params").getString("padding"))
        assertEquals("[1080,1920]", signal.getJSONObject("params").getJSONArray("size").toString())
        assertEquals("[616,1120]", signal.getJSONObject("params").getJSONArray("target_size").toString())
        assertEquals(500, signal.getJSONObject("params").getInt("min_bitrate"))
        assertEquals(EncodingBitratePolicy.resolve(616, 1120, 24).second,
            signal.getJSONObject("params").getInt("max_bitrate"))
        val taskId = signal.getString("uid")
        rtc.emitRemoteVideoPublished("bot", true, roomId = "room-1")
        rtc.emitSeiMessage(RemoteStream("room-1", "bot"), taskId)
        runCurrent()
        stream.onUserMessageReceived(RemoteStream("room-1", "bot"), """{"event":"video_stopped","uid":"$taskId"}""")
        runCurrent()
        assertFalse(start.isCompleted)
        assertEquals(0, completions)
        assertFalse(rtc.calls.any { it is ai.xmax.sdk.stream.room.RtcManagingCall.SubscribeRemoteAudio })
        firstFrame.complete(Unit)
        assertNotNull(start.await().videoTrack)
        runCurrent()
        assertEquals(1, completions)
        assertFalse(rtc.calls.contains(ai.xmax.sdk.stream.room.RtcManagingCall.PublishLocalVideo))
        assertTrue(rtc.calls.contains(ai.xmax.sdk.stream.room.RtcManagingCall.SubscribeRemoteAudio("bot", true)))
        assertTrue(rtc.calls.contains(ai.xmax.sdk.stream.room.RtcManagingCall.SetRemoteAudioVolume(100, "bot")))
        assertFalse(rtc.calls.contains(ai.xmax.sdk.stream.room.RtcManagingCall.PublishLocalAudio))
        repeat(3) {
            advanceTimeBy(1000)
            rtc.emitNetworkQuality(RtcQualityLevel.UNKNOWN, RtcQualityLevel.BAD)
            runCurrent()
        }
        val resize = rtc.roomMessages.map { org.json.JSONObject(it) }.single { it.optString("event") == "change_target_size" }
        assertEquals(taskId, resize.getString("uid"))
        assertEquals("[528,960]", resize.getJSONObject("params").getJSONArray("target_size").toString())
        assertFalse(resize.getJSONObject("params").has("size"))
        assertEquals(500, resize.getJSONObject("params").getInt("min_bitrate"))
        assertEquals(EncodingBitratePolicy.resolve(528, 960, 24).second,
            resize.getJSONObject("params").getInt("max_bitrate"))
        manager.startGeneration(null)
        manager.startGeneration(local, RealtimeContext("new style"), faceRestoration = true)
        val updates = rtc.roomMessages.map { org.json.JSONObject(it) }.filter { it.optString("event") == "change_condition" }
        assertEquals(listOf(false, true), updates.map { it.getJSONObject("params").getBoolean("face_replace") })
        assertEquals(listOf("style", "new style"), updates.map { it.getJSONObject("params").getString("prompt") })
        assertTrue(updates.all { it.getString("uid") == taskId })
        manager.close()
        assertTrue(rtc.calls.contains(ai.xmax.sdk.stream.room.RtcManagingCall.SubscribeRemoteAudio("bot", false)))
        assertNull(media.currentTrack)
        assertEquals(listOf("session-1"), session.closed)
        assertTrue(rtc.calls.contains(ai.xmax.sdk.stream.room.RtcManagingCall.LeaveRoom))
    }

    @Test fun `network metadata is injected and remote audio plays without local publication`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalImageStream(byteArrayOf(1))
        val reference = RealtimeReferenceVideo("https://example.test/driver.mp4")
        // MediaStub 提供网络源快照，避免在 JVM 测试中依赖 Android Uri 和播放器。
        f.media.networkVideoReference = reference
        var completions = 0
        val onFinish: () -> Unit = { completions++ }
        f.media.networkVideoFinishHandler = onFinish
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("style", "reference-image"))
        assertEquals(listOf(false), f.stream.localPublicationSelections)
        assertEquals(1, f.stream.audioActivationCount)
        assertEquals(RealtimeContext("style", "reference-image", reference), f.stream.startedContexts.single())
        assertNotNull(f.stream.networkFinishHandler)
        f.stream.networkFinishHandler!!.invoke()
        assertEquals(1, completions)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        f.manager.startGeneration(null)
        assertEquals(reference, f.stream.startedContexts.last().referenceVideo)
        f.manager.close()
        assertNull(f.media.currentTrack)
        assertTrue(f.session.closed.isNotEmpty())
        f.stream.networkFinishHandler!!.invoke()
        assertEquals(1, completions)
    }

    /**
     * 同规格切流保留房间，使用已有参考图和提示词创建新任务。
     */
    @Test fun `external replacement resumes cached context without reconnecting`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val first = f.manager.createExternalVideoStream(ExternalSource())
        f.stream.confirmation.complete(Unit)
        val context = RealtimeContext("style", "https://example.test/reference.jpg")
        val remote = f.manager.startGeneration(first, context, faceRestoration = true)
        val oldTask = f.manager.currentState.taskId
        val replacement = f.manager.replaceExternalVideoStream {
            assertNull(f.manager.currentState.taskId)
            assertNull(f.media.currentTrack)
            ExternalSource()
        }
        assertNotSame(first.videoTrack, replacement.localStream.videoTrack)
        assertSame(remote.videoTrack, replacement.remoteStream?.videoTrack)
        assertNotEquals(oldTask, f.manager.currentState.taskId)
        assertEquals(listOf(context, context), f.stream.startedContexts)
        assertEquals(listOf(true, true), f.stream.startedFaceRestorations)
        assertEquals(1, f.session.count)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    /**
     * 仅预览或只连接未生成时，替换不能自行创建生成任务。
     */
    @Test fun `external preview replacement never starts generation`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.manager.createExternalVideoStream(ExternalSource())
        val preview = f.manager.replaceExternalVideoStream { ExternalSource() }
        assertNull(preview.remoteStream)
        assertEquals(0, f.session.count)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        f.manager.connect(preview.localStream)
        val connected = f.manager.replaceExternalVideoStream { ExternalSource() }
        assertNull(connected.remoteStream)
        assertTrue(f.stream.startedContexts.isEmpty())
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertEquals(1, f.session.count)
        f.manager.close()
    }

    /**
     * 首次生成未确认时从在途请求继承条件，不误用尚未写入的成功缓存。
     */
    @Test fun `external replacement supersedes pending generation and retains requested context`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        val pending = async { f.manager.startGeneration(local, RealtimeContext("pending", "reference"), faceRestoration = true) }
        runCurrent()
        f.stream.confirmation = CompletableDeferred(Unit)
        val result = f.manager.replaceExternalVideoStream { ExternalSource() }
        pending.join()
        assertTrue(pending.isCancelled)
        assertNotNull(result.remoteStream)
        assertEquals(listOf("pending", "pending"), f.stream.startedPrompts)
        assertEquals(listOf(true, true), f.stream.startedFaceRestorations)
        assertEquals(1, f.session.count)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    /**
     * 连会话还没建好时也能接续生成意图，旧会话回滚结束后才切新输入。
     */
    @Test fun `external replacement during connection startup resumes after rollback`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        val barrier = CompletableDeferred<Unit>()
        f.session.createBarrier = barrier
        f.stream.confirmation.complete(Unit)
        val pending = async { f.manager.startGeneration(local, RealtimeContext("pending")) }
        runCurrent()
        val replacement = async { f.manager.replaceExternalVideoStream { ExternalSource() } }
        runCurrent()
        barrier.complete(Unit)
        assertNotNull(replacement.await().remoteStream)
        pending.join()
        assertTrue(pending.isCancelled)
        assertEquals(listOf("pending"), f.stream.startedPrompts)
        assertEquals(listOf("session-1"), f.session.closed)
        f.manager.close()
    }

    /**
     * A 准备中连续选择 B、C，只允许最终输入恢复生成，期间不退出原房间。
     */
    @Test fun `rapid external replacements prepare only latest waiting source`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("cached"))
        val barrier = CompletableDeferred<Unit>()
        val prepared = mutableListOf<String>()
        val first = async {
            f.manager.replaceExternalVideoStream {
                prepared += "A"
                withContext(NonCancellable) { barrier.await() }
                ExternalSource()
            }
        }
        runCurrent()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            f.manager.replaceExternalVideoStream { prepared += "B"; ExternalSource() }
        }
        val third = async(start = CoroutineStart.UNDISPATCHED) {
            f.manager.replaceExternalVideoStream { prepared += "C"; ExternalSource() }
        }
        runCurrent()
        barrier.complete(Unit)
        assertNotNull(third.await().remoteStream)
        first.join(); second.join()
        assertTrue(first.isCancelled)
        assertTrue(second.isCancelled)
        assertEquals(listOf("A", "C"), prepared)
        assertEquals(listOf("cached", "cached"), f.stream.startedPrompts)
        assertEquals(1, f.session.count)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    /**
     * 切流过程中退出页面，迟到的准备结果不能重建输入或恢复任务。
     */
    @Test fun `close cancels external replacement and prevents auto resume`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("cached"))
        val barrier = CompletableDeferred<Unit>()
        val replacement = async {
            f.manager.replaceExternalVideoStream {
                withContext(NonCancellable) { barrier.await() }
                ExternalSource()
            }
        }
        runCurrent()
        val closing = async { f.manager.close() }
        runCurrent()
        barrier.complete(Unit)
        closing.await(); replacement.join()
        assertTrue(replacement.isCancelled)
        assertNull(f.media.currentTrack)
        assertEquals(RealtimeConnectionState.IDLE, f.manager.currentState.connectionState)
        assertEquals(listOf("cached"), f.stream.startedPrompts)
    }

    /**
     * 尺寸或音轨配置变化才重连；恢复仍使用 SDK 原有条件。
     */
    @Test fun `changed external input configuration reconnects with cached context`() = runTest {
        for (source in listOf(ExternalSource(format.copy(width = 1280, height = 704)), ExternalSource(audio = true))) {
            val f = Fixture(StandardTestDispatcher(testScheduler))
            val local = f.manager.createExternalVideoStream(ExternalSource())
            f.stream.confirmation.complete(Unit)
            f.manager.startGeneration(local, RealtimeContext("cached"))
            val result = f.manager.replaceExternalVideoStream { source }
            assertNotNull(result.remoteStream)
            assertEquals(2, f.session.count)
            assertEquals(listOf("session-1"), f.session.closed)
            assertEquals(listOf("cached", "cached"), f.stream.startedPrompts)
            assertEquals(source.hasAudio, f.stream.localAudioSelections.last())
            f.manager.close()
        }
    }

    /**
     * 规格变化重连中再次翻页，回滚清理不能抹掉最终切流需要的条件。
     */
    @Test fun `replacement during format reconnect retains original context`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("cached"))
        val barrier = CompletableDeferred<Unit>()
        f.session.createBarrier = barrier
        val first = async {
            f.manager.replaceExternalVideoStream { ExternalSource(format.copy(width = 1280, height = 704)) }
        }
        runCurrent()
        assertEquals(RealtimeConnectionState.CONNECTING, f.manager.currentState.connectionState)
        val latest = async { f.manager.replaceExternalVideoStream { ExternalSource() } }
        runCurrent()
        barrier.complete(Unit)
        assertNotNull(latest.await().remoteStream)
        first.join()
        assertTrue(first.isCancelled)
        assertEquals(listOf("cached", "cached"), f.stream.startedPrompts)
        f.manager.close()
    }

    /**
     * 回调失败清理连接；原任务不复活，下一次显式重试仍可建立输入。
     */
    @Test fun `failed preparation does not revive old generation and allows retry`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("cached"))
        assertTrue(runCatching {
            f.manager.replaceExternalVideoStream { error("bad media") }
        }.isFailure)
        assertEquals(listOf("cached"), f.stream.startedPrompts)
        assertNull(f.manager.currentState.taskId)
        val retried = f.manager.replaceExternalVideoStream { ExternalSource() }
        assertNull(retried.remoteStream)
        assertTrue(f.media.owns(retried.localStream))
        f.manager.close()
    }

    private class ExternalSource(
        override val videoFormat: RealtimeVideoFormat = format,
        private val audio: Boolean = false,
    ) : RealtimeExternalVideoSource {
        override val hasAudio get() = audio
        override suspend fun start(sink: RealtimeExternalFrameSink) = Unit
        override suspend fun stop() = Unit
        override fun attachPreview(container: android.widget.FrameLayout, contentMode: VideoContentMode) = Unit
        override fun detachPreview(container: android.widget.FrameLayout) = Unit
        override fun setPreviewAudio(volume: Float, muted: Boolean) = Unit
    }

    @Test fun `generation replacement during session creation starts only latest context`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.listen()
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        val release = CompletableDeferred<Unit>()
        f.session.createBarrier = release
        f.stream.confirmation = CompletableDeferred(Unit)
        val first = async { f.manager.startGeneration(local, RealtimeContext("A")) }
        runCurrent()
        val second = async(start = CoroutineStart.UNDISPATCHED) { f.manager.startGeneration(local, RealtimeContext("B")) }
        val third = async(start = CoroutineStart.UNDISPATCHED) { f.manager.startGeneration(local, RealtimeContext("C")) }
        runCurrent()
        release.complete(Unit)
        third.await(); first.join(); second.join()
        assertTrue(first.isCancelled)
        assertTrue(second.isCancelled)
        assertEquals(listOf("C"), f.stream.startedPrompts)
        assertEquals(listOf("session-1"), f.session.closed)
        assertEquals("session-2", f.manager.currentState.sessionId)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        runCurrent()
        assertTrue(f.errors.isEmpty())
        f.manager.close()
    }

    @Test fun `both generation overloads share replacement and preserve established connection`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.listen()
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val first = async { f.manager.startGeneration(local, RealtimeContext("A")) }
        runCurrent()
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(RealtimeContext("B"))
        first.join()
        assertTrue(first.isCancelled)
        assertEquals(listOf("A", "B"), f.stream.startedPrompts)
        assertEquals(1, f.session.count)
        assertTrue(f.session.closed.isEmpty())
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        runCurrent()
        assertTrue(f.errors.isEmpty())
        f.manager.close()
    }

    @Test fun `overlapping context updates keep existing task and apply latest context`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.listen()
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("initial"))
        val taskId = f.manager.currentState.taskId
        val release = CompletableDeferred<Unit>()
        f.stream.updateBarrier = release
        val first = async { f.manager.startGeneration(RealtimeContext("A")) }
        runCurrent()
        val second = async(start = CoroutineStart.UNDISPATCHED) { f.manager.startGeneration(RealtimeContext("B")) }
        val third = async(start = CoroutineStart.UNDISPATCHED) { f.manager.startGeneration(local, RealtimeContext("C")) }
        runCurrent()
        release.complete(Unit)
        third.await(); first.join(); second.join()
        assertEquals(listOf("A", "C"), f.stream.updatedPrompts)
        assertTrue(first.isCancelled)
        assertTrue(second.isCancelled)
        assertEquals(taskId, f.manager.currentState.taskId)
        assertEquals(1, f.session.count)
        runCurrent()
        assertTrue(f.errors.isEmpty())
        f.manager.close()
    }

    @Test fun `late superseded update cannot replace cached generation context`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createExternalVideoStream(ExternalSource())
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("initial"))
        val release = CompletableDeferred<Unit>()
        f.stream.updateBarrier = release
        val old = async { f.manager.startGeneration(RealtimeContext("superseded"), faceRestoration = false) }
        runCurrent()
        val latest = async { f.manager.startGeneration(local, null, faceRestoration = true) }
        runCurrent()
        release.complete(Unit)
        latest.await(); old.join()
        assertTrue(old.isCancelled)
        f.manager.replaceExternalVideoStream { ExternalSource() }
        assertEquals(listOf("initial", "initial"), f.stream.startedPrompts)
        assertEquals(listOf(false, true), f.stream.startedFaceRestorations)
        f.manager.close()
    }

    @Test fun `explicit device switches are allowed before generation and blocked while it is active`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(
            format,
            camera = RealtimeCamera.Device("front"),
            microphone = RealtimeMicrophone.SystemDefault,
        )
        assertSame(local.videoTrack, f.manager.switchCamera("back").videoTrack)
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("initial"))
        val taskId = f.manager.currentState.taskId

        val cameraError = runCatching { f.manager.switchCamera("front") }.exceptionOrNull()
        val audioError = runCatching { f.manager.switchMicrophone("usb") }.exceptionOrNull()
        assertEquals(XmaxErrorCode.OPERATION_NOT_ALLOWED, (cameraError as? XmaxError)?.code)
        assertEquals(XmaxErrorCode.OPERATION_NOT_ALLOWED, (audioError as? XmaxError)?.code)
        assertEquals(listOf(RealtimeCamera.Device("back")), f.media.cameraSelections)
        assertTrue(f.media.microphoneDeviceSelections.isEmpty())
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(taskId, f.manager.currentState.taskId)

        f.manager.disconnect()
        f.manager.connect(local)
        f.manager.switchMicrophone("usb")
        assertEquals(listOf("usb"), f.media.microphoneDeviceSelections)
        f.manager.close()
    }

    @Test fun `toggling a built-in camera resumes generation with the existing conditions and connection`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(camera = RealtimeCamera.Device("front"))
        f.stream.confirmation = CompletableDeferred(Unit)
        val context = RealtimeContext("initial")
        f.manager.startGeneration(local, context, faceRestoration = true)
        val oldTaskId = f.manager.currentState.taskId
        val oldSessionId = f.manager.currentState.sessionId

        val switched = f.manager.toggleCamera()

        assertSame(local.videoTrack, switched.videoTrack)
        assertEquals(CameraPosition.BACK, switched.videoTrack?.position)
        assertEquals(listOf(RealtimeCamera.Position(CameraPosition.BACK)), f.media.cameraSelections)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertNotEquals(oldTaskId, f.manager.currentState.taskId)
        assertEquals(oldSessionId, f.manager.currentState.sessionId)
        assertEquals(listOf(context, context), f.stream.startedContexts)
        assertEquals(listOf(true, true), f.stream.startedFaceRestorations)
        f.manager.close()
    }

    @Test fun `toggling after selecting an external camera fails without interrupting generation`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(camera = frontCamera)
        f.manager.switchCamera("usb")
        assertEquals(true, local.videoTrack?.cameraDevice?.isExternal)
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("initial"))
        val taskId = f.manager.currentState.taskId

        val error = runCatching { f.manager.toggleCamera() }.exceptionOrNull()

        assertEquals(XmaxErrorCode.OPERATION_NOT_ALLOWED, (error as? XmaxError)?.code)
        assertEquals(listOf(RealtimeCamera.Device("usb")), f.media.cameraSelections)
        assertEquals("usb", local.videoTrack?.cameraDevice?.id)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(taskId, f.manager.currentState.taskId)
        assertEquals(listOf("initial"), f.stream.startedPrompts)
        f.manager.close()
    }

    @Test fun `camera rotation works during generation without restarting the session or task`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(
            camera = frontCamera,
            rotation = RealtimeCameraRotation.ROTATION_90,
        )
        assertEquals(RealtimeCameraRotation.ROTATION_90, f.media.cameraRotationAtCreation)
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("initial"))
        val taskId = f.manager.currentState.taskId

        f.manager.setCameraRotation(RealtimeCameraRotation.ROTATION_180)

        assertEquals(RealtimeCameraRotation.ROTATION_180, f.media.cameraRotationUpdate)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(taskId, f.manager.currentState.taskId)
        assertEquals(listOf("initial"), f.stream.startedPrompts)
        assertEquals(1, f.session.count)
        f.manager.close()
    }

    @Test fun `camera enters ready only after preview callback`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.media.reportPreviewReadyOnCreate = false

        f.manager.createLocalCameraStream(format, frontCamera)
        assertEquals(RealtimeConnectionState.PREPARING, f.manager.currentState.connectionState)

        f.media.registeredCameraPreviewReadyListener?.onCameraPreviewReady()
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        f.manager.close()
    }

    @Test fun `camera microphone starts on connect stops on disconnect and restarts on reconnect`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(
            format,
            camera = frontCamera,
            microphone = RealtimeMicrophone.SystemDefault,
        )
        assertEquals(0, f.media.microphoneStartCount)

        f.manager.connect(local)
        assertEquals(1, f.media.microphoneStartCount)
        assertEquals(listOf(true), f.stream.localAudioSelections)

        f.manager.disconnect()
        assertEquals(1, f.media.microphoneStopCount)
        assertSame(local.videoTrack, f.media.currentTrack)

        f.manager.connect(local)
        assertEquals(2, f.media.microphoneStartCount)
        assertEquals(listOf(true, true), f.stream.localAudioSelections)
        f.manager.close()
        assertEquals(2, f.media.microphoneStopCount)
    }

    @Test fun `audio preferences remain on shared components across close and local stream restart`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val f = Fixture(dispatcher)
        val media = f.media
        val stream = f.stream
        val manager = f.manager

        assertEquals(0.45f, manager.localAudioVolume)
        assertEquals(1f, manager.remoteAudioVolume)
        manager.setLocalAudioVolume(0f)
        manager.setRemoteAudioVolume(0f)
        assertEquals(0f, manager.localAudioVolume)
        assertEquals(0f, manager.remoteAudioVolume)
        manager.createLocalCameraStream(format, frontCamera)
        manager.close()
        manager.createLocalCameraStream(format, frontCamera)
        assertSame(media, f.components.mediaController)
        assertSame(stream, f.components.streamController)
        assertEquals(0f, media.volumeAtStart)
        assertEquals(0f, stream.volume)

        manager.setLocalAudioVolume(0.2f)
        manager.setRemoteAudioVolume(0.606f)
        assertEquals(0.2f, manager.localAudioVolume)
        assertEquals(0.61f, manager.remoteAudioVolume)
        media.volumeError = XmaxError(XmaxErrorCode.MEDIA_ERROR, "volume failed")
        stream.volumeError = XmaxError(XmaxErrorCode.RTC_ERROR, "volume failed")
        assertTrue(runCatching { manager.setLocalAudioVolume(0.8f) }.isFailure)
        assertTrue(runCatching { manager.setRemoteAudioVolume(0.9f) }.isFailure)
        assertTrue(runCatching { manager.setLocalAudioVolume(Float.NaN) }.isFailure)
        assertEquals(0.2f, manager.localAudioVolume)
        assertEquals(0.61f, manager.remoteAudioVolume)
        manager.close()
        manager.setNetworkQualityListener(null)
        assertEquals(0.61f, manager.remoteAudioVolume)
        media.volumeError = null
        stream.volumeError = null
        manager.createLocalCameraStream(format, frontCamera)
        assertEquals(3, media.cameraStartCount)
        assertEquals(0.2f, media.volumeAtStart)
        assertEquals(0f, stream.volume)
        manager.close()
    }

    @Test fun `new camera and image streams reset remote volume to zero`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.manager.setRemoteAudioVolume(0.35f)
        f.manager.createLocalCameraStream(format, frontCamera)
        assertEquals(0f, f.stream.volume)
        assertEquals(0f, f.manager.remoteAudioVolume)
        f.manager.stopLocalCameraStream()

        f.manager.setRemoteAudioVolume(0.35f)
        f.manager.createLocalImageStream(byteArrayOf(1))
        assertEquals(0f, f.stream.volume)
        assertEquals(0f, f.manager.remoteAudioVolume)
        f.manager.close()
    }

    @Test fun `failed media creation preserves remote volume`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.manager.setRemoteAudioVolume(0.35f)
        val failure = XmaxError(XmaxErrorCode.MEDIA_ERROR, "capture failed")
        f.media.createError = failure

        val thrown = runCatching {
            f.manager.createLocalCameraStream(format, frontCamera)
        }.exceptionOrNull() as XmaxError
        assertEquals(failure.code, thrown.code)
        assertEquals(0.35f, f.stream.volume)
        assertEquals(0.35f, f.manager.remoteAudioVolume)
        f.manager.close()
    }

    @Test fun `public listeners and preview callback survive close on the same components`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val f = Fixture(dispatcher)
        val manager = f.manager
        val networkListener = RealtimeNetworkQualityListener { _ -> }
        val performanceListener = RealtimePerformanceAlarmListener { _ -> }
        val uplinkStatisticsListener = UplinkVideoStatisticsListener { _ -> }
        val downlinkStatisticsListener = DownlinkVideoStatisticsListener { _ -> }
        val states = mutableListOf<RealtimeConnectionState>()
        val errors = mutableListOf<XmaxError>()

        manager.setStateListener { state ->
            states += state.connectionState
            (state.reason as? RealtimeReason.Failure)?.let { errors += it.error }
        }
        manager.setNetworkQualityListener(networkListener)
        manager.setPerformanceAlarmListener(performanceListener)
        manager.setUplinkVideoStatisticsListener(uplinkStatisticsListener)
        manager.setDownlinkVideoStatisticsListener(downlinkStatisticsListener)
        assertEquals(0, f.media.cameraStartCount)
        manager.createLocalCameraStream(format, frontCamera)
        manager.close()
        runCurrent()

        assertEquals(RealtimeConnectionState.IDLE, states.last())
        runCurrent()
        assertTrue(errors.isEmpty())

        manager.createLocalCameraStream(format, frontCamera)
        assertEquals(2, f.media.cameraStartCount)
        assertNotNull(f.media.registeredCameraPreviewReadyListener)
        assertSame(networkListener, f.stream.registeredNetworkQualityListener)
        assertSame(performanceListener, f.stream.registeredPerformanceAlarmListener)
        assertSame(uplinkStatisticsListener, f.stream.registeredUplinkStatisticsListener)
        assertSame(downlinkStatisticsListener, f.stream.registeredDownlinkStatisticsListener)
        manager.close()
    }

    @Test fun `generation mutes preview before connection and cancellation restores it after rollback`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        val release = CompletableDeferred<Unit>()
        f.session.createBarrier = release
        val start = async { f.manager.startGeneration(local, RealtimeContext("video")) }
        runCurrent()
        assertEquals(RealtimeConnectionState.CONNECTING, f.manager.currentState.connectionState)
        assertTrue(f.media.muted)

        start.cancel()
        runCurrent()
        assertFalse(start.isCompleted)
        release.complete(Unit)
        start.join()
        assertFalse(f.media.muted)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertEquals(listOf("session-1"), f.session.closed)
        f.manager.close()
    }

    @Test fun `generation connection failure restores preview regardless of error code`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.session.createError = XmaxError(XmaxErrorCode.INVALID_API_KEY, "missing key")
        assertTrue(runCatching { f.manager.startGeneration(local, RealtimeContext("video")) }.isFailure)
        assertEquals(true, f.media.muteChanges.first())
        assertEquals(false, f.media.muteChanges.last())
        assertFalse(f.media.muted)
        assertSame(local.videoTrack, f.media.currentTrack)
        f.manager.close()
    }

    @Test fun `close preempts session creation and old rollback cannot clear a new session`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        val release = CompletableDeferred<Unit>()
        f.session.createBarrier = release
        val start = async { f.manager.connect(local) }
        runCurrent()
        val close = async { f.manager.close() }
        runCurrent()
        assertFalse(close.isCompleted)
        release.complete(Unit)
        close.await(); start.join()
        assertEquals(listOf("session-1"), f.session.closed)
        assertNull(f.media.currentTrack)
        assertTrue(f.errors.isEmpty())
        f.session.createBarrier = null
        val newLocal = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(newLocal)
        assertEquals("session-2", f.manager.currentState.sessionId)
        runCurrent()
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        f.manager.close()
    }

    @Test fun `stop unpublishes by default and explicit input restarts in the same session`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, microphone = RealtimeMicrophone.SystemDefault)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        val oldTask = f.manager.currentState.taskId

        f.manager.stopGeneration()

        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertEquals("session-1", f.manager.currentState.sessionId)
        assertNull(f.manager.currentState.taskId)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertFalse(f.stream.isLocalVideoPublished)
        assertEquals(1, f.media.microphoneStopCount)
        val error = runCatching { f.manager.startGeneration(RealtimeContext("invalid")) }.exceptionOrNull() as XmaxError
        assertEquals(XmaxErrorCode.OPERATION_NOT_ALLOWED, error.code)
        assertEquals(listOf("first"), f.stream.startedPrompts)

        f.manager.startGeneration(local, null)

        assertEquals(listOf("first", "first"), f.stream.startedPrompts)
        assertEquals(listOf(true), f.stream.republishedAudio)
        assertEquals(2, f.media.microphoneStartCount)
        assertTrue(f.manager.currentState.taskId != oldTask)
        assertEquals(1, f.session.count)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    @Test fun `stop can keep publication and reuse it without an explicit input`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))

        f.manager.stopGeneration(unpublishStream = false)
        assertTrue(f.stream.isLocalVideoPublished)
        f.manager.startGeneration(RealtimeContext("second"))

        assertEquals(listOf("first", "second"), f.stream.startedPrompts)
        assertTrue(f.stream.republishedAudio.isEmpty())
        assertEquals(1, f.session.count)
        f.manager.close()
    }

    @Test
    fun `stop cancels a pending start while keeping the room and camera preview`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val pending = async { f.manager.startGeneration(RealtimeContext("waiting for output")) }
        runCurrent()
        assertFalse(pending.isCompleted)

        f.manager.stopGeneration()

        assertTrue(runCatching { pending.await() }.exceptionOrNull() is CancellationException)
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertTrue(f.session.closed.isEmpty())
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("next task"))
        assertEquals(1, f.session.count)
        f.manager.close()
    }

    @Test fun `idle room can replace the preview and publish different dimensions`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera, RealtimeMicrophone.SystemDefault)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("portrait"))
        f.manager.stopGeneration(unpublishStream = false)

        val landscape = RealtimeVideoFormat(1920, 1080, 30)
        val replacement = f.manager.createLocalCameraStream(landscape, frontCamera)
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertFalse(f.stream.isLocalVideoPublished)
        assertSame(replacement.videoTrack, f.media.currentTrack)
        assertTrue(runCatching { f.manager.startGeneration(local, RealtimeContext("old input")) }.isFailure)

        f.manager.startGeneration(replacement, RealtimeContext("landscape"))

        assertEquals(listOf(false), f.stream.republishedAudio)
        assertEquals(1920, f.stream.startedFormats.last().width)
        assertEquals(1080, f.stream.startedFormats.last().height)
        assertEquals(1, f.session.count)
        assertTrue(f.session.closed.isEmpty())
        f.manager.close()
    }

    @Test
    fun `same room sends stop for old task and publishes new dimensions before start`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rtc = RtcManagingStub()
        val media = MediaStub()
        val session = SessionStub()
        val inputSizes = mutableListOf<VideoSize>()
        val render = object : RenderControlling by RenderController(rtc, renderDispatcher = dispatcher) {
            override fun registerRemoteTrack(
                track: RealtimeVideoTrack,
                resolvedMediaSize: VideoSize,
                interactionListener: (InteractionFrame) -> Unit,
            ) {
                inputSizes += resolvedMediaSize
            }

            override fun updateRemoteInputSize(track: RealtimeVideoTrack, size: VideoSize) {
                inputSizes += size
            }
        }
        val stream = StreamController(
            rtcManager = rtc,
            qualityController = QualityController(rtc, callbackScope = backgroundScope),
            roomController = RoomController(rtc, RoomHeartbeat(rtc, sleeper = { awaitCancellation() }, scope = backgroundScope)),
            remoteStreamListener = render::setRemoteStream,
            generationScope = backgroundScope,
            renderDispatcher = dispatcher,
        )
        val manager = XmaxRealtimeManager(
            RealtimeConfiguration(),
            managerComponents(media, stream, render, session, dispatcher),
            dispatcher,
        )
        val portrait = manager.createLocalCameraStream(format, frontCamera, RealtimeMicrophone.SystemDefault)
        val first = async { manager.startGeneration(portrait, RealtimeContext("portrait")) }
        runCurrent()
        val publisher = RemoteStream("room-1", "bot")
        val firstSignal = rtc.roomMessages.map { org.json.JSONObject(it) }.single { it.optString("event") == "start" }
        rtc.emitRemoteVideoPublished("bot", true, roomId = "room-1")
        val firstFrame = checkNotNull(rtc.captureRemoteVideoFrameListener(publisher))
        firstFrame(format.width, format.height)
        first.await()

        manager.stopGeneration()
        val landscape = manager.createLocalCameraStream(RealtimeVideoFormat(1920, 1080, 30), frontCamera)
        val second = async { manager.startGeneration(landscape, RealtimeContext("landscape")) }
        runCurrent()
        val signals = rtc.roomMessages.map { org.json.JSONObject(it) }.filter { it.optString("event") in setOf("start", "stop") }
        assertEquals(listOf("start", "stop", "start"), signals.map { it.getString("event") })
        assertEquals(firstSignal.getString("uid"), signals[1].getString("uid"))
        assertEquals("[1920,1080]", signals[2].getJSONObject("params").getJSONArray("size").toString())
        val outgoing = rtc.calls.indexOfLast { it is RtcManagingCall.SendRoomMessage && it.message.contains("landscape") }
        val published = rtc.calls.lastIndexOf(RtcManagingCall.PublishLocalVideo)
        assertTrue(published in 0 until outgoing)
        assertEquals(2, rtc.calls.count { it == RtcManagingCall.PublishLocalVideo })
        assertEquals(1, rtc.calls.count { it == RtcManagingCall.PublishLocalAudio })
        assertTrue(rtc.calls.contains(RtcManagingCall.UnpublishLocalAudio))
        firstFrame(format.width, format.height)
        runCurrent()
        assertFalse(second.isCompleted)
        rtc.emitRemoteVideoFrame(publisher, 1920, 1080)
        assertSame(first.await().videoTrack, second.await().videoTrack)
        assertEquals(1, rtc.calls.count { it is RtcManagingCall.JoinRoom })
        assertFalse(rtc.calls.contains(RtcManagingCall.LeaveRoom))
        assertEquals(1, session.count)
        assertEquals(VideoSize(format.width, format.height), inputSizes.first())
        assertEquals(VideoSize(1920, 1080), inputSizes.last())
        manager.close()
    }

    @Test fun `disconnect while awaiting SEI releases connection retains preview and permits restart`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val start = async { f.manager.startGeneration(RealtimeContext("first")) }
        runCurrent()
        f.manager.disconnect(); start.join()
        assertTrue(start.isCancelled)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(RealtimeReason.Normal, f.manager.currentState.reason)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertFalse(f.media.muted)
        assertEquals(listOf("session-1"), f.session.closed)
        assertTrue(f.errors.isEmpty())
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("retry"))
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(2, f.session.count)
        f.manager.close()
    }

    @Test fun `terminal heartbeat failure runs cleanup outside failing job and reports once`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val f = Fixture(dispatcher)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.listen()
        f.manager.connect(local)
        assertEquals(null, f.session.failure)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("test"))
        val error = XmaxError(XmaxErrorCode.SESSION_ERROR, "expired")
        f.session.heartbeatJob = backgroundScope.launch(dispatcher) { f.session.failure!!("session-1", error) }
        runCurrent()
        assertEquals(listOf("session-1"), f.session.closed)
        assertEquals(listOf(error), f.errors)
        assertSame(local.videoTrack, f.media.currentTrack)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(RealtimeReason.Failure(error), f.manager.currentState.reason)
        f.session.failure!!("session-1", error)
        runCurrent()
        assertEquals(1, f.errors.size)
        f.manager.close()
    }

    @Test fun `connection failure throws and callbacks but update failure preserves generation`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.listen()
        val fatal = XmaxError(XmaxErrorCode.NETWORK_ERROR, "offline")
        f.session.createError = fatal
        val thrown = runCatching { f.manager.connect(local) }.exceptionOrNull()
        runCurrent()
        assertSame(fatal, thrown)
        assertEquals(listOf(fatal), f.errors)
        f.session.createError = null
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("start"))
        f.stream.updateError = XmaxError(XmaxErrorCode.RTC_ERROR, "condition rejected")
        val updateError = runCatching { f.manager.startGeneration(RealtimeContext("change")) }.exceptionOrNull() as XmaxError
        runCurrent()
        assertEquals(XmaxErrorCode.RTC_ERROR, updateError.code)
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(1, f.errors.size)
        f.manager.close()
    }

    @Test fun `invalid setting is local while connection failure is reported`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        f.listen()
        val invalid = runCatching { f.manager.setLocalAudioVolume(Float.NaN) }.exceptionOrNull() as XmaxError
        assertEquals(XmaxErrorCode.INVALID_CONFIGURATION, invalid.code)
        val connectionError = XmaxError(XmaxErrorCode.INVALID_API_KEY, "empty key")
        f.session.createError = connectionError
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        runCatching { f.manager.connect(local) }
        runCurrent()
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(listOf(connectionError), f.errors)
        assertEquals(RealtimeReason.Failure(connectionError), f.manager.currentState.reason)
        f.manager.close()
    }

    @Test fun `fatal generation error releases connection and permits reconnect`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.listen()
        f.manager.connect(local)
        val failure = XmaxError(XmaxErrorCode.TIMEOUT, "SEI timed out")
        f.stream.confirmation.completeExceptionally(failure)
        assertSame(failure, runCatching { f.manager.startGeneration(RealtimeContext("first")) }.exceptionOrNull())
        runCurrent()
        assertTrue(f.session.heartbeatCalls.isEmpty())
        assertEquals(listOf(failure), f.errors)
        assertEquals(listOf("session-1"), f.session.closed)
        assertEquals("session-1", f.manager.currentState.sessionId)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(RealtimeReason.Failure(failure), f.manager.currentState.reason)
        f.stream.confirmation = CompletableDeferred(Unit)
        f.manager.startGeneration(local, RealtimeContext("retry"))
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(2, f.session.count)
        f.manager.close()
    }

    @Test fun `generating requires a new frame after SEI on every start including reused connections`() = runTest {
        val rtc = RtcManagingStub()
        val render = RenderController(rtc, renderDispatcher = StandardTestDispatcher(testScheduler))
        val f = Fixture(StandardTestDispatcher(testScheduler), render)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        assertTrue(f.session.heartbeatCalls.isEmpty())
        val remote = RemoteStream("room-1", "bot")
        val start = async { f.manager.startGeneration(RealtimeContext("first")) }
        runCurrent()
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        // StreamController selects the stream before resolving its matching-SEI confirmation.
        render.setRemoteStream(remote)
        val oldFrame = rtc.captureRemoteVideoFrameListener(remote)!!
        f.stream.confirmation.complete(Unit)
        runCurrent()
        assertFalse(start.isCompleted)
        assertTrue(f.session.heartbeatCalls.isEmpty())
        assertEquals(0, f.stream.audioActivationCount)
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        rtc.emitRemoteVideoFrame(remote, 704, 1280)
        start.await()
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(listOf("session-1"), f.session.heartbeatCalls.map { it.first })
        assertEquals(1, f.stream.audioActivationCount)

        f.manager.disconnect()
        f.stream.confirmation = CompletableDeferred()
        val restart = async { f.manager.startGeneration(local, RealtimeContext("second")) }
        runCurrent()
        render.setRemoteStream(remote)
        f.stream.confirmation.complete(Unit)
        oldFrame(704, 1280)
        runCurrent()
        assertFalse(restart.isCompleted)
        assertEquals(1, f.session.heartbeatCalls.size)
        assertEquals(RealtimeConnectionState.CONNECTED, f.manager.currentState.connectionState)
        assertEquals(1, f.stream.audioActivationCount)
        rtc.emitRemoteVideoFrame(remote, 704, 1280)
        restart.await()
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(2, f.stream.audioActivationCount)
        assertEquals(2, f.session.count)
        assertEquals(listOf("session-1", "session-2"), f.session.heartbeatCalls.map { it.first })
        f.manager.close()
    }

    @Test fun `disconnect during first frame wait invalidates receiver and does not emit fatal error`() = runTest {
        val rtc = RtcManagingStub()
        val render = RenderController(rtc, renderDispatcher = StandardTestDispatcher(testScheduler))
        val f = Fixture(StandardTestDispatcher(testScheduler), render)
        f.listen()
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val start = async { f.manager.startGeneration(RealtimeContext("first")) }
        runCurrent()
        val remote = RemoteStream("room-1", "bot")
        render.setRemoteStream(remote)
        val oldFrame = rtc.captureRemoteVideoFrameListener(remote)!!
        f.stream.confirmation.complete(Unit)
        runCurrent()
        f.manager.disconnect()
        start.join()
        oldFrame(704, 1280)
        runCurrent()
        assertTrue(start.isCancelled)
        assertNull(rtc.captureRemoteVideoFrameListener(remote))
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(0, f.stream.audioActivationCount)
        assertTrue(f.errors.isEmpty())
        f.manager.close()
    }

    @Test fun `conditions-only startup shares 30 seconds between subscription and first frame`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rtc = RtcManagingStub()
        val render = RenderController(rtc, remoteFrameReadyTimeoutMillis = 1_000, renderDispatcher = dispatcher)
        val logs = mutableListOf<String>()
        val timing = RealtimeTiming({ testScheduler.currentTime * 1_000_000 }, logs::add)
        val f = Fixture(dispatcher, render, timing = timing)
        f.listen()
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val remote = RemoteStream("room-1", "bot")
        val start = async { runCatching { f.manager.startGeneration(RealtimeContext("first")) } }
        runCurrent()
        advanceTimeBy(12_000)
        render.setRemoteStream(remote)
        val lateFrame = checkNotNull(rtc.captureRemoteVideoFrameListener(remote))
        f.stream.confirmation.complete(Unit)
        runCurrent()
        advanceTimeBy(17_999)
        runCurrent()
        assertFalse(start.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        val failure = start.await().exceptionOrNull() as XmaxError
        assertEquals(XmaxErrorCode.TIMEOUT, failure.code)
        assertEquals("Realtime generation startup timed out while waiting for the first frame.", failure.message)
        assertTrue(logs.single().contains("停留阶段：等待首帧"))
        assertTrue(logs.single().contains("等待首帧：18000.0 ms"))
        assertTrue(logs.single().contains("等待远端流：12000.0 ms"))
        assertTrue(logs.single().endsWith(failure.message.orEmpty()))
        assertEquals(listOf(failure), f.errors)
        assertNull(rtc.captureRemoteVideoFrameListener(remote))
        assertEquals(0, f.stream.audioActivationCount)
        assertEquals(listOf("session-1"), f.session.closed)
        assertEquals(RealtimeConnectionState.READY, f.manager.currentState.connectionState)
        assertEquals(RealtimeReason.Failure(failure), f.manager.currentState.reason)

        f.stream.confirmation = CompletableDeferred()
        val restart = async { f.manager.startGeneration(local, RealtimeContext("retry")) }
        runCurrent()
        val nextRemote = RemoteStream("room-2", "bot")
        render.setRemoteStream(nextRemote)
        f.stream.confirmation.complete(Unit)
        runCurrent()
        lateFrame(704, 1280)
        runCurrent()
        assertFalse(restart.isCompleted)
        rtc.emitRemoteVideoFrame(nextRemote, 704, 1280)
        restart.await()
        assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        assertEquals(1, f.errors.size)
        assertEquals(2, f.session.count)
        f.manager.close()
    }

    @Test fun `local stream startup times out while opening a session and the next request waits for rollback`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val logs = mutableListOf<String>()
        val timing = RealtimeTiming({ testScheduler.currentTime * 1_000_000 }, logs::add)
        val f = Fixture(dispatcher, timing = timing)
        f.listen()
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        val release = CompletableDeferred<Unit>()
        f.session.createBarrier = release

        try {
            val start = async { runCatching { f.manager.startGeneration(local, RealtimeContext("first")) } }
            runCurrent()
            advanceTimeBy(29_999)
            runCurrent()
            assertFalse(start.isCompleted)
            advanceTimeBy(1)
            runCurrent()
            assertTrue(start.isCompleted)
            val failure = start.await().exceptionOrNull() as XmaxError
            assertEquals(XmaxErrorCode.TIMEOUT, failure.code)
            assertEquals("Realtime generation startup timed out while creating the session.", failure.message)
            assertTrue(logs.single().contains("已耗时：30000.0 ms"))
            assertTrue(logs.single().contains("停留阶段：创建会话"))
            assertEquals(RealtimeConnectionState.CONNECTING, f.manager.currentState.connectionState)
            assertTrue(f.session.closed.isEmpty())

            f.stream.confirmation.complete(Unit)
            val retry = async { f.manager.startGeneration(local, RealtimeContext("retry")) }
            runCurrent()
            assertFalse(retry.isCompleted)
            assertEquals(0, f.session.count)

            release.complete(Unit)
            retry.await()
            assertEquals(listOf("session-1"), f.session.closed)
            assertEquals(listOf("retry"), f.stream.startedPrompts)
            assertEquals(listOf(failure), f.errors)
            assertEquals("session-2", f.manager.currentState.sessionId)
            assertEquals(RealtimeConnectionState.GENERATING, f.manager.currentState.connectionState)
        } finally {
            release.complete(Unit)
            f.manager.close()
        }
    }

    @Test fun `a request waiting for previous startup cleanup has its own 30-second deadline`() = runTest {
        val f = Fixture(StandardTestDispatcher(testScheduler))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        val release = CompletableDeferred<Unit>()
        f.session.createBarrier = release

        try {
            val first = async { f.manager.startGeneration(local, RealtimeContext("first")) }
            runCurrent()
            val queued = async { runCatching { f.manager.startGeneration(local, RealtimeContext("queued")) } }
            runCurrent()
            advanceTimeBy(29_999)
            runCurrent()
            assertFalse(queued.isCompleted)
            advanceTimeBy(1)
            runCurrent()
            assertTrue(queued.isCompleted)
            val failure = queued.await().exceptionOrNull() as XmaxError
            assertEquals(XmaxErrorCode.TIMEOUT, failure.code)
            assertEquals(
                "Realtime generation startup timed out while waiting for the previous request to finish cleanup.",
                failure.message,
            )
            assertFalse(first.isCompleted)

            f.stream.confirmation.complete(Unit)
            val retry = async { f.manager.startGeneration(local, RealtimeContext("retry")) }
            runCurrent()
            assertFalse(retry.isCompleted)
            release.complete(Unit)
            first.join()
            retry.await()
            assertTrue(first.isCancelled)
            assertEquals(listOf("session-1"), f.session.closed)
            assertEquals(listOf("retry"), f.stream.startedPrompts)
        } finally {
            release.complete(Unit)
            f.manager.close()
        }
    }

    @Test fun `timed out condition update describes the pending update and retains the active task`() = runTest {
        val logs = mutableListOf<String>()
        val timing = RealtimeTiming({ testScheduler.currentTime * 1_000_000 }, logs::add)
        val f = Fixture(StandardTestDispatcher(testScheduler), timing = timing)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        val active = f.manager.currentState
        val release = CompletableDeferred<Unit>()
        f.stream.updateBarrier = release

        try {
            val update = async { runCatching { f.manager.startGeneration(RealtimeContext("update")) } }
            advanceTimeBy(30_000)
            runCurrent()
            assertTrue(update.isCompleted)
            val failure = update.await().exceptionOrNull() as XmaxError
            assertEquals(XmaxErrorCode.TIMEOUT, failure.code)
            assertEquals("Realtime generation timed out while updating the generation conditions.", failure.message)
            assertEquals(active, f.manager.currentState)
            assertEquals(1, logs.size)

            release.complete(Unit)
            f.manager.startGeneration(RealtimeContext("retry"))
            assertEquals(active.taskId, f.manager.currentState.taskId)
            assertEquals(listOf("update", "retry"), f.stream.updatedPrompts)
        } finally {
            release.complete(Unit)
            f.manager.close()
        }
    }

    @Test fun `registering and clearing frame listener never start media or create a connection`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val frames = ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher(dispatcher)
        val f = Fixture(dispatcher, frames = frames)
        val manager = f.manager
        manager.setRemoteMediaFrameListener { }
        manager.setRemoteMediaFrameListener(null)
        manager.close()
        assertEquals(0, f.media.cameraStartCount)
        assertEquals(0, f.session.count)
    }

    @Test fun `timing reports new startups and skips updates and cancellation`() = runTest {
        val logs = mutableListOf<String>()
        val f = Fixture(StandardTestDispatcher(testScheduler), timing = RealtimeTiming({ testScheduler.currentTime * 1_000_000 }, logs::add))
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.stream.confirmation.complete(Unit)
        f.manager.startGeneration(local, RealtimeContext("first"))
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("创建会话"))
        f.manager.startGeneration(RealtimeContext("updated"))
        assertEquals(1, logs.size)
        f.manager.disconnect()
        f.manager.startGeneration(local, RealtimeContext("second"))
        assertEquals(2, logs.size)
        assertTrue(logs.last().contains("创建会话"))
        f.manager.disconnect()
        f.stream.confirmation = CompletableDeferred()
        val cancelled = async { f.manager.startGeneration(local, RealtimeContext("cancelled")) }
        runCurrent()
        f.manager.disconnect()
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertEquals(2, logs.size)
        f.manager.close()
    }

    @Test fun `public frame listener survives disconnect and close`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val frameScheduler = kotlinx.coroutines.test.TestCoroutineScheduler()
        val rtc = ai.xmax.sdk.stream.room.RtcManagingStub()
        val frames = ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher(StandardTestDispatcher(frameScheduler))
        val render = ai.xmax.sdk.render.RenderController(rtc, renderDispatcher = dispatcher,
            frameDispatcher = frames)
        val f = Fixture(dispatcher, render, frames = frames)
        val local = f.manager.createLocalCameraStream(format, frontCamera)
        f.manager.connect(local)
        val received = mutableListOf<Long>()
        f.manager.setRemoteMediaFrameListener { received += it.presentationTimeUs }
        val stream = ai.xmax.sdk.foundation.rtc.RemoteStream("room", "bot")
        val frame = object : ai.xmax.sdk.foundation.rtc.RtcRemoteVideoFrame {
            override val width = 2
            override val height = 2
            override fun copy() = RealtimeVideoFrame(2, 2, 42, null, 0, ByteArray(4), ByteArray(1), ByteArray(1))
        }
        render.setRemoteStream(stream)
        val old = rtc.captureRemoteVideoSink(stream)!!
        old.onFrame(frame)
        f.manager.disconnect()
        frameScheduler.runCurrent()
        assertTrue(received.isEmpty())
        render.setRemoteStream(stream)
        old.onFrame(frame)
        rtc.captureRemoteVideoSink(stream)!!.onFrame(frame)
        frameScheduler.runCurrent()
        assertEquals(listOf(42L), received)
        rtc.captureRemoteVideoSink(stream)!!.onFrame(frame)
        f.manager.close()
        render.setRemoteStream(stream)
        rtc.captureRemoteVideoSink(stream)!!.onFrame(frame)
        frameScheduler.runCurrent()
        assertEquals(listOf(42L, 42L), received)
        render.setRemoteStream(null)
    }

    private class Fixture(
        dispatcher: CoroutineDispatcher,
        frameGate: RenderControlling? = null,
        timing: RealtimeTiming = RealtimeTiming(),
        frames: ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher = ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher(),
        qualityNow: () -> Long = { System.nanoTime() / 1_000_000 },
        qualityHistory: QualityHistory = QualityHistory(),
        mediaService: MediaServicing = MediaService(),
        configuration: RealtimeConfiguration = RealtimeConfiguration(),
    ) {
        val media = MediaStub(mediaService)
        val stream = StreamStub(qualityHistory, qualityNow)
        val render = object : RenderControlling by (frameGate ?: RenderStub(frames)) {
            // JVM tests exercise the real frame gate; Android view/trajectory binding has device tests.
            override fun registerRemoteTrack(track: RealtimeVideoTrack, resolvedMediaSize: VideoSize, interactionListener: (InteractionFrame) -> Unit) = Unit
        }
        val session = SessionStub()
        val errors = mutableListOf<XmaxError>()
        val components = managerComponents(media, stream, render, session, dispatcher,
            timing = timing, callbacks = RealtimeCallbacks(dispatcher, frames), mediaService = mediaService)
        val manager = XmaxRealtimeManager(
            configuration,
            components,
            dispatcher,
            qualityNow = qualityNow,
        )
        init { stream.onStop = { render.setRemoteStream(null) } }
        suspend fun listen() {
            manager.setStateListener { state ->
                (state.reason as? RealtimeReason.Failure)?.let { errors += it.error }
            }
        }
    }
    companion object { val format = RealtimeVideoFormat(704, 1280, 24) }
}

private fun managerComponents(
    media: MediaControlling,
    stream: StreamControlling,
    render: RenderControlling,
    session: RealtimeSessionServicing,
    dispatcher: CoroutineDispatcher,
    timing: RealtimeTiming = RealtimeTiming(),
    callbacks: RealtimeCallbacks = RealtimeCallbacks(dispatcher),
    mediaService: MediaServicing = MediaService(),
) = XmaxRealtimeFactory.assemble(
    connectionManager = XmaxRealtimeConnectionManager(session, media, render, stream, ai.xmax.sdk.stream.room.RtcManagingStub(), mediaService),
    generationManager = XmaxRealtimeGenerationManager(media, stream, render),
    errorManager = XmaxRealtimeErrorManager(dispatcher),
    mediaController = media,
    renderController = render,
    streamController = stream,
    mediaService = mediaService,
    timing = timing,
    callbacks = callbacks,
    dispatcher = dispatcher,
)

private class SessionStub : RealtimeSessionServicing {
    var createBarrier: CompletableDeferred<Unit>? = null
    var createError: XmaxError? = null
    var failure: RealtimeSessionHeartbeatFailureHandler? = null
    var heartbeatJob: Job? = null
    val heartbeatCalls = mutableListOf<Pair<String, Int>>()
    var count = 0
    val closed = mutableListOf<String>()
    var requestedModelId: String? = null
        private set
    override suspend fun createSession(modelId: String): RealtimeSession {
        requestedModelId = modelId
        createError?.let { throw it }
        withContext(NonCancellable) { createBarrier?.await() }
        return RealtimeSession("session-${++count}", userId = "local", status = "ACTIVE", closeReason = null, connection = RealtimeSessionConnection(agoraRoomJoinConfiguration("room-$count", "local", "token"), "bot"))
    }
    override fun startHeartbeat(
        sessionId: String,
        firstHeartbeatGraceSeconds: Int,
        onRenewed: (RealtimeSession) -> Unit,
        onFailure: RealtimeSessionHeartbeatFailureHandler,
    ) {
        failure = onFailure
        heartbeatCalls += sessionId to firstHeartbeatGraceSeconds
    }
    override suspend fun stopHeartbeat() { heartbeatJob?.cancelAndJoin(); heartbeatJob = null }
    override suspend fun closeSession(sessionId: String) { currentCoroutineContext().ensureActive(); closed += sessionId }
}
/**
 * Provides in-memory media tracks for realtime manager tests.
 *
 * @property mediaService The service validating camera dimensions for the model under test.
 */
private class MediaStub(
    private val mediaService: MediaServicing = MediaService(),
) : MediaControlling {
    override val localAudioVolume: Float get() = volume
    var imageFormat = RealtimeVideoFormat(704, 1280, 24)
    override var isLocalVideo = false
    override var isLocalImage = false
    var interactionFormat: RealtimeVideoFormat? = null
    override var currentTrack: RealtimeVideoTrack? = null
    override val currentVideoFormat get() = currentTrack?.videoFormat
    override var hasAudio = false
    override var cameraWarmupMs = 0L
    override var networkVideoReference: RealtimeReferenceVideo? = null
    override var networkVideoFinishHandler: (() -> Unit)? = null
    override suspend fun createNetworkVideoStream(uri: Uri, videoFormat: RealtimeVideoFormat, sampleMethod: RealtimeVideoSampleMethod, onFinish: (() -> Unit)?) = error("unused")
    override var isExternalVideo = false
    var microphoneStartCount = 0
    var microphoneStopCount = 0
    var muted = false
    val muteChanges = mutableListOf<Boolean>()
    var volume = 0.45f
    var volumeAtStart = 0.45f
    var volumeError: XmaxError? = null
    var createError: XmaxError? = null
    var registeredCameraPreviewReadyListener: RealtimeCameraPreviewReadyListener? = null
    var reportPreviewReadyOnCreate = true
    var cameraRotationAtCreation: RealtimeCameraRotation? = null
    var cameraRotationUpdate: RealtimeCameraRotation? = null
    var cameraStartCount = 0
    var cameraStartBarrier: CompletableDeferred<Unit>? = null
    var stopBarrier: CompletableDeferred<Unit>? = null
    var onStop: () -> Unit = {}
    override fun setCameraPreviewReadyListener(listener: RealtimeCameraPreviewReadyListener?) {
        registeredCameraPreviewReadyListener = listener
    }
    override suspend fun createLocalCameraStream(
        videoFormat: RealtimeVideoFormat,
        camera: RealtimeCamera?,
        microphone: RealtimeMicrophone,
        rotation: RealtimeCameraRotation,
        mirror: Boolean?,
        warmupMs: Long,
    ): RealtimeMediaStream {
        cameraStartBarrier?.await()
        createError?.let { throw it }
        cameraStartCount++
        cameraRotationAtCreation = rotation
        cameraWarmupMs = warmupMs
        volumeAtStart = volume
        hasAudio = microphone != RealtimeMicrophone.Disabled
        val track = RealtimeVideoTrack("local", videoFormat)
        track.updateCameraDevice(resolveCamera(camera ?: RealtimeCamera.Position(CameraPosition.FRONT)))
        currentTrack = track
        if (reportPreviewReadyOnCreate) {
            registeredCameraPreviewReadyListener?.onCameraPreviewReady()
        }
        return RealtimeMediaStream("local", track)
    }
    override suspend fun setCameraRotation(
        rotation: RealtimeCameraRotation,
    ) {
        cameraRotationUpdate = rotation
    }

    override suspend fun startMicrophoneCapture() {
        if (hasAudio) microphoneStartCount += 1
    }
    override suspend fun updateCameraFormat(videoFormat: RealtimeVideoFormat) {
        mediaService.resolveMediaSize(
            VideoSize(videoFormat.width, videoFormat.height), RealtimeMediaSource.CAMERA,
        )
        createError?.let { throw it }
        currentTrack!!.updateVideoFormat(videoFormat)
    }
    override suspend fun stopMicrophoneCapture() {
        if (hasAudio) microphoneStopCount += 1
    }
    override suspend fun createLocalImageStream(
        imageData: ByteArray,
    ): RealtimeMediaStream {
        createError?.let { throw it }
        hasAudio = false
        val track = RealtimeVideoTrack(
            "local",
            imageFormat,
        )
        currentTrack = track
        return RealtimeMediaStream("local", track)
    }
    override suspend fun createLocalImageStream(bitmap: Bitmap) = error("unused")
    override suspend fun createLocalImageStream(uri: Uri) = error("unused")
    override suspend fun createLocalVideoStream(uri: Uri) = error("unused")
    override suspend fun stopLocalCameraStream() { currentTrack = null; hasAudio = false }
    override suspend fun stopLocalImageStream() { currentTrack = null; hasAudio = false }
    override suspend fun createExternalVideoStream(source: RealtimeExternalVideoSource, videoFormat: RealtimeVideoFormat?): RealtimeMediaStream {
        isExternalVideo = true
        hasAudio = source.hasAudio
        currentTrack = RealtimeVideoTrack("external", videoFormat ?: source.videoFormat)
        return RealtimeMediaStream("local", currentTrack)
    }
    override suspend fun replaceExternalVideoStream(
        videoFormat: RealtimeVideoFormat?,
        targetSource: suspend () -> RealtimeExternalVideoSource,
    ): RealtimeMediaStream {
        currentTrack = null
        return createExternalVideoStream(targetSource(), videoFormat)
    }
    override suspend fun stopExternalVideoStream() = Unit
    override suspend fun stopLocalVideoStream() = Unit
    override suspend fun stopLocalStream() {
        stopBarrier?.await()
        currentTrack = null
        cameraWarmupMs = 0L
        onStop()
    }
    override suspend fun setLocalAudioPreviewMuted(muted: Boolean) { this.muted = muted; muteChanges += muted }
    override suspend fun setLocalAudioVolume(volume: Float) { volumeError?.let { throw it }; this.volume = volume }
    private val cameras = listOf(
        CameraDevice("front", "Front camera", CameraPosition.FRONT, isExternal = false),
        CameraDevice("back", "Rear camera", CameraPosition.BACK, isExternal = false),
        CameraDevice("usb", "External camera", null, isExternal = true),
    )
    val cameraSelections = mutableListOf<RealtimeCamera>()
    val microphoneDeviceSelections = mutableListOf<String?>()
    override suspend fun switchCamera(selection: RealtimeCamera): RealtimeMediaStream {
        cameraSelections += selection
        currentTrack!!.updateCameraDevice(resolveCamera(selection))
        return RealtimeMediaStream("local", currentTrack)
    }
    private fun resolveCamera(selection: RealtimeCamera): CameraDevice = when (selection) {
        is RealtimeCamera.Device -> cameras.first { it.id == selection.id }
        is RealtimeCamera.Position -> cameras.first { it.position == selection.position }
    }
    override suspend fun switchMicrophone(deviceId: String?) {
        microphoneDeviceSelections += deviceId
    }
    override fun owns(stream: RealtimeMediaStream) = stream.videoTrack === currentTrack
    override suspend fun startInteraction(taskId: String, videoFormat: RealtimeVideoFormat) {
        interactionFormat = videoFormat
    }
    override suspend fun stopInteraction() = Unit
    override fun submitInteraction(frame: InteractionFrame) = Unit
}
private class StreamStub(
    history: QualityHistory = QualityHistory(),
    now: () -> Long = { System.nanoTime() / 1_000_000 },
) : StreamControllingStub(history, now) {
    var encoderError: Throwable? = null
    val startedPadding = mutableListOf<Boolean>()
    val updatedPadding = mutableListOf<Boolean>()
    val updatedFormats = mutableListOf<RealtimeVideoFormat>()
    var adaptiveListener: ((RealtimeNetworkQuality) -> Unit)? = null
    val encoderFormats = mutableListOf<RealtimeVideoFormat>()
    val startedFormats = mutableListOf<RealtimeVideoFormat>()
    val startedTargets = mutableListOf<RealtimeVideoFormat?>()
    val downlinkUpdates = mutableListOf<RealtimeVideoFormat>()
    var downlinkBarrier: CompletableDeferred<Unit>? = null
    var downlinkError: Throwable? = null
    var onStop: () -> Unit = {}
    var audioActivationCount = 0
    var confirmation = CompletableDeferred<Unit>()
    var updateError: XmaxError? = null
    var updateBarrier: CompletableDeferred<Unit>? = null
    val startedPrompts = mutableListOf<String?>()
    val startedContexts = mutableListOf<RealtimeContext>()
    val startedFaceRestorations = mutableListOf<Boolean>()
    val updatedPrompts = mutableListOf<String?>()
    var volume = 1f
    override val remoteAudioVolume: Float get() = volume
    var volumeError: XmaxError? = null
    val localPublicationSelections = mutableListOf<Boolean>()
    var networkFinishHandler: (() -> Unit)? = null
    val localAudioSelections = mutableListOf<Boolean>()
    val republishedAudio = mutableListOf<Boolean>()
    var registeredNetworkQualityListener: RealtimeNetworkQualityListener? = null
    var registeredPerformanceAlarmListener: RealtimePerformanceAlarmListener? = null
    var registeredUplinkStatisticsListener: UplinkVideoStatisticsListener? = null
    var registeredDownlinkStatisticsListener: DownlinkVideoStatisticsListener? = null
    override fun setVideoEncoderConfig(videoFormat: RealtimeVideoFormat) {
        encoderError?.let { throw it }
        encoderFormats += videoFormat
    }
    override fun setAdaptiveQualityListener(listener: ((RealtimeNetworkQuality) -> Unit)?) { adaptiveListener = listener }
    override fun setUplinkVideoStatisticsListener(listener: UplinkVideoStatisticsListener?) {
        registeredUplinkStatisticsListener = listener
    }
    override fun setDownlinkVideoStatisticsListener(listener: DownlinkVideoStatisticsListener?) {
        registeredDownlinkStatisticsListener = listener
    }
    override fun setNetworkQualityListener(listener: RealtimeNetworkQualityListener?) {
        registeredNetworkQualityListener = listener
    }
    override fun setPerformanceAlarmListener(listener: RealtimePerformanceAlarmListener?) {
        registeredPerformanceAlarmListener = listener
    }
    override fun setRemoteAudioVolume(volume: Float) { volumeError?.let { throw it }; this.volume = kotlin.math.round(volume * 100f) / 100f }
    override suspend fun connect(
        connection: RealtimeSessionConnection,
        includeLocalAudio: Boolean,
        publishLocalMedia: Boolean,
        beforePublish: suspend () -> Unit,
        ensureActive: () -> Unit,
    ) {
        if (publishLocalMedia) beforePublish()
        ensureActive()
        localPublicationSelections += publishLocalMedia
        localAudioSelections += includeLocalAudio
        if (publishLocalMedia) super.publishLocalStream(includeLocalAudio)
    }
    override suspend fun publishLocalStream(includeAudio: Boolean) {
        super.publishLocalStream(includeAudio)
        republishedAudio += includeAudio
    }
    override suspend fun disconnect() { unpublishLocalStream() }
    override fun pushLocalVideoFrame(frame: VideoFrame) = Unit
    override fun pushLocalAudioFrame(frame: AudioFrame) = Unit
    override suspend fun updateDownlinkVideoResolution(
        taskId: String,
        targetVideoFormat: RealtimeVideoFormat,
        ensureActive: () -> Unit,
    ) {
        downlinkError?.let { throw it }
        downlinkBarrier?.await()
        ensureActive()
        downlinkUpdates += targetVideoFormat
    }

    override suspend fun beginGeneration(
        taskId: String,
        videoFormat: RealtimeVideoFormat,
        context: RealtimeContext,
        faceRestoration: Boolean,
        targetVideoFormat: RealtimeVideoFormat?,
        paddingContain: Boolean,
    ): Deferred<Unit> {
        startedFormats += videoFormat
        startedPadding += paddingContain
        startedTargets += targetVideoFormat
        startedPrompts += context.prompt
        startedContexts += context
        startedFaceRestorations += faceRestoration
        val timing = currentCoroutineContext()[RealtimeTiming.Attempt]
        timing?.recordStage(RealtimeTiming.Stage.SUBMIT_START)
        timing?.recordStage(RealtimeTiming.Stage.WAIT_REMOTE_STREAM)
        return confirmation
    }
    override fun activateNetworkVideoCompletion(onFinish: (() -> Unit)?) { networkFinishHandler = onFinish }
    override fun activateRemoteAudio() { audioActivationCount++ }
    override suspend fun updateGeneration(
        taskId: String,
        videoFormat: RealtimeVideoFormat,
        context: RealtimeContext,
        faceRestoration: Boolean,
        paddingContain: Boolean,
    ) {
        updateError?.let { throw it }
        updatedFormats += videoFormat
        updatedPadding += paddingContain
        updatedPrompts += context.prompt
        withContext(NonCancellable) { updateBarrier?.await() }
    }
    override suspend fun stopGeneration(taskId: String) { onStop() }
    override suspend fun sendTracks(taskId: String, points: List<RealtimePoint>) = Unit
}
private class RenderStub(
    private val frames: ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher = ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher(),
) : RenderControlling {
    override fun setRemoteMediaFrameListener(listener: RealtimeMediaFrameListener?) { frames.setListener(listener) }
    override fun setRemoteStream(stream: RemoteStream?) = Unit
    override fun registerRemoteTrack(track: RealtimeVideoTrack, resolvedMediaSize: VideoSize, interactionListener: (InteractionFrame) -> Unit) = Unit
    override suspend fun waitUntilRemoteFrameReady() = Unit
    override suspend fun resetRemoteTrack(track: RealtimeVideoTrack?) = Unit
}
