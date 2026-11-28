//
//  RtcRoomConnection.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.room

import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import ai.xmax.sdk.foundation.rtc.RtcRemoteStream
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoFrame
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import ai.xmax.sdk.foundation.rtc.rtcOperationError
import ai.xmax.sdk.foundation.rtc.rtcResultError
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Owns the published stream bindings and callbacks of one native room.
 *
 * The manager serializes native registrations and teardown. Callback threads may read
 * registration state without acquiring the manager's native gate.
 *
 * @property roomId The RTC room identifier.
 * @property room The native room interface.
 * @property eventCallbackScope The scope delivering first-frame notifications and errors.
 */
internal class RtcRoomConnection(
    val roomId: String,
    val room: RtcRoom,
    private val eventCallbackScope: CoroutineScope,
) {

    /**
     * The identity distinguishing repeated joins to the same room.
     */
    val id = UUID.randomUUID()

    /**
     * Protects publication bindings and callback delivery state.
     */
    private val stateLock = Any()

    /**
     * Whether media from this room can still be delivered.
     */
    private var active = true

    /**
     * The bound publications retained for cleanup even after a provider replaces them.
     */
    private val remoteStreams = mutableMapOf<String, RtcRemoteStream>()

    /**
     * The remote frame subscription registration.
     */
    private var remoteFrameRegistration: RemoteFrameRegistration? = null

    /**
     * The PCM receiver bound to the active room and engine lease.
     */
    private var remoteAudioRegistration: RemoteAudioRegistration? = null

    /**
     * Returns the bound publication, resolving one if video has not been subscribed yet.
     *
     * @param userId The remote publisher.
     * @return The remote media operations for this room.
     */
    fun remoteStream(
        userId: String,
    ): RtcRemoteStream = synchronized(stateLock) { remoteStreams[userId] } ?: room.remoteStream(userId)

    /**
     * Retains the publication after its video subscription request succeeds.
     *
     * @param userId The remote publisher.
     * @param remote The publication used for this subscription.
     */
    fun rememberRemoteStream(
        userId: String,
        remote: RtcRemoteStream,
    ) {
        synchronized(stateLock) { remoteStreams[userId] = remote }
    }

    /**
     * Stops delivery before the owning manager removes or destroys the room.
     */
    fun invalidateMedia() {
        synchronized(stateLock) { active = false }
    }

    /**
     * Clears both media registrations and releases the native room even if a step fails.
     *
     * @param leave Whether the room has joined and needs a leave request.
     */
    fun close(
        leave: Boolean,
    ) {
        invalidateMedia()
        try {
            releaseRtcRoomResources(
                ::clearRemoteFrameRegistration,
                ::clearRemoteAudioRegistration,
                {
                    if (leave) {
                        runCatching { room.publishLocalVideo(false) }
                        runCatching { room.publishLocalAudio(false) }
                        val result = room.leave()
                        if (result < 0) throw rtcResultError(
                            "leaveRoom",
                            result,
                        )
                    }
                },
                room::destroy,
            )
        } finally {
            synchronized(stateLock) {
                remoteFrameRegistration = null
                remoteAudioRegistration = null
                remoteStreams.clear()
            }
        }
    }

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
    ) {
        if (listener == null) {
            if (synchronized(stateLock) { remoteFrameRegistration?.stream == stream }) {
                clearRemoteFrameRegistration()
            }

            return
        }

        val registration = RemoteFrameRegistration(
            stream,
            remoteStream(stream.userId),
            listener,
        )

        clearRemoteFrameRegistration()
        synchronized(stateLock) { remoteFrameRegistration = registration }

        try {
            val result = registration.remote.setRemoteVideoFrameListener(
                object : RtcRemoteVideoSink {

                    /**
                     * Reports the first subscribed frame and its dimensions.
                     *
                     * @param width The frame width, in pixels.
                     * @param height The frame height, in pixels.
                     */
                    override fun onFirstFrame(
                        width: Int,
                        height: Int,
                    ) {
                        handleRemoteVideoFrame(
                            registration,
                            width,
                            height,
                        )
                    }

                    /**
                     * Receives a frame from the subscribed video stream.
                     *
                     * @param frame The video frame to process, display, or submit.
                     */
                    override fun onFrame(
                        frame: RtcRemoteVideoFrame,
                    ) {
                        // Deliver the borrowed frame synchronously outside the state lock.
                        val active = synchronized(stateLock) { isCurrentFrameRegistration(registration) }
                        if (active) registration.listener.onFrame(frame)
                    }

                    /**
                     * Reports a failure in the current media or RTC operation.
                     *
                     * @param error The operation failure or SDK error.
                     */
                    override fun onError(
                        error: XmaxError,
                    ) {
                        eventCallbackScope.launch {
                            val active = synchronized(stateLock) { isCurrentFrameRegistration(registration) }
                            if (active) registration.listener.onError(error)
                        }
                    }
                },
            )
            if (result < 0) throw rtcResultError(
                "setRemoteVideoSink",
                result,
            )
        } catch (
            error: Throwable,
        ) {
            runCatching { clearRemoteFrameRegistration() }
                .onFailure { if (it !== error) error.addSuppressed(it) }
            if (error is CancellationException || error is XmaxError) throw error

            throw rtcOperationError(
                "setRemoteVideoSink",
                error,
            )
        }
    }

    /**
     * Unregisters remote frames so invalid subscriptions cannot deliver further callbacks.
     */
    private fun clearRemoteFrameRegistration() {
        val registration = synchronized(stateLock) {
            remoteFrameRegistration?.also { it.isActive = false }
        } ?: return
        val result = registration.remote.setRemoteVideoFrameListener(null)
        if (result < 0) throw rtcResultError(
            "setRemoteVideoSink",
            result,
        )

        synchronized(stateLock) { remoteFrameRegistration = null }
    }

    /**
     * Registers PCM output for the active remote stream and rejects obsolete room callbacks.
     *
     * @param stream The remote stream identified by room and user.
     * @param listener The PCM receiver, or null to unregister it.
     */
    fun setRemoteAudioFrameListener(
        stream: RemoteStream,
        listener: RtcRemoteAudioFrameListener?,
    ) {
        if (listener == null) {
            if (synchronized(stateLock) { remoteAudioRegistration?.stream == stream }) {
                clearRemoteAudioRegistration()
            }
            return
        }

        val registration = RemoteAudioRegistration(
            stream,
            remoteStream(stream.userId),
            listener,
        )
        clearRemoteAudioRegistration()
        synchronized(stateLock) { remoteAudioRegistration = registration }
        try {
            val result = registration.remote.setRemoteAudioFrameListener { frame ->
                val active = synchronized(stateLock) {
                    active && registration.isActive && remoteAudioRegistration === registration
                }
                if (active) registration.listener.onFrame(frame)
            }
            if (result < 0) throw rtcResultError(
                "setRemoteAudioFrameListener",
                result,
            )
        } catch (
            error: Throwable,
        ) {
            runCatching { clearRemoteAudioRegistration() }
                .onFailure { if (it !== error) error.addSuppressed(it) }
            if (error is CancellationException || error is XmaxError) throw error

            throw rtcOperationError(
                "setRemoteAudioFrameListener",
                error,
            )
        }
    }

    /**
     * Invalidates PCM delivery before unregistering the native receiver.
     */
    private fun clearRemoteAudioRegistration() {
        val registration = synchronized(stateLock) {
            remoteAudioRegistration?.also { it.isActive = false }
        } ?: return
        val result = registration.remote.setRemoteAudioFrameListener(null)
        if (result < 0) throw rtcResultError(
            "setRemoteAudioFrameListener",
            result,
        )

        synchronized(stateLock) { remoteAudioRegistration = null }
    }

    /**
     * A PCM registration tied to one publication.
     *
     * @property stream The owning remote stream.
     * @property remote The room-scoped stream used for delivery and cleanup.
     * @property listener The PCM receiver.
     * @property isActive Whether native callbacks may still be delivered.
     */
    private class RemoteAudioRegistration(
        val stream: RemoteStream,
        val remote: RtcRemoteStream,
        val listener: RtcRemoteAudioFrameListener,
        var isActive: Boolean = true,
    )

    /**
     * Reports first-frame dimensions only for a valid current subscription.
     *
     * @param registration The remote frame subscription registration.
     * @param width The frame width, in pixels.
     * @param height The frame height, in pixels.
     */
    private fun handleRemoteVideoFrame(
        registration: RemoteFrameRegistration,
        width: Int,
        height: Int,
    ) {
        if (width <= 0 || height <= 0) return

        synchronized(stateLock) {
            if (!isCurrentFrameRegistration(registration) || registration.framePending) return

            registration.framePending = true
        }
        eventCallbackScope.launch {
            val listener = synchronized(stateLock) {
                registration.listener.takeIf { isCurrentFrameRegistration(registration) }
            }

            listener?.onFirstFrame(
                width,
                height,
            )
        }
    }

    /**
     * Checks whether the remote frame listener still belongs to the current room and engine.
     *
     * @param registration The remote frame subscription registration.
     * @return True if the registration belongs to the active connection.
     */
    private fun isCurrentFrameRegistration(
        registration: RemoteFrameRegistration,
    ): Boolean =
        active && registration.isActive && remoteFrameRegistration === registration

    /**
     * A frame registration and the first-frame event for its bound publication.
     *
     * @property stream The remote stream identified by room and user.
     * @property remote The room-scoped stream used for delivery and cleanup.
     * @property listener The event listener.
     * @property isActive Whether this subscription is still active; defaults to true.
     * @property framePending Whether this subscription awaits its first-frame notification; defaults to false.
     */
    private class RemoteFrameRegistration(
        val stream: RemoteStream,
        val remote: RtcRemoteStream,
        val listener: RtcRemoteVideoSink,
        var isActive: Boolean = true,
        var framePending: Boolean = false,
    )
}
