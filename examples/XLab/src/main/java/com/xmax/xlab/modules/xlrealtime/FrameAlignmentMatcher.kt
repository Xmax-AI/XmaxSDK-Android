//
//  FrameAlignmentMatcher.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import java.util.UUID

/**
 * Looks up the camera frame for each generated result.
 *
 * @property maximumInputs The maximum retained input frames.
 * @property onOutput Receives each result with the input available at its arrival. It must return promptly.
 */
internal class FrameAlignmentMatcher<Input : Any, Output : Any>(
    private val maximumInputs: Int,
    private val onOutput: (Long?, Input?, Output) -> Unit,
) {
    private val inputs = LinkedHashMap<Long, Input>()
    private var inputStreamId: UUID? = null
    private var closed = false

    /**
     * Accepts a local frame from the local media listener.
     *
     * @param streamId The local media stream identity, used to expire the previous stream's frames.
     * @param frameId The frame number sent in SEI.
     * @param frame The local preview frame.
     */
    @Synchronized
    fun input(
        streamId: UUID,
        frameId: Long,
        frame: Input,
    ) {
        if (closed) return
        if (streamId != inputStreamId) {
            inputs.clear()
            inputStreamId = streamId
        }
        inputs[frameId] = frame
        if (inputs.size > maximumInputs) inputs.remove(inputs.keys.first())
    }

    /**
     * Accepts a generated frame from the remote media listener.
     *
     * @param frameId The frame number returned in SEI, or null when missing.
     * @param frame The generated result frame.
     */
    fun output(
        frameId: Long?,
        frame: Output,
    ) {
        val input = synchronized(this) {
            if (closed) return
            frameId?.let(inputs::get)
        }
        onOutput(frameId, input, frame)
    }

    /**
     * Releases retained frames and invalidates callbacks still arriving for this run.
     */
    @Synchronized
    fun close() {
        closed = true
        inputs.clear()
    }
}
