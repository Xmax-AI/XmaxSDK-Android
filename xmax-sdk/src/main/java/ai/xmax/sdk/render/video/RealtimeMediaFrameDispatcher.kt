//
//  RealtimeMediaFrameDispatcher.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video

import ai.xmax.sdk.RealtimeMediaFrame
import ai.xmax.sdk.RealtimeMediaFrameListener
import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.XmaxLogger
import ai.xmax.sdk.foundation.rtc.RtcGenerationVideoFrame
import ai.xmax.sdk.foundation.rtc.RtcRemoteAudioFrame
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoFrame
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import ai.xmax.sdk.render.video.beauty.RealtimeBeautySession
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Serializes media output with bounded retention and generation-safe delivery.
 *
 * @param dispatcher The background callback dispatcher.
 * @property maximumPackets The retained packet limit, including an executing callback.
 * @property maximumBytes The retained payload byte limit, including an executing callback.
 */
internal class RealtimeMediaFrameDispatcher(
    dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    private val maximumPackets: Int = 256,
    private val maximumBytes: Long = 32L * 1_024 * 1_024,
) : RtcLocalVideoFrameSink {

    // Delivery synchronization.

    /**
     * The background scope delivering serialized media events.
     */
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /**
     * The synchronization gate for output state.
     */
    private val lock = Any()

    // Output registration.

    /**
     * The application's current media receiver for this stream.
     */
    private var listener: RealtimeMediaFrameListener? = null

    /**
     * The internal, video-only preview receiver.
     */
    private var previewListener: ((RealtimeVideoFrame) -> Unit)? = null

    /**
     * The preview registration revision, independent of application output.
     */
    private var previewVersion = 0L

    /**
     * The transformation shared by the SDK preview and the application's video readback.
     */
    private var beautySession: RealtimeBeautySession? = null

    /**
     * The current remote stream binding identity.
     */
    private var generation: Any? = null

    /**
     * The identity shared by output audio and video packets.
     */
    private var streamID: UUID? = null

    /**
     * The registration revision rejecting obsolete queued callbacks.
     */
    private var version = 0L

    // Per-track timeline and continuity.

    /**
     * The sample-derived audio presentation timeline.
     */
    private val audioTimeline = RemoteAudioTimeline()

    /**
     * Whether the next audio event starts a discontinuous segment.
     */
    private var audioDiscontinuous = true

    /**
     * Whether the next video event starts a discontinuous segment.
     */
    private var videoDiscontinuous = true

    /**
     * The last accepted video presentation timestamp.
     */
    private var videoTimeUs: Long? = null

    /**
     * The last accepted video dimensions and rotation.
     */
    private var videoFormat: List<Int>? = null

    // Bounded retention.

    /**
     * The owned media events awaiting serialized delivery.
     */
    private val pending = ArrayDeque<Pending>()

    /**
     * The number of retained packets, including the executing callback.
     */
    private var retainedPackets = 0

    /**
     * The retained payload byte count, including the executing callback.
     */
    private var retainedBytes = 0L

    /**
     * Whether a serial event drain is active.
     */
    private var draining = false

    /**
     * Whether application media output is requested.
     */
    val hasListener: Boolean get() = synchronized(lock) { listener != null }

    /**
     * Replaces the application listener and invalidates queued callbacks.
     *
     * @param listener The media listener, or null to unregister it.
     */
    fun setListener(
        listener: RealtimeMediaFrameListener?,
    ) = synchronized(lock) {
        this.listener = listener
        resetTimeline()
    }

    /**
     * Replaces the preview receiver without changing audio output or the application timeline.
     *
     * @param listener The preview receiver, or null to stop preview processing.
     */
    fun setPreviewListener(
        listener: ((RealtimeVideoFrame) -> Unit)?,
    ) = synchronized(lock) {
        previewListener = listener
        previewVersion++
    }

    /**
     * Replaces the transformation without resetting audio or the application timeline.
     *
     * @param session The processor for the current result stream, or null to deliver original video.
     */
    fun setBeautySession(
        session: RealtimeBeautySession?,
    ) = synchronized(lock) {
        beautySession = session
    }

    /**
     * Starts a fresh shared timeline for a remote stream binding.
     *
     * @param generation The current binding identity, or null to stop output.
     */
    override fun setGeneration(
        generation: Any?,
    ) = synchronized(lock) {
        this.generation = generation
        streamID = generation?.let { UUID.randomUUID() }
        resetTimeline()
    }

    override fun listenerVersion(
        generation: Any,
    ): Long? = synchronized(lock) {
        version.takeIf { this.generation === generation && listener != null }
    }

    override fun dispatchLocalVideo(
        generation: Any,
        listenerVersion: Long,
        frame: RealtimeVideoFrame,
        metadata: RtcVideoFrameMetadata,
    ) = synchronized(lock) {
        if (this.generation === generation && version == listenerVersion && listener != null) {
            enqueueVideo(frame, videoBytes(frame.width, frame.height), metadata)
        }
    }

    /**
     * Invalidates queued events and starts fresh per-track continuity.
     */
    private fun resetTimeline() {
        version++
        audioTimeline.reset()
        audioDiscontinuous = true
        videoDiscontinuous = true
        videoTimeUs = null
        videoFormat = null
    }

    /**
     * Copies and queues video while its native pixels are valid.
     *
     * @param generation The owning remote stream binding.
     * @param frame The borrowed RTC video frame.
     */
    fun dispatch(
        generation: Any,
        frame: RtcRemoteVideoFrame,
    ): Unit = synchronized(lock) {
        if (this.generation !== generation || (listener == null && (previewListener == null || beautySession == null))) return

        val bytes = videoBytes(frame.width, frame.height)
        if (!canRetain(bytes)) {
            videoDiscontinuous = true
            return
        }

        val metadata = if (listener == null) null else (frame as? RtcGenerationVideoFrame)?.generationMetadata
        enqueueVideo(frame.copy(), bytes, metadata)
    }

    /**
     * Queues an owned video packet on the current timeline.
     *
     * @param frame The owned I420 frame.
     * @param bytes The retained pixel byte count.
     * @param metadata The associated generation metadata, if available.
     */
    private fun enqueueVideo(
        frame: RealtimeVideoFrame,
        bytes: Long,
        metadata: RtcVideoFrameMetadata?,
    ) {
        if (frame.presentationTimeUs < 0) {
            videoDiscontinuous = true
            return
        }
        val format = listOf(
            frame.width,
            frame.height,
            frame.rotationDegrees,
        )
        val discontinuous = videoDiscontinuous || videoFormat != format ||
            videoTimeUs?.let { frame.presentationTimeUs <= it } == true
        videoTimeUs = frame.presentationTimeUs
        videoFormat = format
        val event = RealtimeMediaFrame(
            streamID = checkNotNull(streamID),
            isDiscontinuous = discontinuous,
            content = RealtimeMediaFrame.Content.Video(frame),
            taskId = metadata?.taskId,
            frameId = metadata?.frameId,
        )
        videoDiscontinuous = !enqueue(
            event,
            bytes,
        )
    }

    /**
     * Calculates the tightly packed I420 storage for the frame dimensions.
     *
     * @param width The frame width.
     * @param height The frame height.
     * @return The byte count across all three planes.
     */
    private fun videoBytes(
        width: Int,
        height: Int,
    ): Long = width.toLong() * height + 2L * ((width.toLong() + 1) / 2) * ((height.toLong() + 1) / 2)

    /**
     * Queues audio on the same stream timeline as video.
     *
     * @param generation The owning remote stream binding.
     * @param frame The owned RTC audio packet.
     */
    fun dispatchAudio(
        generation: Any,
        frame: RtcRemoteAudioFrame,
    ): Unit = synchronized(lock) {
        if (this.generation !== generation || listener == null) return

        val resolved = audioTimeline.resolve(frame)
        if (resolved == null) {
            audioDiscontinuous = true
            return
        }

        val event = RealtimeMediaFrame(
            streamID = checkNotNull(streamID),
            isDiscontinuous = audioDiscontinuous || resolved.second,
            content = RealtimeMediaFrame.Content.Audio(resolved.first),
        )
        audioDiscontinuous = !enqueue(
            event,
            frame.data.size.toLong(),
        )
    }

    /**
     * Reports whether a packet fits within retained output limits.
     *
     * @param bytes The proposed packet payload size.
     * @return Whether both the packet and byte limits allow the packet.
     */
    private fun canRetain(
        bytes: Long,
    ): Boolean = bytes >= 0 && retainedPackets < maximumPackets && bytes <= maximumBytes - retainedBytes

    /**
     * Retains an event and starts delivery when no drain is active.
     *
     * @param event The owned output event.
     * @param bytes The retained payload size.
     * @return Whether the event was retained.
     */
    private fun enqueue(
        event: RealtimeMediaFrame,
        bytes: Long,
    ): Boolean {
        if (!canRetain(bytes)) return false

        pending.addLast(
            Pending(
                version,
                previewVersion,
                beautySession.takeIf { event.content is RealtimeMediaFrame.Content.Video },
                event,
                bytes,
            ),
        )
        retainedPackets++
        retainedBytes += bytes
        if (!draining) {
            draining = true
            scope.launch { drain() }
        }
        return true
    }

    /**
     * Delivers current events in FIFO order and releases retained payload accounting.
     */
    private suspend fun drain() {
        while (true) {
            val next = synchronized(lock) {
                val next = pending.removeFirstOrNull()
                if (next == null) {
                    draining = false
                    return
                }
                next
            }
            try {
                val event = next.event
                val video = event.content as? RealtimeMediaFrame.Content.Video
                val transformation = synchronized(lock) {
                    next.beautySession.takeIf { it === beautySession && event.streamID == streamID }
                }
                val processed = video?.let { transformation?.process(it.frame) }
                val delivery = synchronized(lock) {
                    val current = event.streamID == streamID
                    Delivery(
                        processed.takeIf { current && transformation === beautySession },
                        listener.takeIf { current && next.version == version },
                        previewListener.takeIf { current && next.previewVersion == previewVersion },
                    )
                }
                val processedFrame = delivery.processed
                if (processedFrame != null) {
                    runCatching { delivery.preview?.invoke(processedFrame) }
                        .onFailure { error ->
                            XmaxLogger.render.warn(message = { "Remote preview frame listener failed: ${error.message}" })
                        }
                }
                val output = if (processedFrame == null) event else RealtimeMediaFrame(
                    streamID = event.streamID,
                    isDiscontinuous = event.isDiscontinuous,
                    content = RealtimeMediaFrame.Content.Video(processedFrame),
                    taskId = event.taskId,
                    frameId = event.frameId,
                )
                runCatching { delivery.media?.onFrame(output) }
                    .onFailure { error ->
                        XmaxLogger.render.warn(message = { "Realtime media frame listener failed: ${error.message}" })
                    }
            } finally {
                synchronized(lock) {
                    retainedPackets--
                    retainedBytes -= next.bytes
                }
            }
        }
    }

    /**
     * An event retained for one listener revision.
     *
     * @property version The listener revision owning this event.
     * @property previewVersion The preview receiver revision owning this event.
     * @property beautySession The transformation active when the original pixels were captured.
     * @property event The owned audio or video event.
     * @property bytes The retained payload size.
     */
    private data class Pending(
        val version: Long,
        val previewVersion: Long,
        val beautySession: RealtimeBeautySession?,
        val event: RealtimeMediaFrame,
        val bytes: Long,
    )

    /**
     * The receivers captured for an event when delivery begins.
     *
     * @property processed The shared processed frame, when the transformation is still current.
     * @property media The application receiver for the event.
     * @property preview The preview receiver for frames of this revision.
     */
    private data class Delivery(
        val processed: RealtimeVideoFrame?,
        val media: RealtimeMediaFrameListener?,
        val preview: ((RealtimeVideoFrame) -> Unit)?,
    )
}
