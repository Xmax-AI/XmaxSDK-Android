//
//  RealtimeBeautyProcessor.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video.beauty

import ai.xmax.sdk.RealtimeVideoFrame

/**
 * Processes independently owned result frames.
 */
internal interface RealtimeBeautyProcessor : AutoCloseable {

    /**
     * Applies beauty to one frame.
     *
     * @param frame The owned original result frame.
     * @return The processed pixels in packed I420 layout at the input dimensions and orientation.
     */
    suspend fun process(
        frame: RealtimeVideoFrame,
    ): RealtimeBeautyPixels

    /**
     * Cancels pending work and closes the processor. May run concurrently with [process].
     */
    override fun close()
}

/**
 * The independently owned planes of a processed I420 frame.
 *
 * @property y The luminance plane.
 * @property u The U chroma plane.
 * @property v The V chroma plane.
 */
internal data class RealtimeBeautyPixels(
    val y: ByteArray,
    val u: ByteArray,
    val v: ByteArray,
)
