//
//  ExternalVideoLifecycleTest.kt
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
import ai.xmax.sdk.foundation.permissions.PermissionManaging
import ai.xmax.sdk.media.MediaController
import ai.xmax.sdk.media.camera.CameraController
import ai.xmax.sdk.media.camera.FakeCameraCapture
import ai.xmax.sdk.media.camera.FakeMicrophoneCapture
import ai.xmax.sdk.service.media.MediaService
import android.widget.FrameLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Verifies external media binding lifetimes with the production media controller.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExternalVideoLifecycleTest {

    /**
     * Verifies stopping an external source invalidates its sink before creating the next stream.
     */
    @Test fun stoppingExternalVideoInvalidatesPreviousSink() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val service = MediaService()
        val frames = mutableListOf<VideoFrame>()
        val errors = mutableListOf<XmaxError>()
        val external = ExternalVideoController(service, frames::add, {}, errors::add)
        val controller = MediaController(CameraController(FakeCameraCapture(), FakeMicrophoneCapture(), object : PermissionManaging {
            override suspend fun ensureCameraPermission() = error("No camera expected")
            override suspend fun ensureMicrophonePermission() = error("No microphone expected")
        }, service), externalController = external)
        try {
            val source = Source()
            controller.createExternalVideoStream(source, null)
            val oldSink = checkNotNull(source.sink)
            controller.stopExternalVideoStream()
            assertEquals(1, source.stops)
            assertFalse(oldSink.isRequestingFrames)

            val stream = controller.createExternalVideoStream(Source(), null)
            assertTrue(controller.owns(stream))
            oldSink.pushVideo(ByteArray(1080 * 1920 * 4), 1)
            oldSink.reportError(IllegalStateException("late"))
            assertTrue(frames.isEmpty())
            assertTrue(errors.isEmpty())
        } finally {
            controller.stopLocalStream()
            Dispatchers.resetMain()
        }
    }

    private class Source : RealtimeExternalVideoSource {
        override val videoFormat = RealtimeVideoFormat(1080, 1920, 30)
        override val hasAudio = true
        var sink: RealtimeExternalFrameSink? = null
        var stops = 0
        override suspend fun start(sink: RealtimeExternalFrameSink) { this.sink = sink }
        override suspend fun stop() { stops++ }
        override fun attachPreview(container: FrameLayout, contentMode: VideoContentMode) = Unit
        override fun detachPreview(container: FrameLayout) = Unit
        override fun setPreviewAudio(volume: Float, muted: Boolean) = Unit
    }
}
