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
 * @property cameraFormats The fixed resolution buckets supported by the model.
 * @property redundantSignalingEnabled Whether generation commands use RTC retries and HTTP relay; defaults to false.
 */
public enum class RealtimeModel(
    public val id: String,
    public val displayName: String,
    public val maximumInputPixels: Int,
    private val cameraFormats: List<RealtimeCameraFormat>,
    internal val redundantSignalingEnabled: Boolean = false,
) {

    /**
     * The X2.1 realtime generation model.
     */
    X2_1(
        id = "x2.1",
        displayName = "X2.1",
        maximumInputPixels = 2_100_000,
        cameraFormats = listOf(
            RealtimeCameraFormat.RESOLUTION_1920X1080,
            RealtimeCameraFormat.RESOLUTION_1080X1920,
            RealtimeCameraFormat.RESOLUTION_1408X1408,
            RealtimeCameraFormat.RESOLUTION_1152X1536,
            RealtimeCameraFormat.RESOLUTION_1536X1152,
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
        cameraFormats = listOf(
            RealtimeCameraFormat.RESOLUTION_704X1280,
            RealtimeCameraFormat.RESOLUTION_1280X704,
            RealtimeCameraFormat.RESOLUTION_960X960,
            RealtimeCameraFormat.RESOLUTION_1024X768,
            RealtimeCameraFormat.RESOLUTION_768X1024,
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
        get() = cameraFormats.map { format ->
            RealtimeVideoFormat(
                width = format.size.width,
                height = format.size.height,
                fps = defaultFrameRate,
            )
        }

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
}
