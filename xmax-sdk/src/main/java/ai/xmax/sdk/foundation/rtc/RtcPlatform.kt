//
//  RtcPlatform.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import androidx.annotation.RestrictTo

/**
 * An engine interface separate from connection waits, timeouts, and leases.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public interface RtcPlatform {

    /**
     * Releases the process-wide native engine after its room is destroyed.
     */
    fun destroyEngine() = Unit

    /**
     * Applies the uplink encoder configuration.
     *
     * @param configuration Uplink dimensions, frame rate, bitrate, and encoding preference.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun configureVideoEncoding(
        configuration: VideoEncodingConfiguration,
    ): Int

    /**
     * Submits one external video frame with optional SEI metadata.
     *
     * @param frame The video frame to process, display, or submit.
     * @param seiData The optional SEI payload when the adapter supplies no generation metadata.
     */
    fun pushExternalVideoFrame(
        frame: VideoFrame,
        seiData: ByteArray?,
    )

    /**
     * Submits one external 10 ms PCM audio frame.
     *
     * @param frame The PCM audio frame to play or submit.
     */
    fun pushExternalAudioFrame(
        frame: AudioFrame,
    )

    /**
     * Selects external frames as the primary video source.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun useExternalVideoSource(): Int

    /**
     * Selects external PCM as the primary audio source.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun startExternalAudioSource(): Int

    /**
     * Stops RTC external audio input.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun stopExternalAudioSource(): Int

    /**
     * Sets the RTC connection and media event listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    fun setEventListener(
        listener: RtcEventListener?,
    )

    /**
     * Sets the RTC network and media quality listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    fun setQualityListener(
        listener: RtcQualityListener?,
    )

    /**
     * Creates the operations for joining a specified RTC room.
     *
     * @param roomId The RTC room identifier.
     * @return The room's RTC operations, or null if creation is unavailable.
     */
    fun createRoom(
        roomId: String,
    ): RtcRoom?
}

/**
 * Creates an SDK error describing an RTC failure.
 *
 * @param message The message to send or log.
 */
internal fun rtcError(
    message: String,
): XmaxError = XmaxError(
    code = XmaxErrorCode.RTC_ERROR,
    message = message,
)

/**
 * Creates an operation error with an RTC result code.
 *
 * @param operation The RTC operation name.
 * @param result The RTC status or error code.
 */
internal fun rtcResultError(
    operation: String,
    result: Number,
): XmaxError = rtcError(
    "RTC $operation failed: $result",
)

/**
 * Creates an RTC operation error with an underlying exception.
 *
 * @param operation The RTC operation name.
 * @param cause The underlying exception that caused this error.
 */
internal fun rtcOperationError(
    operation: String,
    cause: Throwable,
): XmaxError = XmaxError(
    code = XmaxErrorCode.RTC_ERROR,
    message = "RTC $operation failed: ${cause.message ?: cause.javaClass.simpleName}",
    cause = cause,
)
