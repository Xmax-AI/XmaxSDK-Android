//
//  VideoSizeBounds.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * Maximum video dimensions before alignment to whole pixels.
 *
 * @property width The maximum width in pixels, including fractional values.
 * @property height The maximum height in pixels, including fractional values.
 */
public data class VideoSizeBounds(
    public val width: Float,
    public val height: Float,
)
