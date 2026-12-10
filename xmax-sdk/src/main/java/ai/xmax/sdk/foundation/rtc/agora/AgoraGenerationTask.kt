//
//  AgoraGenerationTask.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.VideoFrame
import ai.xmax.sdk.foundation.rtc.room.RtcLocalVideoFrameSink
import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import io.agora.rtc2.video.AgoraVideoFrame

/**
 * Numbers Agora input frames and delivers the same identity to the local video listener.
 *
 * @property id The task ID sent to the generation service.
 * @property usesLocalFrames Whether the task uses the SDK's published video input.
 */
internal class AgoraGenerationTask(
    val id: String,
    val usesLocalFrames: Boolean,
) {
    /**
     * The frame number assigned to the next submission.
     */
    private var nextFrameId = 0L

    /**
     * Submits one numbered frame and queues the corresponding local callback if accepted.
     *
     * @param frame The external input pixels and capture timestamp.
     * @param sink The local callback dispatcher, if installed.
     * @param submit The synchronous Agora frame submission.
     */
    @Synchronized
    fun push(
        frame: VideoFrame,
        sink: RtcLocalVideoFrameSink?,
        submit: (AgoraVideoFrame) -> Boolean,
    ) {
        val metadata = RtcVideoFrameMetadata(id, nextFrameId)
        val submission = AgoraRtcVideoConverter.convertFrame(frame, metadata.encode())
        val listenerVersion = sink?.listenerVersion(this)
        nextFrameId++
        if (!submit(submission) || sink == null || listenerVersion == null) return

        val width = submission.stride.toLong()
        val height = submission.height.toLong()
        val bytes = width * height + 2L * ((width + 1) / 2) * ((height + 1) / 2)
        if (bytes > MAXIMUM_CALLBACK_BYTES) return

        val capturedFrame = AgoraRtcVideoConverter.copySubmittedFrame(submission, frame.timestampUs) ?: return
        sink.dispatchLocalVideo(
            this,
            listenerVersion,
            capturedFrame,
            metadata,
        )
    }

    private companion object {
        /** Limits owned pixel copies for native frames larger than the callback queue can retain. */
        const val MAXIMUM_CALLBACK_BYTES = 32L * 1_024 * 1_024
    }
}
