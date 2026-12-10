//
//  VeRtcRoom.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import ai.xmax.sdk.foundation.rtc.media.RtcRemoteVideoRegistration
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import android.view.View
import com.ss.bytertc.engine.IAudioFrameObserver
import com.ss.bytertc.engine.video.IVideoFrame
import com.ss.bytertc.engine.video.IVideoSink
import com.ss.bytertc.engine.video.RemoteVideoSinkConfig
import com.ss.bytertc.engine.video.RemoteVideoSinkPosition
import com.ss.bytertc.engine.video.VideoApplyRotation
import com.ss.bytertc.engine.data.VideoPixelFormat
import com.ss.bytertc.engine.data.AudioFrameCallbackMethod
import com.ss.bytertc.engine.RTCEngine
import com.ss.bytertc.engine.data.AudioChannel
import com.ss.bytertc.engine.data.AudioFormat
import com.ss.bytertc.engine.data.AudioSampleRate
import ai.xmax.sdk.foundation.rtc.RtcRemoteStream
import ai.xmax.sdk.foundation.rtc.room.RtcRoomState
import ai.xmax.sdk.foundation.rtc.room.releaseRtcRoomResources
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.foundation.rtc.RtcEventListener
import ai.xmax.sdk.foundation.rtc.RtcMessageQueue
import ai.xmax.sdk.foundation.rtc.RtcQualityListener
import ai.xmax.sdk.foundation.rtc.room.RtcGenerationMetadata
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import com.ss.bytertc.engine.RTCRoom
import com.ss.bytertc.engine.RTCRoomConfig
import com.ss.bytertc.engine.UserInfo
import com.ss.bytertc.engine.data.PublishState
import com.ss.bytertc.engine.data.PublishStateChangeReason
import com.ss.bytertc.engine.data.StreamInfo
import com.ss.bytertc.engine.data.SubscribeState
import com.ss.bytertc.engine.data.SubscribeStateChangeReason
import com.ss.bytertc.engine.handler.IRTCRoomEventHandler
import com.ss.bytertc.engine.type.ChannelProfile
import com.ss.bytertc.engine.type.LocalStreamStats
import com.ss.bytertc.engine.type.NetworkQualityStats
import com.ss.bytertc.engine.type.RemoteStreamStats
import com.ss.bytertc.engine.type.RoomState
import com.ss.bytertc.engine.type.RoomStateChangeReason
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Owns one room's publication map, callbacks, and outgoing room text messages.
 *
 * @property roomId The RTC room identifier.
 * @property nativeRoom The native room owned by this adapter.
 * @property engine The engine providing frame and rendering operations for this room.
 * @property events The current media and signaling receiver.
 * @property quality The current network and media statistics receiver.
 * @property onDestroy The callback clearing engine ownership after teardown.
 */
internal class VeRtcRoom(
    private val roomId: String,
    private val nativeRoom: RTCRoom,
    private val engine: RTCEngine,
    private val events: () -> RtcEventListener?,
    private val quality: () -> RtcQualityListener?,
    private val onDestroy: () -> Unit,
) : RtcRoom, RtcGenerationMetadata {

    /**
     * The active task used to tag local frames and confirm decoded results.
     */
    val generationFrames = VeRtcGenerationFrames()

    /**
     * The SDK dispatcher for submitted local generation frames.
     */
    override var localVideoFrameSink: RtcLocalVideoFrameSink?
        get() = generationFrames.localVideoFrameSink
        set(value) {
            generationFrames.localVideoFrameSink = value
        }

    /**
     * Updates the task associated with the room's video frames.
     *
     * @param taskId The active task ID, or null when generation stops.
     * @param usesLocalFrames Whether the SDK publishes this task's video input.
     */
    override fun setGenerationTaskId(
        taskId: String?,
        usesLocalFrames: Boolean,
    ) {
        if (!closed) generationFrames.setTask(taskId, usesLocalFrames)
    }

    /**
     * The active observer of one remote user's PCM.
     */
    @Volatile
    private var audioObserver: Pair<String, IAudioFrameObserver>? = null

    /**
     * The native stream currently bound to the rendering canvas.
     */
    @Volatile
    private var canvasStreamId: String? = null

    /**
     * The native callback for I420 frames after VeRTC postprocessing.
     */
    private val videoSinkConfig = RemoteVideoSinkConfig().apply {
        position = RemoteVideoSinkPosition.AFTER_POST_PROCESS
        pixelFormat = VideoPixelFormat.I420
        applyRotation = VideoApplyRotation.DEGREE_0
    }

    /**
     * The current remote frame sink and its native stream ID.
     */
    private val videoRegistration = RtcRemoteVideoRegistration { streamId ->
        engine.setRemoteVideoSink(
            streamId,
            null,
            videoSinkConfig,
        )
    }

    /**
     * The native main stream ID for each remote RTC user.
     */
    private val streams = ConcurrentHashMap<String, String>()

    /**
     * The users currently publishing a main video stream.
     */
    private val videoPublishers = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    /**
     * Serializes native sends with leaving and destroying the room.
     */
    private val nativeLock = Any()

    /**
     * Whether this room still accepts events and native sends.
     */
    @Volatile
    private var closed = false

    /**
     * The receiver completing join and reporting room failure.
     */
    @Volatile
    private var roomListener: ((RtcRoomState) -> Unit)? = null

    /**
     * The background scope dispatching room messages.
     */
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Orders messages and coalesces pending trajectories while retaining the VeRTC text format.
     */
    private val sender = RtcMessageQueue(
        scope = sendScope,
        send = ::sendPacket,
        onFailure = { fail("VERTC_SEND_FAILED (${it.message})") },
        encode = { listOf(it) },
    )

    /**
     * Bridges the native room callbacks to the provider-independent session.
     */
    private val handler = object : IRTCRoomEventHandler() {
        /**
         * Completes room entry and reports server-enforced departure.
         */
        override fun onRoomStateChangedWithReason(
            roomId: String,
            uid: String,
            state: RoomState,
            reason: RoomStateChangeReason,
        ) {
            if (closed || roomId != this@VeRtcRoom.roomId) return
            when {
                state == RoomState.JOIN_SUCCESS -> roomListener?.invoke(RtcRoomState.Joined)
                reason == RoomStateChangeReason.RECONNECT -> roomListener?.invoke(RtcRoomState.Reconnecting)
                reason == RoomStateChangeReason.INVALID_TOKEN || reason == RoomStateChangeReason.TOKEN_EXPIRED ->
                    fail(reason.name)
                else -> fail("VERTC_CONNECTION_FAILED (${reason.name})")
            }
        }

        /**
         * Stores the stream ID before notifying the SDK that the user has published video.
         */
        override fun onUserPublishStreamVideo(
            streamId: String,
            info: StreamInfo,
            published: Boolean,
        ) {
            if (!accepts(info) || streamId.isBlank()) return
            val userId = info.userId
            if (published) {
                val previous = streams.put(userId, streamId)
                if (previous != streamId) removeVideoPublisher(userId)
                if (videoPublishers.add(userId)) {
                    events()?.onRemoteVideoPublished(RemoteStream(roomId, userId), true)
                }
            } else if (streams[userId] == streamId) {
                removeVideoPublisher(userId)
            }
        }

        /**
         * Records an audio-first publication so that operations can resolve its native stream ID.
         */
        override fun onUserPublishStreamAudio(
            streamId: String,
            info: StreamInfo,
            published: Boolean,
        ) {
            if (published && accepts(info) && streamId.isNotBlank()) streams.putIfAbsent(info.userId, streamId)
        }

        /**
         * Reports a terminal subscription failure for the current published main stream.
         *
         * @param streamId The native stream identifier associated with the result.
         * @param info The room and publisher information.
         * @param state The reported subscription state.
         * @param reason The provider's reason for the state change.
         */
        override fun onVideoSubscribeStateChanged(
            streamId: String?,
            info: StreamInfo?,
            state: SubscribeState,
            reason: SubscribeStateChangeReason,
        ) {
            if (streamId.isNullOrBlank() || info == null) return
            val stream = resolveVideoEventStream(
                streamId,
                info,
            ) ?: return
            if (stream.userId !in videoPublishers) return
            val error = veRtcVideoSubscriptionFailure(
                state,
                reason,
            ) ?: return

            events()?.onRemoteVideoSubscriptionFailed(
                stream,
                error,
            )
        }

        /**
         * Clears a publication when its user leaves before the video-unpublish callback arrives.
         */
        override fun onUserLeave(uid: String, reason: Int) {
            if (!closed) removeVideoPublisher(uid)
        }

        /**
         * Reports an asynchronous failure to publish local video.
         */
        override fun onVideoPublishStateChanged(
            streamId: String?,
            info: StreamInfo?,
            state: PublishState,
            reason: PublishStateChangeReason,
        ) = handlePublishState(state, reason)

        /**
         * Reports an asynchronous failure to publish local audio.
         */
        override fun onAudioPublishStateChanged(
            streamId: String?,
            info: StreamInfo?,
            state: PublishState,
            reason: PublishStateChangeReason,
        ) = handlePublishState(state, reason)

        /**
         * Forwards publication rejections while permitting normal unpublish transitions.
         */
        private fun handlePublishState(
            state: PublishState,
            reason: PublishStateChangeReason,
        ) {
            if (state == PublishState.UNPUBLISHED && reason != PublishStateChangeReason.UNPUBLISH &&
                reason != PublishStateChangeReason.PUBLISH
            ) {
                fail("VERTC_CONNECTION_FAILED (${reason.name})")
            }
        }

        /**
         * Receives realtime room broadcasts, including responses from the generation service.
         */
        override fun onRoomMessageReceived(
            messageId: Long,
            uid: String,
            message: String,
        ) = dispatchMessage(uid, message)

        /**
         * Receives realtime replies sent directly to the session user.
         */
        override fun onUserMessageReceived(
            messageId: Long,
            uid: String,
            message: String,
        ) = dispatchMessage(uid, message)

        /**
         * Reports the connection quality as measured by the local RTC engine.
         */
        override fun onNetworkQuality(
            local: NetworkQualityStats?,
            remote: Array<out NetworkQualityStats>?,
        ) {
            if (!closed && local != null) quality()?.onNetworkQuality(
                VeRtcQualityConverter.convertLevel(local.txQuality),
                VeRtcQualityConverter.convertLevel(local.rxQuality),
            )
        }

        /**
         * Reports uplink video statistics from the current room.
         */
        override fun onLocalStreamStats(
            streamId: String,
            info: StreamInfo,
            stats: LocalStreamStats,
        ) {
            if (!accepts(info)) return
            val video = stats.videoStats ?: return
            quality()?.onUplinkVideoStatistics(
                VeRtcQualityConverter.uplinkVideoStatistics(video),
            )
        }

        /**
         * Reports downlink video statistics for the current publisher.
         */
        override fun onRemoteStreamStats(
            streamId: String,
            info: StreamInfo,
            stats: RemoteStreamStats,
        ) {
            val stream = resolveVideoEventStream(streamId, info) ?: return
            val video = stats.videoStats ?: return
            quality()?.onDownlinkVideoStatistics(
                VeRtcQualityConverter.downlinkVideoStatistics(stream.userId, video),
            )
        }
    }

    /**
     * Installs the native handler before entering the room.
     */
    override fun setEventListener(
        listener: (RtcRoomState) -> Unit,
    ): Int {
        roomListener = listener
        return nativeRoom.setRTCRoomEventHandler(handler)
    }

    /**
     * Joins with manual publishing and subscription to avoid unrelated streams and device capture.
     */
    override fun join(
        configuration: RoomJoinConfiguration,
    ): Int {
        val credentials = configuration.credentials as? RtcJoinCredentials.VeRtc ?: return -1
        return nativeRoom.joinRoom(
            credentials.token,
            UserInfo.create(configuration.userId, ""),
            true,
            RTCRoomConfig(ChannelProfile.CHANNEL_PROFILE_COMMUNICATION, false, false, false, false),
        )
    }

    /**
     * Stops signaling and leaves the native RTC room.
     */
    override fun leave(): Int {
        stopCallbacks()
        return synchronized(nativeLock) { nativeRoom.leaveRoom() }
    }

    /**
     * Updates publication of externally supplied video.
     */
    override fun publishLocalVideo(publish: Boolean): Int = nativeRoom.publishStreamVideo(publish)

    /**
     * Updates publication of externally supplied PCM.
     */
    override fun publishLocalAudio(publish: Boolean): Int = nativeRoom.publishStreamAudio(publish)

    /**
     * Captures the current native stream so cleanup can address it after a publisher replaces it.
     *
     * @param userId The business user ID.
     * @return The media operations for this particular stream binding.
     */
    override fun remoteStream(
        userId: String,
    ): RtcRemoteStream = RemoteMediaStream(
        userId,
        streams[userId],
    )

    /**
     * Uses the same native stream ID for every operation on a remote publication.
     *
     * @property userId The business user ID.
     * @property nativeId The native stream ID at the time the publication was resolved.
     */
    private inner class RemoteMediaStream(
        private val userId: String,
        private val nativeId: String?,
    ) : RtcRemoteStream {

        /**
         * Updates the subscription to this exact native video stream.
         */
        override fun subscribeVideo(
            subscribe: Boolean,
        ): Int = nativeId?.let {
            nativeRoom.subscribeStreamVideo(
                it,
                subscribe,
            )
        } ?: missingStream(subscribe)

        /**
         * Updates the subscription to this exact native audio stream.
         */
        override fun subscribeAudio(
            subscribe: Boolean,
        ): Int = nativeId?.let {
            nativeRoom.subscribeStreamAudio(
                it,
                subscribe,
            )
        } ?: missingStream(subscribe)

        /**
         * Binds the native renderer to the current video stream using aspect-preserving scaling.
         */
        override fun bindRemoteVideo(
            view: View,
            contentMode: VideoContentMode,
        ): Int {
            val streamId = nativeId ?: return -1
            val canvas = VeRtcVideoConverter.makeCanvas(view, contentMode)
            return engine.setRemoteVideoCanvas(streamId, canvas).also { result ->
                if (result >= 0) canvasStreamId = streamId
            }
        }

        /**
         * Clears the native rendering canvas.
         */
        override fun unbindRemoteVideo(): Int {
            val streamId = canvasStreamId?.takeIf { it == nativeId } ?: return 0
            return engine.setRemoteVideoCanvas(
                streamId,
                null,
            ).also { result ->
                if (result >= 0) canvasStreamId = null
            }
        }

        /**
         * Observes decoded I420 frames after postprocessing.
         */
        override fun setRemoteVideoFrameListener(
            listener: RtcRemoteVideoSink?,
        ): Int {
            val nativeStreamId = nativeId ?: return if (listener == null) 0 else -1
            if (listener == null) return videoRegistration.unregister(nativeStreamId)

            return videoRegistration.register(nativeStreamId) { isActive ->
                val firstFrameReported = AtomicBoolean()
                val sink = object : IVideoSink {
                    /**
                     * Delivers a decoded frame and confirms the first frame with the current task ID.
                     *
                     * @param frame The decoded I420 frame borrowed for the duration of the callback.
                     */
                    override fun onFrame(
                        frame: IVideoFrame,
                    ) {
                        if (!isActive() || closed || streams[userId] != nativeStreamId ||
                            frame.pixelFormat() != VideoPixelFormat.I420 || frame.width() <= 0 || frame.height() <= 0
                        ) return

                        try {
                            val remoteFrame = VeRtcRemoteVideoFrame(frame)
                            listener.onFrame(remoteFrame)
                            if (firstFrameReported.get() || !generationFrames.matchesFirstFrame(remoteFrame.generationMetadata)) return
                            if (!isActive() || closed || !firstFrameReported.compareAndSet(false, true)) return

                            listener.onFirstFrame(
                                remoteFrame.displayWidth,
                                remoteFrame.displayHeight,
                            )
                        } catch (error: Exception) {
                            listener.onError(
                                XmaxError(
                                    XmaxErrorCode.RTC_ERROR,
                                    "Volcengine remote video frame processing failed",
                                    cause = error,
                                ),
                            )
                        }
                    }

                    /**
                     * Reports zero custom rendering time because the frame callback only observes.
                     */
                    override fun getRenderElapse(): Int = 0
                }

                engine.setRemoteVideoSink(
                    nativeStreamId,
                    sink,
                    videoSinkConfig,
                )
            }
        }

        /**
         * Observes the publisher's decoded PCM without changing playback.
         */
        override fun setRemoteAudioFrameListener(
            listener: RtcRemoteAudioFrameListener?,
        ): Int {
            val streamId = nativeId ?: return if (listener == null) 0 else -1
            if (listener == null) {
                if (audioObserver?.first != streamId) return 0
                return clearAudioFrameObserver()
            }

            val observer = VeRtcRemoteAudioSink(
                this@VeRtcRoom,
                userId,
                streamId,
                listener,
            )
            val registered = engine.registerAudioFrameObserver(observer)
            if (registered < 0) return registered
            audioObserver = streamId to observer
            val enabled = engine.enableAudioFrameCallback(
                AudioFrameCallbackMethod.AUDIO_FRAME_CALLBACK_REMOTE_USER,
                AudioFormat(
                    AudioSampleRate.AUDIO_SAMPLE_RATE_48000,
                    AudioChannel.AUDIO_CHANNEL_MONO,
                ),
            )
            if (enabled < 0) {
                engine.registerAudioFrameObserver(null)
                audioObserver = null
            }
            return enabled
        }

        /**
         * Sets the remote speaker volume using the user's current audio stream ID.
         */
        override fun setRemoteAudioVolume(
            volume: Int,
        ): Int {
            val streamId = nativeId ?: return -1
            return engine.setRemoteAudioPlaybackVolume(
                streamId,
                volume,
            )
        }
    }

    /**
     * Clears this room's PCM receiver and preserves its handle if native cleanup fails.
     *
     * @return The first native error, or a nonnegative result if both operations succeed.
     */
    private fun clearAudioFrameObserver(): Int {
        val method = AudioFrameCallbackMethod.AUDIO_FRAME_CALLBACK_REMOTE_USER
        val disabled = engine.disableAudioFrameCallback(method)
        val unregistered = engine.registerAudioFrameObserver(null)
        if (disabled >= 0 && unregistered >= 0) audioObserver = null
        return if (disabled < 0) disabled else unregistered
    }

    /**
     * Filters stream events to current main video from this room.
     */
    internal fun resolveVideoEventStream(
        streamId: String,
        info: StreamInfo,
    ): RemoteStream? = if (accepts(info) && streams[info.userId] == streamId) {
        RemoteStream(roomId, info.userId)
    } else {
        null
    }

    /**
     * Checks the room, user, and native stream ID for a remote PCM callback.
     */
    internal fun isAudioStream(
        streamId: String,
        info: StreamInfo,
        userId: String,
    ): Boolean = accepts(info) && info.userId == userId && streams[userId] == streamId

    /**
     * Sends one text message using the realtime service's unfragmented VeRTC wire format.
     */
    override fun sendRoomMessage(
        message: String,
        replacingPendingMessage: String?,
        reportFailure: Boolean,
    ): Deferred<Unit> {
        if (message.toByteArray(Charsets.UTF_8).size > 64 * 1024) {
            throw XmaxError(XmaxErrorCode.INVALID_CONFIGURATION, "Volcengine RTC room messages support up to 64 KiB")
        }
        return sender.enqueue(message, replacingPendingMessage, reportFailure)
    }

    /**
     * Discards pending coalescible messages.
     */
    override fun discardPendingMessages() = sender.discardPendingMessages()

    /**
     * Releases the native room after in-flight native sends have unwound.
     */
    override fun destroy() {
        stopCallbacks()
        try {
            releaseRtcRoomResources(
                {
                    requireVeRtcSuccess(
                        videoRegistration.unregister(),
                        "setRemoteVideoSink",
                    )
                },
                {
                    if (audioObserver != null) requireVeRtcSuccess(
                        clearAudioFrameObserver(),
                        "clearAudioFrameObserver",
                    )
                },
                {
                    canvasStreamId?.let { streamId ->
                        requireVeRtcSuccess(
                            engine.setRemoteVideoCanvas(streamId, null),
                            "setRemoteVideoCanvas",
                        )
                    }
                },
                { synchronized(nativeLock) { nativeRoom.destroy() } },
            )
        } finally {
            videoRegistration.discard()
            canvasStreamId = null
            audioObserver = null
            streams.clear()
            videoPublishers.clear()
            roomListener = null
            onDestroy()
        }
    }

    /**
     * Resumes the room state handler after a terminal error.
     */
    internal fun fail(reason: String) {
        if (!closed) roomListener?.invoke(RtcRoomState.Failed(reason))
    }

    /**
     * Filters events from another room and non-main screen streams.
     */
    private fun accepts(info: StreamInfo): Boolean =
        !closed && info.roomId == roomId && !info.userId.isNullOrBlank() && !info.isScreen

    /**
     * Emits the end of a video publication once even if RTC reports both departure and unpublish.
     *
     * @param userId The user whose publication ended.
     */
    private fun removeVideoPublisher(userId: String) {
        if (videoPublishers.remove(userId)) {
            events()?.onRemoteVideoPublished(RemoteStream(roomId, userId), false)
        }
    }

    /**
     * Treats an already removed stream as successfully unsubscribed.
     */
    private fun missingStream(subscribe: Boolean): Int = if (subscribe) -1 else 0

    /**
     * Forwards native text messages with the SDK's room and user identity.
     */
    private fun dispatchMessage(
        userId: String,
        message: String,
    ) {
        if (!closed && userId.isNotBlank()) {
            events()?.onUserMessageReceived(RemoteStream(roomId, userId), message)
        }
    }

    /**
     * Cancels pending messages and drops callbacks from the departing room.
     */
    private fun stopCallbacks() {
        closed = true
        generationFrames.setTask(null, usesLocalFrames = false)
        sender.close()
        sendScope.cancel()
    }

    /**
     * Submits a message and reports immediate VeRTC rejections.
     *
     * @param packet The queued UTF-8 room message.
     */
    private fun sendPacket(packet: ByteArray) {
        val messageId = synchronized(nativeLock) {
            if (closed) throw CancellationException("Volcengine RTC room was closed")
            nativeRoom.sendRoomMessage(packet.toString(Charsets.UTF_8))
        }
        if (messageId <= 0L) throw veRtcError("sendRoomMessage", messageId)
    }
}

/**
 * Maps terminal VeRTC video subscription rejections to an RTC error.
 *
 * VeRTC retries server errors and missing streams automatically.
 *
 * @param state The reported subscription state.
 * @param reason The provider's reason for the state change.
 * @return The terminal failure, or null for normal transitions and retries.
 */
internal fun veRtcVideoSubscriptionFailure(
    state: SubscribeState,
    reason: SubscribeStateChangeReason,
): XmaxError? {
    if (state != SubscribeState.UNSUBSCRIBED) return null
    if (reason != SubscribeStateChangeReason.OVER_STREAM_SUBSCRIBE_LIMIT &&
        reason != SubscribeStateChangeReason.NO_SUBSCRIBE_PERMISSION
    ) return null

    return XmaxError(
        XmaxErrorCode.RTC_ERROR,
        "Volcengine RTC remote video subscription failed: ${reason.name} (${reason.value()})",
    )
}
