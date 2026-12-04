//
//  XmaxRealtimeConnectionManager.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk

import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.RtcManaging
import ai.xmax.sdk.media.interaction.InteractionControlling
import ai.xmax.sdk.render.RenderControlling
import ai.xmax.sdk.service.realtime.RealtimeSession
import ai.xmax.sdk.service.realtime.RealtimeSessionConnection
import ai.xmax.sdk.service.realtime.RealtimeSessionServicing
import ai.xmax.sdk.stream.StreamControlling
import ai.xmax.sdk.stream.StreamID
import ai.xmax.sdk.service.media.MediaService
import ai.xmax.sdk.stream.quality.QualityVideoFormat
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.math.ceil

/**
 * Manages server sessions, RTC connections, and remote media resources.
 *
 * Connection setup, disconnection, and rollback are serialized to prevent reuse of unreleased
 * resources.
 *
 * @property sessionService The service creating, renewing, and closing server sessions.
 * @property interactionController The controller submitting interaction trajectories.
 * @property renderController The controller binding video tracks to preview views.
 * @property streamController The component managing RTC publication, subscriptions, and generation signaling.
 * @property rtcManager The owner of the native RTC engine and room.
 * @property mediaService Model media sizing rules for transport and returned video.
 * @property nowNanos The monotonic nanosecond clock for connection startup duration.
 */
internal class XmaxRealtimeConnectionManager(
    private val sessionService: RealtimeSessionServicing,
    private val interactionController: InteractionControlling,
    private val renderController: RenderControlling,
    private val streamController: StreamControlling,
    private val rtcManager: RtcManaging,
    private val mediaService: MediaServicing = MediaService(),
    private val nowNanos: () -> Long = System::nanoTime,
) {

    /**
     * The lock protecting connection state.
     */
    private val stateLock = Any()

    /**
     * The mutex serializing connection and disconnection.
     */
    private val operationMutex = Mutex()

    /**
     * Whether this connection owns an acquired engine, guarded by [operationMutex].
     */
    private var rtcActive = false

    /**
     * Whether the current RTC engine accepts externally captured video.
     */
    private var externalVideoConfigured = false

    /**
     * Whether the current RTC engine has an external audio source.
     */
    private var externalAudioConfigured = false

    /**
     * The active server session.
     */
    private var activeRemoteTrack: RealtimeVideoTrack? = null

    /**
     * The server session used by the current connection.
     */
    private var activeSession: RealtimeSession? = null

    /**
     * The monotonic time immediately before creating the current server session.
     */
    private var connectionStartedAt: Long? = null

    /**
     * Whether the current session has entered generating and started HTTP heartbeats.
     */
    private var heartbeatStarted = false

    /**
     * The failure handler for the active session's HTTP heartbeats.
     */
    private var heartbeatFailureHandler: (suspend (String, XmaxError) -> Unit)? = null

    /**
     * The input format used for local publication.
     */
    private var inputFormat: RealtimeVideoFormat? = null

    /**
     * Whether the current input includes audio.
     */
    private var inputHasAudio = false

    /**
     * The target dimensions most recently prepared or submitted for returned video.
     */
    @Volatile var currentTargetSize: VideoSize? = null
        private set

    /**
     * Prepares the initial encoder and remote dimensions for a connection.
     *
     * @param baseline The resolved local media format.
     * @param configuration The model and adaptive quality settings for this connection.
     * @param publishLocalMedia Whether to configure a local video uplink.
     * @return The initial downlink output format.
     */
    fun prepareQuality(
        baseline: RealtimeVideoFormat,
        configuration: RealtimeConfiguration,
        publishLocalMedia: Boolean = true,
    ): RealtimeVideoFormat {
        val quality = streamController.prepareQuality(
            baseline,
            configuration.model.minimumInputPixels,
            publishLocalMedia,
            isAdaptiveQualityEnabled = configuration.isAdaptiveQualityEnabled,
        )

        quality.uplink?.let {
            streamController.setVideoEncoderConfig(it)
            streamController.completeInitialQuality(downlink = false)
        }

        val target = resolveTargetVideoFormat(
            baseline,
            quality.downlinkLevel,
        )

        currentTargetSize = VideoSize(
            target.width,
            target.height,
        )
        updateRemoteVideoFormat(baseline)
        synchronized(stateLock) { activeRemoteTrack }?.let { track ->
            renderController.updateRemoteInputSize(track, VideoSize(baseline.width, baseline.height))
        }
        return target
    }

    /**
     * Records the successfully applied initial quality after generation becomes ready.
     */
    fun completeInitialQuality() {
        streamController.completeInitialQuality(downlink = true)
    }

    /**
     * Resolves the returned video format using the media aspect ratio and quality level.
     *
     * @param baseline The fixed, resolved local media format.
     * @param level The requested downlink level.
     * @return Four-pixel-aligned output dimensions with 24 fps for bitrate estimation.
     */
    fun resolveTargetVideoFormat(
        baseline: RealtimeVideoFormat,
        level: Int,
    ): RealtimeVideoFormat {
        val size = mediaService.resolveTargetSize(
            VideoSize(
                baseline.width,
                baseline.height,
            ),
            QualityVideoFormat.resolveDownlinkMaximumSize(
                baseline,
                level,
            ),
        )
        return baseline.copy(
            width = size.width,
            height = size.height,
            fps = 24,
            minimumBitrate = null,
            maximumBitrate = null,
        )
    }

    /**
     * Applies a quality level to uplink encoding or downlink output.
     *
     * The policy and history are committed only after successful application.
     *
     * @param level The requested quality level.
     * @param downlink Whether to update returned video instead of local encoding.
     * @param taskId The generation task receiving a downlink update.
     * @param reason The adjustment reason used in diagnostic logs.
     * @param ensureCurrent The validity check for the admitted operation.
     */
    suspend fun applyQualityLevel(
        level: Int,
        downlink: Boolean,
        taskId: String,
        reason: String = "manual",
        ensureCurrent: () -> Unit,
    ) {
        val configuration = streamController.qualityConfiguration ?: return
        val previous = if (downlink) configuration.downlinkLevel else configuration.uplinkLevel
            ?: throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "No uplink quality configuration is available",
            )

        try {
            ensureCurrent()
            val format = if (downlink) {
                resolveTargetVideoFormat(
                    configuration.baseline,
                    level,
                )
            } else {
                QualityVideoFormat.resolve(
                    configuration.baseline,
                    level,
                    downlink = false,
                    minimumInputPixels = configuration.minimumInputPixels,
                )
            }

            if (downlink) {
                streamController.updateDownlinkVideoResolution(
                    taskId,
                    format,
                    ensureCurrent,
                )

                currentTargetSize = VideoSize(
                    format.width,
                    format.height,
                )
                updateRemoteVideoFormat(configuration.baseline)
            } else {
                if (!QualityVideoFormat.supportsEncoding(format)) {
                    throw XmaxError(
                        XmaxErrorCode.INVALID_CONFIGURATION,
                        "Quality level conflicts with the configured bitrate range",
                    )
                }

                streamController.setVideoEncoderConfig(format)
            }

            ensureCurrent()
            streamController.completeQuality(
                downlink,
                level,
                success = true,
            )

            XmaxLogger.realtime.debug(
                message = {
                    "Quality adjustment ${if (downlink) "downlink" else "uplink"}: L$previous -> L$level, " +
                        "${format.width}x${format.height}, $reason"
                },
            )
        } catch (
            cancelled: CancellationException,
        ) {
            streamController.resetQualitySamples()
            throw cancelled
        } catch (
            error: Throwable,
        ) {
            ensureCurrent()
            streamController.completeQuality(
                downlink,
                level,
                success = false,
            )
            throw error
        }
    }

    /**
     * Checks reuse against the actual room configuration rather than a media snapshot that may already be
     * unbound.
     *
     * @param format Video dimensions, frame rate, and uplink encoding options.
     * @param hasAudio Whether the input provides audio.
     * @return True if the current connection can accept the input.
     */
    fun acceptsInput(
        format: RealtimeVideoFormat,
        hasAudio: Boolean,
    ): Boolean = synchronized(stateLock) {
        activeSession != null && inputFormat == format && inputHasAudio == hasAudio
    }

    /**
     * Unpublishes local media while retaining the joined room.
     */
    suspend fun unpublishLocalStream() = operationMutex.withLock {
        streamController.unpublishLocalStream()
    }

    /**
     * Configures and publishes the active input under the existing RTC connection.
     *
     * @param format The active input's dimensions, frame rate, and encoding settings.
     * @param includeAudio Whether the active input provides audio.
     * @param configuration The model and adaptive quality settings.
     * @param beforePublish Prepares the local source after unpublishing and before publishing again.
     * @return The downlink format to request for the next generation task.
     */
    suspend fun republishLocalStream(
        format: RealtimeVideoFormat,
        includeAudio: Boolean,
        configuration: RealtimeConfiguration,
        beforePublish: suspend () -> Unit,
    ): RealtimeVideoFormat = operationMutex.withLock {
        check(currentSessionId.isNotEmpty()) { "RTC room is not connected" }
        streamController.unpublishLocalStream()

        prepareExternalSources(includeAudio)
        val target = prepareQuality(format, configuration)
        try {
            beforePublish()
            val context = currentCoroutineContext()
            context.ensureActive()
            val timing = context[RealtimeTiming.Attempt]
            timing?.mark(RealtimeTiming.Stage.PUBLICATION_START)
            streamController.publishLocalStream(includeAudio)
            timing?.mark(RealtimeTiming.Stage.PUBLICATION_END)
        } catch (error: Throwable) {
            cleanupAfterFailure(
                error,
                { streamController.unpublishLocalStream() },
            )
            throw error
        }

        synchronized(stateLock) {
            inputFormat = format
            inputHasAudio = includeAudio
        }
        target
    }

    /**
     * The connected session identifier; empty before connection completes or after disconnection.
     */
    val currentSessionId: String
        get() = synchronized(stateLock) { activeSession?.id.orEmpty() }

    /**
     * The connected session and its assigned model instance, or null while disconnected.
     */
    val currentSession: RealtimeSession?
        get() = synchronized(stateLock) { activeSession }

    /**
     * The remote track container; its existence does not indicate generation or first-frame readiness.
     */
    val currentRemoteStream: RealtimeMediaStream?
        get() = synchronized(stateLock) {
            if (activeSession == null) null else activeRemoteTrack?.let {
                RealtimeMediaStream(
                    StreamID.REMOTE.value,
                    it,
                )
            }
        }

    /**
     * Updates the active remote track's actual video format; ignores updates when no track is active.
     *
     * @param videoFormat Video dimensions, frame rate, and uplink encoding options.
     */
    fun updateRemoteVideoFormat(
        videoFormat: RealtimeVideoFormat,
    ) {
        val track = synchronized(stateLock) { activeRemoteTrack } ?: return

        track.updateVideoFormat(
            currentTargetSize?.let {
                videoFormat.copy(
                    width = it.width,
                    height = it.height,
                )
            } ?: videoFormat,
        )
    }

    /**
     * Establishes a realtime session and prepares its remote stream.
     *
     * Only results belonging to the current operation are accepted. Setup failures release
     * connection resources while preserving the original error or cancellation; heartbeat failures
     * are forwarded for lifecycle cleanup.
     *
     * @param modelId The server model identifier for the new session.
     * @param videoFormat Video dimensions, frame rate, and uplink encoding options.
     * @param includeLocalAudio Whether to publish local audio alongside video.
     * @param publishLocalMedia Whether to publish local media; false for server-read network video, true by
     * default.
     * @param cameraWarmupMs The camera publication warmup in milliseconds, counted from session setup.
     * @param beforeJoin Prepares provider-specific resources before joining RTC.
     * @param isCurrent Checks whether this operation still owns the result.
     * @param onHeartbeatFailure Receives the session identifier and error when renewal fails.
     */
    suspend fun connect(
        modelId: String,
        videoFormat: RealtimeVideoFormat,
        includeLocalAudio: Boolean,
        publishLocalMedia: Boolean = true,
        cameraWarmupMs: Long = 0L,
        beforeJoin: suspend (RealtimeSessionConnection) -> Unit = {},
        isCurrent: () -> Boolean,
        onHeartbeatFailure: suspend (String, XmaxError) -> Unit,
    ): RealtimeMediaStream = operationMutex.withLock {
        if (currentSessionId.isNotEmpty()) throw XmaxError(
            XmaxErrorCode.INVALID_CONFIGURATION,
            "Realtime connection is already open",
        )

        val timing = currentCoroutineContext()[RealtimeTiming.Attempt]
        timing?.mark(RealtimeTiming.Stage.CONNECTION_START)
        var session: RealtimeSession? = null
        val startedAt = nowNanos()

        try {
            timing?.mark(RealtimeTiming.Stage.SESSION_START)
            session = sessionService.createSession(modelId)
            timing?.mark(RealtimeTiming.Stage.SESSION_END)
            ensureCurrent(isCurrent)
            val connection = session.connection ?: throw XmaxError(
                XmaxErrorCode.SESSION_ERROR,
                "Session does not contain complete RTC join information",
            )

            rtcManager.initialize(
                connection.room.provider,
                connection.room.appId,
            )
            rtcActive = true
            if (publishLocalMedia) prepareExternalSources(includeLocalAudio)

            beforeJoin(connection)
            ensureCurrent(isCurrent)
            streamController.connect(
                connection,
                includeLocalAudio,
                publishLocalMedia,
                beforePublish = {
                    if (cameraWarmupMs > 0L) {
                        val elapsed = (nowNanos() - startedAt).nanoseconds
                        delay(cameraWarmupMs.milliseconds - elapsed)
                    }
                },
            ) {
                ensureCurrent(isCurrent)
            }
            ensureCurrent(isCurrent)

            val remoteTrack = RealtimeVideoTrack(
                id = connection.botName ?: "video-remote",
                videoFormat = currentTargetSize?.let {
                    videoFormat.copy(
                        width = it.width,
                        height = it.height,
                    )
                } ?: videoFormat,
            )
            renderController.registerRemoteTrack(
                remoteTrack,
                VideoSize(
                    videoFormat.width,
                    videoFormat.height,
                ),
            ) { frame ->
                interactionController.submitInteraction(frame)
            }

            synchronized(stateLock) {
                activeSession = session
                activeRemoteTrack = remoteTrack
                connectionStartedAt = startedAt
                heartbeatStarted = false
                heartbeatFailureHandler = onHeartbeatFailure
                inputFormat = videoFormat
                inputHasAudio = includeLocalAudio
            }
            ensureCurrent(isCurrent)
            timing?.mark(RealtimeTiming.Stage.CONNECTION_END)
            return@withLock RealtimeMediaStream(
                StreamID.REMOTE.value,
                remoteTrack,
            )
        } catch (
            error: Throwable,
        ) {
            // Rollback still holds the operation lock, so a later connection cannot yet own these resources.
            cleanupAfterFailure(
                error,
                { currentTargetSize = null; streamController.resetQuality() },
                { sessionService.stopHeartbeat() },
                { val track = synchronized(stateLock) {
                    activeRemoteTrack.also {
                        activeSession = null
                        activeRemoteTrack = null
                        connectionStartedAt = null
                        heartbeatStarted = false
                        heartbeatFailureHandler = null
                    }
                }; renderController.resetRemoteTrack(track) },
                { streamController.disconnect() },
                { releaseRtc() },
                { session?.id?.let { closeSessionBestEffort(it) } },
            )
            throw XmaxError.from(error)
        }
    }

    /**
     * Configures external media sources once per RTC engine lease.
     *
     * @param includeAudio Whether to prepare the source for publishing PCM.
     */
    private fun prepareExternalSources(
        includeAudio: Boolean,
    ) {
        if (!externalVideoConfigured) {
            rtcManager.useExternalVideoSource()
            externalVideoConfigured = true
        }
        if (includeAudio && !externalAudioConfigured) {
            rtcManager.startExternalAudioSource()
            externalAudioConfigured = true
        }
    }

    /**
     * Starts HTTP heartbeats once after generating is committed for the current session.
     *
     * @param sessionId The server session entering generation.
     */
    fun startHeartbeat(
        sessionId: String,
    ) {
        synchronized(stateLock) {
            if (activeSession?.id != sessionId || heartbeatStarted) return
            val startedAt = connectionStartedAt ?: return
            val onFailure = heartbeatFailureHandler ?: return
            val elapsedNanos = (nowNanos() - startedAt).coerceAtLeast(0L)
            val graceSeconds = ceil(elapsedNanos / 1_000_000_000.0)
                .coerceAtMost(Int.MAX_VALUE.toDouble())
                .toInt()
            heartbeatStarted = true

            sessionService.startHeartbeat(
                sessionId = sessionId,
                firstHeartbeatGraceSeconds = graceSeconds,
                onRenewed = ::cacheRenewedCredentials,
                onFailure = onFailure,
            )
        }
    }

    /**
     * Retains applicable credentials for the active room without interrupting native playback.
     *
     * @param renewed The active session returned by a successful heartbeat.
     */
    private fun cacheRenewedCredentials(renewed: RealtimeSession) {
        val renewedRoom = renewed.connection?.room ?: return
        synchronized(stateLock) {
            val current = activeSession?.takeIf { it.id == renewed.id } ?: return
            val connection = current.connection ?: return
            val room = connection.room.renewedWith(renewedRoom)
            if (room == connection.room) return

            activeSession = current.copy(connection = connection.copy(room = room))
        }
    }

    /**
     * Disconnects RTC, releases remote rendering resources, and closes the server session.
     *
     * Local media remains available.
     *
     * @return The closed session identifier, or null if no session was active.
     */
    suspend fun disconnect(): String? = operationMutex.withLock {
        val resources = synchronized(stateLock) {
            ConnectionResources(
                activeSession,
                activeRemoteTrack,
            ).also {
                activeSession = null
                activeRemoteTrack = null
                currentTargetSize = null
                connectionStartedAt = null
                heartbeatStarted = false
                heartbeatFailureHandler = null
            }
        }

        cleanupResources(
            { streamController.resetQuality() },
            { sessionService.stopHeartbeat() },
            { renderController.resetRemoteTrack(resources.remoteTrack) },
            { streamController.disconnect() },
            { releaseRtc() },
            { resources.session?.id?.let { closeSessionBestEffort(it) } },
        )
        resources.session?.id
    }

    /**
     * Releases this connection's engine lease once after stream and room cleanup.
     */
    private suspend fun releaseRtc() {
        if (!rtcActive) return

        rtcActive = false
        externalVideoConfigured = false
        externalAudioConfigured = false
        rtcManager.destroy()
    }

    /**
     * Server closure waits at most five seconds; failures are logged without blocking local cleanup
     * indefinitely.
     *
     * @param sessionId The server session identifier.
     */
    private suspend fun closeSessionBestEffort(
        sessionId: String,
    ) {
        try { withTimeout(5_000L) { sessionService.closeSession(sessionId) } }
        catch (
            error: Throwable,
        ) { logCleanupFailure(
            "Failed to close realtime session $sessionId",
            error,
        ) }
    }

    /**
     * Records cleanup failures without replacing the error that initiated cleanup.
     *
     * @param title The log entry title.
     * @param error The operation failure or SDK error.
     */
    private fun logCleanupFailure(
        title: String,
        error: Throwable,
    ) {
        XmaxLogger.realtime.error(
            message = {
                "$title\n└─ ${XmaxLogger.localized(
                    "原因：",
                    "Reason: ",
                )}${ErrorMessageFormatter.format(error)}"
            },
        )
    }

    /**
     * Verifies that a connection operation still belongs to the current lifecycle.
     *
     * Results that lost ownership are reported as cancellation rather than a new app-visible
     * failure.
     *
     * @param isCurrent Checks whether this operation still owns the result.
     */
    private fun ensureCurrent(
        isCurrent: () -> Boolean,
    ) {
        if (!isCurrent()) {
            throw CancellationException("Realtime connection was cancelled")
        }
    }

    /**
     * A disconnected connection snapshot whose resources remain owned by its cleanup operation.
     *
     * @property session The server session and its connection details.
     * @property remoteTrack The active remote video track.
     */
    private data class ConnectionResources(
        val session: RealtimeSession?,
        val remoteTrack: RealtimeVideoTrack?,
    )
}
