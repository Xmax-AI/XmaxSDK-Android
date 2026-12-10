//
//  VeRtcGenerationFramesTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoFormat
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoFramePlane
import ai.xmax.sdk.VideoPixelFormat
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import com.ss.bytertc.engine.data.VideoRotation
import com.ss.bytertc.engine.video.IVideoFrame
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies SEI for VeRTC local video and first-frame confirmation.
 */
class VeRtcGenerationFramesTest {

    /**
     * Attaches the task and increasing frame IDs to local submissions.
     */
    @Test
    fun sendsTaskSeiForLocalVideo() {
        val frames = VeRtcGenerationFrames()
        assertNull(submittedSei(frames))
        frames.setTask("task-first?os=android", usesLocalFrames = true)
        assertEquals("task-first?os=android&frameId=0", submittedSei(frames)?.decodeToString())
        assertEquals("task-first?os=android&frameId=1", submittedSei(frames)?.decodeToString())

        frames.setTask("task-second?os=android", usesLocalFrames = true)
        assertEquals("task-second?os=android&frameId=0", submittedSei(frames)?.decodeToString())
        frames.setTask(null, usesLocalFrames = false)
        assertNull(submittedSei(frames))
    }

    /**
     * Exposes the same identity on accepted local frames and decoded result frames.
     */
    @Test
    fun matchesLocalAndDecodedFrameIds() {
        val sink = LocalFrames()
        val frames = VeRtcGenerationFrames().apply { localVideoFrameSink = sink }
        frames.setTask("task-local?os=android", usesLocalFrames = true)
        val pixels = byteArrayOf(1, 2, 9, 3, 4)
        val frame = localFrame(pixels)
        var returnedSei: ByteBuffer? = null
        frames.pushLocalFrame(frame, null) { payload ->
            val input = VeRtcVideoConverter.convertFrame(frame, payload)
            assertTrue(input.seiData.isDirect)
            returnedSei = input.seiData
            true
        }

        pixels.fill(0)
        val (local, metadata) = sink.frames.single()
        val result = decodedFrame(checkNotNull(returnedSei))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), ByteArray(4).also { local.yData.get(it) })
        assertEquals(frame.timestampUs, local.presentationTimeUs)
        assertEquals(RtcVideoFrameMetadata("task-local?os=android", 0L), metadata)
        assertEquals(metadata, result.generationMetadata)
        assertTrue(frames.matchesFirstFrame(result.generationMetadata))
        assertEquals(0, returnedSei?.position())
    }

    /**
     * Drops local callbacks when submission fails or the active task has changed.
     */
    @Test
    fun skipsRejectedAndSupersededSubmissions() {
        val sink = LocalFrames()
        val frames = VeRtcGenerationFrames().apply { localVideoFrameSink = sink }
        frames.setTask("task-first?os=android", usesLocalFrames = true)
        frames.pushLocalFrame(localFrame(), null) { false }
        assertTrue(sink.frames.isEmpty())

        frames.pushLocalFrame(localFrame(), null) {
            frames.setTask("task-second?os=android", usesLocalFrames = true)
            true
        }
        assertTrue(sink.frames.isEmpty())

        frames.pushLocalFrame(localFrame(), null) { true }
        assertEquals(RtcVideoFrameMetadata("task-second?os=android", 0L), sink.frames.single().second)
    }

    /**
     * Preserves the local I420 callback layout for semiplanar and RGBA inputs.
     */
    @Test
    fun deliversOwnedI420ForSemiplanarAndRgbaInputs() {
        val sink = LocalFrames()
        val frames = VeRtcGenerationFrames().apply { localVideoFrameSink = sink }
        frames.setTask("task-local", usesLocalFrames = true)
        val nv21 = VideoFrame(
            VideoFormat(2, 2, VideoPixelFormat.NV21),
            100L,
            listOf(
                VideoFramePlane(byteArrayOf(1, 2, 3, 4), 2),
                VideoFramePlane(byteArrayOf(42, 17), 2),
            ),
        )
        val rgba = VideoFrame(
            VideoFormat(2, 2, VideoPixelFormat.RGBA),
            200L,
            listOf(
                VideoFramePlane(
                    ByteArray(16) { index -> if (index % 4 == 0) 0xff.toByte() else 0 },
                    8,
                ),
            ),
        )

        frames.pushLocalFrame(nv21, null) { true }
        frames.pushLocalFrame(rgba, null) { true }

        val semiplanar = sink.frames[0].first
        val packed = sink.frames[1].first
        assertEquals(17, semiplanar.uData.get(0).toInt())
        assertEquals(42, semiplanar.vData.get(0).toInt())
        assertEquals(82, packed.yData.get(0).toInt())
        assertEquals(90, packed.uData.get(0).toInt())
        assertEquals(240, packed.vData.get(0).toInt() and 0xff)
    }

    /**
     * Requires the active task ID on the decoded frame and ignores the returned frame number.
     */
    @Test
    fun confirmsOnlyTheCurrentTask() {
        val frames = VeRtcGenerationFrames()
        frames.setTask("task-first?os=android", usesLocalFrames = true)

        assertFalse(frames.matchesFirstFrame(null))
        assertFalse(frames.matchesFirstFrame(decode("task-invalid id")))
        assertTrue(frames.matchesFirstFrame(decode("task-first?os=ios&frameId=19")))

        frames.setTask("task-second?os=android", usesLocalFrames = true)
        assertFalse(frames.matchesFirstFrame(decode("task-first?frameId=0")))
        assertTrue(frames.matchesFirstFrame(decode("task-second")))
        frames.setTask(null, usesLocalFrames = false)
        assertFalse(frames.matchesFirstFrame(decode("task-second")))
    }

    /**
     * Checks the task on server-sourced results even when there is no local video to tag.
     */
    @Test
    fun confirmsServerSourcedResultsUsingSei() {
        val frames = VeRtcGenerationFrames()
        frames.setTask("task-server?os=android", usesLocalFrames = false)

        assertNull(submittedSei(frames))
        assertFalse(frames.matchesFirstFrame(null))
        assertTrue(frames.matchesFirstFrame(decode("task-server")))
    }

    /**
     * Returns the bytes attached to a successfully submitted frame.
     *
     * @param frames The task accepting the new frame.
     * @return The submitted SEI or null if absent.
     */
    private fun submittedSei(
        frames: VeRtcGenerationFrames,
    ): ByteArray? {
        var payload: ByteArray? = null
        frames.pushLocalFrame(localFrame(), null) {
            payload = it
            true
        }
        return payload
    }

    /**
     * Creates a local I420 input with padding between its luma rows.
     *
     * @param pixels The luma pixels borrowed during frame submission.
     * @return The local frame for testing the callback copy.
     */
    private fun localFrame(
        pixels: ByteArray = ByteArray(5),
    ): VideoFrame = VideoFrame(
        VideoFormat(2, 2, VideoPixelFormat.I420),
        12_345L,
        listOf(
            VideoFramePlane(pixels, stride = 3, copyData = false),
            VideoFramePlane(byteArrayOf(128.toByte()), 1),
            VideoFramePlane(byteArrayOf(128.toByte()), 1),
        ),
    )

    /**
     * Wraps a decoded VeRTC frame exposing a borrowed SEI buffer.
     *
     * @param payload The SEI returned by the native frame.
     * @return The SDK's borrowed frame view.
     */
    private fun decodedFrame(
        payload: ByteBuffer,
    ): VeRtcRemoteVideoFrame {
        val frame = Proxy.newProxyInstance(
            IVideoFrame::class.java.classLoader,
            arrayOf(IVideoFrame::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "width", "height" -> 2
                "rotation" -> VideoRotation.fromId(0)
                "seiData" -> payload
                else -> error("Unexpected frame method: $method")
            }
        } as IVideoFrame
        return VeRtcRemoteVideoFrame(frame)
    }

    /**
     * Decodes the SEI received on a result frame.
     *
     * @param value The payload text.
     * @return Its generation metadata, if valid.
     */
    private fun decode(
        value: String,
    ): RtcVideoFrameMetadata? = RtcVideoFrameMetadata.decode(ByteBuffer.wrap(value.encodeToByteArray()))

    /**
     * Records local frames accepted by the task and listener binding.
     */
    private class LocalFrames : RtcLocalVideoFrameSink {

        /**
         * The task currently supplying local frames.
         */
        private var generation: Any? = null

        /**
         * The copied frames and their submitted identities.
         */
        val frames = mutableListOf<Pair<RealtimeVideoFrame, RtcVideoFrameMetadata>>()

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
            assertTrue(this.generation === generation)
            assertEquals(1L, listenerVersion)
            frames += frame to metadata
        }
    }
}
