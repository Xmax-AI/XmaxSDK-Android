//
//  TrtcRoom.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import ai.xmax.sdk.foundation.rtc.media.RtcRemoteVideoRegistration
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import android.view.TextureView
import android.view.View
import ai.xmax.sdk.foundation.rtc.room.RtcRoomState
import ai.xmax.sdk.foundation.rtc.room.releaseRtcRoomResources
import ai.xmax.sdk.foundation.rtc.RtcRemoteStream
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.foundation.rtc.RtcEventListener
import ai.xmax.sdk.foundation.rtc.RtcMessageQueue
import ai.xmax.sdk.foundation.rtc.RtcQualityListener
import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import ai.xmax.sdk.stream.room.RoomMessageCodec
import android.os.Bundle
import com.tencent.trtc.TRTCCloud
import com.tencent.trtc.TRTCCloudDef
import com.tencent.trtc.TRTCCloudListener
import com.tencent.trtc.TRTCStatistics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject

/**
 * Joins a Tencent RTC room and translates its media and signaling callbacks.
 *
 * @property roomId The string room identifier.
 * @property cloud The native engine leased to this room.
 * @property events The current RTC event listener.
 * @property quality The current quality listener.
 * @property onDestroy Clears platform state owned by this room.
 */
internal class TrtcRoom(
    private val roomId: String,
    private val cloud: TRTCCloud,
    private val events: () -> RtcEventListener?,
    private val quality: () -> RtcQualityListener?,
    private val onDestroy: () -> Unit,
) : RtcRoom {

    /**
     * The custom remote texture renderer.
     */
    private val videoRenderer = TrtcRemoteVideoSink()

    /**
     * The current remote video callback, scoped to the active room.
     */
    private val videoRegistration = RtcRemoteVideoRegistration { streamId ->
        // TRTC validates both formats before clearing the callback.
        cloud.setRemoteVideoRenderListener(
            streamId,
            TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_I420,
            TRTCCloudDef.TRTC_VIDEO_BUFFER_TYPE_BYTE_ARRAY,
            null,
        )
    }

    /**
     * The user whose audio is being observed.
     */
    private var audioListenerUser: String? = null

    /**
     * Serializes sends against room departure.
     */
    private val sendLock = Any()

    /**
     * The lifetime of the signal sending queue.
     */
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Splits and reassembles the TRTC custom command protocol.
     */
    private val codec = RoomMessageCodec("__trtc_chunk__")

    /**
     * The identity and credentials belonging to this room.
     */
    @Volatile
    private var joinConfiguration: RoomJoinConfiguration? = null

    /**
     * Whether the room has stopped accepting native callbacks.
     */
    @Volatile
    private var closed = false

    /**
     * Receives join completion and terminal failures.
     */
    @Volatile
    private var roomListener: ((RtcRoomState) -> Unit)? = null

    /**
     * Paces custom commands within the server's TRTC signaling budget.
     */
    private val sender = RtcMessageQueue(
        scope = sendScope,
        send = ::sendPacket,
        onFailure = { fail("TRTC_SEND_FAILED") },
        encode = codec::encode,
        maxPacketsPerSecond = 29,
        maxBytesPerSecond = 8_000,
    )

    /**
     * Routes native events while this room owns the engine.
     */
    private val listener = object : TRTCCloudListener() {

        /**
         * Resolves the join wait or reports a denied join.
         */
        override fun onEnterRoom(result: Long) {
            if (closed || joinConfiguration == null) return
            if (result >= 0) {
                roomListener?.invoke(RtcRoomState.Joined)
            } else {
                fail("TRTC_ENTER_ROOM_FAILED ($result)")
            }
        }

        /**
         * Reports server departure while allowing the native SDK to reconnect on its own.
         */
        override fun onExitRoom(reason: Int) {
            fail("TRTC_EXIT_ROOM ($reason)")
        }

        /**
         * Reports a reconnect attempt while the room remains active.
         */
        override fun onTryToReconnect() {
            if (!closed && joinConfiguration != null) roomListener?.invoke(RtcRoomState.Reconnecting)
        }

        /**
         * Forwards native errors at the room boundary.
         */
        override fun onError(errCode: Int, errMsg: String?, extraInfo: Bundle?) {
            fail("TRTC_ERROR ($errCode)")
        }

        /**
         * Reports remote video publication from another room participant.
         */
        override fun onUserVideoAvailable(userId: String, available: Boolean) {
            if (accepts(userId)) {
                events()?.onRemoteVideoPublished(RemoteStream(roomId, userId), available)
            }
        }

        /**
         * Clears publication if the publisher leaves before unpublishing video.
         */
        override fun onRemoteUserLeaveRoom(userId: String, reason: Int) {
            onUserVideoAvailable(userId, false)
        }

        /**
         * Reassembles a custom command before forwarding it to the message consumers.
         */
        override fun onRecvCustomCmdMsg(userId: String, cmdID: Int, seq: Int, message: ByteArray) {
            if (cmdID != COMMAND_ID || !accepts(userId)) return
            val complete = codec.decode(userId, message.toString(Charsets.UTF_8)) ?: return
            val event = runCatching { JSONObject(complete) }.getOrNull() ?: return
            val target = event.opt("user_id") as? String
            val configuration = joinConfiguration ?: return
            val credentials = configuration.credentials as? RtcJoinCredentials.Trtc ?: return
            if (!target.isNullOrBlank() && target != configuration.userId && target != credentials.businessUserId) return
            events()?.onUserMessageReceived(RemoteStream(roomId, userId), complete)
        }

        /**
         * Forwards metadata carried by a remote video stream.
         */
        override fun onRecvSEIMsg(userId: String, data: ByteArray) {
            if (accepts(userId)) {
                events()?.onSeiMessageReceived(RemoteStream(roomId, userId), data.toString(Charsets.UTF_8))
            }
        }

        /**
         * Converts Tencent's local and remote network quality ratings.
         */
        override fun onNetworkQuality(
            localQuality: TRTCCloudDef.TRTCQuality,
            remoteQuality: ArrayList<TRTCCloudDef.TRTCQuality>,
        ) {
            if (closed) return
            quality()?.onNetworkQuality(
                TrtcQualityConverter.level(localQuality.quality),
                TrtcQualityConverter.level(remoteQuality.maxOfOrNull { it.quality } ?: 0),
            )
        }

        /**
         * Converts the statistics of main video streams.
         */
        override fun onStatistics(statistics: TRTCStatistics) {
            if (closed) return
            val observer = quality() ?: return
            observer.onUplinkVideoStatistics(
                statistics.localArray?.firstOrNull { it.streamType == STREAM }?.let {
                    TrtcQualityConverter.uplink(it, statistics.upLoss)
                },
            )
            statistics.remoteArray.orEmpty().filter { it.streamType == STREAM }.forEach {
                observer.onDownlinkVideoStatistics(TrtcQualityConverter.downlink(it))
            }
        }
    }

    /**
     * Stores the room lifecycle callback before registering the native listener.
     */
    override fun setEventListener(
        listener: (RtcRoomState) -> Unit,
    ): Int {
        roomListener = listener
        return 0
    }

    /**
     * Joins with string room authorization and manual remote subscriptions.
     */
    override fun join(configuration: RoomJoinConfiguration): Int {
        val credentials = configuration.credentials as? RtcJoinCredentials.Trtc ?: return -1
        val appId = configuration.appId.toIntOrNull()?.takeIf { it > 0 } ?: return -1
        if (credentials.privateMapKey.isBlank()) return -1
        joinConfiguration = configuration
        cloud.addListener(listener)
        cloud.setDefaultStreamRecvMode(false, false)
        cloud.enterRoom(
            TRTCCloudDef.TRTCParams().apply {
                sdkAppId = appId
                userId = configuration.userId
                userSig = credentials.userSig
                strRoomId = configuration.roomId
                privateMapKey = credentials.privateMapKey
                role = TRTCCloudDef.TRTCRoleAnchor
            },
            TRTCCloudDef.TRTC_APP_SCENE_VIDEOCALL,
        )
        return 0
    }

    /**
     * Stops sends and requests departure from the native room.
     */
    override fun leave(): Int {
        val wasJoined = synchronized(sendLock) {
            stopCallbacks()
            joinConfiguration != null
        }
        if (wasJoined) {
            joinConfiguration = null
            cloud.exitRoom()
        }
        return 0
    }

    /**
     * Mutes or publishes the custom video input.
     */
    override fun publishLocalVideo(publish: Boolean): Int {
        cloud.muteLocalVideo(STREAM, !publish)
        return 0
    }

    /**
     * Mutes or publishes the custom PCM input.
     */
    override fun publishLocalAudio(publish: Boolean): Int {
        cloud.muteLocalAudio(!publish)
        return 0
    }

    /**
     * Returns this room's subscriptions and render bindings for one publisher.
     *
     * @param userId The remote TRTC user.
     * @return The media operations associated with this user.
     */
    override fun remoteStream(
        userId: String,
    ): RtcRemoteStream = object : RtcRemoteStream {
        /**
         * Starts the remote decoder without a native view; rendering is handled by the custom sink.
         */
        override fun subscribeVideo(
            subscribe: Boolean,
        ): Int {
            if (subscribe) {
                cloud.startRemoteView(userId, STREAM, null)
            } else {
                cloud.stopRemoteView(userId, STREAM)
            }
            return 0
        }

        /**
         * Enables playback only for the selected remote participant.
         */
        override fun subscribeAudio(
            subscribe: Boolean,
        ): Int {
            cloud.muteRemoteAudio(userId, !subscribe)
            return 0
        }

        /**
         * Attaches the SDK's texture to the decoded stream.
         */
        override fun bindRemoteVideo(
            view: View,
            contentMode: VideoContentMode,
        ): Int {
            val texture = view as? TextureView ?: return -1
            videoRenderer.bind(userId, texture, contentMode)
            return 0
        }

        /**
         * Clears display output for a remote publisher without changing its subscription.
         */
        override fun unbindRemoteVideo(): Int {
            videoRenderer.unbind(userId)
            return 0
        }

        /**
         * Observes and renders decoded I420 pixels before the native callback returns.
         */
        override fun setRemoteVideoFrameListener(
            listener: RtcRemoteVideoSink?,
        ): Int {
            if (listener == null) return videoRegistration.unregister(userId)

            return videoRegistration.register(userId) { isActive ->
                cloud.setRemoteVideoRenderListener(
                    userId,
                    TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_I420,
                    TRTCCloudDef.TRTC_VIDEO_BUFFER_TYPE_BYTE_ARRAY,
                ) { publisher, streamType, frame ->
                    if (isActive() && !closed && publisher == userId && streamType == STREAM) {
                        reportRemoteVideo(
                            userId,
                            frame,
                            listener,
                        )
                    }
                }
            }
        }

        /**
         * Observes one publisher while leaving Tencent's audio playback enabled.
         */
        override fun setRemoteAudioFrameListener(
            listener: RtcRemoteAudioFrameListener?,
        ): Int {
            return setAudioFrameListener(
                userId,
                listener,
            )
        }

        /**
         * Controls audio volume independently of publication and subscription.
         */
        override fun setRemoteAudioVolume(
            volume: Int,
        ): Int {
            cloud.setRemoteAudioVolume(userId, volume)
            return 0
        }
    }

    /**
     * Updates the native PCM callback for the selected user.
     *
     * @param userId The remote TRTC user.
     * @param listener The receiver, or null to remove it.
     * @return Zero when the receiver has been updated.
     */
    private fun setAudioFrameListener(
        userId: String,
        listener: RtcRemoteAudioFrameListener?,
    ): Int {
        if (listener == null && audioListenerUser != userId) return 0
        val sink = listener?.let { TrtcRemoteAudioSink(userId, it) }
        cloud.setAudioFrameListener(sink)
        audioListenerUser = userId.takeIf { sink != null }
        return 0
    }

    /**
     * Delivers a remote frame and reports its display dimensions to current consumers.
     *
     * @param userId The Tencent remote publisher.
     * @param frame The borrowed native I420 frame.
     * @param listener The current consumer of the remote stream.
     */
    private fun reportRemoteVideo(
        userId: String,
        frame: TRTCCloudDef.TRTCVideoFrame,
        listener: RtcRemoteVideoSink,
    ) {
        val pixels = TrtcRemoteVideoFrame.from(frame) ?: return
        try {
            listener.onFrame(pixels)
            listener.onFirstFrame(pixels.displayWidth, pixels.displayHeight)
            videoRenderer.display(userId, pixels)
        } catch (error: Exception) {
            listener.onError(trtcError("TRTC remote video frame processing failed", error))
        }
    }

    /**
     * Enqueues a complete business signal, with coalescing for queued trajectories.
     */
    override fun sendRoomMessage(
        message: String,
        replacingPendingMessage: String?,
        reportFailure: Boolean,
    ): Deferred<Unit> = sender.enqueue(message, replacingPendingMessage, reportFailure)

    /**
     * Discards pending coalescible messages.
     */
    override fun discardPendingMessages(key: String?) = sender.discardPendingMessages(key)

    /**
     * Waits until all currently queued commands have been submitted to TRTC.
     */
    override suspend fun awaitPendingMessages() = sender.flush()

    /**
     * Stops delivery and removes this room's listeners.
     */
    override fun destroy() {
        synchronized(sendLock) { stopCallbacks() }
        try {
            releaseRtcRoomResources(
                {
                    val result = videoRegistration.unregister()
                    if (result < 0) throw trtcError("TRTC remote video sink removal failed: $result")
                },
                {
                    audioListenerUser?.let {
                        setAudioFrameListener(
                            it,
                            null,
                        )
                    }
                },
                { leave() },
                { cloud.removeListener(listener) },
                videoRenderer::close,
            )
        } finally {
            videoRegistration.discard()
            roomListener = null
            onDestroy()
        }
    }

    /**
     * Submits one reliable, unordered broadcast command.
     *
     * @param packet The UTF-8 command payload.
     */
    private fun sendPacket(packet: ByteArray) {
        synchronized(sendLock) {
            if (closed || !cloud.sendCustomCmdMsg(COMMAND_ID, packet, true, false)) {
                throw trtcError("TRTC rejected a room signaling packet")
            }
        }
    }

    /**
     * Determines whether a callback belongs to an active remote participant.
     *
     * @param userId The native participant identifier.
     * @return Whether callback delivery is allowed.
     */
    private fun accepts(userId: String): Boolean {
        val configuration = joinConfiguration ?: return false
        return !closed && userId.isNotBlank() && userId != configuration.userId
    }

    /**
     * Reports a terminal failure unless the client has already closed the room.
     *
     * @param reason The native failure description without credentials.
     */
    private fun fail(reason: String) {
        if (closed || joinConfiguration == null) return
        val failure = "TRTC_ROOM_FAILED ($reason)"
        XmaxLogger.rtc.error(message = { failure })
        roomListener?.invoke(RtcRoomState.Failed(failure))
    }

    /**
     * Stops the room queue and invalidates partially received messages.
     */
    private fun stopCallbacks() {
        if (closed) return
        closed = true
        sender.close()
        sendScope.cancel()
        codec.clear()
    }

    /**
     * Constants for the primary stream and integration-specific message channel.
     */
    companion object {

        /**
         * The main camera stream used by Xmax.
         */
        const val STREAM = TRTCCloudDef.TRTC_VIDEO_STREAM_TYPE_BIG

        /**
         * The broadcast channel carrying Xmax business signals.
         */
        private const val COMMAND_ID = 1
    }
}
