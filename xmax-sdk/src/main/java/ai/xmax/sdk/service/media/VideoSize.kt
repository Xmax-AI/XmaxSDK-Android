//
//  VideoSize.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * Video dimensions in whole pixels.
 *
 * @property width The width in pixels.
 * @property height The height in pixels.
 */
public data class VideoSize(
    public val width: Int,
    public val height: Int,
)
