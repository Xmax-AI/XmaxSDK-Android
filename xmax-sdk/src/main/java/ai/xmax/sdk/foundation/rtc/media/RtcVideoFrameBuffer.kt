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

import ai.xmax.sdk.VideoFrame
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
