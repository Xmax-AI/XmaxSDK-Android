//
//  VeRtcQualityConverter.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.DownlinkVideoStatistics
import ai.xmax.sdk.UplinkVideoStatistics
import ai.xmax.sdk.foundation.rtc.RtcQualityLevel
import com.ss.bytertc.engine.type.LocalVideoStats
import com.ss.bytertc.engine.type.NetworkQuality
import com.ss.bytertc.engine.type.RemoteVideoStats
import kotlin.math.roundToInt

/**
 * Converts VeRTC quality events to SDK metrics.
 */
internal object VeRtcQualityConverter {

    /**
     * Converts local video statistics to uplink metrics.
     *
     * @param stats The local video statistics snapshot.
     * @return Uplink statistics with whole kbps and packet loss percentages.
     */
    fun uplinkVideoStatistics(
        stats: LocalVideoStats,
    ): UplinkVideoStatistics = UplinkVideoStatistics(
        width = stats.encodedFrameWidth.takeIf { it > 0 },
        height = stats.encodedFrameHeight.takeIf { it > 0 },
        captureFrameRate = stats.inputFrameRate.takeIf { it >= 0 },
        encodeFrameRate = stats.encoderOutputFrameRate.takeIf { it >= 0 },
        sendFrameRate = stats.sentFrameRate.takeIf { it >= 0 },
        bitrateKbps = stats.sentKBitrate.takeIf { it.isFinite() && it >= 0 }?.roundToInt(),
        packetLossPercent = stats.videoLossRate.takeIf { it in 0f..1f }?.times(100)?.roundToInt(),
    )

    /**
     * Converts remote video statistics to downlink metrics.
     *
     * @param userId The room's business user identifier.
     * @param stats The remote video statistics snapshot.
     * @return Downlink statistics with whole kbps and packet loss percentages.
     */
    fun downlinkVideoStatistics(
        userId: String,
        stats: RemoteVideoStats,
    ): DownlinkVideoStatistics = DownlinkVideoStatistics(
        userId = userId,
        width = stats.width.takeIf { it > 0 },
        height = stats.height.takeIf { it > 0 },
        decodeFrameRate = stats.decoderOutputFrameRate.takeIf { it >= 0 },
        renderFrameRate = stats.rendererOutputFrameRate.takeIf { it >= 0 },
        bitrateKbps = stats.receivedKBitrate.takeIf { it.isFinite() && it >= 0 }?.roundToInt(),
        packetLossPercent = stats.videoLossRate.takeIf { it in 0f..1f }?.times(100)?.roundToInt(),
        endToEndDelayMs = stats.e2eDelay.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt(),
    )

    /**
     * Maps a VeRTC network quality rating to an SDK level.
     *
     * @param quality The rating returned by VeRTC.
     * @return The corresponding SDK network quality level.
     */
    fun convertLevel(
        quality: Int,
    ): RtcQualityLevel = when (quality) {
        NetworkQuality.NETWORK_QUALITY_EXCELLENT -> RtcQualityLevel.EXCELLENT
        NetworkQuality.NETWORK_QUALITY_GOOD -> RtcQualityLevel.GOOD
        NetworkQuality.NETWORK_QUALITY_POOR -> RtcQualityLevel.POOR
        NetworkQuality.NETWORK_QUALITY_BAD -> RtcQualityLevel.BAD
        NetworkQuality.NETWORK_QUALITY_VERY_BAD -> RtcQualityLevel.VERY_BAD
        NetworkQuality.NETWORK_QUALITY_DOWN -> RtcQualityLevel.DOWN
        else -> RtcQualityLevel.UNKNOWN
    }
}
