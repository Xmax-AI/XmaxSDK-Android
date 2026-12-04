//
//  RenderControlling.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render

import ai.xmax.sdk.RealtimeVideoTrack
import ai.xmax.sdk.RealtimeMediaFrameListener
import ai.xmax.sdk.RealtimeBeautyErrorListener
import ai.xmax.sdk.RealtimeBeautyOption
import ai.xmax.sdk.VideoSize
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.media.interaction.InteractionFrame

/**
 * The rendering interface used by Core.
 */
internal interface RenderControlling {

    /**
     * Sets serialized remote audio/video output without changing playback.
     *
     * @param listener The output listener, or null to unregister it.
     */
    fun setRemoteMediaFrameListener(
        listener: RealtimeMediaFrameListener?,
    )

    /**
     * Applies the generated result beauty settings to the shared video output.
     *
     * @param option The effect strengths, or null to restore the original result.
     */
    suspend fun setRealtimeBeauty(
        option: RealtimeBeautyOption?,
    ) = Unit

    /**
     * Sets the callback for recoverable result beauty errors.
     *
     * @param listener The error callback, or null to unregister it.
     */
    suspend fun setRealtimeBeautyErrorListener(
        listener: RealtimeBeautyErrorListener?,
    ) = Unit

    /**
     * Sets the subscribed remote stream; null unbinds it.
     *
     * @param stream The remote stream identified by room and user.
     */
    fun setRemoteStream(
        stream: RemoteStream?,
    )

    /**
     * Registers remote rendering and trajectory interactions.
     *
     * @param track The video track to display or bind.
     * @param resolvedMediaSize The fixed, resolved local media dimensions used for interaction coordinates.
     * @param interactionListener The interaction frame callback.
     */
    fun registerRemoteTrack(
        track: RealtimeVideoTrack,
        resolvedMediaSize: VideoSize,
        interactionListener: (InteractionFrame) -> Unit,
    )

    /**
     * Updates the input dimensions used to map touch coordinates on the current result track.
     *
     * @param track The remote video track bound to the existing room.
     * @param size The resolved dimensions of the newly selected local input.
     */
    fun updateRemoteInputSize(
        track: RealtimeVideoTrack,
        size: VideoSize,
    ) = Unit

    /**
     * Waits for the first remote frame ready for display.
     *
     * An expired stream or timeout ends the wait with an error.
     */
    suspend fun waitUntilRemoteFrameReady()

    /**
     * Unregisters a remote track and releases its display resources.
     *
     * @param track The video track to display or bind.
     */
    suspend fun resetRemoteTrack(
        track: RealtimeVideoTrack?,
    )
}
