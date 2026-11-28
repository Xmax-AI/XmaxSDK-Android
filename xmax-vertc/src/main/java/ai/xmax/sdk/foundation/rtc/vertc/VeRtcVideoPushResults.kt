//
//  VeRtcVideoPushResults.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.XmaxError
import com.ss.bytertc.engine.data.ReturnStatus

/**
 * Handles external video submission results and reports timing mismatches at most once per five seconds.
 */
internal class VeRtcVideoPushResults {

    /**
     * The media timestamp of the previous submission, in microseconds.
     */
    private var previousFrameTimestampUs = 0L

    /**
     * The previous submission's monotonic time in microseconds, or -1 before the first submission.
     */
    private var previousSubmissionUs = -1L

    /**
     * The next monotonic time in microseconds at which a timestamp warning can be reported.
     */
    private var nextWarningUs = 0L

    /**
     * Records a submission and treats timestamp warnings as recoverable.
     *
     * @param result The native external video submission result.
     * @param frameTimestampUs The media timestamp sent to VeRTC, in microseconds.
     * @param submittedAtUs The monotonic time immediately before the native call, in microseconds.
     * @return A timestamp warning with the adjacent frame and submission intervals when available.
     * @throws XmaxError If VeRTC reports a fatal submission failure.
     */
    @Synchronized
    fun record(
        result: Int,
        frameTimestampUs: Long,
        submittedAtUs: Long,
    ): String? {
        if (result == ReturnStatus.RETURN_STATUS_WRONG_STATE.value()) return null

        val timestampWarning = result == ReturnStatus.RETURN_STATUS_VIDEO_TIMESTAMP_WARNING.value()
        if (!timestampWarning) requireVeRtcSuccess(result, "pushExternalVideoFrame")
        if (submittedAtUs < previousSubmissionUs) return null

        val hasPrevious = previousSubmissionUs >= 0
        val frameIntervalUs = frameTimestampUs - previousFrameTimestampUs
        val submissionIntervalUs = submittedAtUs - previousSubmissionUs
        previousFrameTimestampUs = frameTimestampUs
        previousSubmissionUs = submittedAtUs

        if (!timestampWarning || submittedAtUs < nextWarningUs) return null
        nextWarningUs = submittedAtUs + TIMESTAMP_WARNING_INTERVAL_US

        val message = "VeRTC external video timestamp warning ($result)"
        return if (hasPrevious) {
            "$message. Frame interval: $frameIntervalUs us. Submission interval: $submissionIntervalUs us."
        } else {
            message
        }
    }
}

/**
 * The minimum time between external video timestamp warnings, in microseconds.
 */
private const val TIMESTAMP_WARNING_INTERVAL_US = 5_000_000L
