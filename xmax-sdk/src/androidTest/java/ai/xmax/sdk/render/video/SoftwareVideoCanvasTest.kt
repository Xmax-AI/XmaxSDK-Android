//
//  SoftwareVideoCanvasTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video

import android.content.Intent
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises software canvas drawing while the Android preview view is detached.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 26)
public class SoftwareVideoCanvasTest {

    /**
     * Verifies an already locked canvas remains usable, rejects new draws, and releases the texture
     * after the worker has finished.
     */
    @Test
    public fun detachingDuringDrawDefersTextureRelease() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ActivityScenario.launch<RealtimeVideoTestActivity>(
            Intent(context, RealtimeVideoTestActivity::class.java),
        ).use { scenario ->
            lateinit var view: FrameReportingTextureView
            lateinit var root: FrameLayout
            scenario.onActivity { activity ->
                root = FrameLayout(activity)
                view = FrameReportingTextureView(activity)
                root.addView(view, FrameLayout.LayoutParams(64, 64))
                activity.setContentView(root)
            }

            val texture = awaitTexture(scenario, view)
            val canvasLocked = CountDownLatch(1)
            val finishDrawing = CountDownLatch(1)
            val renderer = Executors.newSingleThreadExecutor()
            try {
                val posted = renderer.submit<Boolean> {
                    view.drawFrame { canvas ->
                        canvasLocked.countDown()
                        assertTrue(finishDrawing.await(5, TimeUnit.SECONDS))
                        canvas.drawColor(Color.GREEN)
                    }
                }
                assertTrue(canvasLocked.await(5, TimeUnit.SECONDS))
                scenario.onActivity { root.removeView(view) }

                assertFalse(texture.isReleased)
                assertFalse(view.drawFrame { error("Detached preview accepted another frame") })
                finishDrawing.countDown()
                assertTrue(posted.get(5, TimeUnit.SECONDS))
                assertTrue(texture.isReleased)
            } finally {
                finishDrawing.countDown()
                renderer.shutdown()
            }
        }
    }

    /**
     * Reads the initialized preview texture after the view has joined the window.
     *
     * @param scenario The activity hosting the preview.
     * @param view The preview view to check.
     * @return The texture supplied by Android.
     */
    private fun awaitTexture(
        scenario: ActivityScenario<RealtimeVideoTestActivity>,
        view: FrameReportingTextureView,
    ): SurfaceTexture {
        repeat(100) {
            var texture: SurfaceTexture? = null
            scenario.onActivity { texture = view.surfaceTexture }
            texture?.let { return it }
            Thread.sleep(20)
        }
        error("Preview texture did not become available")
    }
}
