//
//  RenderController.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render

import ai.xmax.sdk.VideoSize
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoFrame
import ai.xmax.sdk.render.video.RealtimeMediaFrameDispatcher
import ai.xmax.sdk.RealtimeBeautyErrorListener
import ai.xmax.sdk.RealtimeBeautyOption
import ai.xmax.sdk.RealtimeStartup
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.RealtimeVideoTrack
import ai.xmax.sdk.RealtimeMediaFrameListener
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.XmaxRealtimeVideoView
import ai.xmax.sdk.foundation.rtc.RemoteStream
import ai.xmax.sdk.foundation.rtc.RtcManaging
import ai.xmax.sdk.media.interaction.InteractionFrame
import ai.xmax.sdk.render.trajectory.TrajectoryBinding
import ai.xmax.sdk.render.trajectory.TrajectoryRegistry
import ai.xmax.sdk.render.video.VideoRenderBinding
import ai.xmax.sdk.render.video.VideoRenderRegistry
import ai.xmax.sdk.render.video.beauty.RealtimeBeautySession
import ai.xmax.sdk.render.video.beauty.XmaxBeautyFactory
import android.content.Context
import androidx.annotation.MainThread
import java.lang.ref.WeakReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext

/**
 * Coordinates video tracks, remote frame processing, and trajectory rendering.
 *
 * Each generation shares one remote frame path for first-frame readiness, display, and app frame
 * callbacks.
 *
 * @property rtcManager The manager for RTC capture, publication, subscription, and rendering.
 * @property remoteFrameReadyTimeoutMillis The remote frame readiness timeout in milliseconds; defaults to `REMOTE_FRAME_READY_TIMEOUT_MILLIS`.
 * @property renderDispatcher The dispatcher for view binding and display updates; defaults to `Dispatchers.Main.immediate`.
 * @property frameDispatcher The bounded, serialized remote audio/video output queue.
 * @property errorListener The media failure callback.
 * @property context The application context used when the optional beauty processor is enabled.
 */
internal class RenderController(
    private val rtcManager: RtcManaging,
    private val remoteFrameReadyTimeoutMillis: Long = REMOTE_FRAME_READY_TIMEOUT_MILLIS,
    private val renderDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val frameDispatcher: RealtimeMediaFrameDispatcher = RealtimeMediaFrameDispatcher(),
    private val errorListener: (XmaxError) -> Unit = {},
    private val context: Context? = null,
) : RenderControlling {

    /**
     * The mutex protecting remote rendering state.
     *
     * Serializes track registration, canvas binding, and release without holding the lock while awaiting a
     * frame.
     */
    private val operationLock = ReentrantLock()

    /**
     * Protects frame dimensions and their generation and track identities independently of native RTC operations.
     */
    private val frameMetadataLock = Any()

    /**
     * The active result stream and its rendering state. Replacements take both locks.
     */
    private var generation: RemoteGeneration? = null

    /**
     * A weak reference to the current downlink video view.
     */
    private var remoteView: WeakReference<XmaxRealtimeVideoView>? = null

    /**
     * The downlink video's aspect-fit or aspect-fill mode.
     */
    private var remoteContentMode = VideoContentMode.FILL

    /**
     * The active downlink video track, protected by the frame metadata lock.
     */
    private var remoteTrack: RealtimeVideoTrack? = null

    /**
     * The requested beauty settings retained across result stream changes.
     */
    private var beautyOption: RealtimeBeautyOption? = null

    /**
     * The current stream's active transformation.
     */
    private var beautySession: RealtimeBeautySession? = null

    /**
     * The recoverable beauty error listener.
     */
    private var beautyErrorListener: RealtimeBeautyErrorListener? = null

    /**
     * Delivers asynchronous beauty failures on the rendering dispatcher.
     */
    private val beautyCallbacks = CoroutineScope(SupervisorJob() + renderDispatcher)

    /**
     * Sets serialized remote audio/video output without changing playback.
     *
     * @param listener The output listener, or null to unregister it.
     */
    override fun setRemoteMediaFrameListener(
        listener: RealtimeMediaFrameListener?,
    ) = operationLock.withLock {
        val current = generation
        if (listener != null && current != null) {
            rtcManager.setRemoteAudioFrameListener(current.stream) { frame ->
                frameDispatcher.dispatchAudio(
                    current,
                    frame,
                )
            }
        }
        frameDispatcher.setListener(listener)
        if (listener == null && current != null) rtcManager.setRemoteAudioFrameListener(
            current.stream,
            null,
        )
    }

    /**
     * Sets the effect on the render dispatcher and retains it across result streams.
     *
     * @param option The requested effect strengths, or null to restore the original result.
     */
    override suspend fun setRealtimeBeauty(
        option: RealtimeBeautyOption?,
    ) = withContext(renderDispatcher) {
        operationLock.withLock {
            val enabledOption = option?.takeIf { it.isEnabled }
            if (beautyOption == enabledOption &&
                (enabledOption == null || generation == null || beautySession != null)
            ) return@withLock

            val next = enabledOption?.takeIf { generation != null }?.let(::createBeautySession)

            beautyOption = enabledOption
            replaceBeautySession(next)
        }
    }

    /**
     * Replaces the listener used for recoverable processing failures.
     *
     * @param listener The listener, or null to unregister it.
     */
    override suspend fun setRealtimeBeautyErrorListener(
        listener: RealtimeBeautyErrorListener?,
    ) = withContext(renderDispatcher) {
        operationLock.withLock { beautyErrorListener = listener }
    }

    /**
     * Creates a processor for one result stream and handles failures from its active session.
     *
     * @param option The selected effect strengths.
     * @return The processing session for the stream.
     */
    private fun createBeautySession(
        option: RealtimeBeautyOption,
    ): RealtimeBeautySession {
        val processor = XmaxBeautyFactory.create(
            checkNotNull(context),
            option,
        )
        lateinit var session: RealtimeBeautySession
        session = RealtimeBeautySession(processor) { error ->
            beautyCallbacks.launch {
                val listener = operationLock.withLock {
                    if (beautySession !== session) return@launch
                    replaceBeautySession(null)
                    beautyErrorListener
                }
                reportBeautyFailure(
                    error,
                    listener,
                )
            }
        }
        return session
    }

    /**
     * Switches shared frame processing and rebinds the preview if a result is ready.
     *
     * @param next The new session, or null to restore the original result.
     */
    private fun replaceBeautySession(
        next: RealtimeBeautySession?,
    ) {
        val previous = beautySession
        beautySession = next
        frameDispatcher.setBeautySession(next)
        if (previous != null) runCatching { previous.close() }
        val view = remoteView?.get() ?: return
        if (generation?.isReady == true) bindBeautyPreview(view)
        else view.setProcessedResultPreviewEnabled(false)
    }

    /**
     * Routes processed frames to the overlay when beauty is active.
     *
     * @param view The bound result video view.
     */
    private fun bindBeautyPreview(
        view: XmaxRealtimeVideoView,
    ) {
        frameDispatcher.setPreviewListener(null)
        val preview = view.setProcessedResultPreviewEnabled(beautySession != null)
        if (preview != null) frameDispatcher.setPreviewListener(preview::submit)
    }

    /**
     * Logs a recoverable processing error and notifies the registered listener.
     *
     * @param error The processing failure.
     * @param listener The listener captured for this failure, if registered.
     */
    private fun reportBeautyFailure(
        error: XmaxError,
        listener: RealtimeBeautyErrorListener?,
    ) {
        XmaxLogger.render.warn(message = { "Generated video beauty failed (${error.message})" })
        runCatching { listener?.onError(error) }
    }

    /**
     * Sets the subscribed remote stream; null unbinds it.
     *
     * @param stream The remote stream identified by room and user.
     */
    @MainThread
    override fun setRemoteStream(
        stream: RemoteStream?,
    ) = operationLock.withLock {
        val previous = generation
        val next = stream?.let(::RemoteGeneration)
        synchronized(frameMetadataLock) { generation = next }
        frameDispatcher.setGeneration(next)
        previous?.ready?.cancel(CancellationException("Remote generation was replaced"))
        remoteView?.get()?.invalidateVideoPresentation()
        frameDispatcher.setPreviewListener(null)
        replaceBeautySession(null)

        try {
            if (previous != null) {
                var failure = runCatching {
                    rtcManager.setRemoteVideoFrameListener(
                        previous.stream,
                        null,
                    )
                }.exceptionOrNull()

                runCatching { rtcManager.setRemoteAudioFrameListener(
                    previous.stream,
                    null,
                ) }
                    .onFailure { error ->
                        if (failure == null) failure = error else if (failure !== error) failure.addSuppressed(error)
                    }

                try {
                    rtcManager.unbindRemoteVideo(previous.stream)
                } catch (
                    error: Throwable,
                ) {
                    if (failure == null) throw error

                    if (failure !== error) failure.addSuppressed(error)
                }

                failure?.let { throw it }
            }

            if (next != null) {
                beautyOption?.let { option ->
                    try {
                        replaceBeautySession(createBeautySession(option))
                    } catch (error: Exception) {
                        val failure = XmaxError(
                            XmaxErrorCode.MEDIA_ERROR,
                            "Could not start generated video beauty",
                            cause = error,
                        )
                        beautyCallbacks.launch {
                            if (operationLock.withLock { generation === next }) {
                                reportBeautyFailure(
                                    failure,
                                    operationLock.withLock { beautyErrorListener },
                                )
                            }
                        }
                    }
                }
                // Register frames after the target publisher is confirmed; never reuse the previous task's first-frame flag, even for the same stream.
                rtcManager.setRemoteVideoFrameListener(
                    next.stream,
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
                        ) = handleRemoteVideoFrame(
                            next,
                            width,
                            height,
                        )

                        /**
                         * Receives a frame from the subscribed video stream.
                         *
                         * @param frame The video frame to process, display, or submit.
                         */
                        override fun onFrame(
                            frame: RtcRemoteVideoFrame,
                        ) {
                            // Native sink removal can wait for this callback while holding operationLock.
                            updateDisplayedFormat(
                                next,
                                frame.displayWidth,
                                frame.displayHeight,
                            )
                            frameDispatcher.dispatch(
                                next,
                                frame,
                            )
                        }

                        /**
                         * Reports a failure in the current media or RTC operation.
                         *
                         * @param error The operation failure or SDK error.
                         */
                        override fun onError(
                            error: XmaxError,
                        ): Unit = operationLock.withLock {
                            if (generation !== next) return

                            frameDispatcher.setGeneration(null)
                            if (!next.ready.completeExceptionally(error)) errorListener(error)
                        }
                    },
                )
                if (frameDispatcher.hasListener) {
                    rtcManager.setRemoteAudioFrameListener(next.stream) { frame ->
                        frameDispatcher.dispatchAudio(
                            next,
                            frame,
                        )
                    }
                }
            }
        } catch (
            error: Throwable,
        ) {
            frameDispatcher.setGeneration(null)
            replaceBeautySession(null)
            next?.ready?.completeExceptionally(error)
            throw error
        }
    }

    /**
     * Registers remote rendering and trajectory interactions.
     *
     * @param track The video track to display or bind.
     * @param resolvedMediaSize The fixed, resolved local media dimensions used for interaction coordinates.
     * @param interactionListener The interaction frame callback.
     */
    override fun registerRemoteTrack(
        track: RealtimeVideoTrack,
        resolvedMediaSize: VideoSize,
        interactionListener: (InteractionFrame) -> Unit,
    ) {
        operationLock.withLock {
            synchronized(frameMetadataLock) { remoteTrack = track }
        }
        VideoRenderRegistry.register(
            track,
            VideoRenderBinding(
                attachHandler = ::attachRemoteVideo,
                detachHandler = ::detachRemoteVideo,
            ),
        )
        TrajectoryRegistry.register(
            track,
            TrajectoryBinding(
                interactionListener,
                resolvedMediaSize,
            ),
        )
    }

    /**
     * Updates the interaction mapping for a reused result track.
     *
     * @param track The remote video track bound to the existing room.
     * @param size The resolved dimensions of the newly selected local input.
     */
    override fun updateRemoteInputSize(
        track: RealtimeVideoTrack,
        size: VideoSize,
    ) {
        TrajectoryRegistry.binding(track)?.updateResolvedMediaSize(size)
    }

    /**
     * Waits for the first remote frame ready for display.
     *
     * An expired stream or timeout ends the wait with an error.
     */
    override suspend fun waitUntilRemoteFrameReady() {
        val current = operationLock.withLock { generation } ?: throw XmaxError(
            code = XmaxErrorCode.RTC_ERROR,
            message = "Remote video stream is unavailable",
        )

        if (currentCoroutineContext()[RealtimeStartup] != null) {
            current.ready.await()
            return
        }

        try {
            withTimeout(remoteFrameReadyTimeoutMillis) { current.ready.await() }
        } catch (
            error: TimeoutCancellationException,
        ) {
            currentCoroutineContext().ensureActive()
            throw XmaxError(
                code = XmaxErrorCode.TIMEOUT,
                message = "Remote video first frame timed out",
                cause = error,
            )
        }
    }

    /**
     * Unregisters a remote track and releases its display resources.
     *
     * @param track The video track to display or bind.
     */
    override suspend fun resetRemoteTrack(
        track: RealtimeVideoTrack?,
    ) = withContext(NonCancellable + renderDispatcher) {
        // Release on the rendering dispatcher to avoid mutual waits with UI binding.
        operationLock.withLock {
            track?.let(VideoRenderRegistry::unregister)
            track?.let(TrajectoryRegistry::unregister)

            try {
                setRemoteStream(null)
            } finally {
                remoteView = null
                remoteContentMode = VideoContentMode.FILL
                synchronized(frameMetadataLock) { remoteTrack = null }
            }
        }
    }

    /**
     * Binds remote video to a preview view.
     *
     * @param view The view to bind or unbind.
     * @param contentMode Aspect-preserving fit or fill scaling.
     */
    private fun attachRemoteVideo(
        view: XmaxRealtimeVideoView,
        contentMode: VideoContentMode,
    ): Unit = operationLock.withLock {
        remoteView = WeakReference(view)
        remoteContentMode = contentMode
        view.invalidateVideoPresentation()
        generation?.takeIf { it.isReady }?.let { current ->
            bindRemoteView(
                current,
                view,
            )
        }
    }

    /**
     * Unbinds remote video from a view.
     *
     * @param view The view to bind or unbind.
     */
    private fun detachRemoteVideo(
        view: XmaxRealtimeVideoView,
    ): Unit = operationLock.withLock {
        if (remoteView?.get() !== view) return

        view.invalidateVideoPresentation()
        frameDispatcher.setPreviewListener(null)
        remoteView = null
        generation?.takeIf { it.isReady }?.let { rtcManager.unbindRemoteVideo(it.stream) }
    }

    /**
     * Reports first-frame dimensions only for a valid current subscription.
     *
     * @param current The active remote generation display state.
     * @param width The frame width, in pixels.
     * @param height The frame height, in pixels.
     */
    private fun handleRemoteVideoFrame(
        current: RemoteGeneration,
        width: Int,
        height: Int,
    ): Unit = operationLock.withLock {
        if (generation !== current || current.ready.isCompleted || width <= 0 || height <= 0) return

        try {
            updateDisplayedFormat(
                current,
                width,
                height,
            )
            remoteView?.get()?.let { view ->
                bindRemoteView(
                    current,
                    view,
                )
            }

            current.isReady = true
            current.ready.complete(Unit)
        } catch (
            error: Throwable,
        ) {
            // Returns native renderer configuration failures through startup and cleans up connection resources.
            current.ready.completeExceptionally(error)
        }

        Unit
    }

    /**
     * Binds the current generation result to the remote video view.
     *
     * @param current The active remote generation display state.
     * @param view The view to bind or unbind.
     */
    private fun bindRemoteView(
        current: RemoteGeneration,
        view: XmaxRealtimeVideoView,
    ) {
        // Rebind display resources and await a fresh first frame when a new task reuses the track.
        view.prepareRtcVideoRendering()
        rtcManager.bindRemoteVideo(
            current.stream,
            view.rtcRenderView,
            remoteContentMode,
        )
        bindBeautyPreview(view)
    }

    /**
     * Updates the current track's dimensions from an active generation's frame.
     *
     * @param current The generation that owns the frame.
     * @param width The frame width, in pixels.
     * @param height The frame height, in pixels.
     */
    private fun updateDisplayedFormat(
        current: RemoteGeneration,
        width: Int,
        height: Int,
    ) = synchronized(frameMetadataLock) {
        if (generation !== current || width <= 0 || height <= 0) return

        val track = remoteTrack ?: return
        val previous = track.videoFormat ?: return
        if (previous.width == width && previous.height == height) return

        val format = previous.copy(
            width = width,
            height = height,
        )
        track.updateVideoFormat(format)
    }

    /**
     * The first-frame waiter and view binding for the current remote generation.
     *
     * @property stream The remote stream identified by room and user.
     */
    private class RemoteGeneration(
        val stream: RemoteStream,
    ) {

        /**
         * The current result stream's first-frame waiter.
         */
        val ready = CompletableDeferred<Unit>()

        /**
         * Whether the current generated image is ready.
         */
        var isReady = false
    }

    /**
     * The first-frame display timeout configuration.
     */
    private companion object {

        /**
         * The generated-frame readiness timeout, in milliseconds.
         */
        const val REMOTE_FRAME_READY_TIMEOUT_MILLIS = 10_000L
    }
}
