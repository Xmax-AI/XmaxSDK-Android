//
//  RealtimeBeautyService.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video.beauty

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SharedMemory
import androidx.annotation.RequiresApi
import androidx.core.os.BundleCompat
import io.agora.base.JavaI420Buffer
import io.agora.base.VideoFrame
import io.agora.rtc2.Constants
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import io.agora.rtc2.video.BeautyOptions
import io.agora.rtc2.video.IVideoFrameObserver
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Message codes and shared-memory limits for the realtime beauty service.
 */
internal object ResultBeautyProtocol {

    /**
     * Opens a processor and supplies its shared-memory buffer and strengths.
     */
    const val OPEN = 1

    /**
     * Submits the frame currently stored in the input region.
     */
    const val PROCESS = 2

    /**
     * Acknowledges that the processor can accept a frame.
     */
    const val READY = 3

    /**
     * Signals a completed output in the shared-memory buffer.
     */
    const val PROCESSED = 4

    /**
     * Reports a setup or processing failure to the client.
     */
    const val ERROR = 5

    /**
     * The maximum byte size of each packed I420 region.
     */
    const val FRAME_CAPACITY = 3840 * 2160 * 3 / 2
}

/**
 * Applies realtime beauty to generated frames in a separate Android process.
 */
@RequiresApi(30)
internal class RealtimeBeautyService : Service() {

    /**
     * Dispatches frame completions to the service's main thread.
     */
    private val main = Handler(Looper.getMainLooper())

    /**
     * Receives commands from the bound processor.
     */
    private val incoming = Messenger(
        Handler(
            Looper.getMainLooper(),
            ::handleMessage,
        ),
    )

    /**
     * The reply endpoint that owns the active processor.
     */
    private var client: Messenger? = null

    /**
     * The shared-memory handle for the active client.
     */
    private var memory: SharedMemory? = null

    /**
     * The mapped input and output regions.
     */
    private var buffer: ByteBuffer? = null

    /**
     * The local engine that applies beauty to submitted frames.
     */
    private var engine: RtcEngine? = null

    /**
     * The last submitted engine timestamp in milliseconds.
     */
    private var lastTimestampMs = 0L

    /**
     * The in-flight submission shared with the engine callback.
     */
    @Volatile
    private var pending: Submission? = null

    /**
     * Returns the binder used to submit beauty commands.
     *
     * @param intent The binding request.
     * @return The service's message binder.
     */
    override fun onBind(
        intent: Intent,
    ): IBinder = incoming.binder

    /**
     * Releases the processor when the client unbinds.
     *
     * @param intent The original binding request.
     * @return False because this binding does not request rebind callbacks.
     */
    override fun onUnbind(
        intent: Intent,
    ): Boolean {
        closeProcessor()
        return false
    }

    /**
     * Releases the local processor and its shared memory.
     */
    override fun onDestroy() {
        closeProcessor()
        super.onDestroy()
    }

    /**
     * Dispatches commands from the current client and reports failures before releasing the processor.
     *
     * @param message The command and its reply endpoint.
     * @return True because the service handles or discards the message.
     */
    private fun handleMessage(
        message: Message,
    ): Boolean {
        val sender = message.replyTo ?: return true
        if (message.what != ResultBeautyProtocol.OPEN && client?.binder != sender.binder) return true
        try {
            when (message.what) {
                ResultBeautyProtocol.OPEN -> openProcessor(
                    message.data,
                    sender,
                )
                ResultBeautyProtocol.PROCESS -> pushFrame(message)
            }
        } catch (error: Exception) {
            reportFailure(
                sender,
                error,
            )
            closeProcessor()
        }
        return true
    }

    /**
     * Replaces the active processor and acknowledges readiness after setup.
     *
     * @param data The shared-memory handle and beauty strengths.
     * @param sender The reply endpoint for the new client.
     */
    private fun openProcessor(
        data: Bundle,
        sender: Messenger,
    ) {
        closeProcessor()
        client = sender
        val shared = checkNotNull(
            BundleCompat.getParcelable(
                data,
                "memory",
                SharedMemory::class.java,
            ),
        )
        memory = shared
        buffer = shared.mapReadWrite()

        val rtc = RtcEngine.create(RtcEngineConfig().apply {
            mContext = applicationContext
            // The local video processor does not connect to an RTC room.
            mAppId = "0123456789abcdef0123456789abcdef"
            mEventHandler = object : IRtcEngineEventHandler() {}
            mLogConfig.filePath = File(
                cacheDir,
                "agora-result-beauty.log",
            ).absolutePath
        })
        engine = rtc
        checkAgora(
            "enableVideo",
            rtc.enableVideo(),
        )
        checkAgora(
            "disableAudio",
            rtc.disableAudio(),
        )
        checkAgora(
            "setExternalVideoSource",
            rtc.setExternalVideoSource(
                true,
                false,
                Constants.ExternalVideoSourceType.VIDEO_FRAME,
            ),
        )
        checkAgora(
            "registerVideoFrameObserver",
            rtc.registerVideoFrameObserver(observer),
        )
        checkAgora(
            "setBeautyEffectOptions",
            rtc.setBeautyEffectOptions(
                true,
                BeautyOptions(
                    BeautyOptions.LIGHTENING_CONTRAST_HIGH,
                    data.getFloat("lightening"),
                    data.getFloat("smoothness"),
                    data.getFloat("redness"),
                    data.getFloat("sharpness"),
                ),
                Constants.MediaSourceType.CUSTOM_VIDEO_SOURCE,
            ),
        )
        checkAgora(
            "startPreview",
            rtc.startPreview(Constants.VideoSourceType.VIDEO_SOURCE_CUSTOM),
        )
        send(
            sender,
            ResultBeautyProtocol.READY,
        )
    }

    /**
     * Collects the processed frame matching the active submission.
     */
    private val observer = object : IVideoFrameObserver {

        /**
         * Selects the post-capture output from the local engine.
         */
        override fun getObservedFramePosition(): Int = IVideoFrameObserver.POSITION_POST_CAPTURER

        /**
         * Requests read-only frames from the local engine.
         */
        override fun getVideoFrameProcessMode(): Int = IVideoFrameObserver.PROCESS_MODE_READ_ONLY

        /**
         * Requests I420 for copying to the shared buffer.
         */
        override fun getVideoFormatPreference(): Int = IVideoFrameObserver.VIDEO_PIXEL_I420

        /**
         * Keeps rotation in the frame metadata.
         */
        override fun getRotationApplied(): Boolean = false

        /**
         * Keeps the original orientation of the frame pixels.
         */
        override fun getMirrorApplied(): Boolean = false

        /**
         * Allows frames at the encode stage to continue without processing.
         *
         * @param sourceType The engine's video source type.
         * @param frame The borrowed frame.
         * @return True to allow the frame to continue.
         */
        override fun onPreEncodeVideoFrame(
            sourceType: Int,
            frame: VideoFrame,
        ): Boolean = true

        /**
         * Allows media player frames to continue without processing.
         *
         * @param frame The borrowed player frame.
         * @param mediaPlayerId The engine's player identifier.
         * @return True to allow the frame to continue.
         */
        override fun onMediaPlayerVideoFrame(
            frame: VideoFrame,
            mediaPlayerId: Int,
        ): Boolean = true

        /**
         * Allows channel rendering frames to continue without processing.
         *
         * @param channelId The channel identifier, if available.
         * @param uid The publisher's engine user ID.
         * @param frame The borrowed frame.
         * @return True to allow the frame to continue.
         */
        override fun onRenderVideoFrame(
            channelId: String?,
            uid: Int,
            frame: VideoFrame,
        ): Boolean = true

        /**
         * Copies the output for the matching custom-source submission.
         *
         * @param sourceType The engine's video source type.
         * @param frame The borrowed processed frame.
         * @return True to allow the frame to continue.
         */
        override fun onCaptureVideoFrame(
            sourceType: Int,
            frame: VideoFrame,
        ): Boolean {
            val submission = pending ?: return true
            if (sourceType != Constants.VIDEO_SOURCE_CUSTOM || frame.timestampNs != submission.timestampNs ||
                !submission.outputClaimed.compareAndSet(
                    false,
                    true,
                )
            ) return true

            val failure = runCatching {
                copyOutput(
                    frame,
                    submission,
                )
            }.exceptionOrNull()
            main.post {
                if (pending !== submission) return@post
                if (failure != null) {
                    client?.let {
                        reportFailure(
                            it,
                            failure,
                        )
                    }
                    closeProcessor()
                } else {
                    submission.outputReady = true
                    completeIfReady(submission)
                }
            }
            return true
        }
    }

    /**
     * Submits the shared input frame and tracks when the engine releases its buffer.
     *
     * @param message The frame dimensions and rotation.
     */
    private fun pushFrame(
        message: Message,
    ) {
        check(pending == null) { "Clear Vision is still processing the previous frame" }
        val rtc = checkNotNull(engine)
        val memoryView = checkNotNull(buffer)
        val width = message.arg1
        val height = message.arg2
        val rotation = message.data.getInt("rotation")
        val chromaWidth = width / 2 + width % 2
        val chromaHeight = height / 2 + height % 2
        val byteCount = width.toLong() * height + 2L * chromaWidth * chromaHeight
        check(width > 0 && height > 0 && byteCount <= ResultBeautyProtocol.FRAME_CAPACITY) {
            "Invalid Clear Vision input dimensions (${width}x$height)"
        }
        val planes = memoryView.duplicate()

        /**
         * Returns a view of the next plane and advances the input cursor.
         *
         * @param length The plane size in bytes.
         * @return A slice backed by the shared input region.
         */
        fun plane(
            length: Int,
        ): ByteBuffer {
            val offset = planes.position()
            val result = planes.slice()
            result.limit(length)
            planes.position(offset + length)
            return result
        }

        // Agora round-trips timestamps with millisecond precision.
        lastTimestampMs = maxOf(
            lastTimestampMs + 1,
            System.nanoTime() / 1_000_000L,
        )
        val submission = Submission(
            lastTimestampMs * 1_000_000L,
            width,
            height,
            rotation,
            memoryView.duplicate().apply { position(ResultBeautyProtocol.FRAME_CAPACITY) },
        )
        pending = submission
        val frameBuffer = JavaI420Buffer.wrap(
            width,
            height,
            plane(width * height),
            width,
            plane(chromaWidth * chromaHeight),
            chromaWidth,
            plane(chromaWidth * chromaHeight),
            chromaWidth,
        ) {
            main.post {
                if (pending === submission) {
                    submission.inputReleased = true
                    completeIfReady(submission)
                }
            }
        }
        val input = VideoFrame(
            frameBuffer,
            rotation,
            submission.timestampNs,
        )
        try {
            checkAgora(
                "pushExternalVideoFrameById",
                rtc.pushExternalVideoFrameById(
                    input,
                    0,
                ),
            )
        } finally {
            input.release()
        }
    }

    /**
     * Copies the engine's output into the shared buffer in packed I420 layout.
     *
     * @param frame The processed frame borrowed from the engine callback.
     * @param submission The expected layout and destination for this frame.
     */
    private fun copyOutput(
        frame: VideoFrame,
        submission: Submission,
    ) {
        val i420 = checkNotNull(frame.buffer.toI420()) { "Clear Vision did not return I420 pixels" }
        try {
            val width = i420.width
            val height = i420.height
            check(width == submission.width && height == submission.height && frame.rotation == submission.rotation) {
                "Clear Vision changed the input layout"
            }
            val output = submission.output

            /**
             * Copies one plane and skips padding between source rows.
             *
             * @param source The source plane buffer.
             * @param stride The source row stride in bytes.
             * @param rowBytes The number of bytes to copy per row.
             * @param rows The number of rows in the plane.
             */
            fun copyPlane(
                source: ByteBuffer,
                stride: Int,
                rowBytes: Int,
                rows: Int,
            ) {
                val plane = source.duplicate()
                val start = plane.position()
                if (stride == rowBytes) {
                    plane.limit(start + rowBytes * rows)
                    output.put(plane)
                } else {
                    repeat(rows) { row ->
                        val offset = start + row * stride
                        plane.limit(offset + rowBytes)
                        plane.position(offset)
                        output.put(plane)
                    }
                }
            }
            val chromaWidth = (width + 1) / 2
            val chromaHeight = (height + 1) / 2
            copyPlane(
                i420.dataY,
                i420.strideY,
                width,
                height,
            )
            copyPlane(
                i420.dataU,
                i420.strideU,
                chromaWidth,
                chromaHeight,
            )
            copyPlane(
                i420.dataV,
                i420.strideV,
                chromaWidth,
                chromaHeight,
            )
        } finally {
            i420.release()
        }
    }

    /**
     * Acknowledges a frame once its input is released and output is available.
     *
     * @param submission The active frame submission.
     */
    private fun completeIfReady(
        submission: Submission,
    ) {
        if (!submission.inputReleased || !submission.outputReady) return
        pending = null
        client?.let {
            send(
                it,
                ResultBeautyProtocol.PROCESSED,
            )
        }
    }

    /**
     * Detaches the client, stops the engine, and releases the shared memory.
     */
    private fun closeProcessor() {
        pending = null
        client = null
        try {
            if (engine != null) {
                engine = null
                RtcEngine.destroy()
            }
        } finally {
            buffer?.let(SharedMemory::unmap)
            buffer = null
            memory?.close()
            memory = null
        }
    }

    /**
     * Checks the return status of a local engine operation.
     *
     * @param operation The operation name used in the failure message.
     * @param result The engine status code.
     * @throws IllegalStateException If the engine returns a nonzero status.
     */
    private fun checkAgora(
        operation: String,
        result: Int,
    ) {
        check(result == 0) { "Clear Vision $operation returned $result" }
    }

    /**
     * Sends the processing failure to the client.
     *
     * @param sender The client reply endpoint.
     * @param error The setup or processing failure.
     */
    private fun reportFailure(
        sender: Messenger,
        error: Throwable,
    ) {
        send(
            sender,
            ResultBeautyProtocol.ERROR,
            Bundle().apply {
                putString(
                    "reason",
                    error.message ?: error.javaClass.simpleName,
                )
            },
        )
    }

    /**
     * Sends a reply for the current request.
     *
     * @param sender The client reply endpoint.
     * @param what The reply message code.
     * @param data Any reply fields.
     */
    private fun send(
        sender: Messenger,
        what: Int,
        data: Bundle? = null,
    ) {
        val message = Message.obtain(
            null,
            what,
        )
        if (data != null) message.data = data
        try {
            sender.send(message)
        } catch (_: RemoteException) {
            // The SDK released the processing session before this reply.
        }
    }

    /**
     * Bookkeeping for one frame owned by the local engine.
     *
     * @property timestampNs The engine timestamp used to match the output callback, in nanoseconds.
     * @property width The input width in pixels.
     * @property height The input height in pixels.
     * @property rotation The input rotation in degrees.
     * @property output The shared-memory slice that receives packed I420 pixels.
     */
    private class Submission(
        val timestampNs: Long,
        val width: Int,
        val height: Int,
        val rotation: Int,
        val output: ByteBuffer,
    ) {

        /**
         * Whether an engine callback has claimed this frame's output.
         */
        val outputClaimed = AtomicBoolean(false)

        /**
         * Whether the engine has released the shared input planes.
         */
        var inputReleased = false

        /**
         * Whether the shared output region contains the processed frame.
         */
        var outputReady = false
    }
}
