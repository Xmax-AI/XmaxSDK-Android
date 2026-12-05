//
//  FrameAlignmentRendering.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import ai.xmax.sdk.RealtimeMediaFrame
import ai.xmax.sdk.RealtimeVideoFrame
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CompletableDeferred

/**
 * Buffers local thumbnails and queues each remote result with its available input frame.
 */
internal class FrameAlignmentFrames {
    private val lock = ReentrantLock()
    private val slotAvailable = lock.newCondition()
    private val pending = ArrayDeque<Output>()
    private val localCount = AtomicLong()
    private val remoteCount = AtomicLong()
    private val matchedCount = AtomicLong()
    private val drawnCount = AtomicLong()
    private val drawnFrameId = AtomicReference<Long?>(null)
    private var wakeRenderer: (() -> Unit)? = null
    private var closed = false

    val firstOutput = CompletableDeferred<Unit>()

    private val matcher = FrameAlignmentMatcher<AlignmentVideo, RealtimeVideoFrame>(maximumInputs = 480) { frameId, input, result ->
        if (input != null) matchedCount.incrementAndGet()
        enqueue(Output(frameId, input, result.asAlignmentVideo()))
    }

    fun onLocalFrame(
        packet: RealtimeMediaFrame,
    ) {
        val frame = (packet.content as? RealtimeMediaFrame.Content.Video)?.frame ?: return
        localCount.incrementAndGet()
        val frameId = packet.frameId ?: return
        matcher.input(packet.streamID, frameId, frame.thumbnail(maximumEdge = 256))
    }

    fun onRemoteFrame(
        packet: RealtimeMediaFrame,
    ) {
        val frame = (packet.content as? RealtimeMediaFrame.Content.Video)?.frame ?: return
        remoteCount.incrementAndGet()
        matcher.output(packet.frameId, frame)
    }

    fun setRenderer(
        listener: (() -> Unit)?,
    ) {
        val wake = lock.withLock {
            wakeRenderer = listener.takeUnless { closed }
            wakeRenderer.takeIf { pending.isNotEmpty() }
        }
        wake?.invoke()
    }

    fun takeOutput(): Output? = lock.withLock {
        pending.removeFirstOrNull()?.also { slotAvailable.signal() }
    }

    fun hasPending(): Boolean = lock.withLock { pending.isNotEmpty() }

    fun frameDrawn(
        frameId: Long?,
    ) {
        drawnFrameId.set(frameId)
        drawnCount.incrementAndGet()
    }

    fun counters(): Counters = Counters(
        localCount.get(),
        remoteCount.get(),
        matchedCount.get(),
        drawnCount.get(),
        drawnFrameId.get(),
    )

    fun close() {
        lock.withLock {
            closed = true
            pending.clear()
            wakeRenderer = null
            slotAvailable.signalAll()
        }
        matcher.close()
        firstOutput.cancel()
    }

    private fun enqueue(
        output: Output,
    ) {
        val wake = lock.withLock {
            // Backpressure the SDK's background callback while retaining every admitted result.
            while (!closed && pending.size >= MAXIMUM_PENDING) slotAvailable.await()
            if (closed) return
            pending.addLast(output)
            wakeRenderer
        }
        firstOutput.complete(Unit)
        wake?.invoke()
    }

    /**
     * One result and the camera frame available for the same SEI identity.
     *
     * @property frameId The result's frame number from SEI, or null when absent.
     * @property input The matched camera thumbnail, if available.
     * @property result The generated video frame.
     */
    class Output(
        val frameId: Long?,
        val input: AlignmentVideo?,
        val result: AlignmentVideo,
    )

    /**
     * Cumulative counts used for the on-screen frame rates.
     *
     * @property local The number of local video callbacks.
     * @property remote The number of remote video callbacks.
     * @property matched The number of results with an input frame.
     * @property drawn The number of new results drawn by the renderer.
     * @property frameId The frame number of the last result drawn.
     */
    data class Counters(
        val local: Long,
        val remote: Long,
        val matched: Long,
        val drawn: Long,
        val frameId: Long?,
    )

    private companion object {
        const val MAXIMUM_PENDING = 5
    }
}

/**
 * Tightly packed I420 planes and their display orientation.
 *
 * @property width The unrotated pixel width.
 * @property height The unrotated pixel height.
 * @property rotation The clockwise display rotation in degrees.
 * @property y The luma plane.
 * @property u The U chroma plane.
 * @property v The V chroma plane.
 */
internal class AlignmentVideo(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val y: ByteBuffer,
    val u: ByteBuffer,
    val v: ByteBuffer,
)

private fun RealtimeVideoFrame.asAlignmentVideo(): AlignmentVideo =
    AlignmentVideo(width, height, rotationDegrees, yData, uData, vData)

private fun RealtimeVideoFrame.thumbnail(
    maximumEdge: Int,
): AlignmentVideo {
    val edge = maxOf(width, height)
    if (edge <= maximumEdge) return asAlignmentVideo()
    val scaledWidth = (width * maximumEdge / edge).coerceAtLeast(1)
    val scaledHeight = (height * maximumEdge / edge).coerceAtLeast(1)
    val chromaWidth = (width + 1) / 2
    val chromaHeight = (height + 1) / 2
    val scaledChromaWidth = (scaledWidth + 1) / 2
    val scaledChromaHeight = (scaledHeight + 1) / 2
    return AlignmentVideo(
        width = scaledWidth,
        height = scaledHeight,
        rotation = rotationDegrees,
        y = yData.scalePlane(yStride, width, height, scaledWidth, scaledHeight),
        u = uData.scalePlane(uStride, chromaWidth, chromaHeight, scaledChromaWidth, scaledChromaHeight),
        v = vData.scalePlane(vStride, chromaWidth, chromaHeight, scaledChromaWidth, scaledChromaHeight),
    )
}

private fun ByteBuffer.scalePlane(
    stride: Int,
    sourceWidth: Int,
    sourceHeight: Int,
    width: Int,
    height: Int,
): ByteBuffer {
    val columns = IntArray(width) { column -> column * sourceWidth / width }
    val output = ByteArray(width * height)
    for (row in 0 until height) {
        val sourceRow = row * sourceHeight / height * stride
        val destinationRow = row * width
        for (column in columns.indices) {
            output[destinationRow + column] = get(sourceRow + columns[column])
        }
    }
    return ByteBuffer.wrap(output)
}
