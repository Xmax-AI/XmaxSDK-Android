//
//  AgoraGenerationTaskTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoFormat
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoFramePlane
import ai.xmax.sdk.VideoPixelFormat
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import io.agora.rtc2.video.AgoraVideoFrame
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that submitted Agora metadata and local video use the same identity.
 */
class AgoraGenerationTaskTest {
    /** Verifies consecutive capture frames are tagged and delivered with the same IDs. */
    @Test
    fun submitsFrameMetadataBeforeLocalDelivery() {
        val task = AgoraGenerationTask("task", usesLocalFrames = true)
        val sink = LocalFrames().apply { setGeneration(task) }
        val submitted = mutableListOf<AgoraGenerationFrameMetadata>()
        repeat(3) { index ->
            task.push(
                frame(index),
                sink,
            ) { nativeFrame ->
                assertEquals(index, sink.frames.size)
                submitted += metadata(nativeFrame)
                true
            }
        }

        assertEquals(listOf(0L, 1L, 2L), submitted.map { it.frameId })
        assertEquals(submitted, sink.frames.map { it.second })
        assertEquals(listOf(0, 1, 2), sink.frames.map { it.first.yData.get(0).toInt() })
    }

    /** Verifies numbering starts over for a new task even without a local listener. */
    @Test
    fun tagsEverySubmissionWithoutLocalListener() {
        val submitted = mutableListOf<AgoraGenerationFrameMetadata>()
        for (id in listOf("first", "second")) {
            val task = AgoraGenerationTask(id, usesLocalFrames = true)
            task.push(frame(1), null) { nativeFrame ->
                submitted += metadata(nativeFrame)
                true
            }
        }

        assertEquals(
            listOf(
                AgoraGenerationFrameMetadata("first", 0),
                AgoraGenerationFrameMetadata("second", 0),
            ),
            submitted,
        )
    }

    /** Verifies a failed native push does not expose an unsubmitted local frame. */
    @Test
    fun skipsLocalDeliveryForFailedSubmission() {
        val task = AgoraGenerationTask("task", usesLocalFrames = true)
        val sink = LocalFrames().apply { setGeneration(task) }
        task.push(frame(5), sink) { false }
        assertTrue(sink.frames.isEmpty())

        task.push(frame(6), sink) { nativeFrame ->
            assertEquals(AgoraGenerationFrameMetadata("task", 1), metadata(nativeFrame))
            true
        }
        assertEquals(AgoraGenerationFrameMetadata("task", 1), sink.frames.single().second)
        assertEquals(6, sink.frames.single().first.yData.get(0).toInt())
    }

    /** Decodes the exact payload present on a submitted Agora frame. */
    private fun metadata(
        frame: AgoraVideoFrame,
    ): AgoraGenerationFrameMetadata =
        checkNotNull(AgoraGenerationFrameMetadata.decode(ByteBuffer.wrap(frame.metadataBuffer)))

    /** Creates distinct pixels with the same timestamp in every submission. */
    private fun frame(
        y: Int,
    ): VideoFrame =
        VideoFrame(
            VideoFormat(2, 2, VideoPixelFormat.I420),
            12_345L,
            listOf(
                VideoFramePlane(ByteArray(4) { y.toByte() }, 2),
                VideoFramePlane(byteArrayOf(128.toByte()), 1),
                VideoFramePlane(byteArrayOf(128.toByte()), 1),
            ),
        )

    /** Records identities and owned pixels delivered for the current generation binding. */
    private class LocalFrames : RtcLocalVideoFrameSink {
        /** The frames delivered to the test listener. */
        val frames = mutableListOf<Pair<RealtimeVideoFrame, RtcVideoFrameMetadata>>()

        /** The current generation binding accepted by the listener. */
        private var generation: Any? = null

        override fun setGeneration(
            generation: Any?,
        ) {
            this.generation = generation
        }

        override fun listenerVersion(
            generation: Any,
        ): Long? = 1L.takeIf { this.generation === generation }

        override fun dispatchLocalVideo(
            generation: Any,
            listenerVersion: Long,
            frame: RealtimeVideoFrame,
            metadata: RtcVideoFrameMetadata,
        ) {
            if (listenerVersion(generation) == listenerVersion) {
                frames += frame to metadata
            }
        }
    }
}
