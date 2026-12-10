//
//  VeRtcVideoConverter.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoPixelFormat
import ai.xmax.sdk.foundation.rtc.RtcGenerationVideoFrame
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import android.view.View
import com.ss.bytertc.engine.VideoCanvas
import com.ss.bytertc.engine.VideoEncoderConfig
import com.ss.bytertc.engine.data.VideoFrameData
import com.ss.bytertc.engine.data.VideoPixelFormat as VeRtcPixelFormat
import com.ss.bytertc.engine.data.VideoRotation as VeRtcRotation
import com.ss.bytertc.engine.video.IVideoFrame
import java.nio.ByteBuffer

/**
 * Converts SDK video frames, encoder settings, and rendering options to VeRTC types.
 */
internal object VeRtcVideoConverter {

    /**
     * Creates a VeRTC canvas for a view and aspect-preserving scaling mode.
     *
     * @param view The view rendering the remote stream.
     * @param contentMode The requested fit or fill scaling.
     * @return The canvas binding the view to the requested rendering mode.
     */
    fun makeCanvas(
        view: View,
        contentMode: VideoContentMode,
    ): VideoCanvas =
        VideoCanvas().apply {
            renderView = view
            renderMode = when (contentMode) {
                VideoContentMode.FIT -> VideoCanvas.RENDER_MODE_FIT
                VideoContentMode.FILL -> VideoCanvas.RENDER_MODE_HIDDEN
            }
        }

    /**
     * Maps the SDK encoder settings to VeRTC.
     *
     * @param configuration Uplink dimensions, frame rate, bitrate bounds, and degradation preference.
     * @return The native uplink encoder configuration.
     */
    fun makeEncoderConfiguration(
        configuration: VideoEncodingConfiguration,
    ): VideoEncoderConfig =
        VideoEncoderConfig().apply {
            width = configuration.width
            height = configuration.height
            frameRate = configuration.frameRate
            maxBitrate = configuration.maximumBitrate
            minBitrate = configuration.minimumBitrate
            encodePreference = when (configuration.encoderPreference) {
                VideoEncodingConfiguration.EncoderPreference.AUTO -> VideoEncoderConfig.EncoderPreference.AUTO
                VideoEncodingConfiguration.EncoderPreference.MAINTAIN_FRAMERATE -> VideoEncoderConfig.EncoderPreference.MAINTAIN_FRAMERATE
                VideoEncodingConfiguration.EncoderPreference.MAINTAIN_QUALITY -> VideoEncoderConfig.EncoderPreference.MAINTAIN_QUALITY
            }
        }

    /**
     * Supplies direct I420, NV12, or RGBA planes to VeRTC.
     *
     * @param frame The source video frame.
     * @param seiData Optional metadata to transmit with the frame.
     * @return A native frame descriptor with direct buffers and microsecond timing.
     */
    fun convertFrame(
        frame: VideoFrame,
        seiData: ByteArray?,
    ): VideoFrameData {
        val format = frame.format
        val packedRgba = format.pixelFormat == VideoPixelFormat.BGRA || format.pixelFormat == VideoPixelFormat.ARGB
        val bytes = when {
            packedRgba -> arrayOf(copyVeRtcRgbaPlane(frame))
            format.pixelFormat == VideoPixelFormat.NV21 -> arrayOf(
                frame.planes.first().byteBuffer(),
                copyVeRtcUvPlane(frame),
            )
            else -> frame.planes.map { it.byteBuffer() }.toTypedArray()
        }

        return VideoFrameData().apply {
            pixelFormat = when (format.pixelFormat) {
                VideoPixelFormat.I420 -> VeRtcPixelFormat.I420
                VideoPixelFormat.NV12, VideoPixelFormat.NV21 -> VeRtcPixelFormat.NV12
                VideoPixelFormat.RGBA, VideoPixelFormat.BGRA, VideoPixelFormat.ARGB -> VeRtcPixelFormat.RGBA
            }
            timestampUs = frame.timestampUs
            width = format.width
            height = format.height
            rotation = VeRtcRotation.fromId(frame.rotation.degrees)
            numberOfPlanes = bytes.size
            planeData = bytes
            planeStride = when {
                packedRgba -> intArrayOf(width * 4)
                format.pixelFormat == VideoPixelFormat.NV21 -> intArrayOf(frame.planes.first().stride, width)
                else -> frame.planes.map { it.stride }.toIntArray()
            }
            this.seiData = seiData?.let { data ->
                ByteBuffer.allocateDirect(data.size).apply {
                    put(data)
                    flip()
                }
            }
        }
    }

    /**
     * Converts the interleaved VU plane of NV21 into the UV plane required by NV12.
     *
     * @param frame The NV21 frame with its original chroma stride.
     * @return A direct NV12 chroma plane.
     */
    private fun copyVeRtcUvPlane(
        frame: VideoFrame,
    ): ByteBuffer {
        val (_, plane) = frame.planes
        val source = plane.backingBytes()
        val (width, height) = frame.format
        val output = ByteBuffer.allocateDirect(width * height / 2)
        repeat(height / 2) { row ->
            val start = plane.byteOffset + row * plane.stride
            for (column in 0 until width step 2) {
                output.put(source[start + column + 1]).put(source[start + column])
            }
        }
        return output.apply { flip() }
    }

    /**
     * Reorders packed BGRA or ARGB pixels into tightly packed RGBA.
     *
     * @param frame The packed video frame with its original row stride.
     * @return A direct RGBA plane.
     */
    private fun copyVeRtcRgbaPlane(
        frame: VideoFrame,
    ): ByteBuffer {
        val plane = frame.planes.single()
        val source = plane.backingBytes()
        val (width, height, format) = frame.format
        val output = ByteBuffer.allocateDirect(width * height * 4)
        repeat(height) { row ->
            repeat(width) { column ->
                val offset = plane.byteOffset + row * plane.stride + column * 4
                if (format == VideoPixelFormat.BGRA) {
                    output.put(source[offset + 2]).put(source[offset + 1]).put(source[offset]).put(source[offset + 3])
                } else {
                    output.put(source[offset + 1]).put(source[offset + 2]).put(source[offset + 3]).put(source[offset])
                }
            }
        }
        return output.apply { flip() }
    }
}

/**
 * Borrows a decoded Volcengine I420 frame for the duration of a native callback.
 *
 * @property frame The native frame, valid until the callback returns.
 */
internal class VeRtcRemoteVideoFrame(
    private val frame: IVideoFrame,
) : RtcGenerationVideoFrame {

    /**
     * The native buffer width, in pixels.
     */
    override val width: Int = frame.width()

    /**
     * The native buffer height, in pixels.
     */
    override val height: Int = frame.height()

    /**
     * The clockwise rotation carried by the native frame.
     */
    private val rotationDegrees = frame.rotation().value()

    /**
     * The displayed width after applying native rotation.
     */
    override val displayWidth: Int = if (rotationDegrees % 180 == 0) width else height

    /**
     * The displayed height after applying native rotation.
     */
    override val displayHeight: Int = if (rotationDegrees % 180 == 0) height else width

    /**
     * Whether the borrowed SEI has already been read.
     */
    private var metadataDecoded = false

    /**
     * The owned generation metadata read from the native frame.
     */
    private var decodedMetadata: RtcVideoFrameMetadata? = null

    /**
     * The task and frame IDs carried by this decoded result.
     */
    override val generationMetadata: RtcVideoFrameMetadata?
        get() {
            if (!metadataDecoded) {
                decodedMetadata = RtcVideoFrameMetadata.decode(frame.seiData())
                metadataDecoded = true
            }
            return decodedMetadata
        }

    /**
     * Copies the three native planes into an independently owned public frame.
     */
    override fun copy(): RealtimeVideoFrame {
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        return RealtimeVideoFrame(
            width = width,
            height = height,
            presentationTimeUs = frame.timestampUs(),
            durationUs = null,
            rotationDegrees = rotationDegrees,
            y = copyPlane(0, width, height),
            u = copyPlane(1, chromaWidth, chromaHeight),
            v = copyPlane(2, chromaWidth, chromaHeight),
        )
    }

    /**
     * Copies the meaningful pixels from each row.
     *
     * @param index The native plane index.
     * @param columns The number of meaningful bytes per row.
     * @param rows The number of rows in the plane.
     * @return A tightly packed plane.
     */
    private fun copyPlane(
        index: Int,
        columns: Int,
        rows: Int,
    ): ByteArray {
        val source = frame.planeData(index).duplicate()
        val stride = frame.planeStride(index)
        val packed = ByteArray(columns * rows)
        repeat(rows) { row ->
            source.position(row * stride)
            source.get(packed, row * columns, columns)
        }
        return packed
    }
}
