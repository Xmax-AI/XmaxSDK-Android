//
//  RtcProvider.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * RTC providers supported by realtime sessions.
 *
 * @property id The provider identifier used by the realtime session API.
 */
public enum class RtcProvider(
    public val id: String,
) {
    /**
     * Agora RTC.
     */
    AGORA("agora"),

    /**
     * Volcengine RTC.
     */
    VERTC("vertc"),

    /**
     * Tencent Real-Time Communication.
     */
    TRTC("trtc"),
}
