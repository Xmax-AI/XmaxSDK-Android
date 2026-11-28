//
//  ProcessedResultPreview.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.VideoContentMode
import ai.xmax.sdk.media.video.NativeYuv420Converter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.view.TextureView
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Displays the shared processed result while the original native RTC preview stays available.
 *
 * @param context The context hosting the result video view.
 * @property contentMode The original preview's aspect scaling.
 */
internal class ProcessedResultPreview(
    context: Context,
    private val contentMode: VideoContentMode,
) : AutoCloseable {

    /**
     * The overlay that becomes visible after the first processed frame is drawn.
     */
    val view = TextureView(context).apply {
        isOpaque = false
        alpha = 0f
    }

    /**
     * The latest queued frame, replacing any frame not yet consumed.
     */
    private val frames = Channel<RealtimeVideoFrame>(Channel.CONFLATED)

    /**
     * Whether rendering and frame submission have been shut down.
     */
    private val closed = AtomicBoolean(false)

    /**
     * Converts and draws frames while reusing the bitmap and pixel buffer.
     */
    private val renderer = CoroutineScope(Dispatchers.Default).launch {
        var bitmap: Bitmap? = null
        var pixels = IntArray(0)
        var displayed = false
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        try {
            for (frame in frames) {
                if (!view.isAvailable || closed.get()) continue
                if (bitmap?.width != frame.width || bitmap.height != frame.height) {
                    bitmap?.recycle()
                    bitmap = Bitmap.createBitmap(
                        frame.width,
                        frame.height,
                        Bitmap.Config.ARGB_8888,
                    )
                    pixels = IntArray(frame.width * frame.height)
                }
                val converted = frame.withI420Planes { y, u, v ->
                    NativeYuv420Converter.convertI420ToArgb(
                        y,
                        0,
                        frame.yStride,
                        u,
                        0,
                        frame.uStride,
                        v,
                        0,
                        frame.vStride,
                        frame.width,
                        frame.height,
                        pixels,
                    )
                }
                if (!converted || closed.get()) continue
                bitmap.setPixels(
                    pixels,
                    0,
                    frame.width,
                    0,
                    0,
                    frame.width,
                    frame.height,
                )
                if (draw(
                    bitmap,
                    frame.rotationDegrees,
                    paint,
                ) && !displayed) {
                    displayed = true
                    view.post {
                        if (!closed.get()) view.alpha = 1f
                    }
                }
            }
        } finally {
            bitmap?.recycle()
        }
    }

    /**
     * Queues an owned frame for presentation.
     *
     * @param frame The processed frame to display.
     */
    fun submit(
        frame: RealtimeVideoFrame,
    ) {
        frames.trySend(frame)
    }

    /**
     * Presents one frame with its original rotation and the configured scaling.
     *
     * @param bitmap The converted frame pixels.
     * @param rotation The clockwise rotation in degrees.
     * @param paint The bitmap filtering configuration.
     * @return True if the frame was drawn.
     */
    private fun draw(
        bitmap: Bitmap,
        rotation: Int,
        paint: Paint,
    ): Boolean = runCatching {
        val canvas = view.lockCanvas() ?: return false
        try {
            canvas.drawColor(Color.BLACK)
            val swapsDimensions = rotation == 90 || rotation == 270
            val width = if (swapsDimensions) bitmap.height else bitmap.width
            val height = if (swapsDimensions) bitmap.width else bitmap.height
            val sx = canvas.width.toFloat() / width
            val sy = canvas.height.toFloat() / height
            val scale = if (contentMode == VideoContentMode.FIT) minOf(
                sx,
                sy,
            ) else maxOf(
                sx,
                sy,
            )
            val save = canvas.save()
            canvas.translate(
                canvas.width / 2f,
                canvas.height / 2f,
            )
            canvas.scale(
                scale,
                scale,
            )
            canvas.rotate(rotation.toFloat())
            canvas.drawBitmap(
                bitmap,
                -bitmap.width / 2f,
                -bitmap.height / 2f,
                paint,
            )
            canvas.restoreToCount(save)
        } finally {
            view.unlockCanvasAndPost(canvas)
        }
        true
    }.getOrDefault(false)

    /**
     * Stops consuming frames and releases the renderer's queued work.
     */
    override fun close() {
        if (closed.compareAndSet(
            false,
            true,
        )) {
            frames.cancel()
            renderer.cancel()
        }
    }
}
