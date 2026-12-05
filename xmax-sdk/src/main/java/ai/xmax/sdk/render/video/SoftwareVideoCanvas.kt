//
//  SoftwareVideoCanvas.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video

import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.view.Surface

/**
 * Keeps the software preview's surface and texture alive through the end of each canvas draw.
 */
internal class SoftwareVideoCanvas {

    /**
     * The resources for one available texture.
     *
     * @property texture The texture consumed by the view.
     */
    private class Target(
        val texture: SurfaceTexture,
    ) {
        /** The renderer's producer, independent of the native window owned by TextureView. */
        var surface: Surface? = null

        /** Whether a worker holds this target through canvas submission. */
        var drawing = false

        /** Whether the worker must release the texture after posting a retired frame. */
        var releaseTexture = false
    }

    /** Protects target selection and ownership transfer. */
    private val lock = Any()

    /** The texture currently available for a new draw. */
    private var target: Target? = null

    /**
     * Enables drawing to a newly available texture.
     *
     * @param texture The texture supplied by the view.
     */
    fun attach(
        texture: SurfaceTexture,
    ) {
        synchronized(lock) {
            target = Target(texture)
        }
    }

    /**
     * Retires the texture and transfers its release to the drawing worker if a frame is in progress.
     *
     * @param texture The texture being removed.
     * @param releaseTexture Whether the view owns the texture's release.
     * @return True if the view may release the texture immediately.
     */
    fun detach(
        texture: SurfaceTexture,
        releaseTexture: Boolean,
    ): Boolean {
        val retired = synchronized(lock) {
            val current = target?.takeIf { it.texture === texture } ?: return releaseTexture
            target = null
            if (current.drawing) {
                current.releaseTexture = releaseTexture
                return false
            }
            current
        }
        retired.surface?.release()
        return releaseTexture
    }

    /**
     * Draws and posts a frame on the active texture.
     *
     * @param draw The operation that paints the locked canvas.
     * @return True if a frame was posted.
     */
    fun draw(
        draw: (Canvas) -> Unit,
    ): Boolean {
        val current = synchronized(lock) {
            val available = target ?: return false
            if (available.drawing) return false
            available.drawing = true
            available
        }
        try {
            val surface = current.surface ?: Surface(current.texture).also { current.surface = it }
            val canvas = surface.lockCanvas(null) ?: return false
            try {
                draw(canvas)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
            return true
        } catch (_: RuntimeException) {
            return false
        } finally {
            val retired = synchronized(lock) {
                current.drawing = false
                target !== current
            }
            if (retired) {
                current.surface?.release()
                if (current.releaseTexture) current.texture.release()
            }
        }
    }
}
