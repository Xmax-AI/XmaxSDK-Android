//
//  RealtimeModel.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

/**
 * A realtime generation model supported by XmaxSDK.
 *
 * [id] identifies the model in server session requests.
 *
 * @property id The model identifier sent to the server.
 * @property displayName The display name shown to developers and users.
 * @property maximumInputPixels The maximum local frame pixel area.
 * @property cameraSizes The camera output dimensions for each supported framing ratio.
 * @property redundantSignalingEnabled Whether generation commands use RTC retries and HTTP relay; defaults to false.
 */
public enum class RealtimeModel(
    public val id: String,
    public val displayName: String,
    public val maximumInputPixels: Int,
    private val cameraSizes: Map<RealtimeCameraRatio, VideoSize>,
    internal val redundantSignalingEnabled: Boolean = false,
) {

    /**
     * The X2.1 realtime generation model.
     */
    X2_1(
        id = "x2.1",
        displayName = "X2.1",
        maximumInputPixels = 2_100_000,
        cameraSizes = mapOf(
            RealtimeCameraRatio.RATIO_16_9 to VideoSize(1_920, 1_080),
            RealtimeCameraRatio.RATIO_9_16 to VideoSize(1_080, 1_920),
            RealtimeCameraRatio.RATIO_1_1 to VideoSize(1_408, 1_408),
            RealtimeCameraRatio.RATIO_3_4 to VideoSize(1_152, 1_536),
            RealtimeCameraRatio.RATIO_4_3 to VideoSize(1_536, 1_152),
        ),
        redundantSignalingEnabled = true,
    ),

    /**
     * The X2.1 Flash realtime generation model.
     */
    X2_1_FLASH(
        id = "x2.1-flash",
        displayName = "X2.1 Flash",
        maximumInputPixels = 960 * 960,
        cameraSizes = mapOf(
            RealtimeCameraRatio.RATIO_9_16 to VideoSize(704, 1_280),
            RealtimeCameraRatio.RATIO_16_9 to VideoSize(1_280, 704),
            RealtimeCameraRatio.RATIO_1_1 to VideoSize(960, 960),
            RealtimeCameraRatio.RATIO_4_3 to VideoSize(1_024, 768),
            RealtimeCameraRatio.RATIO_3_4 to VideoSize(768, 1_024),
        ),
    ),

    ;

    /**
     * Supported video formats; camera dimensions must match exactly, while frame rates are recommended
     * defaults.
     * Images, local videos, and server-read videos retain their input aspect ratio; the server fits
     * them into the closest model canvas.
     */
    public val supportedVideoFormats: List<RealtimeVideoFormat>
        get() = cameraSizes.values.map(::cameraVideoFormat)

    /**
     * The minimum local media and uplink pixel area.
     */
    public val minimumInputPixels: Int
        get() = 200_000

    /**
     * The alignment required for each input dimension when fixed resolution buckets are absent.
     */
    public val inputSizeAlignment: Int
        get() = 32

    /**
     * The default frame rate for media input.
     */
    public val defaultFrameRate: Int
        get() = 30

    /**
     * The recommended portrait format or the first supported format when no portrait is available.
     */
    public val defaultCameraVideoFormat: RealtimeVideoFormat
        get() {
            val formats = supportedVideoFormats
            return formats.firstOrNull { it.width < it.height }
                ?: formats.first()
        }

    /**
     * Resolves a camera framing ratio to the model's fixed output format.
     *
     * @param ratio The requested camera framing ratio.
     * @return The corresponding output dimensions with the model's default frame rate.
     * @throws XmaxError If the model does not support the requested ratio.
     */
    internal fun resolveCameraVideoFormat(
        ratio: RealtimeCameraRatio,
    ): RealtimeVideoFormat {
        val size = cameraSizes[ratio] ?: throw XmaxError(
            XmaxErrorCode.INVALID_CONFIGURATION,
            "Model $id does not support camera ratio $ratio",
        )
        return cameraVideoFormat(size)
    }

    /**
     * Applies the model's default frame rate to a supported camera size.
     *
     * @param size The model-supported camera dimensions.
     * @return The camera output format with default frame rate and encoding settings.
     */
    private fun cameraVideoFormat(
        size: VideoSize,
    ): RealtimeVideoFormat = RealtimeVideoFormat(
        width = size.width,
        height = size.height,
        fps = defaultFrameRate,
    )
}
