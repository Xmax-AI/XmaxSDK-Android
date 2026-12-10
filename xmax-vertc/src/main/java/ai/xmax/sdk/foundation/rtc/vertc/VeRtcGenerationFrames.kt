//
//  VeRtcGenerationFrames.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.foundation.rtc.media.copyLocalVideoFrame
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import java.util.concurrent.atomic.AtomicLong

/**
 * Tags local frames and matches the first decoded result to the active VeRTC task.
 */
internal class VeRtcGenerationFrames {

    /**
     * The task shared by the capture and decoded-frame callbacks.
     */
    @Volatile
    private var activeTask: Task? = null

    /**
     * Serializes task changes with resets of the local video callback timeline.
     */
    private val generationLock = Any()

    /**
     * The dispatcher for successfully submitted local generation video.
     */
    @Volatile
    var localVideoFrameSink: RtcLocalVideoFrameSink? = null

    /**
     * Updates the task and starts a new input frame sequence.
     *
     * @param taskId The active task ID, or null when generation stops.
     * @param usesLocalFrames Whether this task uses video published by the SDK.
     */
    fun setTask(
        taskId: String?,
        usesLocalFrames: Boolean,
    ) = synchronized(generationLock) {
        val task = taskId?.let { Task(it, usesLocalFrames) }
        localVideoFrameSink?.setGeneration(task?.takeIf { it.usesLocalFrames })
        activeTask = task
    }

    /**
     * Submits the frame and delivers its local callback after VeRTC accepts it.
     *
     * @param frame The local video frame supplied to the encoder.
     * @param seiData The optional SEI to submit while no local input task is active.
     * @param submit The synchronous native submission, returning true if accepted.
     */
    fun pushLocalFrame(
        frame: VideoFrame,
        seiData: ByteArray?,
        submit: (ByteArray?) -> Boolean,
    ) {
        val task = activeTask?.takeIf { it.usesLocalFrames }
        if (task == null) {
            submit(seiData)
            return
        }

        val metadata = RtcVideoFrameMetadata(
            task.id,
            task.nextFrameId.getAndIncrement(),
        )
        val payload = metadata.encode()
        val sink = localVideoFrameSink
        val revision = sink?.listenerVersion(task)
        if (!submit(payload ?: seiData) || payload == null || sink == null || revision == null) return
        if (activeTask !== task) return

        val captured = copyLocalVideoFrame(frame) ?: return
        sink.dispatchLocalVideo(
            task,
            revision,
            captured,
            metadata,
        )
    }

    /**
     * Checks the SEI carried by a decoded frame against the current task.
     *
     * @param metadata The generation metadata decoded from the frame's SEI.
     * @return Whether this frame can confirm generation startup.
     */
    fun matchesFirstFrame(
        metadata: RtcVideoFrameMetadata?,
    ): Boolean {
        val task = activeTask ?: return false
        return metadata?.baseTaskId == task.baseId && activeTask === task
    }

    /**
     * A task and its local frame sequence.
     *
     * @property id The task ID sent in the start signal.
     * @property usesLocalFrames Whether SDK video is the task's input.
     */
    private class Task(
        val id: String,
        val usesLocalFrames: Boolean,
    ) {

        /**
         * The task ID used for matching returned frames.
         */
        val baseId = id.substringBefore('?')

        /**
         * The next video submission's frame number.
         */
        val nextFrameId = AtomicLong()
    }
}
