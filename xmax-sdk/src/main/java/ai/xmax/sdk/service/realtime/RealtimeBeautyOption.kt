//
//  RealtimeBeautyOption.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * Beauty strengths for the generated result.
 *
 * Each value must be finite and between 0 and 1.
 * Values default to 0, and all-zero strengths show the original result.
 *
 * @property smoothness The skin smoothing strength.
 * @property lightening The skin lightening strength.
 * @property sharpness The sharpening strength.
 * @property redness The skin redness strength.
 */
public data class RealtimeBeautyOption(
    public val smoothness: Float = 0f,
    public val lightening: Float = 0f,
    public val sharpness: Float = 0f,
    public val redness: Float = 0f,
) {
    init {
        if (smoothness !in 0f..1f || lightening !in 0f..1f || sharpness !in 0f..1f || redness !in 0f..1f) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Beauty strengths must be finite numbers from 0 to 1",
            )
        }
    }

    /**
     * Whether any beauty strength is nonzero.
     */
    internal val isEnabled: Boolean
        get() = smoothness != 0f || lightening != 0f || sharpness != 0f || redness != 0f
}

/**
 * Receives recoverable generated-result beauty failures.
 */
public fun interface RealtimeBeautyErrorListener {

    /**
     * Reports a processing error after the SDK resumes original-result output.
     *
     * @param error The beauty processing failure.
     */
    public fun onError(
        error: XmaxError,
    )
}
