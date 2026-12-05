//
//  AgoraRtcVideoConverterTest.kt
//  XmaxSDK
//  Repo: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/WengYuehTing
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.*
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import io.agora.rtc2.Constants
import io.agora.rtc2.video.AgoraVideoFrame
import io.agora.rtc2.video.VideoCanvas
import io.agora.rtc2.video.VideoEncoderConfiguration
import org.junit.Assert.*
import org.junit.Test

class AgoraRtcVideoConverterTest {
    @Test
    fun `encoder preserves supplied frame orientation and encoding budget`() {
        val configuration = VideoEncodingConfiguration(1024, 1920, 30, 100, 2000)
        val result = AgoraRtcVideoConverter.makeEncoderConfiguration(configuration)

        assertEquals(VideoEncoderConfiguration.MIRROR_MODE_TYPE.MIRROR_MODE_DISABLED, result.mirrorMode)
        assertEquals(1024, result.dimensions.width)
        assertEquals(1920, result.dimensions.height)
        assertEquals(30, result.frameRate)
        assertEquals(100, result.minBitrate)
        assertEquals(2000, result.bitrate)
    }

    @Test
    fun `remote canvas preserves the source orientation and user identity`() {
        VideoContentMode.entries.forEach { mode ->
            val remote = AgoraRtcVideoConverter.makeCanvas(null, mode, uid = 123)

            assertEquals(Constants.VIDEO_MIRROR_MODE_DISABLED, remote.mirrorMode)
            assertEquals(AgoraRtcVideoConverter.convertRenderMode(mode), remote.renderMode)
            assertEquals(123, remote.uid)
        }
    }

    @Test fun `render modes preserve aspect ratio`() {
        assertEquals(VideoCanvas.RENDER_MODE_FIT, AgoraRtcVideoConverter.convertRenderMode(VideoContentMode.FIT))
        assertEquals(VideoCanvas.RENDER_MODE_HIDDEN, AgoraRtcVideoConverter.convertRenderMode(VideoContentMode.FILL))
    }

    @Test fun `NV12 plane ranges padding rotation and microseconds are converted`() {
        val frame = VideoFrame(VideoFormat(2, 2, VideoPixelFormat.NV12), 12_345, listOf(
            VideoFramePlane(byteArrayOf(99, 1, 2, 0, 3, 4, 0), 3, byteOffset = 1, byteLength = 6),
            VideoFramePlane(byteArrayOf(99, 5, 6), 2, byteOffset = 1, byteLength = 2),
        ), VideoRotation.ROTATION_90)
        val converted = AgoraRtcVideoConverter.convertFrame(frame)
        assertEquals(AgoraVideoFrame.FORMAT_NV21, converted.format)
        assertEquals(2, converted.stride)
        assertEquals(2, converted.height)
        assertEquals(12L, converted.timeStamp)
        assertEquals(90, converted.rotation)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 6, 5), converted.buf)
    }

    @Test fun `I420 remains planar and ARGB converts to RGBA`() {
        val planar = VideoFrame(VideoFormat(2, 2, VideoPixelFormat.I420), 0, listOf(
            VideoFramePlane(byteArrayOf(1, 2, 3, 4), 2),
            VideoFramePlane(byteArrayOf(5), 1), VideoFramePlane(byteArrayOf(6), 1),
        ))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), AgoraRtcVideoConverter.convertFrame(planar).buf)
        val packed = VideoFrame(VideoFormat(1, 1, VideoPixelFormat.ARGB), 0, listOf(
            VideoFramePlane(byteArrayOf(4, 3, 2, 1), 4),
        ))
        assertArrayEquals(byteArrayOf(3, 2, 1, 4), AgoraRtcVideoConverter.convertFrame(packed).buf)
    }

    @Test
    fun `I420 with shared storage and padded rows still packs its valid pixels`() {
        val bytes = byteArrayOf(1, 2, 0, 3, 4, 0, 5, 6)
        val frame = VideoFrame(
            format = VideoFormat(2, 2, VideoPixelFormat.I420),
            timestampUs = 0,
            planes = listOf(
                VideoFramePlane(bytes, stride = 3, byteLength = 6, copyData = false),
                VideoFramePlane(bytes, stride = 1, byteOffset = 6, byteLength = 1, copyData = false),
                VideoFramePlane(bytes, stride = 1, byteOffset = 7, byteLength = 1, copyData = false),
            ),
        )

        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), AgoraRtcVideoConverter.convertFrame(frame).buf)
    }

    @Test fun `invalid planes fail before native submission`() {
        val frame = VideoFrame(VideoFormat(2, 2, VideoPixelFormat.I420), 0, listOf(VideoFramePlane(ByteArray(4), 2)))
        assertThrows(IllegalArgumentException::class.java) { AgoraRtcVideoConverter.convertFrame(frame) }
        val short = VideoFrame(VideoFormat(2, 2, VideoPixelFormat.RGBA), 0, listOf(VideoFramePlane(ByteArray(4), 8)))
        assertThrows(IllegalArgumentException::class.java) { AgoraRtcVideoConverter.convertFrame(short) }
    }

    @Test
    fun `submitted camera pixels are retained independently with their original timestamp`() {
        val planar = VideoFrame(
            VideoFormat(2, 2, VideoPixelFormat.I420),
            12_345,
            listOf(
                VideoFramePlane(byteArrayOf(1, 2, 3, 4), 2),
                VideoFramePlane(byteArrayOf(5), 1),
                VideoFramePlane(byteArrayOf(6), 1),
            ),
            VideoRotation.ROTATION_90,
        )
        val submitted = AgoraRtcVideoConverter.convertFrame(planar)
        val retained = checkNotNull(AgoraRtcVideoConverter.copySubmittedFrame(submitted, planar.timestampUs))
        submitted.buf.fill(0)

        assertEquals(12_345L, retained.presentationTimeUs)
        assertEquals(90, retained.rotationDegrees)
        assertEquals(1, retained.yData.get(0).toInt())
        assertEquals(5, retained.uData.get(0).toInt())
        assertEquals(6, retained.vData.get(0).toInt())
    }

    @Test
    fun `callback copies chroma from NV21 and respects packed RGB channel order`() {
        val nv21 = AgoraVideoFrame().apply {
            format = AgoraVideoFrame.FORMAT_NV21
            stride = 2
            height = 2
            buf = byteArrayOf(1, 2, 3, 4, 50, 60)
        }
        val planar = checkNotNull(AgoraRtcVideoConverter.copySubmittedFrame(nv21, 0))
        assertEquals(60, planar.uData.get(0).toInt())
        assertEquals(50, planar.vData.get(0).toInt())
        val bgra = AgoraVideoFrame().apply {
            format = AgoraVideoFrame.FORMAT_BGRA
            stride = 1
            height = 1
            buf = byteArrayOf(0, 0, 255.toByte(), 0)
        }
        val red = checkNotNull(AgoraRtcVideoConverter.copySubmittedFrame(bgra, 0))
        assertEquals(82, red.yData.get(0).toInt() and 0xff)
        assertEquals(90, red.uData.get(0).toInt() and 0xff)
        assertEquals(240, red.vData.get(0).toInt() and 0xff)
    }

    @Test fun `encoder maps bitrate orientation and degradation preference`() {
        VideoEncodingConfiguration.EncoderPreference.entries.forEach { preference ->
            val config = AgoraRtcVideoConverter.makeEncoderConfiguration(VideoEncodingConfiguration(
                1024, 1920, 30, 100, 2000, preference,
            ))
            assertEquals(1024, config.dimensions.width)
            assertEquals(1920, config.dimensions.height)
            assertEquals(30, config.frameRate)
            assertEquals(100, config.minBitrate)
            assertEquals(2000, config.bitrate)
            assertEquals(VideoEncoderConfiguration.MIRROR_MODE_TYPE.MIRROR_MODE_DISABLED, config.mirrorMode)
            assertEquals(VideoEncoderConfiguration.ORIENTATION_MODE.ORIENTATION_MODE_FIXED_PORTRAIT, config.orientationMode)
            assertEquals(preference.name, config.degradationPrefer.name.removePrefix("MAINTAIN_").let {
                if (preference == VideoEncodingConfiguration.EncoderPreference.AUTO) it else config.degradationPrefer.name
            })
        }
    }
}
