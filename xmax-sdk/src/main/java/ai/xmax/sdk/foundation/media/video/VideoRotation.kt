//
//  VideoRotation.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import androidx.annotation.RestrictTo

/**
 * The clockwise rotation applied to a video frame.
 *
 * @property degrees The rotation angle, in degrees.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public enum class VideoRotation(
    val degrees: Int,
) {

    /**
     * No rotation.
     */
    ROTATION_0(0),

    /**
     * A 90-degree clockwise rotation.
     */
    ROTATION_90(90),

    /**
     * A 180-degree rotation.
     */
    ROTATION_180(180),

    /**
     * A 270-degree clockwise rotation.
     */
    ROTATION_270(270),
}
