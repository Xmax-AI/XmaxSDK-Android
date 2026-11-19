//
//  RealtimeConfiguration.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * The model, RTC provider, and adaptive quality settings for a realtime manager.
 *
 * @property model The model for new sessions.
 * @property isAdaptiveQualityEnabled Whether uplink and downlink quality levels adapt automatically.
 * @property provider The requested RTC provider; null lets the service select it for each new session.
 *
 * Without valid history, enabled connections start at L2. When disabled, each connection starts at L1
 * without reading or updating quality history. Manual changes remain available.
 */
public data class RealtimeConfiguration @JvmOverloads constructor(
    public val model: RealtimeModel = RealtimeModel.X2_1,
    public val isAdaptiveQualityEnabled: Boolean = true,
    public val provider: RtcProvider? = null,
)
