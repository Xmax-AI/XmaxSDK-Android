//
//  RealtimeCameraRatio.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * A camera framing ratio resolved to the selected model's output dimensions.
 *
 * The model's supported dimensions may approximate the requested ratio.
 */
public enum class RealtimeCameraRatio {

    /**
     * A 16:9 landscape frame.
     */
    RATIO_16_9,

    /**
     * A 9:16 portrait frame.
     */
    RATIO_9_16,

    /**
     * A 1:1 square frame.
     */
    RATIO_1_1,

    /**
     * A 3:4 portrait frame.
     */
    RATIO_3_4,

    /**
     * A 4:3 landscape frame.
     */
    RATIO_4_3,
}
