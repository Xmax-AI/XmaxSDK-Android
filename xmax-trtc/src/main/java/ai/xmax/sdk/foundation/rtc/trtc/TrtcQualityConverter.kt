//
//  TrtcQualityConverter.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.DownlinkVideoStatistics
import ai.xmax.sdk.UplinkVideoStatistics
import ai.xmax.sdk.foundation.rtc.RtcQualityLevel
import com.tencent.trtc.TRTCCloudDef
import com.tencent.trtc.TRTCStatistics

/**
 * Maps Tencent RTC quality and video statistics to SDK metrics.
 */
internal object TrtcQualityConverter {

    /**
     * Converts a local video statistics sample.
     *
     * @param sample The native main-stream statistics.
     * @param uplinkLoss The estimated overall uplink packet loss as a percentage.
     * @return The available uplink video metrics.
     */
    fun uplink(sample: TRTCStatistics.TRTCLocalStatistics, uplinkLoss: Int): UplinkVideoStatistics =
        UplinkVideoStatistics(
            width = sample.width.takeIf { it > 0 },
            height = sample.height.takeIf { it > 0 },
            sendFrameRate = sample.frameRate.takeIf { it >= 0 },
            bitrateKbps = sample.videoBitrate.takeIf { it >= 0 },
            packetLossPercent = uplinkLoss.takeIf { it in 0..100 },
        )

    /**
     * Converts a remote video statistics sample.
     *
     * @param sample The native main-stream statistics.
     * @return The available downlink video metrics.
     */
    fun downlink(sample: TRTCStatistics.TRTCRemoteStatistics): DownlinkVideoStatistics =
        DownlinkVideoStatistics(
            userId = sample.userId.orEmpty(),
            width = sample.width.takeIf { it > 0 },
            height = sample.height.takeIf { it > 0 },
            renderFrameRate = sample.frameRate.takeIf { it >= 0 },
            bitrateKbps = sample.videoBitrate.takeIf { it >= 0 },
            packetLossPercent = sample.videoPacketLoss.takeIf { it in 0..100 },
            endToEndDelayMs = sample.point2PointDelay.takeIf { it >= 0 },
        )

    /**
     * Converts a Tencent network quality rating.
     *
     * @param value The native network quality constant.
     * @return A provider-independent rating.
     */
    fun level(value: Int): RtcQualityLevel = when (value) {
        TRTCCloudDef.TRTC_QUALITY_Excellent -> RtcQualityLevel.EXCELLENT
        TRTCCloudDef.TRTC_QUALITY_Good -> RtcQualityLevel.GOOD
        TRTCCloudDef.TRTC_QUALITY_Poor -> RtcQualityLevel.POOR
        TRTCCloudDef.TRTC_QUALITY_Bad -> RtcQualityLevel.BAD
        TRTCCloudDef.TRTC_QUALITY_Vbad -> RtcQualityLevel.VERY_BAD
        TRTCCloudDef.TRTC_QUALITY_Down -> RtcQualityLevel.DOWN
        else -> RtcQualityLevel.UNKNOWN
    }
}
