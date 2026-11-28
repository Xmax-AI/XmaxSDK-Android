//
//  XmaxBeautyProcessor.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.beauty

import ai.xmax.sdk.RealtimeBeautyOption
import ai.xmax.sdk.RealtimeBeautyPixels
import ai.xmax.sdk.RealtimeBeautyProcessor
import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SharedMemory
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred

/**
 * Sends one generated frame at a time to [RealtimeBeautyService] and returns the processed pixels.
 *
 * @property context The application context used for the service binding.
 * @property option The strengths applied by the service.
 */
@RequiresApi(30)
internal class XmaxBeautyProcessor(
    private val context: Context,
    private val option: RealtimeBeautyOption,
) : RealtimeBeautyProcessor, ServiceConnection {

    /**
     * Runs binding and unbinding on the application's main thread.
     */
    private val main = Handler(Looper.getMainLooper())

    /**
     * Serializes updates to binding state and shared-memory access.
     */
    private val lock = Any()

    /**
     * Prevents repeated attempts to bind the same processor.
     */
    private val started = AtomicBoolean(false)

    /**
     * Completes once the service acknowledges setup.
     */
    private val ready = CompletableDeferred<Unit>()

    /**
     * Receives setup and frame replies on the application's main thread.
     */
    private val receiver = Messenger(
        Handler(
            Looper.getMainLooper(),
            ::handleMessage,
        ),
    )

    /**
     * The message endpoint for the active service connection.
     */
    private var endpoint: Messenger? = null

    /**
     * The shared-memory handle owned by this processor.
     */
    private var memory: SharedMemory? = null

    /**
     * The local mapping of the shared input and output regions.
     */
    private var buffer: ByteBuffer? = null

    /**
     * The completion awaited by the current frame submission.
     */
    private var pending: CompletableDeferred<Unit>? = null

    /**
     * Whether the processor has released its resources.
     */
    private var closed = false

    /**
     * Whether the processor needs to unbind from the Android service.
     */
    private var bound = false

    /**
     * Submits a frame and copies the processed I420 planes before returning.
     *
     * @param frame The original generated frame.
     * @return The independently owned processed planes.
     */
    override suspend fun process(
        frame: RealtimeVideoFrame,
    ): RealtimeBeautyPixels {
        if (started.compareAndSet(
            false,
            true,
        )) main.post(::bind)
        ready.await()

        val finished = CompletableDeferred<Unit>()
        val y = frame.yData
        val u = frame.uData
        val v = frame.vData
        val ySize = y.remaining()
        val uSize = u.remaining()
        val vSize = v.remaining()
        check(ySize.toLong() + uSize + vSize <= ResultBeautyProtocol.FRAME_CAPACITY) {
            "The generated video frame exceeds the Clear Vision processor capacity"
        }

        synchronized(lock) {
            check(!closed)
            check(pending == null) { "Clear Vision is still processing an earlier frame" }
            val destination = checkNotNull(buffer)
            destination.clear()
            destination.put(y).put(u).put(v)
            pending = finished
        }
        try {
            synchronized(lock) {
                send(
                    Message.obtain(
                        null,
                        ResultBeautyProtocol.PROCESS,
                        frame.width,
                        frame.height,
                    ).apply {
                        data = Bundle().apply {
                            putInt(
                                "rotation",
                                frame.rotationDegrees,
                            )
                        }
                    },
                )
            }
            finished.await()

            return synchronized(lock) {
                val result = checkNotNull(buffer).duplicate().apply { position(ResultBeautyProtocol.FRAME_CAPACITY) }
                RealtimeBeautyPixels(
                    ByteArray(ySize).also { result.get(it) },
                    ByteArray(uSize).also { result.get(it) },
                    ByteArray(vSize).also { result.get(it) },
                )
            }
        } finally {
            synchronized(lock) {
                if (pending === finished) pending = null
            }
        }
    }

    /**
     * Starts the isolated beauty service or fails pending work if binding fails.
     */
    private fun bind() {
        synchronized(lock) {
            if (closed) return
            try {
                bound = context.bindService(
                    Intent(
                        context,
                        RealtimeBeautyService::class.java,
                    ),
                    this,
                    Context.BIND_AUTO_CREATE,
                )
                check(bound) { "Could not bind the Clear Vision service" }
            } catch (error: Exception) {
                fail(error.message ?: "Could not bind the Clear Vision service")
            }
        }
    }

    /**
     * Maps shared memory and sends the processor settings to the service.
     *
     * @param name The bound Android component.
     * @param service The binder that receives processor commands.
     */
    override fun onServiceConnected(
        name: ComponentName,
        service: IBinder,
    ) {
        synchronized(lock) {
            if (closed) return
            try {
                endpoint = Messenger(service)
                val shared = SharedMemory.create(
                    "xmax-beauty-frames",
                    ResultBeautyProtocol.FRAME_CAPACITY * 2,
                )
                memory = shared
                buffer = shared.mapReadWrite()
                send(
                    Message.obtain(
                        null,
                        ResultBeautyProtocol.OPEN,
                    ).apply {
                        data = Bundle().apply {
                            putParcelable(
                                "memory",
                                shared,
                            )
                            putFloat(
                                "smoothness",
                                option.smoothness,
                            )
                            putFloat(
                                "lightening",
                                option.lightening,
                            )
                            putFloat(
                                "sharpness",
                                option.sharpness,
                            )
                            putFloat(
                                "redness",
                                option.redness,
                            )
                        }
                    },
                )
            } catch (error: Exception) {
                fail(error.message ?: "Could not initialize the Clear Vision service")
            }
        }
    }

    /**
     * Fails pending work when the service connection is lost.
     *
     * @param name The disconnected Android component.
     */
    override fun onServiceDisconnected(
        name: ComponentName,
    ) = fail("Clear Vision service disconnected")

    /**
     * Fails pending work when Android invalidates the binding.
     *
     * @param name The Android component whose binding is no longer valid.
     */
    override fun onBindingDied(
        name: ComponentName,
    ) = fail("Clear Vision service stopped")

    /**
     * Fails setup when the service returns no binder.
     *
     * @param name The Android component that rejected the binding.
     */
    override fun onNullBinding(
        name: ComponentName,
    ) = fail("Clear Vision service is unavailable")

    /**
     * Sends a command with this processor's reply endpoint.
     *
     * @param message The command to send.
     */
    private fun send(
        message: Message,
    ) {
        message.replyTo = receiver
        checkNotNull(endpoint) { "Clear Vision service is unavailable" }.send(message)
    }

    /**
     * Completes setup or the pending frame from a service reply.
     *
     * @param message The service reply.
     * @return True because this endpoint handles the message.
     */
    private fun handleMessage(
        message: Message,
    ): Boolean {
        when (message.what) {
            ResultBeautyProtocol.READY -> ready.complete(Unit)
            ResultBeautyProtocol.PROCESSED -> synchronized(lock) { pending?.complete(Unit) }
            ResultBeautyProtocol.ERROR -> fail(message.data.getString("reason") ?: "Clear Vision processing failed")
        }
        return true
    }

    /**
     * Releases the processor after a service or processing error.
     *
     * @param message The description delivered to pending callers.
     */
    private fun fail(
        message: String,
    ) = release(XmaxError(
        XmaxErrorCode.MEDIA_ERROR,
        message,
    ))

    /**
     * Cancels pending work and releases the binding and shared buffer.
     */
    override fun close() = release(XmaxError(
        XmaxErrorCode.CANCELLED,
        "The video beauty processor was closed",
    ))

    /**
     * Completes pending requests with an error and releases resources exactly once.
     *
     * @param error The failure delivered to pending callers.
     */
    private fun release(
        error: XmaxError,
    ) {
        val wasBound = synchronized(lock) {
            if (closed) return
            closed = true
            ready.completeExceptionally(error)
            pending?.completeExceptionally(error)
            pending = null
            endpoint = null
            buffer?.let(SharedMemory::unmap)
            buffer = null
            memory?.close()
            memory = null
            bound.also { bound = false }
        }
        if (wasBound) main.post { context.unbindService(this) }
    }
}
