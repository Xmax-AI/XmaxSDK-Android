//
//  RtcRoom.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.room

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.foundation.rtc.RtcRemoteStream
import androidx.annotation.RestrictTo
import kotlinx.coroutines.Deferred

/**
 * The room capabilities abstracted from the RTC vendor.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public interface RtcRoom {

    /**
     * Sets the listener for room lifecycle events.
     *
     * @param listener The event listener.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun setEventListener(
        listener: (RtcRoomState) -> Unit,
    ): Int

    /**
     * Joins the RTC room with a business user account.
     *
     * @param configuration The room, user account, App ID, and room token.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun join(
        configuration: RoomJoinConfiguration,
    ): Int

    /**
     * Leaves the current RTC room.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun leave(): Int

    /**
     * Updates local video publication according to the publish flag.
     *
     * @param publish True to publish media, false to unpublish it.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun publishLocalVideo(
        publish: Boolean,
    ): Int

    /**
     * Updates local audio publication according to the publish flag.
     *
     * @param publish True to publish media, false to unpublish it.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun publishLocalAudio(
        publish: Boolean,
    ): Int

    /**
     * Resolves a remote stream belonging to this room.
     *
     * @param userId The room's business user identifier.
     * @return Media operations for the publisher's current stream.
     */
    fun remoteStream(
        userId: String,
    ): RtcRemoteStream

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
     * Waits for queued signals to reach RTC, throwing if the room leaves or sending fails.
     */
    suspend fun awaitPendingMessages() = Unit

    /**
     * Destroys the room and releases listeners and asynchronous tasks.
     */
    fun destroy()
}

/**
 * A room that sends and verifies video metadata for its current generation task.
 */
internal interface RtcGenerationMetadata {

    /**
     * The output for owned local video frames tagged by the current generation.
     */
    var localVideoFrameSink: RtcLocalVideoFrameSink?

    /**
     * Sets the task used to tag outgoing frames and confirm the first result frame.
     *
     * @param taskId The active task ID, or null when generation stops.
     * @param usesLocalFrames Whether video input is published by the local client.
     */
    fun setGenerationTaskId(
        taskId: String?,
        usesLocalFrames: Boolean,
    )
}

/**
 * Identifies the input frame associated with a generation video frame.
 */
internal interface RtcVideoFrameMetadata {
    val taskId: String
    val frameId: Long?
}

/**
 * Receives owned local video without running app callbacks on the RTC thread.
 */
internal interface RtcLocalVideoFrameSink {

    /**
     * Sets the active generation binding.
     *
     * @param generation The active binding, or null to clear it.
     */
    fun setGeneration(
        generation: Any?,
    )

    /**
     * Returns the listener revision for a generation.
     *
     * @param generation The generation that produced the frame.
     * @return The current registration revision, or null when there is no active receiver.
     */
    fun listenerVersion(
        generation: Any,
    ): Long?

    /**
     * Queues a frame while its generation and listener registration are current.
     *
     * @param generation The generation that produced the frame.
     * @param listenerVersion The registration revision captured with the frame.
     * @param frame The owned I420 frame.
     * @param metadata The identifiers attached to the outgoing frame.
     */
    fun dispatchLocalVideo(
        generation: Any,
        listenerVersion: Long,
        frame: RealtimeVideoFrame,
        metadata: RtcVideoFrameMetadata,
    )
}

/**
 * The lifecycle events reported by an RTC room.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public sealed interface RtcRoomState {

    /**
     * The provider confirmed room entry.
     */
    public data object Joined : RtcRoomState

    /**
     * The provider is trying to restore the existing connection.
     */
    public data object Reconnecting : RtcRoomState

    /**
     * The provider rejected entry or ended the room.
     *
     * @property reason The provider's diagnostic message, including any native error code.
     */
    public data class Failed(
        val reason: String? = null,
    ) : RtcRoomState
}

/**
 * Attempts each room cleanup step and preserves failures in their original order.
 *
 * @param releases The resource releases, ordered from callbacks to their native owner.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public fun releaseRtcRoomResources(
    vararg releases: () -> Unit,
) {
    var failure: Throwable? = null
    for (release in releases) {
        try {
            release()
        } catch (error: Throwable) {
            if (failure == null) failure = error else if (failure !== error) failure.addSuppressed(error)
        }
    }
    failure?.let { throw it }
}
