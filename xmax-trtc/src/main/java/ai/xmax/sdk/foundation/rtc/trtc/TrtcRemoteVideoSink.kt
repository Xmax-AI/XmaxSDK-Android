//
//  TrtcRemoteVideoSink.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoFrame
import ai.xmax.sdk.media.video.NativeYuv420Converter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.view.TextureView
import com.tencent.trtc.TRTCCloudDef
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Borrows decoded TRTC I420 bytes for the duration of a callback.
 *
 * @property data Packed I420 pixels, valid until the native callback returns.
 * @property width The decoded width, in pixels.
 * @property height The decoded height, in pixels.
 * @property rotationDegrees The clockwise frame rotation.
 * @property timestampMs The decoded frame timestamp, in milliseconds.
 */
internal class TrtcRemoteVideoFrame private constructor(
    internal val data: ByteArray,
    override val width: Int,
    override val height: Int,
    internal val rotationDegrees: Int,
    private val timestampMs: Long,
) : RtcRemoteVideoFrame {

    /**
     * Width after applying the frame rotation.
     */
    override val displayWidth: Int = if (rotationDegrees % 180 == 0) width else height

    /**
     * Height after applying the frame rotation.
     */
    override val displayHeight: Int = if (rotationDegrees % 180 == 0) height else width

    /**
     * The offset of the packed U plane.
     */
    internal val uOffset = width * height

    /**
     * The width of each chroma plane.
     */
    internal val uvStride = (width + 1) / 2

    /**
     * The offset of the packed V plane.
     */
    internal val vOffset = uOffset + uvStride * ((height + 1) / 2)

    /**
     * The size of the packed frame.
     */
    internal val byteCount = vOffset + (vOffset - uOffset)

    /**
     * Copies the frame so observers can retain it after the native callback returns.
     */
    override fun copy(): RealtimeVideoFrame = RealtimeVideoFrame(
        width = width,
        height = height,
        presentationTimeUs = timestampMs.coerceIn(0, Long.MAX_VALUE / 1_000) * 1_000,
        durationUs = null,
        rotationDegrees = rotationDegrees,
        y = data.copyOfRange(0, uOffset),
        u = data.copyOfRange(uOffset, vOffset),
        v = data.copyOfRange(vOffset, byteCount),
    )

    /**
     * Copies packed pixels for asynchronous rendering.
     *
     * @return An independently owned packed frame.
     */
    fun copyForRendering(): TrtcRemoteVideoFrame =
        TrtcRemoteVideoFrame(data.copyOf(byteCount), width, height, rotationDegrees, timestampMs)

    /**
     * Creates validated frames from the selected native I420 callback format.
     */
    companion object {

        /**
         * Borrows pixels from a complete packed I420 frame.
         *
         * @param frame The Tencent video frame descriptor.
         * @return The borrowed frame or null for an unsupported or incomplete buffer.
         */
        fun from(frame: TRTCCloudDef.TRTCVideoFrame): TrtcRemoteVideoFrame? {
            val data = frame.data ?: return null
            if (frame.pixelFormat != TRTCCloudDef.TRTC_VIDEO_PIXEL_FORMAT_I420 ||
                frame.width <= 0 || frame.height <= 0
            ) return null

            val luma = frame.width.toLong() * frame.height
            val chroma = ((frame.width + 1L) / 2) * ((frame.height + 1L) / 2)
            if (luma + 2 * chroma > data.size) return null
            val rotation = when (frame.rotation) {
                TRTCCloudDef.TRTC_VIDEO_ROTATION_90 -> 90
                TRTCCloudDef.TRTC_VIDEO_ROTATION_180 -> 180
                TRTCCloudDef.TRTC_VIDEO_ROTATION_270 -> 270
                else -> 0
            }
            return TrtcRemoteVideoFrame(data, frame.width, frame.height, rotation, frame.timestamp)
        }
    }
}

/**
 * Presents TRTC custom-render frames to the SDK's texture without retaining native frame storage.
 *
 * Tencent disables its native view renderer while a frame observer is installed. Render work is
 * conflated so a slow texture cannot block the decoded frame or audio callbacks.
 */
internal class TrtcRemoteVideoSink {

    /**
     * The current remote texture and its scaling mode.
     *
     * @property userId The selected Tencent publisher.
     * @property view The SDK's remote video texture.
     * @property mode The aspect-preserving scale mode.
     */
    private data class Binding(
        val userId: String,
        val view: TextureView,
        val mode: VideoContentMode,
    )

    /**
     * A frame copied for asynchronous presentation.
     *
     * @property binding The binding that requested the frame.
     * @property frame The independently owned decoded frame.
     */
    private data class PendingFrame(
        val binding: Binding,
        val frame: TrtcRemoteVideoFrame,
    )

    /**
     * The active rendering target.
     */
    private val binding = AtomicReference<Binding?>()

    /**
     * The most recent frame awaiting display.
     */
    private val frames = Channel<PendingFrame>(Channel.CONFLATED)

    /**
     * The worker lifetime.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        scope.launch {
            var pixels = IntArray(0)
            var bitmap: Bitmap? = null
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            try {
                for (pending in frames) {
                    val (target, frame) = pending
                    if (binding.get() !== target || !target.view.isAvailable) continue
                    val data = frame.data
                    if (bitmap?.width != frame.width || bitmap.height != frame.height) {
                        bitmap?.recycle()
                        bitmap = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
                        pixels = IntArray(frame.uOffset)
                    }
                    if (!NativeYuv420Converter.convertI420ToArgb(
                            y = data,
                            yOffset = 0,
                            yStride = frame.width,
                            u = data,
                            uOffset = frame.uOffset,
                            uStride = frame.uvStride,
                            v = data,
                            vOffset = frame.vOffset,
                            vStride = frame.uvStride,
                            width = frame.width,
                            height = frame.height,
                            pixels = pixels,
                        )
                    ) continue
                    bitmap.setPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    if (binding.get() === target) draw(target, frame, bitmap, paint)
                }
            } finally {
                bitmap?.recycle()
            }
        }
    }

    /**
     * Binds rendered frames from a publisher to the SDK's view.
     *
     * @param userId The selected Tencent publisher.
     * @param view The current rendering texture.
     * @param mode The requested aspect scaling mode.
     */
    fun bind(userId: String, view: TextureView, mode: VideoContentMode) {
        binding.set(Binding(userId, view, mode))
    }

    /**
     * Removes the texture for the given user or for all users.
     *
     * @param userId The publisher to unbind, or null to clear the sink.
     */
    fun unbind(userId: String? = null) {
        while (true) {
            val current = binding.get() ?: return
            if (userId != null && current.userId != userId) return
            if (binding.compareAndSet(current, null)) return
        }
    }

    /**
     * Queues owned pixels for a currently bound and available texture.
     *
     * @param userId The publisher whose frame was decoded.
     * @param frame The borrowed native frame.
     */
    fun display(userId: String, frame: TrtcRemoteVideoFrame) {
        val target = binding.get()?.takeIf { it.userId == userId && it.view.isAvailable } ?: return
        frames.trySend(PendingFrame(target, frame.copyForRendering()))
    }

    /**
     * Releases queued work and the texture binding.
     */
    fun close() {
        unbind()
        frames.cancel()
        scope.cancel()
    }

    /**
     * Draws an orientation-correct frame into the current texture.
     *
     * @param target The active texture binding.
     * @param frame The frame dimensions and rotation.
     * @param bitmap The converted pixels.
     * @param paint The filtering configuration for scaled pixels.
     */
    private fun draw(
        target: Binding,
        frame: TrtcRemoteVideoFrame,
        bitmap: Bitmap,
        paint: Paint,
    ) {
        // Texture teardown can race the decoder worker.
        val canvas = runCatching { target.view.lockCanvas() }.getOrNull() ?: return
        try {
            val horizontal = canvas.width.toFloat() / frame.displayWidth
            val vertical = canvas.height.toFloat() / frame.displayHeight
            val scale = if (target.mode == VideoContentMode.FILL) maxOf(horizontal, vertical) else minOf(horizontal, vertical)
            canvas.drawColor(Color.BLACK)
            canvas.translate(canvas.width / 2f, canvas.height / 2f)
            canvas.rotate(frame.rotationDegrees.toFloat())
            canvas.scale(scale, scale)
            canvas.drawBitmap(bitmap, -frame.width / 2f, -frame.height / 2f, paint)
        } finally {
            runCatching { target.view.unlockCanvasAndPost(canvas) }
        }
    }
}
