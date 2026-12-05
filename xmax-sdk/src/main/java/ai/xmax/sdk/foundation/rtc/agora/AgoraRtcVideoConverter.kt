//
//  AgoraRtcVideoConverter.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoPixelFormat
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import ai.xmax.sdk.foundation.rtc.media.contiguousI420Bytes
import android.view.View
import io.agora.rtc2.Constants
import io.agora.rtc2.video.AgoraVideoFrame
import io.agora.rtc2.video.VideoCanvas
import io.agora.rtc2.video.VideoEncoderConfiguration

/**
 * Converts between SDK and Agora video types.
 *
 * Output buffers support synchronous submission only.
 */
internal object AgoraRtcVideoConverter {

    /**
     * Creates an RTC video canvas for a view, user, and scaling mode.
     *
     * @param view The view to bind or unbind.
     * @param contentMode Aspect-preserving fit or fill scaling.
     * @param uid The numeric RTC user identifier; defaults to 0.
     * @return An RTC canvas with the requested view and scaling mode.
     */
    fun makeCanvas(
        view: View?,
        contentMode: VideoContentMode,
        uid: Int = 0,
    ): VideoCanvas =
        VideoCanvas(
            view,
            convertRenderMode(contentMode),
            uid,
        ).apply {
            mirrorMode = Constants.VIDEO_MIRROR_MODE_DISABLED
        }

    /**
     * Converts SDK fit or fill scaling to the RTC rendering mode.
     *
     * @param contentMode Aspect-preserving fit or fill scaling.
     * @return The RTC aspect-fit or aspect-fill mode.
     */
    fun convertRenderMode(
        contentMode: VideoContentMode,
    ): Int = when (contentMode) {
        VideoContentMode.FIT -> VideoCanvas.RENDER_MODE_FIT
        VideoContentMode.FILL -> VideoCanvas.RENDER_MODE_HIDDEN
    }

    /**
     * Supplies contiguous pixels and a millisecond timestamp for Agora array frames.
     *
     * @param frame The video frame to process, display, or submit.
     * @param seiData The metadata to attach to this submitted frame, if available.
     * @return A video frame matching RTC input requirements.
     */
    fun convertFrame(
        frame: VideoFrame,
        seiData: ByteArray? = null,
    ): AgoraVideoFrame {
        val width = frame.format.width
        val height = frame.format.height
        val pixel = frame.format.pixelFormat
        val expected = when (pixel) {
            VideoPixelFormat.I420 -> 3
            VideoPixelFormat.NV12, VideoPixelFormat.NV21 -> 2
            else -> 1
        }
        require(frame.planes.size == expected) { "Video frame requires $expected data planes" }

        return AgoraVideoFrame().apply {
            format = when (pixel) {
                VideoPixelFormat.I420 -> AgoraVideoFrame.FORMAT_I420
                VideoPixelFormat.NV12, VideoPixelFormat.NV21 -> AgoraVideoFrame.FORMAT_NV21
                VideoPixelFormat.BGRA -> AgoraVideoFrame.FORMAT_BGRA
                else -> AgoraVideoFrame.FORMAT_RGBA
            }
            buf = contiguousI420Bytes(frame) ?: packFrame(frame)
            stride = width
            this.height = height
            rotation = frame.rotation.degrees
            timeStamp = frame.timestampUs / 1_000L
            metadataBuffer = seiData
        }
    }

    /**
     * Copies the submitted pixels into an independently owned I420 callback frame.
     *
     * @param frame The packed frame accepted by Agora.
     * @param timestampUs The original presentation timestamp in microseconds.
     * @return The owned callback frame, or null for an unsupported layout.
     */
    fun copySubmittedFrame(
        frame: AgoraVideoFrame,
        timestampUs: Long,
    ): RealtimeVideoFrame? {
        val pixels = frame.buf ?: return null
        val width = frame.stride
        val height = frame.height
        val lumaSize = width * height
        val chromaSize = ((width + 1) / 2) * ((height + 1) / 2)
        val y: ByteArray
        val u: ByteArray
        val v: ByteArray
        when (frame.format) {
            AgoraVideoFrame.FORMAT_I420 -> {
                if (pixels.size != lumaSize + 2 * chromaSize) return null
                y = pixels.copyOfRange(0, lumaSize)
                u = pixels.copyOfRange(lumaSize, lumaSize + chromaSize)
                v = pixels.copyOfRange(lumaSize + chromaSize, pixels.size)
            }
            AgoraVideoFrame.FORMAT_NV21 -> {
                if (pixels.size != lumaSize + 2 * chromaSize) return null
                y = pixels.copyOfRange(0, lumaSize)
                u = ByteArray(chromaSize)
                v = ByteArray(chromaSize)
                repeat(chromaSize) { index ->
                    v[index] = pixels[lumaSize + index * 2]
                    u[index] = pixels[lumaSize + index * 2 + 1]
                }
            }
            AgoraVideoFrame.FORMAT_RGBA, AgoraVideoFrame.FORMAT_BGRA -> {
                if (pixels.size != lumaSize * 4) return null
                y = ByteArray(lumaSize)
                u = ByteArray(chromaSize)
                v = ByteArray(chromaSize)
                copyPackedRgbToI420(frame, pixels, y, u, v)
            }
            else -> return null
        }
        return RealtimeVideoFrame(width, height, timestampUs, null, frame.rotation, y, u, v)
    }

    /**
     * Converts packed RGB using BT.601 and averages chroma across each 2 × 2 block.
     *
     * @param frame The submitted RGBA or BGRA frame.
     * @param pixels The packed pixels.
     * @param y The destination luma plane.
     * @param u The destination U chroma plane.
     * @param v The destination V chroma plane.
     */
    private fun copyPackedRgbToI420(
        frame: AgoraVideoFrame,
        pixels: ByteArray,
        y: ByteArray,
        u: ByteArray,
        v: ByteArray,
    ) {
        val width = frame.stride
        val height = frame.height
        val red = if (frame.format == AgoraVideoFrame.FORMAT_BGRA) 2 else 0
        val blue = 2 - red
        var chromaIndex = 0
        for (top in 0 until height step 2) {
            for (left in 0 until width step 2) {
                var redSum = 0
                var greenSum = 0
                var blueSum = 0
                val rows = minOf(2, height - top)
                val columns = minOf(2, width - left)
                repeat(rows) { row ->
                    repeat(columns) { column ->
                        val index = (top + row) * width + left + column
                        val r = pixels[index * 4 + red].toInt() and 0xff
                        val g = pixels[index * 4 + 1].toInt() and 0xff
                        val b = pixels[index * 4 + blue].toInt() and 0xff
                        y[index] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
                        redSum += r
                        greenSum += g
                        blueSum += b
                    }
                }
                val samples = rows * columns
                val shift = 256 * samples
                u[chromaIndex] = ((-38 * redSum - 74 * greenSum + 112 * blueSum + shift * 128 + shift / 2) / shift).toByte()
                v[chromaIndex] = ((112 * redSum - 94 * greenSum - 18 * blueSum + shift * 128 + shift / 2) / shift).toByte()
                chromaIndex++
            }
        }
    }

    /**
     * Produces contiguous Agora pixels from frames that require format conversion or row packing.
     *
     * @param frame The frame with its plane count validated.
     * @return The packed pixel array.
     */
    private fun packFrame(
        frame: VideoFrame,
    ): ByteArray {
        val (width, height, pixel) = frame.format
        val expected = frame.planes.size
        val packed = pixel in setOf(
            VideoPixelFormat.RGBA,
            VideoPixelFormat.BGRA,
            VideoPixelFormat.ARGB,
        )
        val rows = if (packed) listOf(height) else listOf(
            height,
            height / 2,
            height / 2,
        ).take(expected)
        val columns = if (packed) listOf(width * 4) else if (expected == 3) listOf(
            width,
            width / 2,
            width / 2,
        ) else listOf(
            width,
            width,
        )
        val size = rows.indices.sumOf { rows[it] * columns[it] }
        return if (packed && pixel != VideoPixelFormat.ARGB && frame.planes[0].stride == width * 4 && frame.planes[0].byteLength == size) {
            frame.planes[0].selectedBytesView()
        } else {
            ByteArray(size).also { output ->
                var offset = 0
                frame.planes.forEachIndexed { index, plane ->
                    val source = plane.byteBuffer()
                    require(plane.stride >= columns[index])
                    require((rows[index] - 1L) * plane.stride + columns[index] <= source.remaining())
                    repeat(rows[index]) { row ->
                        source.position(row * plane.stride)
                        source.get(
                            output,
                            offset,
                            columns[index],
                        )
                        offset += columns[index]
                    }
                }
                if (pixel == VideoPixelFormat.ARGB) {
                    for (i in output.indices step 4) {
                        val alpha = output[i]
                        output[i] = output[i + 1]
                        output[i + 1] = output[i + 2]
                        output[i + 2] = output[i + 3]
                        output[i + 3] = alpha
                    }
                }

                if (pixel == VideoPixelFormat.NV12) {
                    for (i in width * height until output.size step 2) {
                        val u = output[i]
                        output[i] = output[i + 1]
                        output[i + 1] = u
                    }
                }
            }
        }
    }

    /**
     * Maps the SDK encoder configuration to Agora without changing source orientation.
     *
     * @param configuration Uplink dimensions, frame rate, bitrate, and encoding preference.
     * @return The RTC encoder configuration.
     */
    fun makeEncoderConfiguration(
        configuration: VideoEncodingConfiguration,
    ): VideoEncoderConfiguration =
        VideoEncoderConfiguration().apply {
            dimensions = VideoEncoderConfiguration.VideoDimensions(
                configuration.width,
                configuration.height,
            )
            frameRate = configuration.frameRate
            bitrate = configuration.maximumBitrate
            minBitrate = configuration.minimumBitrate
            orientationMode = if (configuration.width > configuration.height) {
                VideoEncoderConfiguration.ORIENTATION_MODE.ORIENTATION_MODE_FIXED_LANDSCAPE
            } else {
                VideoEncoderConfiguration.ORIENTATION_MODE.ORIENTATION_MODE_FIXED_PORTRAIT
            }
            mirrorMode = VideoEncoderConfiguration.MIRROR_MODE_TYPE.MIRROR_MODE_DISABLED
            degradationPrefer = when (configuration.encoderPreference) {
                VideoEncodingConfiguration.EncoderPreference.AUTO -> VideoEncoderConfiguration.DEGRADATION_PREFERENCE.MAINTAIN_AUTO
                VideoEncodingConfiguration.EncoderPreference.MAINTAIN_FRAMERATE -> VideoEncoderConfiguration.DEGRADATION_PREFERENCE.MAINTAIN_FRAMERATE
                VideoEncodingConfiguration.EncoderPreference.MAINTAIN_QUALITY -> VideoEncoderConfiguration.DEGRADATION_PREFERENCE.MAINTAIN_QUALITY
            }
        }
}
