//
//  RtcManaging.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.VideoContentMode
import android.view.View
import kotlinx.coroutines.Deferred

/**
 * An interface for RTC engines, rooms, media, and remote frames.
 */
internal interface RtcManaging {

    /**
     * Initializes the engine for the provider returned by the session service.
     *
     * @param provider The session's RTC provider.
     * @param appId The provider application ID.
     */
    suspend fun initialize(
        provider: RtcProvider,
        appId: String,
    )

    /**
     * Leaves the room and destroys the RTC engine; repeated calls are safe.
     */
    suspend fun destroy()

    /**
     * Sets the task ID used by providers that attach generation metadata to video.
     *
     * @param taskId The active task ID, or null when generation stops.
     * @param usesLocalFrames Whether video input is published by the local client.
     */
    fun setGenerationTaskId(
        taskId: String?,
        usesLocalFrames: Boolean,
    ) = Unit

    /**
     * Applies the uplink encoder configuration.
     *
     * @param configuration Uplink dimensions, frame rate, bitrate, and encoding preference.
     */
    fun configureVideoEncoding(
        configuration: VideoEncodingConfiguration,
    )

    /**
     * Submits one external video frame with optional SEI metadata.
     *
     * @param frame The video frame to process, display, or submit.
     * @param seiData Optional video metadata; unused by the current Agora implementation.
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
     */
    fun useExternalVideoSource()

    /**
     * Selects external PCM as the primary audio source.
     */
    fun startExternalAudioSource()

    /**
     * Stops RTC external audio input.
     */
    fun stopExternalAudioSource()

    /**
     * Binds a remote stream to its rendering view.
     *
     * @param stream The remote stream identified by room and user.
     * @param view The view to bind or unbind.
     * @param contentMode Aspect-preserving fit or fill scaling.
     */
    fun bindRemoteVideo(
        stream: RemoteStream,
        view: View,
        contentMode: VideoContentMode,
    )

    /**
     * Unbinds a remote stream's rendering view.
     *
     * @param stream The remote stream identified by room and user.
     */
    fun unbindRemoteVideo(
        stream: RemoteStream,
    )

    /**
     * Joins an RTC room and waits for join confirmation.
     *
     * @param configuration The room, user account, App ID, and room token.
     */
    suspend fun joinRoom(
        configuration: RoomJoinConfiguration,
    )

    /**
     * Leaves the active or pending room; repeated calls are safe.
     */
    suspend fun leaveRoom()

    /**
     * Publishes local video.
     */
    fun publishLocalVideo()

    /**
     * Unpublishes local video, safely returning if no room is active.
     */
    fun unpublishLocalVideo()

    /**
     * Publishes local audio.
     */
    fun publishLocalAudio()

    /**
     * Unpublishes local audio, safely returning if no room is active.
     */
    fun unpublishLocalAudio()

    /**
     * Updates remote video subscription.
     *
     * @param userId The room's business user identifier.
     * @param subscribe True to subscribe, false to unsubscribe.
     */
    fun subscribeRemoteVideo(
        userId: String,
        subscribe: Boolean,
    )

    /**
     * Updates remote audio subscription.
     *
     * @param userId The room's business user identifier.
     * @param subscribe True to subscribe, false to unsubscribe.
     */
    fun subscribeRemoteAudio(
        userId: String,
        subscribe: Boolean,
    )

    /**
     * Sets playback volume for a remote user's audio.
     *
     * @param volume The remote volume, from 0 to 100.
     * @param userId The room's business user identifier.
     */
    fun setRemoteAudioVolume(
        volume: Int,
        userId: String,
    )

    /**
     * Sends a message to the current RTC room.
     *
     * @param message The message to send or log.
     * @param replacingPendingMessage The coalescing key; retains only the latest unsent message for the same
     * key.
     * @param reportFailure Whether asynchronous send failure is reported as a room failure.
     * @return The complete send result; cancelling it discards remaining unsent packets.
     */
    fun sendRoomMessage(
        message: String,
        replacingPendingMessage: String? = null,
        reportFailure: Boolean = true,
    ): Deferred<Unit>

    /**
     * Discards coalescible signals that have not started sending.
     *
     * @param key The coalescing key to discard, or null for all coalescible signals.
     */
    fun discardPendingMessages(
        key: String? = null,
    )

    /**
     * Sets the listener for room command receipts.
     *
     * @param listener The room message receiver, or null to unregister it.
     */
    fun setRoomMessageListener(
        listener: ((RemoteStream, String) -> Unit)?,
    )

    /**
     * Waits for queued room signals to be submitted without blocking the main thread.
     */
    suspend fun awaitPendingMessages() = Unit

    /**
     * Sets the RTC connection and media event listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    fun setEventListener(
        listener: RtcEventListener?,
    )

    /**
     * Registers continuous remote frames for the current generation; clearing it also stops the receiver's
     * remote rendering.
     *
     * @param stream The remote stream identified by room and user.
     * @param listener The event listener, or null to unregister it.
     */
    fun setRemoteVideoFrameListener(
        stream: RemoteStream,
        listener: RtcRemoteVideoSink?,
    )

    /**
     * Observes PCM from the current remote publisher without changing playback.
     *
     * @param stream The remote stream identified by room and user.
     * @param listener The PCM receiver, or null to unregister it.
     */
    fun setRemoteAudioFrameListener(
        stream: RemoteStream,
        listener: RtcRemoteAudioFrameListener?,
    )

    /**
     * Sets the RTC network and media quality listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    fun setQualityListener(
        listener: RtcQualityListener?,
    )
}
