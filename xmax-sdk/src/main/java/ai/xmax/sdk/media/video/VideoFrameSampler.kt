//
//  VideoFrameSampler.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.media.video

/**
 * Caps video playback cadence while preserving source deadlines when they are far enough apart.
 *
 * @param maximumFrameRate The maximum number of frames per second.
 */
internal class VideoFrameSampler(
    maximumFrameRate: Int,
) {

    /** The minimum spacing between frame deliveries, in nanoseconds. */
    val frameIntervalNanoseconds = (1_000_000_000L + maximumFrameRate - 1) / maximumFrameRate

    /** The delivery deadline assigned to the last accepted frame. */
    private var lastTargetNanoseconds: Long? = null

    /**
     * Schedules the first frame after the previous delivery deadline. Early frames wait at most one interval.
     *
     * @param sourceTargetNanoseconds The original frame deadline on the playback timeline.
     * @param cycleEndNanoseconds The end of the current playback loop, exclusive.
     * @return The delivery deadline, or null if the frame falls in an occupied slot or past the loop end.
     */
    fun schedule(
        sourceTargetNanoseconds: Long,
        cycleEndNanoseconds: Long,
    ): Long? {
        val lastTarget = lastTargetNanoseconds
        val target = if (lastTarget == null) {
            sourceTargetNanoseconds
        } else {
            if (sourceTargetNanoseconds <= lastTarget) return null
            maxOf(sourceTargetNanoseconds, lastTarget + frameIntervalNanoseconds)
        }
        if (target >= cycleEndNanoseconds) return null
        lastTargetNanoseconds = target
        return target
    }
}
