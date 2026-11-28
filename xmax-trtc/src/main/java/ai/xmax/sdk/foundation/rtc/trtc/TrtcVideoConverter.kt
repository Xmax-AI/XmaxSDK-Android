//
//  TrtcVideoConverter.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoPixelFormat
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration.EncoderPreference
import ai.xmax.sdk.foundation.rtc.media.contiguousI420Bytes
import com.tencent.trtc.TRTCCloudDef

/**
 * Converts SDK input pixels and encoding settings to Tencent RTC types.
 */
internal object TrtcVideoConverter {

    /**
     * Packs supported frame formats while retaining the native contiguous I420 path.
     *
     * @param frame The captured frame.
     * @param timestampMs The capture timestamp on the TRTC clock.
     * @return A native frame valid for immediate delivery.
     */
    fun frame(
        frame: VideoFrame,
        timestampMs: Long,
    ): TRTCCloudDef.TRTCVideoFrame {
        val (width, height, format) = frame.format
        val pixel = when (format) {
            VideoPixelFormat.I420 -> TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_I420
            VideoPixelFormat.NV12, VideoPixelFormat.NV21 -> TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_NV21
            else -> TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_RGBA
        }

        return TRTCCloudDef.TRTCVideoFrame().apply {
            pixelFormat = pixel
            bufferType = TRTCCloudDef.TRTC_VIDEO_BUFFER_TYPE_BYTE_ARRAY
            data = contiguousI420Bytes(frame) ?: pack(frame)
            this.width = width
            this.height = height
            rotation = frame.rotation.degrees / 90
            timestamp = timestampMs
        }
    }

    /**
     * Converts SDK encoder dimensions and bitrate into the supported TRTC resolution presets.
     *
     * @param configuration The desired encoder settings.
     * @return The encoder configuration with the source orientation.
     */
    fun encoder(
        configuration: VideoEncodingConfiguration,
    ): TRTCCloudDef.TRTCVideoEncParam = TRTCCloudDef.TRTCVideoEncParam().apply {
        val longSide = maxOf(configuration.width, configuration.height)
        val shortSide = minOf(configuration.width, configuration.height)
        videoResolution = resolutions.minWith(
            compareBy<Resolution> { kotlin.math.abs(it.width.toDouble() / it.height - longSide.toDouble() / shortSide) }
                .thenBy { kotlin.math.abs(it.width - longSide) + kotlin.math.abs(it.height - shortSide) },
        ).value
        videoResolutionMode = if (configuration.width < configuration.height) {
            TRTCCloudDef.TRTC_VIDEO_RESOLUTION_MODE_PORTRAIT
        } else {
            TRTCCloudDef.TRTC_VIDEO_RESOLUTION_MODE_LANDSCAPE
        }
        videoFps = configuration.frameRate
        videoBitrate = configuration.maximumBitrate.coerceAtLeast(0)
        minVideoBitrate = configuration.minimumBitrate.coerceAtLeast(0)
        enableAdjustRes = false
    }

    /**
     * Maps Xmax's encoding preference to Tencent's network quality controls.
     *
     * @param preference The frame-rate or image-quality priority.
     * @return The network quality configuration.
     */
    fun qos(
        preference: EncoderPreference,
    ): TRTCCloudDef.TRTCNetworkQosParam = TRTCCloudDef.TRTCNetworkQosParam().apply {
        controlMode = TRTCCloudDef.VIDEO_QOS_CONTROL_SERVER
        this.preference = if (preference == EncoderPreference.MAINTAIN_QUALITY) {
            TRTCCloudDef.TRTC_VIDEO_QOS_PREFERENCE_CLEAR
        } else {
            TRTCCloudDef.TRTC_VIDEO_QOS_PREFERENCE_SMOOTH
        }
    }

    /**
     * Copies strided planes to packed bytes and converts unsupported channel orders.
     *
     * @param frame The source image.
     * @return Packed I420, NV21, or RGBA data.
     */
    private fun pack(
        frame: VideoFrame,
    ): ByteArray {
        val (width, height, pixel) = frame.format
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        val shape = when (pixel) {
            VideoPixelFormat.I420 -> listOf(width to height, chromaWidth to chromaHeight, chromaWidth to chromaHeight)
            VideoPixelFormat.NV12, VideoPixelFormat.NV21 -> listOf(width to height, 2 * chromaWidth to chromaHeight)
            else -> listOf(width * 4 to height)
        }
        require(frame.planes.size == shape.size) { "Video frame requires ${shape.size} data planes" }

        val packed = ByteArray(shape.sumOf { (columns, rows) -> columns * rows })
        var target = 0
        for ((index, plane) in frame.planes.withIndex()) {
            val (columns, rows) = shape[index]
            require(plane.stride >= columns && (rows - 1L) * plane.stride + columns <= plane.byteLength)
            val bytes = plane.backingBytes()
            repeat(rows) { row ->
                val start = plane.byteOffset + row * plane.stride
                bytes.copyInto(packed, target, start, start + columns)
                target += columns
            }
        }
        when (pixel) {
            VideoPixelFormat.NV12 -> for (i in width * height until packed.size step 2) {
                val u = packed[i]
                packed[i] = packed[i + 1]
                packed[i + 1] = u
            }
            VideoPixelFormat.BGRA -> for (i in packed.indices step 4) {
                val blue = packed[i]
                packed[i] = packed[i + 2]
                packed[i + 2] = blue
            }
            VideoPixelFormat.ARGB -> for (i in packed.indices step 4) {
                val alpha = packed[i]
                packed[i] = packed[i + 1]
                packed[i + 1] = packed[i + 2]
                packed[i + 2] = packed[i + 3]
                packed[i + 3] = alpha
            }
            else -> Unit
        }
        return packed
    }

    /**
     * A landscape resolution preset, also supported in portrait mode.
     *
     * @property width The long edge, in pixels.
     * @property height The short edge, in pixels.
     * @property value The Tencent resolution constant.
     */
    private data class Resolution(
        val width: Int,
        val height: Int,
        val value: Int,
    )

    /**
     * The SDK's published resolution presets.
     */
    private val resolutions = listOf(
        Resolution(120, 120, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_120_120),
        Resolution(160, 160, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_160_160),
        Resolution(270, 270, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_270_270),
        Resolution(480, 480, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_480_480),
        Resolution(160, 120, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_160_120),
        Resolution(240, 180, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_240_180),
        Resolution(280, 210, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_280_210),
        Resolution(320, 240, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_320_240),
        Resolution(400, 300, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_400_300),
        Resolution(480, 360, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_480_360),
        Resolution(640, 480, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_640_480),
        Resolution(960, 720, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_960_720),
        Resolution(160, 90, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_160_90),
        Resolution(256, 144, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_256_144),
        Resolution(320, 180, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_320_180),
        Resolution(480, 270, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_480_270),
        Resolution(640, 360, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_640_360),
        Resolution(960, 540, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_960_540),
        Resolution(1280, 720, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_1280_720),
        Resolution(1920, 1080, TRTCCloudDef.TRTC_VIDEO_RESOLUTION_1920_1080),
    )
}
