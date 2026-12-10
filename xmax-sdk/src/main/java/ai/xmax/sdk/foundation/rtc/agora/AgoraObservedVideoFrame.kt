//
//  AgoraObservedVideoFrame.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.foundation.rtc.RtcGenerationVideoFrame
import io.agora.base.VideoFrame
import java.nio.ByteBuffer

/**
 * Borrows an Agora observer frame and exposes owned I420 on the selected stream's clock.
 *
 * @property frame The video frame to process, display, or submit.
 * @property renderClockOffsetUs The offset to the remote audio clock, or zero for local frames.
 */
internal class AgoraObservedVideoFrame(
    private val frame: VideoFrame,
    private val renderClockOffsetUs: Long,
) : RtcGenerationVideoFrame {

    /**
     * The display dimensions after rotation.
     */
    override val displayWidth: Int get() = frame.rotatedWidth

    /**
     * The rotated display height, in pixels.
     */
    override val displayHeight: Int get() = frame.rotatedHeight

    /**
     * The original frame buffer dimensions.
     */
    override val width: Int get() = frame.buffer.width

    /**
     * The original buffer height, in pixels.
     */
    override val height: Int get() = frame.buffer.height

    /**
     * The generation metadata attached to this decoded frame.
     */
    override val generationMetadata: RtcVideoFrameMetadata?
        get() {
            if (!metadataDecoded) {
                decodedMetadata = RtcVideoFrameMetadata.decode(frame.metadataBuffer)
                metadataDecoded = true
            }
            return decodedMetadata
        }

    private var metadataDecoded = false
    private var decodedMetadata: RtcVideoFrameMetadata? = null

    /**
     * Copies video pixels so callers can retain the frame after the callback returns.
     *
     * @return A video frame with independently owned pixels.
     */
    override fun copy(): RealtimeVideoFrame {
        val i420 = frame.buffer.toI420()

        try {
            return RealtimeVideoFrame(
                width = width,
                height = height,
                presentationTimeUs = resolvePresentationTimeUs(),
                durationUs = null,
                rotationDegrees = frame.rotation,
                y = copyPlane(
                    i420.dataY,
                    i420.strideY,
                    width,
                    height,
                ),
                u = copyPlane(
                    i420.dataU,
                    i420.strideU,
                    (width + 1) / 2,
                    (height + 1) / 2,
                ),
                v = copyPlane(
                    i420.dataV,
                    i420.strideV,
                    (width + 1) / 2,
                    (height + 1) / 2,
                ),
            )
        } finally {
            i420.release()
        }
    }

    /**
     * Maps native video time to the shared rendering clock without changing frame cadence.
     *
     * @return The presentation timestamp in microseconds, or -1 for an invalid native timestamp.
     */
    private fun resolvePresentationTimeUs(): Long {
        if (frame.timestampNs < 0) return -1L

        return runCatching {
            Math.addExact(frame.timestampNs / 1_000L, renderClockOffsetUs)
        }.getOrDefault(-1L)
    }

    /**
     * Copies valid pixel rows and columns, omitting row padding.
     *
     * @param buffer The buffer containing the data to process.
     * @param stride The byte distance between consecutive row starts.
     * @param columns The valid sample count in each row.
     * @param rows The number of valid rows.
     * @return An array containing the valid bytes.
     */
    private fun copyPlane(
        buffer: ByteBuffer,
        stride: Int,
        columns: Int,
        rows: Int,
    ): ByteArray {
        val source = buffer.duplicate()
        require(stride >= columns && (rows - 1L) * stride + columns <= source.remaining())
        val start = source.position()
        return ByteArray(columns * rows).also { bytes ->
            repeat(rows) { row ->
                source.position(start + row * stride)
                source.get(
                    bytes,
                    row * columns,
                    columns,
                )
            }
        }
    }
}
