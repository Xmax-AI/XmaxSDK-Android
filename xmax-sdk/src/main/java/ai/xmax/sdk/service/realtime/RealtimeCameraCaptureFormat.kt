//
//  RealtimeCameraCaptureFormat.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * Preferred camera input before rotation, cropping, and resizing to the output video format.
 *
 * The SDK selects a supported capture mode for the device.
 *
 * @property width The preferred positive capture width in pixels.
 * @property height The preferred positive capture height in pixels.
 * @property fps The preferred positive capture frame rate, or null to use the output frame rate.
 */
public data class RealtimeCameraCaptureFormat @JvmOverloads constructor(
    public val width: Int,
    public val height: Int,
    public val fps: Int? = null,
) {

    /**
     * Validates the requested dimensions and frame rate.
     *
     * @throws XmaxError If the dimensions or an explicit frame rate are not positive.
     */
    internal fun validate() {
        if (width <= 0 || height <= 0 || (fps != null && fps <= 0)) {
            throw XmaxError(
                code = XmaxErrorCode.INVALID_CONFIGURATION,
                message = "Camera capture dimensions and an explicit frame rate must be positive",
            )
        }
    }
}
