//
//  RealtimeBeautySession.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video.beauty

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Transforms the video output of one result stream and falls back after a processor failure.
 *
 * @property processor The backend that supplies processed I420 pixels.
 * @property onFailure Schedules recoverable failure handling.
 */
internal class RealtimeBeautySession(
    private val processor: RealtimeBeautyProcessor,
    private val onFailure: (XmaxError) -> Unit,
) : AutoCloseable {

    /**
     * Whether the processor has been released or disabled after a failure.
     */
    private val closed = AtomicBoolean(false)

    /**
     * Whether the backend has completed startup and can use the shorter frame timeout.
     */
    private var processedFirstFrame = false

    /**
     * Returns processed pixels on the original frame timeline.
     *
     * @param frame The generated video frame.
     * @return The processed frame with its original presentation metadata, or null to use the original frame.
     */
    suspend fun process(
        frame: RealtimeVideoFrame,
    ): RealtimeVideoFrame? {
        if (closed.get()) return null
        return try {
            val timeout = if (processedFirstFrame) 500L else 6_000L
            val output = withTimeoutOrNull(timeout) { processor.process(frame) } ?: throw XmaxError(
                XmaxErrorCode.TIMEOUT,
                "Generated video beauty timed out",
            )
            if (closed.get()) return null

            val samePlaneSizes = frame.withI420Planes { y, u, v ->
                output.y.size == y.size && output.u.size == u.size && output.v.size == v.size
            }
            check(samePlaneSizes) { "The video beauty processor changed the I420 layout" }
            processedFirstFrame = true
            frame.withReplacedI420Planes(
                output.y,
                output.u,
                output.v,
            )
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (closed.compareAndSet(
                false,
                true,
            )) {
                runCatching { processor.close() }
                onFailure(error as? XmaxError ?: XmaxError(
                    XmaxErrorCode.MEDIA_ERROR,
                    error.message ?: "Generated video beauty failed",
                    cause = error,
                ))
            }
            null
        }
    }

    /**
     * Closes the processor once when this result stream no longer uses it.
     */
    override fun close() {
        if (closed.compareAndSet(
            false,
            true,
        )) processor.close()
    }
}
