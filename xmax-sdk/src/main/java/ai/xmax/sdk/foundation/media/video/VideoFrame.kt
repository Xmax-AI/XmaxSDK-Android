//
//  VideoFrame.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import androidx.annotation.RestrictTo
import java.util.UUID

/**
 * A video frame with pixel data and timing information.
 *
 * @property format The video dimensions and pixel arrangement.
 * @property timestampUs The monotonic frame timestamp, in microseconds.
 * @param planes The pixel planes in the format's required order.
 * @property rotation The rotation applied to the source image; defaults to `VideoRotation.ROTATION_0`.
 * @property bufferReuseId The identifier of reusable pixel storage, or null without one.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public class VideoFrame(
    val format: VideoFormat,
    val timestampUs: Long,
    planes: List<VideoFramePlane>,
    val rotation: VideoRotation = VideoRotation.ROTATION_0,
    val bufferReuseId: UUID? = null,
) {

    /**
     * The pixel planes in the format's required order.
     */
    val planes: List<VideoFramePlane> = planes.toList()

    init {
        if (timestampUs < 0) {
            throw XmaxError(
                code = XmaxErrorCode.INVALID_CONFIGURATION,
                message = "Video frame timestamp must be non-negative",
            )
        }

        if (planes.isEmpty()) {
            throw XmaxError(
                code = XmaxErrorCode.INVALID_CONFIGURATION,
                message = "Video frame must contain at least one plane",
            )
        }
    }

    /**
     * Reuses pixel storage with updated per-frame metadata.
     *
     * @param timestampUs The monotonic frame timestamp, in microseconds.
     * @param rotation The source rotation; defaults to `this.rotation`.
     * @return A frame sharing the same pixel planes with the requested timestamp and rotation.
     */
    fun updating(
        timestampUs: Long,
        rotation: VideoRotation = this.rotation,
    ): VideoFrame = VideoFrame(
        format = format,
        timestampUs = timestampUs,
        planes = planes,
        rotation = rotation,
        bufferReuseId = bufferReuseId,
    )

    /**
     * Compares objects by value.
     *
     * @param other The object to compare or combine.
     */
    override fun equals(
        other: Any?,
    ): Boolean =
        this === other ||
            other is VideoFrame &&
            format == other.format &&
            timestampUs == other.timestampUs &&
            planes == other.planes &&
            rotation == other.rotation &&
            bufferReuseId == other.bufferReuseId

    /**
     * Computes a hash consistent with value equality.
     */
    override fun hashCode(): Int {
        var result = format.hashCode()
        result = 31 * result + timestampUs.hashCode()
        result = 31 * result + planes.hashCode()
        result = 31 * result + rotation.hashCode()
        result = 31 * result + (bufferReuseId?.hashCode() ?: 0)
        return result
    }
}
