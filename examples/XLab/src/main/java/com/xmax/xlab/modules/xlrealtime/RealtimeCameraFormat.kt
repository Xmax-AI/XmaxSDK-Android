//
//  RealtimeCameraFormat.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import ai.xmax.sdk.RealtimeCameraRatio
import ai.xmax.sdk.RealtimeConnectionState
import ai.xmax.sdk.RealtimeVideoFormat
import androidx.annotation.StringRes
import com.xmax.xlab.R

/**
 * Finds the camera ratio represented by a supported output format, including Flash's wide and tall sizes.
 */
internal fun cameraRatio(
    format: RealtimeVideoFormat,
): RealtimeCameraRatio? {
    var divisor = format.width
    var remainder = format.height
    while (remainder != 0) {
        val next = divisor % remainder
        divisor = remainder
        remainder = next
    }

    divisor = divisor.coerceAtLeast(1)
    return when (format.width / divisor to format.height / divisor) {
        16 to 9, 20 to 11 -> RealtimeCameraRatio.RATIO_16_9
        9 to 16, 11 to 20 -> RealtimeCameraRatio.RATIO_9_16
        1 to 1 -> RealtimeCameraRatio.RATIO_1_1
        3 to 4 -> RealtimeCameraRatio.RATIO_3_4
        4 to 3 -> RealtimeCameraRatio.RATIO_4_3
        else -> null
    }
}

/**
 * Formats the ratio shown in the camera menu.
 */
internal fun cameraAspectRatioLabel(
    ratio: RealtimeCameraRatio,
): String = when (ratio) {
    RealtimeCameraRatio.RATIO_16_9 -> "16:9"
    RealtimeCameraRatio.RATIO_9_16 -> "9:16"
    RealtimeCameraRatio.RATIO_1_1 -> "1:1"
    RealtimeCameraRatio.RATIO_3_4 -> "3:4"
    RealtimeCameraRatio.RATIO_4_3 -> "4:3"
}

/**
 * Returns the explanation for an unavailable ratio change, or null when the menu may open.
 */
@StringRes
internal fun cameraFormatHint(
    connectionState: RealtimeConnectionState,
    generationBusy: Boolean = false,
    cameraSwitching: Boolean = false,
    cameraFormatUpdating: Boolean = false,
    isSuspendedForBackground: Boolean = false,
): Int? {
    if (generationBusy || connectionState == RealtimeConnectionState.CONNECTING || connectionState == RealtimeConnectionState.CONNECTED || connectionState == RealtimeConnectionState.GENERATING) {
        return R.string.realtime_camera_format_stop_hint
    }

    if (connectionState != RealtimeConnectionState.READY || cameraSwitching || cameraFormatUpdating || isSuspendedForBackground) {
        return R.string.realtime_camera_format_wait_hint
    }

    return null
}
