//
//  FrameReportingTextureView.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.TextureView
import androidx.annotation.RestrictTo

/**
 * Draws a software video frame on an SDK-owned preview texture.
 *
 * @param draw The operation that paints the locked canvas.
 * @return True if the preview posted the frame.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public fun TextureView.drawRealtimeVideoFrame(
    draw: (Canvas) -> Unit,
): Boolean = (this as? FrameReportingTextureView)?.drawFrame(draw) ?: false

/**
 * Observes presentation without replacing the RTC renderer's surface lifecycle callbacks.
 *
 * @param context The Android context; views should use the current UI theme's context.
 */
internal class FrameReportingTextureView(
    context: Context,
) : TextureView(context) {

    /**
     * The software renderer tied to this view's texture lifecycle.
     */
    private val softwareCanvas = SoftwareVideoCanvas()

    /**
     * The frame presentation callback.
     */
    var onFrameDisplayed: ((FrameReportingTextureView) -> Unit)? = null

    /**
     * The renderer's texture lifecycle listener.
     */
    private var rendererListener: SurfaceTextureListener? = null

    /**
     * Whether the texture is awaiting first-frame presentation.
     */
    private var frameCheckPending = false

    /**
     * Whether this texture has displayed a valid video frame.
     */
    private var hasDisplayedFrame = false

    /**
     * The task checking first-frame presentation.
     */
    private val frameCheck = Runnable {
        frameCheckPending = false
        val surface = surfaceTexture
        if (hasDisplayedFrame || !isAttachedToWindow || surface == null) return@Runnable
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && surface.isReleased) return@Runnable
        if (surface.timestamp == 0L) return@Runnable

        hasDisplayedFrame = true
        onFrameDisplayed?.invoke(this)
    }

    init {
        super.setSurfaceTextureListener(
            object : SurfaceTextureListener {

                /**
                 * Binds video output once the preview texture is available.
                 *
                 * @param surface The current preview texture.
                 * @param width The frame width, in pixels.
                 * @param height The frame height, in pixels.
                 */
                override fun onSurfaceTextureAvailable(
                    surface: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) {
                    softwareCanvas.attach(surface)
                    rendererListener?.onSurfaceTextureAvailable(
                        surface,
                        width,
                        height,
                    )
                }

                /**
                 * Updates video layout after preview dimensions change.
                 *
                 * @param surface The current preview texture.
                 * @param width The frame width, in pixels.
                 * @param height The frame height, in pixels.
                 */
                override fun onSurfaceTextureSizeChanged(
                    surface: SurfaceTexture,
                    width: Int,
                    height: Int,
                ) {
                    rendererListener?.onSurfaceTextureSizeChanged(
                        surface,
                        width,
                        height,
                    )
                }

                /**
                 * Detaches a destroyed texture and determines who releases it.
                 *
                 * @param surface The current preview texture.
                 * @return Whether TextureView should release the texture.
                 */
                override fun onSurfaceTextureDestroyed(
                    surface: SurfaceTexture,
                ): Boolean {
                    removeCallbacks(frameCheck)
                    frameCheckPending = false
                    hasDisplayedFrame = false
                    val releaseTexture = rendererListener?.onSurfaceTextureDestroyed(surface) ?: true
                    return softwareCanvas.detach(surface, releaseTexture)
                }

                /**
                 * Receives a texture content update.
                 *
                 * @param surface The current preview texture.
                 */
                override fun onSurfaceTextureUpdated(
                    surface: SurfaceTexture,
                ) {
                    rendererListener?.onSurfaceTextureUpdated(surface)
                    if (surface === surfaceTexture && !hasDisplayedFrame && !frameCheckPending) {
                        frameCheckPending = true
                        postOnAnimation(frameCheck)
                    }
                }
            },
        )
    }

    /**
     * Presents a frame from a software renderer.
     *
     * @param draw The operation that paints the preview frame.
     * @return True if the frame was posted.
     */
    fun drawFrame(
        draw: (Canvas) -> Unit,
    ): Boolean = softwareCanvas.draw(draw)

    /**
     * Sets the preview texture lifecycle listener.
     *
     * @param listener The event listener, or null to unregister it.
     */
    override fun setSurfaceTextureListener(
        listener: SurfaceTextureListener?,
    ) {
        rendererListener = listener
    }

    /**
     * Returns the app-provided texture listener.
     *
     * @return The app-provided texture listener, or null if unset.
     *
     * Return only the external registration to avoid callback cycles when RTC wraps the listener.
     */
    override fun getSurfaceTextureListener(): SurfaceTextureListener? = rendererListener

    /**
     * Unbinds and stops display callbacks when the view leaves its window.
     */
    override fun onDetachedFromWindow() {
        removeCallbacks(frameCheck)
        frameCheckPending = false
        super.onDetachedFromWindow()
    }
}
