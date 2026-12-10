//
//  RtcVideoFrameBuffer.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.media

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoFormat
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoFramePlane
import ai.xmax.sdk.VideoPixelFormat
import androidx.annotation.RestrictTo

/**
 * Returns the shared array when all three I420 planes already match the packed I420 layout.
 *
 * @param frame The frame with its plane count validated.
 * @return The shared array, or null if the frame needs packing.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public fun contiguousI420Bytes(
    frame: VideoFrame,
): ByteArray? {
    val (width, height, pixelFormat) = frame.format
    if (pixelFormat != VideoPixelFormat.I420 || frame.planes.size != 3 || width % 2 != 0 || height % 2 != 0) return null

    val (y, u, v) = frame.planes
    val bytes = y.backingBytes()
    val yLength = width.toLong() * height
    val chromaLength = yLength / 4
    if (yLength + 2 * chromaLength != bytes.size.toLong()) return null

    val uOffset = yLength.toInt()
    val vOffset = uOffset + chromaLength.toInt()
    return bytes.takeIf {
        y.byteOffset == 0 && u.byteOffset == uOffset && v.byteOffset == vOffset &&
            y.byteLength == uOffset && u.byteLength == vOffset - uOffset &&
            v.byteLength == bytes.size - vOffset &&
            y.stride == width && u.stride == width / 2 && v.stride == width / 2 &&
            u.backingBytes() === bytes && v.backingBytes() === bytes
    }
}

/**
 * The maximum size of a video frame that the media callback queue can retain.
 */
private const val MAXIMUM_CALLBACK_BYTES = 32L * 1_024 * 1_024

/**
 * Copies submitted pixels into an independently owned I420 callback frame.
 *
 * @param frame The local frame supplied to RTC.
 * @return The copied frame, or null if its planes cannot be delivered.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public fun copyLocalVideoFrame(
    frame: VideoFrame,
): RealtimeVideoFrame? {
    val (width, height, pixelFormat) = frame.format
    val lumaSize = width.toLong() * height
    if (lumaSize > MAXIMUM_CALLBACK_BYTES) return null

    val chromaWidth = (width + 1) / 2
    val chromaHeight = (height + 1) / 2
    val chromaSize = chromaWidth * chromaHeight
    if (lumaSize + 2L * chromaSize > MAXIMUM_CALLBACK_BYTES) return null

    val y: ByteArray
    val u: ByteArray
    val v: ByteArray
    when (pixelFormat) {
        VideoPixelFormat.I420 -> {
            if (frame.planes.size != 3) return null
            y = frame.planes[0].copyRows(width, height) ?: return null
            u = frame.planes[1].copyRows(chromaWidth, chromaHeight) ?: return null
            v = frame.planes[2].copyRows(chromaWidth, chromaHeight) ?: return null
        }
        VideoPixelFormat.NV12, VideoPixelFormat.NV21 -> {
            if (frame.planes.size != 2) return null
            val chroma = frame.planes[1]
            if (!chroma.containsRows(chromaWidth * 2, chromaHeight)) return null

            y = frame.planes[0].copyRows(width, height) ?: return null
            u = ByteArray(chromaSize)
            v = ByteArray(chromaSize)
            val bytes = chroma.backingBytes()
            val uOffset = if (pixelFormat == VideoPixelFormat.NV12) 0 else 1
            val vOffset = 1 - uOffset
            for (row in 0 until chromaHeight) {
                val start = chroma.byteOffset + row * chroma.stride
                for (column in 0 until chromaWidth) {
                    val index = row * chromaWidth + column
                    val source = start + column * 2
                    u[index] = bytes[source + uOffset]
                    v[index] = bytes[source + vOffset]
                }
            }
        }
        VideoPixelFormat.RGBA, VideoPixelFormat.BGRA, VideoPixelFormat.ARGB -> {
            val plane = frame.planes.singleOrNull() ?: return null
            if (!plane.containsRows(width * 4, height)) return null

            y = ByteArray(lumaSize.toInt())
            u = ByteArray(chromaSize)
            v = ByteArray(chromaSize)
            fillI420FromPackedRgb(
                frame.format,
                plane,
                y,
                u,
                v,
            )
        }
    }
    return RealtimeVideoFrame(
        width = width,
        height = height,
        presentationTimeUs = frame.timestampUs,
        durationUs = null,
        rotationDegrees = frame.rotation.degrees,
        y = y,
        u = u,
        v = v,
    )
}

/**
 * Checks that the plane's valid byte range contains the requested rows.
 *
 * @param columns The byte width of each row.
 * @param rows The number of rows.
 * @return Whether the plane contains all requested pixels.
 */
private fun VideoFramePlane.containsRows(
    columns: Int,
    rows: Int,
): Boolean = stride >= columns && (rows - 1L) * stride + columns <= byteLength

/**
 * Copies a plane into tight rows without padding.
 *
 * @param columns The byte width of each row.
 * @param rows The number of rows.
 * @return The copied plane, or null if the rows are incomplete.
 */
private fun VideoFramePlane.copyRows(
    columns: Int,
    rows: Int,
): ByteArray? {
    if (!containsRows(columns, rows)) return null

    val bytes = backingBytes()
    val output = ByteArray(columns * rows)
    for (row in 0 until rows) {
        val start = byteOffset + row * stride
        bytes.copyInto(
            destination = output,
            destinationOffset = row * columns,
            startIndex = start,
            endIndex = start + columns,
        )
    }
    return output
}

/**
 * Converts packed RGB using BT.601 with chroma averaged over each 2 × 2 block.
 *
 * @param format The frame dimensions and channel order.
 * @param plane The packed source pixels.
 * @param y The destination luma plane.
 * @param u The destination U plane.
 * @param v The destination V plane.
 */
internal fun fillI420FromPackedRgb(
    format: VideoFormat,
    plane: VideoFramePlane,
    y: ByteArray,
    u: ByteArray,
    v: ByteArray,
) {
    val (width, height, pixelFormat) = format
    val pixels = plane.backingBytes()
    val red = when (pixelFormat) {
        VideoPixelFormat.BGRA -> 2
        VideoPixelFormat.ARGB -> 1
        else -> 0
    }
    val green = if (pixelFormat == VideoPixelFormat.ARGB) 2 else 1
    val blue = when (pixelFormat) {
        VideoPixelFormat.BGRA -> 0
        VideoPixelFormat.ARGB -> 3
        else -> 2
    }
    var chromaIndex = 0
    for (top in 0 until height step 2) {
        for (left in 0 until width step 2) {
            var redSum = 0
            var greenSum = 0
            var blueSum = 0
            val rows = minOf(2, height - top)
            val columns = minOf(2, width - left)
            repeat(rows) { row ->
                val rowStart = plane.byteOffset + (top + row) * plane.stride
                repeat(columns) { column ->
                    val index = rowStart + (left + column) * 4
                    val r = pixels[index + red].toInt() and 0xff
                    val g = pixels[index + green].toInt() and 0xff
                    val b = pixels[index + blue].toInt() and 0xff
                    y[(top + row) * width + left + column] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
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
