//
//  AgoraRtcPlatform.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.room.RoomJoinConfiguration
import ai.xmax.sdk.foundation.rtc.room.RtcJoinCredentials
import ai.xmax.sdk.foundation.rtc.media.RtcAudioConverter
import ai.xmax.sdk.foundation.rtc.RtcEventListener
import ai.xmax.sdk.foundation.rtc.RtcMessageQueue
import ai.xmax.sdk.foundation.rtc.RtcPlatform
import ai.xmax.sdk.foundation.rtc.RtcQualityListener
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrameListener
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import ai.xmax.sdk.foundation.rtc.room.RtcGenerationMetadata
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcRoom
import ai.xmax.sdk.foundation.rtc.room.RtcRoomState
import ai.xmax.sdk.foundation.rtc.RtcRemoteStream
import ai.xmax.sdk.foundation.rtc.RtcStatsLogger
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import ai.xmax.sdk.stream.room.RoomMessageCodec
import kotlinx.coroutines.Deferred
import android.content.Context
import android.view.View
import io.agora.rtc2.ChannelMediaOptions
import io.agora.rtc2.Constants
import io.agora.rtc2.DataStreamConfig
import io.agora.rtc2.IMetadataObserver
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcConnection
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import io.agora.rtc2.RtcEngineEx
import io.agora.rtc2.UserInfo
import io.agora.rtc2.audio.AudioTrackConfig
import io.agora.rtc2.video.AgoraMetadata
import io.agora.rtc2.video.IVideoFrameObserver
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Creates an Agora engine with the configured App ID, allowing local preview before session creation.
 *
 * @param context The Android context used for system services and media resources.
 * @param appId The RTC App ID, not an App Certificate or room token.
 * @return The RTC platform engine, or null for an empty App ID.
 */
internal fun createAgoraRtcEngine(
    context: Context,
    appId: String,
): RtcPlatform? =
    appId.trim().takeIf(String::isNotEmpty)?.let { AgoraRtcPlatform(
        context,
        it,
    ) }

/**
 * Releases the shared Agora engine and its resources.
 */
internal fun destroyAgoraRtcEngine() = RtcEngine.destroy()

/**
 * Checks video availability from enabled video and capture state without the mute flag.
 *
 * @param state The current state snapshot.
 * @return True if the remote video can be subscribed to.
 */
internal fun isAgoraVideoPublished(
    state: Int,
): Boolean =
    state and Constants.USER_STATE_MUTE_VIDEO == 0 &&
        state and Constants.USER_STATE_ENABLE_VIDEO != 0 &&
        state and Constants.USER_STATE_ENABLE_LOCAL_VIDEO != 0

/**
 * An Agora adapter for RTC engine operations.
 *
 * @param context The Android context used for system services and media resources.
 * @property appId The RTC App ID, not an App Certificate or room token.
 */
private class AgoraRtcPlatform(
    context: Context,
    private val appId: String,
) : RtcPlatform {

    /**
     * Releases the Agora engine.
     */
    override fun destroyEngine() = destroyAgoraRtcEngine()

    /**
     * The RTC event listener.
     */
    private val listener = AtomicReference<RtcEventListener?>()

    /**
     * The network quality, performance, and media statistics listener.
     */
    private val qualityListener = AtomicReference<RtcQualityListener?>()

    /**
     * The active RTC room.
     */
    private val activeRoom = AtomicReference<AgoraRoom?>()

    /**
     * Whether external video input is enabled.
     */
    private var externalVideo = false

    /**
     * The Agora-assigned external audio track identifier.
     */
    private var audioTrackId = -1

    /**
     * The configured uplink encoding settings.
     */
    private var videoEncodingConfiguration: VideoEncodingConfiguration? = null

    /**
     * The underlying Agora RTC engine.
     */
    private val engine: RtcEngineEx

    init {
        engine = RtcEngine.create(
            RtcEngineConfig().apply {
                mContext = context.applicationContext
                mAppId = this@AgoraRtcPlatform.appId
                mChannelProfile = Constants.CHANNEL_PROFILE_LIVE_BROADCASTING
                mEventHandler = object : IRtcEngineEventHandler() {}
            },
        ) as RtcEngineEx

        try {
            checkRtc(
                engine.setPlaybackAudioFrameBeforeMixingParameters(
                    48_000,
                    1,
                    480,
                ),
                "set remote PCM format",
            )
            checkRtc(
                engine.registerAudioFrameObserver(
                    AgoraRtcRemoteAudioSink { channelId, uid ->
                        val room = activeRoom.get()?.takeIf { !it.closed && it.roomId == channelId }
                        room?.let { it.audioSinks[uid] }
                    },
                ),
                "registerAudioFrameObserver",
            )
            checkRtc(
                engine.enableVideo(),
                "enableVideo",
            )
            checkRtc(
                engine.enableLocalVideo(false),
                "disable initial camera capture",
            )
            checkRtc(
                engine.enableLocalAudio(false),
                "disable initial microphone capture",
            )
            checkRtc(
                engine.registerMediaMetadataObserver(
                    object : IMetadataObserver {

                        /**
                         * Returns the SEI capacity reserved for each encoded frame.
                         *
                         * @return The maximum payload size in bytes.
                         */
                        override fun getMaxMetadataSize() = AgoraGenerationFrameMetadata.MAX_SIZE

                        /**
                         * Supplies generation metadata to the local video encoder.
                         *
                         * @param timeStampMs The Agora video timestamp in milliseconds.
                         * @param sourceType The Agora video source type.
                         * @return The current task's frame metadata, or null while idle.
                         */
                        override fun onReadyToSendMetadata(
                            timeStampMs: Long,
                            sourceType: Int,
                        ): ByteArray? = activeRoom.get()?.nextGenerationMetadata(timeStampMs, sourceType)

                        /**
                         * Receives RTC metadata separately from its decoded frame.
                         *
                         * @param metadata The native metadata event. Task confirmation reads the decoded frame.
                         */
                        override fun onMetadataReceived(
                            metadata: AgoraMetadata,
                        ) = Unit
                    },
                    IMetadataObserver.VIDEO_METADATA,
                ),
                "registerMediaMetadataObserver",
            )
            checkRtc(
                engine.registerVideoFrameObserver(
                    object : IVideoFrameObserver {

                        /**
                         * Requests read-only frame observation without modifying native RTC pixels.
                         *
                         * @return The read-only frame processing mode.
                         */
                        override fun getVideoFrameProcessMode() = IVideoFrameObserver.PROCESS_MODE_READ_ONLY

                        /**
                         * Selects the pixel format delivered to the observer.
                         *
                         * @return The I420 pixel format.
                         */
                        override fun getVideoFormatPreference() = IVideoFrameObserver.VIDEO_PIXEL_I420

                        /**
                         * Specifies whether RTC applies rotation before delivering observer frames.
                         *
                         * @return False; rotation remains in frame metadata.
                         */
                        override fun getRotationApplied() = false

                        /**
                         * Specifies whether RTC applies mirroring before delivering observer frames.
                         *
                         * @return False; callback frames are not premirrored.
                         */
                        override fun getMirrorApplied() = false

                        /**
                         * Selects local pre-encode and remote pre-render frame observation.
                         *
                         * @return The observation position bitmask.
                         */
                        override fun getObservedFramePosition() =
                            IVideoFrameObserver.POSITION_PRE_RENDERER or IVideoFrameObserver.POSITION_PRE_ENCODER

                        /**
                         * Allows capture frames to continue through RTC processing.
                         *
                         * @param source The RTC capture source identifier.
                         * @param frame The video frame to process, display, or submit.
                         * @return True to allow RTC to continue using the frame.
                         */
                        override fun onCaptureVideoFrame(
                            source: Int,
                            frame: io.agora.base.VideoFrame,
                        ) = true

                        /**
                         * Observes the input available to Agora immediately before encoding.
                         *
                         * @param source The RTC capture source identifier.
                         * @param frame The video frame to process, display, or submit.
                         * @return True to allow RTC encoding.
                         */
                        override fun onPreEncodeVideoFrame(
                            source: Int,
                            frame: io.agora.base.VideoFrame,
                        ): Boolean {
                            activeRoom.get()?.captureLocalFrame(source, frame)
                            return true
                        }

                        /**
                         * Allows media player frames to continue through RTC processing.
                         *
                         * @param frame The video frame to process, display, or submit.
                         * @param playerId The RTC media player identifier.
                         * @return True to allow RTC to process the player frame.
                         */
                        override fun onMediaPlayerVideoFrame(
                            frame: io.agora.base.VideoFrame,
                            playerId: Int,
                        ) = true

                        /**
                         * Delivers remote render frames to the registered receiver for the current user.
                         *
                         * @param channel The RTC room name.
                         * @param uid The RTC-assigned numeric user identifier.
                         * @param frame The video frame to process, display, or submit.
                         * @return True to allow RTC rendering.
                         */
                        override fun onRenderVideoFrame(
                            channel: String,
                            uid: Int,
                            frame: io.agora.base.VideoFrame,
                        ): Boolean {
                            val room = activeRoom.get()?.takeIf { !it.closed && it.roomId == channel } ?: return true
                            val registration = room.frameSinks[uid] ?: return true
                            val sink = registration.sink

                            try {
                                val remoteFrame = AgoraObservedVideoFrame(
                                    frame,
                                    registration.renderClockOffsetUs,
                                )
                                sink.onFrame(remoteFrame)
                                if (registration.firstFrameReported.get()) return true

                                val width = remoteFrame.displayWidth
                                val height = remoteFrame.displayHeight
                                if (width <= 0 || height <= 0 || !room.canConfirmFirstFrame(remoteFrame)) return true

                                if (registration.firstFrameReported.compareAndSet(false, true)) {
                                    sink.onFirstFrame(
                                        width,
                                        height,
                                    )
                                }
                            } catch (
                                error: Exception,
                            ) {
                                sink.onError(
                                    XmaxError(
                                        XmaxErrorCode.RTC_ERROR,
                                        "Remote video frame processing failed",
                                        cause = error,
                                    ),
                                )
                            }

                            return true
                        }
                    },
                ),
                "registerVideoFrameObserver",
            )
        } catch (
            error: Throwable,
        ) {
            RtcEngine.destroy()
            throw error
        }
    }

    /**
     * Applies the uplink encoder configuration.
     *
     * @param configuration Uplink dimensions, frame rate, bitrate, and encoding preference.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    override fun configureVideoEncoding(
        configuration: VideoEncodingConfiguration,
    ): Int {
        val encoderConfiguration = AgoraRtcVideoConverter.makeEncoderConfiguration(configuration)
        val connection = if (externalVideo) activeRoom.get()?.videoEncodingConnection() else null
        val result = if (connection != null) {
            engine.setVideoEncoderConfigurationEx(
                encoderConfiguration,
                connection,
            )
        } else {
            engine.setVideoEncoderConfiguration(encoderConfiguration)
        }

        if (result >= 0) videoEncodingConfiguration = configuration
        return result
    }

    /**
     * Reapplies the current encoder settings after a source or publication change.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    private fun updateVideoEncoding(): Int =
        videoEncodingConfiguration?.let(::configureVideoEncoding) ?: 0

    /**
     * Submits one external video frame with optional SEI metadata.
     *
     * @param frame The video frame to process, display, or submit.
     * @param seiData Optional video metadata; unused by the current Agora implementation.
     */
    override fun pushExternalVideoFrame(
        frame: VideoFrame,
        seiData: ByteArray?,
    ) {
        // Agora requests generation metadata when it encodes the submitted frame.
        engine.pushExternalVideoFrame(AgoraRtcVideoConverter.convertFrame(frame))
    }

    /**
     * Submits one external 10 ms PCM audio frame.
     *
     * @param frame The PCM audio frame to play or submit.
     */
    override fun pushExternalAudioFrame(
        frame: AudioFrame,
    ) {
        if (audioTrackId < 0) return

        engine.pushExternalAudioFrame(
            RtcAudioConverter.convertFrame(frame),
            frame.timestampUs / 1_000L,
            48_000,
            1,
            Constants.BytesPerSample.TWO_BYTES_PER_SAMPLE,
            audioTrackId,
        )
    }

    /**
     * Selects external frames as the primary video source.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    override fun useExternalVideoSource(): Int {
        val result = engine.setExternalVideoSource(
            true,
            false,
            Constants.ExternalVideoSourceType.VIDEO_FRAME,
        )
        if (result < 0) return result

        externalVideo = true
        return updateVideoEncoding()
    }

    /**
     * Selects external PCM as the primary audio source.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    override fun startExternalAudioSource(): Int {
        if (audioTrackId >= 0) return 0

        val id = engine.createCustomAudioTrack(
            Constants.AudioTrackType.AUDIO_TRACK_DIRECT,
            AudioTrackConfig().apply {
                enableLocalPlayback = false
                enableAudioProcessing = false
            },
        )
        if (id < 0) return id

        audioTrackId = id
        return 0
    }

    /**
     * Stops RTC external audio input.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    override fun stopExternalAudioSource(): Int {
        if (audioTrackId < 0) return 0

        val result = engine.destroyCustomAudioTrack(audioTrackId)
        if (result >= 0) audioTrackId = -1

        return result
    }

    /**
     * Sets the RTC connection and media event listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setEventListener(
        listener: RtcEventListener?,
    ) { this.listener.set(listener) }

    /**
     * Sets the RTC network and media quality listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setQualityListener(
        listener: RtcQualityListener?,
    ) { qualityListener.set(listener) }

    /**
     * Creates the operations for joining a specified RTC room.
     *
     * @param roomId The RTC room identifier.
     * @return The RTC operations for the room.
     */
    override fun createRoom(
        roomId: String,
    ): RtcRoom = AgoraRoom(roomId)

    /**
     * The frame receiver and first-frame state for one listener registration.
     *
     * @property sink The listener receiving decoded video frames.
     * @property renderClockOffsetUs The offset from native video time to the render clock, in microseconds.
     */
    private class RemoteVideoRegistration(
        val sink: RtcRemoteVideoSink,
        val renderClockOffsetUs: Long,
    ) {

        /**
         * Whether this registration has already reported a valid first frame.
         */
        val firstFrameReported = AtomicBoolean(false)
    }

    /**
     * The sending sequence for one generation task.
     *
     * @property id The task ID sent to the generation service.
     * @property usesLocalFrames Whether the SDK supplies the video input and can tag its frames.
     */
    private class GenerationTask(
        val id: String,
        val usesLocalFrames: Boolean,
    ) {

        /**
         * The next input frame number, starting at zero for each task.
         */
        val nextFrameId = AtomicLong()

        /**
         * Pending pixel copies and SEI for this task.
         */
        val inputFrames = AgoraInputFrameTracker()
    }

    /**
     * A room membership with independent callbacks, sending queue, and account mappings; ignores callbacks
     * after leaving.
     *
     * @property roomId The RTC room identifier.
     */
    private inner class AgoraRoom(
        val roomId: String,
    ) : RtcRoom, RtcGenerationMetadata {

        /**
         * Remote frame receivers and their fixed clock offsets, keyed by native UID.
         */
        val frameSinks = ConcurrentHashMap<Int, RemoteVideoRegistration>()

        /**
         * Remote PCM receivers keyed by native UID.
         */
        val audioSinks = ConcurrentHashMap<Int, RtcRemoteAudioFrameListener>()

        /**
         * Whether this room is closed.
         */
        @Volatile var closed = false
            private set

        /**
         * The task tagging outgoing frames and waiting for a tagged decoded result.
         */
        @Volatile private var generationTask: GenerationTask? = null

        /**
         * Serializes changes to the task and to the corresponding local output timeline.
         */
        private val generationLock = Any()

        override var localVideoFrameSink: RtcLocalVideoFrameSink? = null

        /**
         * Starts or clears the sending sequence for the current generation.
         *
         * @param taskId The new generation's task ID, or null when generation stops.
         * @param usesLocalFrames Whether the SDK publishes this task's video input.
         */
        override fun setGenerationTaskId(
            taskId: String?,
            usesLocalFrames: Boolean,
        ) {
            synchronized(generationLock) {
                if (closed && taskId != null) return
                val task = taskId?.let { GenerationTask(it, usesLocalFrames) }
                localVideoFrameSink?.setGeneration(task?.takeIf { it.usesLocalFrames })
                generationTask = task
            }
        }

        /**
         * Encodes the next input frame number for the active task.
         *
         * @param timestampMs The timestamp of the frame receiving SEI.
         * @param source The native video source of the frame.
         * @return The SEI payload, or null when there is no active task.
         */
        fun nextGenerationMetadata(
            timestampMs: Long,
            source: Int,
        ): ByteArray? {
            val task = generationTask?.takeIf { it.usesLocalFrames } ?: return null
            val metadata = AgoraGenerationFrameMetadata(task.id, task.nextFrameId.getAndIncrement())
            val bytes = metadata.encode()
            val sink = localVideoFrameSink ?: return bytes
            val version = sink.listenerVersion(task) ?: return bytes
            task.inputFrames.metadata(AgoraInputFrameTracker.Key(timestampMs, source), version, metadata)?.let { match ->
                sink.dispatchLocalVideo(task, match.version, match.frame, match.metadata)
            }
            return bytes
        }

        /**
         * Copies the borrowed frame while its pixels are valid and associates it with outgoing SEI.
         *
         * @param source The native video source of the frame.
         * @param frame The borrowed local pre-encode frame.
         */
        fun captureLocalFrame(
            source: Int,
            frame: io.agora.base.VideoFrame,
        ) {
            val task = generationTask?.takeIf { it.usesLocalFrames } ?: return
            val sink = localVideoFrameSink ?: return
            val version = sink.listenerVersion(task) ?: return
            if (frame.timestampNs < 0) return
            val input = AgoraObservedVideoFrame(frame, renderClockOffsetUs = 0)
            val bytes = input.width.toLong() * input.height +
                2L * ((input.width + 1L) / 2) * ((input.height + 1L) / 2)
            if (bytes > AgoraInputFrameTracker.MAXIMUM_BYTES) return
            val copy = try {
                input.copy()
            } catch (_: RuntimeException) {
                return
            }
            val key = AgoraInputFrameTracker.Key(frame.timestampNs / 1_000_000L, source)
            task.inputFrames.frame(key, version, copy, bytes)?.let { match ->
                sink.dispatchLocalVideo(task, match.version, match.frame, match.metadata)
            }
        }

        /**
         * Determines whether a decoded result can confirm startup for the active task.
         *
         * Local inputs round-trip the task ID in SEI. Server-read inputs use publication readiness
         * because there is no local input frame to tag.
         *
         * @param frame The decoded frame from the subscribed result stream.
         * @return True if the frame can satisfy the active task's first-frame wait.
         */
        fun canConfirmFirstFrame(
            frame: AgoraObservedVideoFrame,
        ): Boolean {
            val task = generationTask ?: return false
            return !task.usesLocalFrames || frame.generationMetadata?.taskId == task.id
        }

        /**
         * The local numeric UID assigned on room entry.
         */
        private var localUid = 0

        /**
         * The local user's string account.
         */
        private var localAccount = ""

        /**
         * The room data channel identifier.
         */
        private var dataStreamId = -1

        /**
         * The room connection event listener.
         */
        private var stateListener: ((RtcRoomState) -> Unit)? = null

        /**
         * The remote user account mappings.
         */
        private val accounts = ConcurrentHashMap<Int, String>()

        /**
         * Remote video publication state by user.
         */
        private val publications = ConcurrentHashMap<Int, Boolean>()

        /**
         * The signaling packet codec.
         */
        private val codec = RoomMessageCodec()

        /**
         * The scope sending room signals.
         */
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * The ordered room signaling queue.
         */
        private val sender = RtcMessageQueue(
            scope = scope,
            send = { bytes ->
                synchronized(sendLock) {
                    if (!isCurrent()) throw CancellationException("RTC room was closed")

                    val result = engine.sendStreamMessageEx(
                        dataStreamId,
                        bytes,
                        connection(),
                    )
                    if (result < 0) {
                        throw XmaxError(
                            XmaxErrorCode.RTC_ERROR,
                            "Agora room signaling failed: $result",
                        )
                    }
                }
            },
            onFailure = { error ->
                if (isCurrent()) stateListener?.invoke(RtcRoomState.Failed("AGORA_SEND_FAILED (${error.message})"))
            },
        )

        /**
         * Whether room entry has been confirmed.
         */
        @Volatile private var joined = false

        /**
         * The lock protecting signal submission.
         */
        private val sendLock = Any()

        /**
         * Returns the Agora connection identity for this room.
         *
         * @return The RTC connection for this room.
         */
        fun connection() = RtcConnection(
            roomId,
            localUid,
        )

        /**
         * Returns the active room connection used for external video encoding.
         *
         * @return The active room's RTC connection, or null before connection.
         */
        fun videoEncodingConnection(): RtcConnection? =
            if (joined && isCurrent()) connection() else null

        /**
         * Resolves a numeric RTC UID to its business user account.
         *
         * @param uid The RTC-assigned numeric user identifier.
         * @return The business user account associated with the numeric UID.
         */
        fun userId(
            uid: Int,
        ): String = accounts[uid] ?: Integer.toUnsignedString(uid)

        /**
         * Resolves a business account to its numeric RTC UID.
         *
         * @param account The RTC user account string.
         * @return The corresponding numeric RTC user identifier.
         */
        fun uid(
            account: String,
        ): Int {
            accounts.entries.firstOrNull { it.value == account }?.let { return it.key }
            val info = UserInfo()
            if (engine.getUserInfoByUserAccountEx(
                account,
                info,
                connection(),
            ) == 0) {
                accounts[info.uid] = account
                return info.uid
            }

            throw XmaxError(
                XmaxErrorCode.RTC_ERROR,
                "RTC user account is not available: $account",
            )
        }

        /**
         * Checks whether this room remains active and open.
         *
         * @return True if this room is still current.
         */
        private fun isCurrent() = !closed && activeRoom.get() === this

        /**
         * Updates remote video publication state and notifies subscribers.
         *
         * @param uid The RTC-assigned numeric user identifier.
         * @param published Whether the remote video is published.
         */
        private fun publish(
            uid: Int,
            published: Boolean,
        ) {
            if (!isCurrent()) return

            publications[uid] = published
            // Use the business account for remote identity; confirm the result publisher only after account mapping is available.
            if (accounts[uid] != null) listener.get()?.onRemoteVideoPublished(
                RemoteStream(
                    roomId,
                    userId(uid),
                ),
                published,
            )
        }

        /**
         * The room-specific RTC callbacks.
         */
        private val events = object : IRtcEngineEventHandler() {

            /**
             * Confirms successful room entry and wakes its waiter.
             *
             * @param channel The RTC room name.
             * @param uid The RTC-assigned numeric user identifier.
             * @param elapsed The RTC-reported elapsed time, in milliseconds.
             */
            override fun onJoinChannelSuccess(
                channel: String,
                uid: Int,
                elapsed: Int,
            ) {
                if (!isCurrent()) return

                localUid = uid
                dataStreamId = engine.createDataStreamEx(
                    DataStreamConfig().apply {
                        ordered = true
                        syncWithAudio = false
                    },
                    connection(),
                )
                if (dataStreamId < 0) {
                    stateListener?.invoke(RtcRoomState.Failed("AGORA_SEND_FAILED ($dataStreamId)"))
                    return
                }

                joined = true
                stateListener?.invoke(RtcRoomState.Joined)
            }

            /**
             * Updates the mapping between numeric RTC UIDs and user accounts.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param info The user account associated with the numeric UID.
             */
            override fun onUserInfoUpdated(
                uid: Int,
                info: UserInfo,
            ) {
                if (!isCurrent()) return

                val account = info.userAccount?.takeIf(String::isNotBlank) ?: return
                accounts[uid] = account
                publications[uid]?.let { publish(
                    uid,
                    it,
                ) }
            }

            /**
             * Records a remote user joining the room.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param elapsed The RTC-reported elapsed time, in milliseconds.
             */
            override fun onUserJoined(
                uid: Int,
                elapsed: Int,
            ) {
                val info = UserInfo()
                if (isCurrent() && engine.getUserInfoByUidEx(
                    uid,
                    info,
                    connection(),
                ) == 0) onUserInfoUpdated(
                    uid,
                    info,
                )
            }

            /**
             * Clears a departing user's publication state and notifies subscribers.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param reason The reason for the state transition or failure.
             */
            override fun onUserOffline(
                uid: Int,
                reason: Int,
            ) {
                publish(
                    uid,
                    false,
                )
                accounts.remove(uid)
                publications.remove(uid)
            }

            /**
             * Updates video availability from remote mute state.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param muted Whether audio is muted.
             */
            override fun onUserMuteVideo(
                uid: Int,
                muted: Boolean,
            ) = publish(
                uid,
                !muted,
            )

            /**
             * Updates video availability from the remote video module state.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param enabled Whether the capability is enabled.
             */
            override fun onUserEnableVideo(
                uid: Int,
                enabled: Boolean,
            ) = publish(
                uid,
                enabled,
            )

            /**
             * Updates video availability from remote capture state.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param enabled Whether the capability is enabled.
             */
            override fun onUserEnableLocalVideo(
                uid: Int,
                enabled: Boolean,
            ) = publish(
                uid,
                enabled,
            )

            /**
             * Updates remote video publication from user state.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param state The current state snapshot.
             */
            override fun onUserStateChanged(
                uid: Int,
                state: Int,
            ) = publish(
                uid,
                isAgoraVideoPublished(state),
            )

            /**
             * Converts remote video state into subscribable publication state.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param state The current state snapshot.
             * @param reason The reason for the state transition or failure.
             * @param elapsed The RTC-reported elapsed time, in milliseconds.
             */
            override fun onRemoteVideoStateChanged(
                uid: Int,
                state: Int,
                reason: Int,
                elapsed: Int,
            ) {
                if (state == Constants.REMOTE_VIDEO_STATE_STARTING || state == Constants.REMOTE_VIDEO_STATE_DECODING) publish(
                    uid,
                    true,
                )

                if (reason == Constants.REMOTE_VIDEO_STATE_REASON_REMOTE_MUTED || reason == Constants.REMOTE_VIDEO_STATE_REASON_REMOTE_OFFLINE) publish(
                    uid,
                    false,
                )
            }

            /**
             * Reports RTC connection transitions and unrecoverable connection failures.
             *
             * @param state The current state snapshot.
             * @param reason The reason for the state transition or failure.
             */
            override fun onConnectionStateChanged(
                state: Int,
                reason: Int,
            ) {
                if (!isCurrent()) return

                when (state) {
                    Constants.CONNECTION_STATE_RECONNECTING -> stateListener?.invoke(RtcRoomState.Reconnecting)
                    Constants.CONNECTION_STATE_FAILED -> stateListener?.invoke(RtcRoomState.Failed("AGORA_CONNECTION_FAILED ($reason)"))
                }
            }

            /**
             * Reports expired RTC credentials requiring a new business connection.
             */
            override fun onRequestToken() {
                if (isCurrent()) stateListener?.invoke(RtcRoomState.Failed("TOKEN_EXPIRED"))
            }

            /**
             * Delivers room data messages to the signaling handler.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param streamId The remote media stream or data channel identifier.
             * @param data The binary data to read, transfer, or retain.
             */
            override fun onStreamMessage(
                uid: Int,
                streamId: Int,
                data: ByteArray,
            ) {
                if (!isCurrent()) return

                codec.decode(
                    userId(uid),
                    data.toString(Charsets.UTF_8),
                )?.let {
                    listener.get()?.onUserMessageReceived(
                        RemoteStream(
                            roomId,
                            userId(uid),
                        ),
                        it,
                    )
                }
            }

            /**
             * Receives uplink and downlink network quality.
             *
             * @param uid The RTC-assigned numeric user identifier.
             * @param txQuality The RTC uplink network quality rating.
             * @param rxQuality The RTC downlink network quality rating.
             */
            override fun onNetworkQuality(
                uid: Int,
                txQuality: Int,
                rxQuality: Int,
            ) {
                if (isCurrent() && uid == 0) qualityListener.get()?.onNetworkQuality(
                    AgoraRtcQualityConverter.convertLevel(txQuality),
                    AgoraRtcQualityConverter.convertLevel(rxQuality),
                )
            }

            /**
             * Converts local RTC statistics to SDK uplink statistics.
             *
             * @param source The RTC capture source identifier.
             * @param stats The RTC video statistics snapshot.
             */
            override fun onLocalVideoStats(
                source: Constants.VideoSourceType,
                stats: LocalVideoStats,
            ) {
                if (!isCurrent()) return

            val statistics = AgoraRtcQualityConverter.uplinkVideoStatistics(stats)
            RtcStatsLogger.logUplinkVideoStatistics(statistics)
            qualityListener.get()?.onUplinkVideoStatistics(statistics)
                qualityListener.get()?.onPerformanceAlarm(
                    limited = stats.qualityAdaptIndication == 1,
                    suggestedWidth = stats.encodedFrameWidth,
                    suggestedHeight = stats.encodedFrameHeight,
                    suggestedFrameRate = stats.encoderOutputFrameRate,
                )
            }

            /**
             * Converts remote RTC statistics to SDK downlink statistics.
             *
             * @param stats The RTC video statistics snapshot.
             */
            override fun onRemoteVideoStats(
                stats: RemoteVideoStats,
            ) {
                if (!isCurrent()) return

                val account = accounts[stats.uid] ?: return
            val statistics = AgoraRtcQualityConverter.downlinkVideoStatistics(
                account,
                stats,
            )
            RtcStatsLogger.logDownlinkVideoStatistics(statistics)
            qualityListener.get()?.onDownlinkVideoStatistics(statistics)
            }
        }

        /**
         * Replaces the RTC room or engine event listener.
         *
         * @param listener The event listener.
         * @return The RTC result: nonnegative if accepted, negative on failure.
         */
        override fun setEventListener(
            listener: (RtcRoomState) -> Unit,
        ): Int {
            stateListener = listener
            return 0
        }

        /**
         * Joins the RTC room with a business user account.
         *
         * @param configuration The room, user account, App ID, and room token.
         * @return The RTC result: nonnegative if accepted, negative on failure.
         */
        override fun join(
            configuration: RoomJoinConfiguration,
        ): Int {
            val credentials = configuration.credentials as? RtcJoinCredentials.Agora ?: return -2
            if (configuration.appId != appId) return -2

            if (!activeRoom.compareAndSet(
                null,
                this,
            )) return -5

            localAccount = configuration.userId
            val result = engine.joinChannelWithUserAccountEx(
                credentials.token,
                roomId,
                configuration.userId,
                ChannelMediaOptions().apply {
                    channelProfile = Constants.CHANNEL_PROFILE_LIVE_BROADCASTING
                    clientRoleType = Constants.CLIENT_ROLE_BROADCASTER
                    publishCameraTrack = false
                    publishCustomVideoTrack = false
                    publishMicrophoneTrack = false
                    publishCustomAudioTrack = false
                    autoSubscribeAudio = false
                    autoSubscribeVideo = false
                },
                events,
            )

            return result
        }

        /**
         * Updates local video publication according to the publish flag.
         *
         * @param publish True to publish media, false to unpublish it.
         * @return The RTC result: nonnegative if accepted, negative on failure.
         */
        override fun publishLocalVideo(
            publish: Boolean,
        ): Int {
            val result = engine.updateChannelMediaOptionsEx(
                ChannelMediaOptions().apply {
                    publishCustomVideoTrack = publish
                    customVideoTrackId = 0
                },
                connection(),
            )
            if (result < 0) return result

            if (publish && externalVideo) return updateVideoEncoding()

            return result
        }

        /**
         * Updates local audio publication according to the publish flag.
         *
         * @param publish True to publish media, false to unpublish it.
         * @return The RTC result: nonnegative if accepted, negative on failure.
         */
        override fun publishLocalAudio(
            publish: Boolean,
        ): Int = engine.updateChannelMediaOptionsEx(
            ChannelMediaOptions().apply {
                publishCustomAudioTrack = publish
                if (audioTrackId >= 0) publishCustomAudioTrackId = audioTrackId
            },
            connection(),
        )

        /**
         * Binds subscriptions and rendering to a publisher in this room.
         *
         * @param userId The business account of the remote publisher.
         * @return The media operations for this publisher.
         */
        override fun remoteStream(
            userId: String,
        ): RtcRemoteStream {
            val remoteUid = uid(userId)
            return object : RtcRemoteStream {

                /**
                 * Updates remote video subscription.
                 *
                 * @param subscribe True to subscribe, false to unsubscribe.
                 * @return The RTC result: nonnegative if accepted, negative on failure.
                 */
                override fun subscribeVideo(
                    subscribe: Boolean,
                ): Int =
                    engine.muteRemoteVideoStreamEx(
                        remoteUid,
                        !subscribe,
                        connection(),
                    )

                /**
                 * Updates remote audio subscription.
                 *
                 * @param subscribe True to subscribe, false to unsubscribe.
                 * @return The RTC result: nonnegative if accepted, negative on failure.
                 */
                override fun subscribeAudio(
                    subscribe: Boolean,
                ): Int =
                    engine.muteRemoteAudioStreamEx(
                        remoteUid,
                        !subscribe,
                        connection(),
                    )

                /**
                 * Binds a remote user's video to a view with the requested scaling mode.
                 *
                 * @param view The view to bind or unbind.
                 * @param contentMode Aspect-preserving fit or fill scaling.
                 * @return The RTC result: nonnegative if accepted, negative on failure.
                 */
                override fun bindRemoteVideo(
                    view: View,
                    contentMode: VideoContentMode,
                ): Int {
                    return engine.setupRemoteVideoEx(
                        AgoraRtcVideoConverter.makeCanvas(
                            view,
                            contentMode,
                            remoteUid,
                        ),
                        connection(),
                    )
                }

                /**
                 * Unbinds a remote user's video view.
                 *
                 * @return The RTC result: nonnegative if accepted, negative on failure.
                 */
                override fun unbindRemoteVideo(): Int {
                    return engine.setupRemoteVideoEx(
                        AgoraRtcVideoConverter.makeCanvas(
                            null,
                            VideoContentMode.FILL,
                            remoteUid,
                        ),
                        connection(),
                    )
                }

                /**
                 * Replaces the frame listener for a remote stream.
                 *
                 * @param listener The event listener, or null to unregister it.
                 * @return The RTC result: nonnegative if accepted, negative on failure.
                 */
                override fun setRemoteVideoFrameListener(
                    listener: RtcRemoteVideoSink?,
                ): Int {
                    if (listener == null) {
                        frameSinks.remove(remoteUid)
                    } else {
                        val beforeNs = System.nanoTime()
                        val renderTimeUs = System.currentTimeMillis() * 1_000L
                        val afterNs = System.nanoTime()
                        val nativeTimeUs = (beforeNs + (afterNs - beforeNs) / 2) / 1_000L
                        frameSinks[remoteUid] = RemoteVideoRegistration(
                            listener,
                            renderTimeUs - nativeTimeUs,
                        )
                    }
                    return 0
                }

                /**
                 * Sets a publisher's PCM receiver without changing subscriptions or volume.
                 *
                 * @param listener The PCM receiver, or null to unregister it.
                 * @return Zero when the receiver has been updated.
                 */
                override fun setRemoteAudioFrameListener(
                    listener: RtcRemoteAudioFrameListener?,
                ): Int {
                    if (listener == null) audioSinks.remove(remoteUid) else audioSinks[remoteUid] = listener
                    return 0
                }

                /**
                 * Sets playback volume for a remote user's audio.
                 *
                 * @param volume The remote volume, from 0 to 100.
                 * @return The RTC result: nonnegative if accepted, negative on failure.
                 */
                override fun setRemoteAudioVolume(
                    volume: Int,
                ): Int {
                    return engine.adjustUserPlaybackSignalVolumeEx(
                        remoteUid,
                        volume,
                        connection(),
                    )
                }
            }
        }

        /**
         * Sends a message to the current RTC room.
         *
         * @param message The message to send or log.
         * @param replacingPendingMessage The coalescing key; retains only the latest unsent message for the
         * same key.
         * @param reportFailure Whether asynchronous send failure is reported as a room failure.
         * @return The complete send result; cancelling it discards remaining unsent packets.
         */
        override fun sendRoomMessage(
            message: String,
            replacingPendingMessage: String?,
            reportFailure: Boolean,
        ): Deferred<Unit> = synchronized(sendLock) {
            if (!isCurrent() || !joined) throw CancellationException("RTC room was closed")

            sender.enqueue(
                message,
                replacingPendingMessage,
                reportFailure,
            )
        }

        /**
         * Discards coalescible signals that have not started sending.
         *
         * @param key The coalescing key to discard, or null for all coalescible signals.
         */
        override fun discardPendingMessages(
            key: String?,
        ) {
            sender.discardPendingMessages(key)
        }

        /**
         * Waits for queued room signals to be submitted without blocking the main thread.
         */
        override suspend fun awaitPendingMessages() {
            sender.flush()
        }

        /**
         * Leaves the room and clears its publication and subscription state.
         *
         * @return The RTC result: nonnegative if accepted, negative on failure.
         */
        override fun leave(): Int = synchronized(sendLock) {
            if (closed) return 0

            closed = true
            joined = false
            setGenerationTaskId(null, usesLocalFrames = false)
            sender.close()
            scope.cancel()
            codec.clear()
            frameSinks.clear()
            audioSinks.clear()
            activeRoom.compareAndSet(
                this,
                null,
            )
            engine.leaveChannelWithUserAccountEx(
                roomId,
                localAccount,
            )
        }

        /**
         * Destroys the room and releases listeners and asynchronous tasks.
         */
        override fun destroy() {
            leave()
            stateListener = null
            accounts.clear()
            publications.clear()
        }
    }

    /**
     * Checks an RTC result and throws an operation-specific error on failure.
     *
     * @param code The RTC status or error code.
     * @param operation The operation name identifying the failure.
     */
    private fun checkRtc(
        code: Int,
        operation: String,
    ) {
        check(code >= 0) { "Agora $operation failed: $code" }
    }
}
