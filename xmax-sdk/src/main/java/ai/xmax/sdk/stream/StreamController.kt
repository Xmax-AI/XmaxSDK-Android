//
//  StreamController.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.stream

import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.cleanupResources
import ai.xmax.sdk.cleanupAfterFailure
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import ai.xmax.sdk.AudioFrame
import ai.xmax.sdk.RealtimeTiming
import ai.xmax.sdk.RealtimeContext
import ai.xmax.sdk.RealtimeStartup
import ai.xmax.sdk.RealtimeNetworkQualityListener
import ai.xmax.sdk.RealtimeNetworkQuality
import ai.xmax.sdk.RealtimePerformanceAlarmListener
import ai.xmax.sdk.RealtimePoint
import ai.xmax.sdk.RealtimeVideoFormat
import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.UplinkVideoStatisticsListener
import ai.xmax.sdk.DownlinkVideoStatisticsListener
import ai.xmax.sdk.ErrorMessageFormatter
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.RtcEventListener
import ai.xmax.sdk.foundation.rtc.RtcManaging
import ai.xmax.sdk.service.realtime.RealtimeSessionConnection
import ai.xmax.sdk.stream.encoding.EncodingController
import ai.xmax.sdk.stream.encoding.EncodingControlling
import ai.xmax.sdk.stream.quality.QualityController
import ai.xmax.sdk.stream.quality.QualityConfiguration
import ai.xmax.sdk.stream.quality.QualityChange
import ai.xmax.sdk.stream.quality.QualityControlling
import ai.xmax.sdk.stream.room.RoomController
import ai.xmax.sdk.stream.room.RoomControlling
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.math.roundToInt

/**
 * Coordinates RTC rooms, media streams, encoding, and quality.
 *
 * @property rtcManager The manager for RTC capture, publication, subscription, and rendering.
 * @property roomController The controller for room membership and business signaling.
 * @property encodingController The controller resolving and applying uplink encoding settings.
 * @property qualityController The controller providing network statistics and automatic quality samples.
 * @property errorListener The media failure callback.
 * @property remoteStreamListener The remote stream change callback; null indicates no active result stream.
 * @property generationTiming The generation startup timeout configuration; defaults to `StreamGenerationTiming.live`.
 * @property generationScope The scope handling generation confirmation and completion.
 * @property renderDispatcher The dispatcher for view binding and display updates; defaults to `Dispatchers.Main.immediate`.
 */
internal class StreamController(
    private val rtcManager: RtcManaging,
    private val roomController: RoomControlling = RoomController(rtcManager),
    private val encodingController: EncodingControlling = EncodingController(rtcManager),
    private val qualityController: QualityControlling = QualityController(rtcManager),
    private val errorListener: (XmaxError) -> Unit = {},
    private val remoteStreamListener: (RemoteStream?) -> Unit = {},
    private val generationTiming: StreamGenerationTiming = StreamGenerationTiming.live,
    private val generationScope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default,
    ),
    private val renderDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) : StreamControlling, RtcEventListener {

    /**
     * The lock protecting publication and subscription state.
     */
    private val stateLock = Any()

    /**
     * The mutex serializing generation events and completion notification.
     */
    private val eventGate = ReentrantLock()

    /**
     * The current room and publication state.
     */
    private var state = State()

    /**
     * The playback volume for remote generation audio.
     */
    private val remoteAudioVolumeValue = AtomicInteger(100)

    /**
     * The successfully configured remote playback volume, from 0 to 1.
     */
    override val remoteAudioVolume: Float
        get() = remoteAudioVolumeValue.get() / 100f

    init {
        rtcManager.setEventListener(this)
    }

    /**
     * The fixed media baseline and applied directional transport levels.
     */
    override val qualityConfiguration: QualityConfiguration?
        get() = qualityController.qualityConfiguration

    /**
     * Selects the RTC provider for quality history.
     *
     * @param provider The provider for the current session.
     */
    override fun setRtcProvider(provider: RtcProvider) = qualityController.setRtcProvider(provider)

    /**
     * Prepares independent transport levels from media dimensions and saved history.
     *
     * @param baseline The fixed, resolved media format.
     * @param minimumInputPixels The minimum uplink pixel area.
     * @param publishLocalMedia Whether the connection publishes local video.
     * @param isAdaptiveQualityEnabled Whether to use automatic adaptation and saved quality history.
     * @return The prepared directional quality configuration.
     */
    override fun prepareQuality(
        baseline: RealtimeVideoFormat,
        minimumInputPixels: Int,
        publishLocalMedia: Boolean,
        isAdaptiveQualityEnabled: Boolean,
    ): QualityConfiguration = qualityController.prepareQuality(
        baseline,
        minimumInputPixels,
        publishLocalMedia,
        isAdaptiveQualityEnabled,
    )

    /**
     * Proposes transport adjustments without committing a new level.
     *
     * @param quality The directional network quality.
     * @param sampledAt The sample time on the monotonic millisecond clock.
     * @return Proposed uplink and downlink adjustments.
     */
    override fun proposeQuality(
        quality: RealtimeNetworkQuality,
        sampledAt: Long,
    ): QualityChange = qualityController.proposeQuality(
        quality,
        sampledAt,
    )

    /**
     * Records the outcome of a directional transport adjustment.
     *
     * @param downlink Whether the adjustment affects returned video.
     * @param level The attempted quality level.
     * @param success Whether configuration succeeded.
     */
    override fun completeQuality(
        downlink: Boolean,
        level: Int,
        success: Boolean,
    ) = qualityController.completeQuality(
        downlink,
        level,
        success,
    )

    /**
     * Persists an initially applied level without starting an adaptation cooldown.
     *
     * @param downlink Whether the initial level affects returned video.
     */
    override fun completeInitialQuality(
        downlink: Boolean,
    ) = qualityController.completeInitialQuality(downlink)

    /**
     * Discards consecutive adaptation samples without changing active levels.
     */
    override fun resetQualitySamples() = qualityController.resetQualitySamples()

    /**
     * Clears connection quality state while retaining history and public listeners.
     */
    override fun resetQuality() = qualityController.resetQuality()

    /**
     * Sets the realtime video encoder configuration.
     *
     * @param videoFormat Video dimensions, frame rate, and uplink encoding options.
     */
    override fun setVideoEncoderConfig(
        videoFormat: RealtimeVideoFormat,
    ) {
        encodingController.configure(videoFormat)
    }

    /**
     * Sets the internal adaptation listener independently of your app's network listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setAdaptiveQualityListener(
        listener: ((RealtimeNetworkQuality) -> Unit)?,
    ) {
        qualityController.setAdaptiveQualityListener(listener)
    }

    /**
     * Sets the uplink video statistics listener.
     *
     * Callbacks run on the main thread. The listener remains registered after disconnection.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setUplinkVideoStatisticsListener(
        listener: UplinkVideoStatisticsListener?,
    ) {
        qualityController.setUplinkVideoStatisticsListener(listener)
    }

    /**
     * Sets the downlink video statistics listener.
     *
     * Callbacks run on the main thread. The listener remains registered after disconnection.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setDownlinkVideoStatisticsListener(
        listener: DownlinkVideoStatisticsListener?,
    ) {
        qualityController.setDownlinkVideoStatisticsListener(listener)
    }

    /**
     * Sets the network quality listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setNetworkQualityListener(
        listener: RealtimeNetworkQualityListener?,
    ) {
        qualityController.setNetworkQualityListener(listener)
    }

    /**
     * Sets the device performance alarm listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setPerformanceAlarmListener(
        listener: RealtimePerformanceAlarmListener?,
    ) {
        qualityController.setPerformanceAlarmListener(listener)
    }

    /**
     * Sets remote generated audio volume.
     *
     * The volume is retained for future subscriptions.
     *
     * @param volume The playback volume, from 0 to 1.
     */
    override fun setRemoteAudioVolume(
        volume: Float,
    ) {
        val rtcVolume = (volume * 100f).roundToInt().coerceIn(
            0,
            100,
        )
        val userIds = synchronized(stateLock) {
            state.subscribedRemoteAudioUserIds.toList()
        }

        userIds.forEach { rtcManager.setRemoteAudioVolume(
            rtcVolume,
            it,
        ) }
        remoteAudioVolumeValue.set(rtcVolume)
    }

    /**
     * Joins RTC, publishes media according to its source, and enables appropriate uplink statistics.
     *
     * @param connection The server-provided RTC room, user, credentials, and result publisher.
     * @param includeLocalAudio Whether to publish local audio alongside video.
     * @param publishLocalMedia Whether to publish local media; false for server-read video.
     * @param beforePublish Awaits any remaining camera warmup before local publication.
     * @param ensureActive Checks operation validity and throws on cancellation.
     */
    override suspend fun connect(
        connection: RealtimeSessionConnection,
        includeLocalAudio: Boolean,
        publishLocalMedia: Boolean,
        beforePublish: suspend () -> Unit,
        ensureActive: () -> Unit,
    ) {
        val timing = currentCoroutineContext()[RealtimeTiming.Attempt]
        try {
            // Prepare room identity before joining because remote publication can arrive as soon as entry completes.
            configureRoom(
                connection.room.roomId,
                connection.botName,
            )
            timing?.recordStage(RealtimeTiming.Stage.JOIN_ROOM)
            roomController.join(
                connection,
                ensureActive,
            )
            ensureActive()

            if (publishLocalMedia) {
                timing?.recordStage(RealtimeTiming.Stage.PREPARE_LOCAL_STREAM)
                beforePublish()
                ensureActive()
                publishLocalStream(includeLocalAudio)
            }
        } catch (
            error: Throwable,
        ) {
            cleanupAfterFailure(
                error,
                { resetStream() },
                { roomController.leave() },
            )
            throw XmaxError.from(error)
        }
    }

    /**
     * Clears local publication, remote subscriptions, and generation waits, then leaves the room.
     */
    override suspend fun disconnect() {
        cleanupResources(
            { resetStream() },
            { roomController.leave() },
        )
    }

    /**
     * Whether the current generation requests external input frames.
     */
    internal val isRequestingExternalFrames: Boolean
        get() = synchronized(stateLock) { state.generationTask != null }

    /**
     * Whether local video is currently published to the RTC room.
     */
    private val isLocalVideoPublished: Boolean
        get() = synchronized(stateLock) { state.localVideoPublished }

    /**
     * Checks that publication matches the input's audio settings.
     *
     * @param includeAudio Whether the active input provides audio.
     * @return True if the room has the expected local video and audio publication.
     */
    override fun hasLocalPublication(
        includeAudio: Boolean,
    ): Boolean = synchronized(stateLock) {
        state.localVideoPublished && state.localAudioPublished == includeAudio
    }

    /**
     * Submits local video to RTC while generation requests input frames.
     *
     * @param frame The video frame to process, display, or submit.
     */
    override fun pushLocalVideoFrame(
        frame: VideoFrame,
    ) {
        if (synchronized(stateLock) { state.generationTask != null && state.localVideoPublished }) {
            pushPublishedVideoFrame(frame)
        }
    }

    /**
     * Sends camera frames whenever the local video track is published, including a connection without a task.
     *
     * @param frame The orientation-corrected camera frame.
     */
    fun pushCameraVideoFrame(
        frame: VideoFrame,
    ) {
        if (isLocalVideoPublished) pushPublishedVideoFrame(frame)
    }

    /**
     * Delivers an eligible frame to the active RTC provider.
     *
     * @param frame The independently owned media frame.
     */
    private fun pushPublishedVideoFrame(
        frame: VideoFrame,
    ) {
        try {
            rtcManager.pushExternalVideoFrame(
                frame,
                null,
            )
        } catch (
            error: Throwable,
        ) {
            XmaxLogger.rtc.error(
                message = {
                    "推送 RTC 外部视频帧失败 (Failed to Push External RTC Video Frame)\n" +
                        "├─ ${XmaxLogger.localized(
                            "格式：",
                            "Format: ",
                        )}${frame.format.pixelFormat.value}\n" +
                        "├─ ${XmaxLogger.localized(
                            "分辨率：",
                            "Resolution: ",
                        )}${frame.format.width} × ${frame.format.height}\n" +
                        "├─ ${XmaxLogger.localized(
                            "时间戳：",
                            "Timestamp: ",
                        )}${frame.timestampUs} us\n" +
                        "└─ ${XmaxLogger.localized(
                            "原因：",
                            "Reason: ",
                        )}${ErrorMessageFormatter.format(error)}"
                },
            )
            throw error
        }
    }

    /**
     * Submits audio to RTC while local audio is published.
     *
     * @param frame The PCM audio frame to play or submit.
     */
    override fun pushLocalAudioFrame(
        frame: AudioFrame,
    ) {
        if (!synchronized(stateLock) { state.localAudioPublished }) return

        rtcManager.pushExternalAudioFrame(frame)
    }

    /**
     * Starts generation and waits for result confirmation; output dimensions default to the generation
     * format, and uplink bitrate fields do not control downlink.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     * @param videoFormat Video dimensions, frame rate, and uplink encoding options.
     * @param context The generation prompt and reference media.
     * @param faceRestoration Whether to enable face restoration through `face_replace`.
     * @param targetVideoFormat The downlink output format.
     * @param paddingContain Whether the server fits input and removes padding from output.
     * @return A waiter completed on result confirmation or failed if startup fails.
     */
    override suspend fun beginGeneration(
        taskId: String,
        videoFormat: RealtimeVideoFormat,
        context: RealtimeContext,
        faceRestoration: Boolean,
        targetVideoFormat: RealtimeVideoFormat?,
        paddingContain: Boolean,
    ): CompletableDeferred<Unit> {
        val normalizedTaskId = taskId.trim()
        if (normalizedTaskId.isEmpty()) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Realtime generation task ID cannot be empty",
            )
        }

        val coroutineContext = currentCoroutineContext()
        val startup = coroutineContext[RealtimeStartup]
        val timing = coroutineContext[RealtimeTiming.Attempt]
        val waiter = synchronized(stateLock) {
            if (state.roomId.isEmpty()) {
                throw XmaxError(
                    XmaxErrorCode.RTC_ERROR,
                    "RTC room is not configured",
                )
            }

            if (state.generationTask != null) {
                throw XmaxError(
                    XmaxErrorCode.RTC_ERROR,
                    "Realtime generation is already active",
                )
            }

            GenerationWaiter(normalizedTaskId).also {
                state.generationTask = GenerationTask(
                    normalizedTaskId,
                    context.referenceVideo != null,
                )
                state.generationWaiter = it
                rtcManager.setGenerationTaskId(
                    normalizedTaskId,
                    usesLocalFrames = context.referenceVideo == null,
                )
            }
        }

        if (startup == null) {
            waiter.timeoutJob = generationScope.launch {
                delay(generationTiming.timeoutMillis)
                rejectGenerationStart(
                    normalizedTaskId,
                    XmaxError(
                        XmaxErrorCode.TIMEOUT,
                        "Realtime generation start timed out",
                    ),
                )
            }
        }

        try {
            timing?.recordStage(RealtimeTiming.Stage.SUBMIT_START)
            val command = roomController.startGeneration(
                normalizedTaskId,
                videoFormat,
                context,
                faceRestoration,
                targetVideoFormat,
                paddingContain,
                startup,
            )
            if (startup == null) {
                withTimeout(generationTiming.timeoutMillis) { awaitCommand(command) }
            } else {
                awaitCommand(command)
            }

            synchronized(stateLock) { waiter.signalSent = true }
            timing?.recordStage(RealtimeTiming.Stage.WAIT_REMOTE_STREAM)

            // The Agora bot may publish before start; reuse its subscription but await a fresh first frame for this task.
            withContext(renderDispatcher) {
                eventGate.withLock {
                    val users = synchronized(stateLock) { state.subscribedRemoteUserIds.toList() }

                    users.forEach { confirmRemoteStream(
                        RemoteStream(
                            state.roomId,
                            it,
                        ),
                    ) }
                }
            }

            return waiter.result
        } catch (
            error: Throwable,
        ) {
            rejectGenerationStart(
                normalizedTaskId,
                error,
            )
            cleanupAfterFailure(
                error,
                { stopGeneration(normalizedTaskId) },
            )
            throw XmaxError.from(error)
        }
    }

    /**
     * Enables network video completion notification after both the server completion event and first frame.
     *
     * @param onFinish The completion callback for the network video task, or null to omit it.
     */
    override fun activateNetworkVideoCompletion(
        onFinish: (() -> Unit)?,
    ) {
        val task = synchronized(stateLock) {
            state.generationTask?.takeIf { it.isNetworkVideo && !it.completionCancelled }?.also {
                it.onFinish = onFinish
                it.completionReady = true
            }
        } ?: return

        scheduleNetworkVideoCompletion(task)
    }

    /**
     * Receives structured task notifications from remote room users.
     *
     * @param stream The remote stream identified by room and user.
     * @param message The message to send or log.
     */
    override fun onUserMessageReceived(
        stream: RemoteStream,
        message: String,
    ) {
        val event = runCatching { org.json.JSONObject(message) }.getOrNull() ?: return
        if (event.optString("event") != "video_stopped") return

        val task = synchronized(stateLock) {
            state.generationTask?.takeIf {
                it.isNetworkVideo && event.optString("uid") == it.id &&
                    stream.roomId == state.roomId && stream.userId.isNotBlank() &&
                    (state.botName.isEmpty() || stream.userId == state.botName)
            }?.also { it.finished = true }
        } ?: return

        scheduleNetworkVideoCompletion(task)
    }

    /**
     * Schedules completion notification for the current network video task.
     *
     * @param task The current generation task state.
     */
    private fun scheduleNetworkVideoCompletion(
        task: GenerationTask,
    ) {
        val shouldSchedule = synchronized(stateLock) {
            if (state.generationTask !== task || task.completionCancelled || !task.finished || !task.completionReady ||
                task.completionScheduled || task.onFinish == null
            ) false else {
                task.completionScheduled = true
                true
            }
        }
        if (!shouldSchedule) return

        generationScope.launch(renderDispatcher) {
            // Recheck task ownership on the main thread so queued notifications cannot reach a task created after close or retry.
            val callback = synchronized(stateLock) {
                task.onFinish.takeIf { state.generationTask === task && !task.completionCancelled }
            }

            runCatching { callback?.invoke() }.onFailure {
                XmaxLogger.stream.warn(message = { "Network video completion listener failed: ${it.message}" })
            }
        }
    }

    /**
     * Subscribes to generated audio after remote video is ready and keeps it enabled for the task.
     */
    override fun activateRemoteAudio() {
        eventGate.withLock {
            val (task, stream) = synchronized(stateLock) {
                val task = state.generationTask
                val stream = state.activeRemoteStream
                if (task != null && stream != null) task to stream else null
            } ?: throw XmaxError(
                XmaxErrorCode.RTC_ERROR,
                "Remote generation audio stream is unavailable",
            )

            subscribeRemoteAudio(stream.userId)
            synchronized(stateLock) { task.remoteAudioActivated = true }
        }
    }

    /**
     * Sends an active task's condition update.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     * @param videoFormat Video dimensions, frame rate, and uplink encoding options.
     * @param context The generation prompt and reference media.
     * @param faceRestoration Whether to enable face restoration through `face_replace`.
     * @param paddingContain Whether the server fits input and removes padding from output.
     */
    override suspend fun updateGeneration(
        taskId: String,
        videoFormat: RealtimeVideoFormat,
        context: RealtimeContext,
        faceRestoration: Boolean,
        paddingContain: Boolean,
    ) {
        awaitCommand(
            roomController.changeGenerationCondition(
                taskId,
                videoFormat,
                context,
                faceRestoration,
                paddingContain,
                currentCoroutineContext()[RealtimeStartup],
            ),
        )
    }

    /**
     * Stops generation and clears its result stream.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     */
    override suspend fun stopGeneration(
        taskId: String,
    ) {
        val result = stopStreamGeneration(taskId) ?: return
        if (taskId.isNotEmpty() && result.taskId.isEmpty()) return

        roomController.stopGeneration(result.taskId)
    }

    /**
     * Updates downlink dimensions and bitrate, estimating bitrate at a fixed 24 fps.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     * @param targetVideoFormat The downlink output format.
     * @param ensureActive Checks operation validity and throws on cancellation.
     */
    override suspend fun updateDownlinkVideoResolution(
        taskId: String,
        targetVideoFormat: RealtimeVideoFormat,
        ensureActive: () -> Unit,
    ) {
        val sending = eventGate.withLock {
            synchronized(stateLock) {
                ensureActive()
                val task = state.generationTask
                if (task == null || task.id != taskId || task.completionCancelled || state.activeRemoteStream == null) {
                    throw CancellationException("Downlink video update requires the current active generation")
                }

                roomController.changeTargetSize(
                    taskId,
                    targetVideoFormat,
                    ensureActive,
                )
            }
        }

        awaitCommand(sending)
        ensureActive()
    }

    /**
     * Waits for one command send and forwards caller cancellation to its queued attempts.
     *
     * @param sending The logical command's first-send result.
     */
    private suspend fun awaitCommand(
        sending: Deferred<Unit>,
    ) {
        try {
            sending.await()
        } catch (error: CancellationException) {
            sending.cancel()
            throw error
        }
    }

    /**
     * Sends a generation task's trajectory.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     * @param points Normalized media trajectory points from 0 to 1.
     */
    override suspend fun sendTracks(
        taskId: String,
        points: List<RealtimePoint>,
    ) {
        roomController.sendTracks(
            taskId,
            points,
        )
    }

    /**
     * Handles remote publication changes only for the current room, excluding stale room events.
     *
     * @param stream The remote stream identified by room and user.
     * @param published Whether the remote video is published.
     */
    override fun onRemoteVideoPublished(
        stream: RemoteStream,
        published: Boolean,
    ) {
        eventGate.withLock {
            val normalizedUserId = stream.userId.trim()
            if (normalizedUserId.isEmpty()) return

            val currentState = synchronized(stateLock) { state.copy() }
            if (currentState.roomId.isEmpty() || currentState.roomId != stream.roomId ||
                (currentState.botName.isNotEmpty() && currentState.botName != normalizedUserId)
            ) {
                return
            }

            if (published) {
                subscribeRemoteVideo(normalizedUserId)
                confirmRemoteStream(stream)
            } else {
                val (subscribed, shouldClear) = synchronized(stateLock) {
                    val subscribed = state.subscribedRemoteUserIds.remove(normalizedUserId)
                    val active = state.activeRemoteStream?.userId == normalizedUserId
                    if (active) state.activeRemoteStream = null
                    subscribed to active
                }

                if (shouldClear) clearRemoteStream()
                unsubscribeRemoteAudio(normalizedUserId)
                if (subscribed) performCleanup(
                    "取消订阅 RTC 远端视频失败 (Failed to Unsubscribe RTC Remote Video)",
                ) {
                    rtcManager.subscribeRemoteVideo(
                        normalizedUserId,
                        false,
                    )
                }
            }
        }
    }

    /**
     * Fails startup or reports a runtime error for the current result subscription.
     *
     * @param stream The remote stream whose subscription failed.
     * @param error The provider's subscription failure.
     */
    override fun onRemoteVideoSubscriptionFailed(
        stream: RemoteStream,
        error: XmaxError,
    ) {
        eventGate.withLock {
            val userId = stream.userId.trim()
            val taskId = synchronized(stateLock) {
                if (state.roomId != stream.roomId || (state.botName.isNotEmpty() && state.botName != userId) ||
                    !state.subscribedRemoteUserIds.remove(userId)
                ) return

                state.generationWaiter?.taskId
            }

            if (taskId != null) {
                rejectGenerationStart(
                    taskId,
                    error,
                )
            } else {
                reportError(error)
            }
        }
    }

    /**
     * Reports an unrecoverable failure in the current RTC room.
     *
     * @param roomId The RTC room identifier.
     * @param error The operation failure or SDK error.
     */
    override fun onRoomTerminated(
        roomId: String,
        error: XmaxError,
    ) {
        if (synchronized(stateLock) { state.roomId == roomId }) reportError(error)
    }

    /**
     * Handles SEI carried by remote video.
     *
     * @param stream The remote stream identified by room and user.
     * @param message The message to send or log.
     */
    override fun onSeiMessageReceived(
        stream: RemoteStream,
        message: String,
    ) {
        // Agora checks the task metadata attached to decoded video frames.
    }

    /**
     * Confirms the current result stream and restores audio already activated for the task.
     *
     * @param stream The remote stream identified by room and user.
     */
    private fun confirmRemoteStream(
        stream: RemoteStream,
    ) {
        eventGate.withLock {
            val task: GenerationTask
            val waiter: GenerationWaiter?
            synchronized(stateLock) {
                task = state.generationTask ?: return
                if (stream.roomId != state.roomId || stream.userId !in state.subscribedRemoteUserIds ||
                    (state.botName.isNotEmpty() && stream.userId != state.botName)
                ) return

                waiter = state.generationWaiter
                if (waiter != null && !waiter.signalSent) return

                if (waiter == null && state.activeRemoteStream == stream) return
            }

            try {
                remoteStreamListener(stream)
                qualityController.setDownlinkVideoStatisticsUser(stream.userId)
                val restoreAudio = synchronized(stateLock) {
                    if (state.generationTask !== task) return

                    state.activeRemoteStream = stream
                    task.remoteAudioActivated
                }
                if (restoreAudio) subscribeRemoteAudio(stream.userId)

                resolveGenerationStart(task.id)
            } catch (
                error: Throwable,
            ) {
                if (waiter != null) rejectGenerationStart(
                    task.id,
                    XmaxError.from(error),
                )
                else reportError(XmaxError.from(error))
            }
        }
    }

    /**
     * Sets the room and bot identities used by subscription and signaling.
     *
     * @param roomId The RTC room identifier.
     * @param botName The user publishing generated results.
     */
    private fun configureRoom(
        roomId: String,
        botName: String?,
    ) {
        val normalizedRoomId = roomId.trim()
        if (normalizedRoomId.isEmpty()) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "RTC room ID cannot be empty",
            )
        }

        synchronized(stateLock) {
            if (state.localVideoPublished || state.localAudioPublished ||
                state.subscribedRemoteUserIds.isNotEmpty() || state.generationTask != null
            ) {
                throw XmaxError(
                    XmaxErrorCode.INVALID_CONFIGURATION,
                    "Reset the current RTC room before configuring another one",
                )
            }

            state.roomId = normalizedRoomId
            state.botName = botName?.trim().orEmpty()
        }
    }

    /**
     * Publishes local video and optional audio, rolling back partial publication on failure.
     *
     * @param includeAudio Whether to publish local audio.
     */
    override suspend fun publishLocalStream(
        includeAudio: Boolean,
    ) {
        val currentState = synchronized(stateLock) { state.copy() }
        if (currentState.roomId.isEmpty()) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Configure an RTC room before publishing the local stream",
            )
        }

        var publishedVideo = false

        try {
            currentCoroutineContext()[RealtimeTiming.Attempt]?.recordStage(RealtimeTiming.Stage.PUBLISH_LOCAL_STREAM)
            if (!currentState.localVideoPublished) {
                rtcManager.publishLocalVideo()
                synchronized(stateLock) { state.localVideoPublished = true }
                publishedVideo = true
            }

            if (includeAudio && !currentState.localAudioPublished) {
                rtcManager.publishLocalAudio()
                synchronized(stateLock) { state.localAudioPublished = true }
            }
            qualityController.setUplinkVideoStatisticsEnabled(true)
        } catch (
            error: Throwable,
        ) {
            if (publishedVideo) {
                cleanupAfterFailure(error, { unpublishLocalStream() })
            }

            throw XmaxError.from(error)
        }
    }

    /**
     * Unpublishes each local track and records the provider's successful changes.
     */
    override suspend fun unpublishLocalStream() {
        val (audio, video) = synchronized(stateLock) { state.localAudioPublished to state.localVideoPublished }
        cleanupResources(
            {
                if (audio) {
                    rtcManager.unpublishLocalAudio()
                    synchronized(stateLock) { state.localAudioPublished = false }
                }
            },
            {
                if (video) {
                    rtcManager.unpublishLocalVideo()
                    synchronized(stateLock) { state.localVideoPublished = false }
                    qualityController.setUplinkVideoStatisticsEnabled(false)
                }
            },
        )
    }

    /**
     * Clears stream state, local publication, and remote subscriptions.
     */
    private suspend fun resetStream() {
        qualityController.resetQuality()
        qualityController.setUplinkVideoStatisticsEnabled(false)
        stopStreamGeneration("")
        val subscriptions = synchronized(stateLock) { state.subscribedRemoteUserIds.sorted() }
        subscriptions.forEach { userId ->
            performCleanup(
                "取消订阅 RTC 远端视频失败 (Failed to Unsubscribe RTC Remote Video)",
            ) { rtcManager.subscribeRemoteVideo(userId, false) }
        }
        performCleanup("取消发布 RTC 本地流失败 (Failed to Unpublish RTC Local Stream)") { unpublishLocalStream() }
        synchronized(stateLock) { state = State() }
    }

    /**
     * Removes the current task and waiter, retaining a cleanup snapshot.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     * @return Resources to clean up for the stopped task, or null without a matching task.
     */
    private suspend fun stopStreamGeneration(
        taskId: String,
    ): StopResult? {
        roomController.cancelGenerationCommands(taskId)
        // Invalidate queued completion notifications before dispatching display cleanup to the main thread.
        synchronized(stateLock) {
            state.generationTask?.takeIf { taskId.isEmpty() || it.id == taskId }?.let {
                it.completionCancelled = true
                it.onFinish = null
            }
        }
        return withContext(NonCancellable + renderDispatcher) {
            // Restore local preview before clearing the remote canvas on the main thread; do not hold event or rendering locks during dispatch.
            eventGate.withLock {
                val result = synchronized(stateLock) {
                    val currentTaskId = state.generationTask?.id.orEmpty()
                    if (taskId.isNotEmpty() && taskId != currentTaskId) return@withContext null

                    StopResult(
                        taskId = currentTaskId,
                        waiter = state.generationWaiter,
                        remoteAudioUserIds = state.subscribedRemoteAudioUserIds.toSet(),
                    ).also {
                        state.generationTask = null
                        rtcManager.setGenerationTaskId(
                            null,
                            usesLocalFrames = false,
                        )
                        state.generationWaiter = null
                        state.activeRemoteStream = null
                        state.subscribedRemoteAudioUserIds.clear()
                    }
                }

                result.waiter?.let {
                    it.timeoutJob?.cancel()
                    it.result.completeExceptionally(
                        CancellationException("Realtime generation start cancelled"),
                    )
                }
                result.remoteAudioUserIds.sorted().forEach {
                    performCleanup(
                        "取消订阅 RTC 远端音频失败 (Failed to Unsubscribe RTC Remote Audio)",
                    ) {
                        rtcManager.subscribeRemoteAudio(
                            it,
                            false,
                        )
                    }
                }
                clearRemoteStream()
                result
            }
        }
    }

    /**
     * Subscribes to video from the current result publisher.
     *
     * @param userId The room's business user identifier.
     */
    private fun subscribeRemoteVideo(
        userId: String,
    ) {
        if (synchronized(stateLock) { userId in state.subscribedRemoteUserIds }) return

        try {
            rtcManager.subscribeRemoteVideo(
                userId,
                true,
            )
            synchronized(stateLock) { state.subscribedRemoteUserIds += userId }
        } catch (
            error: Throwable,
        ) {
            val xmaxError = XmaxError.from(error)
            val taskId = synchronized(stateLock) { state.generationWaiter?.taskId }
            if (taskId != null) rejectGenerationStart(
                taskId,
                xmaxError,
            ) else reportError(xmaxError)
        }
    }

    /**
     * Subscribes to audio from the current result publisher.
     *
     * @param userId The room's business user identifier.
     */
    private fun subscribeRemoteAudio(
        userId: String,
    ) {
        if (synchronized(stateLock) { userId in state.subscribedRemoteAudioUserIds }) return

        rtcManager.setRemoteAudioVolume(
            remoteAudioVolumeValue.get(),
            userId,
        )
        rtcManager.subscribeRemoteAudio(
            userId,
            true,
        )
        synchronized(stateLock) { state.subscribedRemoteAudioUserIds += userId }
    }

    /**
     * Unsubscribes from a remote user's audio.
     *
     * @param userId The room's business user identifier.
     */
    private fun unsubscribeRemoteAudio(
        userId: String,
    ) {
        val subscribed = synchronized(stateLock) {
            state.subscribedRemoteAudioUserIds.remove(userId)
        }
        if (subscribed) {
            performCleanup(
                "取消订阅 RTC 远端音频失败 (Failed to Unsubscribe RTC Remote Audio)",
            ) {
                rtcManager.subscribeRemoteAudio(
                    userId,
                    false,
                )
            }
        }
    }

    /**
     * Completes the matching task's generation startup waiter.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     */
    private fun resolveGenerationStart(
        taskId: String,
    ) {
        val waiter = synchronized(stateLock) {
            state.generationWaiter?.takeIf { it.taskId == taskId }?.also {
                state.generationWaiter = null
            }
        } ?: return

        waiter.timeoutJob?.cancel()
        waiter.result.complete(Unit)
    }

    /**
     * Fails the matching task's startup waiter with the supplied error.
     *
     * @param taskId The identifier associating the generation request with its result stream.
     * @param error The operation failure or SDK error.
     */
    private fun rejectGenerationStart(
        taskId: String,
        error: Throwable,
    ) {
        val waiter = synchronized(stateLock) {
            state.generationWaiter?.takeIf { it.taskId == taskId }?.also {
                state.generationWaiter = null
            }
        } ?: return

        waiter.timeoutJob?.cancel()
        waiter.result.completeExceptionally(error)
    }

    /**
     * Clears the result stream and asks Render to unbind it.
     */
    private fun clearRemoteStream() {
        qualityController.setDownlinkVideoStatisticsUser(null)
        runCatching { remoteStreamListener(null) }
            .onFailure {
                XmaxLogger.stream.error(
                    message = {
                        "清理 RTC 远端生成流失败 " +
                            "(Failed to Clean Up RTC Remote Generation Stream)\n" +
                            "└─ ${XmaxLogger.localized(
                                "原因：",
                                "Reason: ",
                            )}${ErrorMessageFormatter.format(it)}"
                    },
                )
            }
    }

    /**
     * Attempts cleanup and logs failures without preventing other resource release.
     *
     * @param title The log entry title.
     * @param action The operation to perform.
     */
    private inline fun performCleanup(
        title: String,
        action: () -> Unit,
    ) {
        runCatching(action).onFailure { error ->
            XmaxLogger.stream.error(
                message = {
                    "$title\n└─ ${XmaxLogger.localized(
                        "原因：",
                        "Reason: ",
                    )}${ErrorMessageFormatter.format(error)}"
                },
            )
        }
    }

    /**
     * Reports a failure in the current media input or generation task.
     *
     * @param error The operation failure or SDK error.
     */
    private fun reportError(
        error: XmaxError,
    ) {
        runCatching { errorListener(error) }
    }

    /**
     * The controller's lifecycle and publication state.
     *
     * @property roomId The RTC room identifier.
     * @property botName The user publishing generated results.
     * @property localVideoPublished Whether local video is published; defaults to false.
     * @property localAudioPublished Whether local audio is published; defaults to false.
     * @property subscribedRemoteUserIds Remote users whose video is subscribed.
     * @property subscribedRemoteAudioUserIds Remote users whose audio is subscribed.
     * @property generationTask The current task, or null without active generation.
     * @property generationWaiter The startup waiter, or null when no start is pending.
     * @property activeRemoteStream The current result stream, or null if absent.
     */
    private data class State(
        var roomId: String = "",
        var botName: String = "",
        var localVideoPublished: Boolean = false,
        var localAudioPublished: Boolean = false,
        val subscribedRemoteUserIds: MutableSet<String> = mutableSetOf(),
        val subscribedRemoteAudioUserIds: MutableSet<String> = mutableSetOf(),
        var generationTask: GenerationTask? = null,
        var generationWaiter: GenerationWaiter? = null,
        var activeRemoteStream: RemoteStream? = null,
    )

    /**
     * The current task's generation kind, audio activation, and completion state.
     *
     * @property id The identifier associating generation requests, signals, and result frames.
     * @property isNetworkVideo Whether this task reads network video directly on the server.
     */
    private class GenerationTask(
        val id: String,
        val isNetworkVideo: Boolean,
    ) {

        /**
         * Whether result audio has been activated and should follow replacement streams for this task.
         */
        var remoteAudioActivated = false

        /**
         * Whether the network video task is ready to deliver completion.
         */
        var finished = false

        /**
         * Whether this generation's completion notification was cancelled.
         */
        var completionCancelled = false

        /**
         * Whether this generation has met its completion conditions.
         */
        var completionReady = false

        /**
         * Whether this generation's completion callback is scheduled.
         */
        var completionScheduled = false

        /**
         * The generation completion callback.
         */
        var onFinish: (() -> Unit)? = null
    }

    /**
     * A generation task and its startup waiter.
     *
     * @property taskId The task identifier associating generation requests with result streams.
     */
    private class GenerationWaiter(
        val taskId: String,
    ) {

        /**
         * The waiter for generation result confirmation.
         */
        val result = CompletableDeferred<Unit>()

        /**
         * The generation startup timeout job.
         */
        var timeoutJob: Job? = null

        /**
         * Whether the start signal has been sent.
         */
        var signalSent = false
    }

    /**
     * A stopped task's waiter and audio subscriptions awaiting cleanup.
     *
     * @property taskId The task identifier associating generation requests with result streams.
     * @property waiter The generation waiter to complete or cancel.
     * @property remoteAudioUserIds Remote users whose audio must be unsubscribed.
     */
    private data class StopResult(
        val taskId: String,
        val waiter: GenerationWaiter?,
        val remoteAudioUserIds: Set<String>,
    )
}

/**
 * The generation confirmation timeout configuration.
 *
 * @property timeoutMillis The maximum operation wait, in milliseconds.
 */
internal data class StreamGenerationTiming(
    val timeoutMillis: Long,
) {

    /**
     * The default generation startup timeout configuration.
     */
    companion object {

        /**
         * A generation timing configuration with a 30-second startup timeout.
         */
        val live = StreamGenerationTiming(timeoutMillis = 30_000L)
    }
}
