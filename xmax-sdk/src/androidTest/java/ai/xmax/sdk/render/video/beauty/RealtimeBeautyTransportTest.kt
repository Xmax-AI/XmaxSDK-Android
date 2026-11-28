//
//  RealtimeBeautyTransportTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.render.video.beauty

import ai.xmax.sdk.RealtimeBeautyOption
import ai.xmax.sdk.RealtimeVideoFrame
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Checks that both frame transports round-trip I420 through the separate beauty process.
 */
@RunWith(AndroidJUnit4::class)
class RealtimeBeautyTransportTest {

    /** Sends two frames over each transport and checks the service's output. */
    @Test
    fun processesFramesThroughBothBindings() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val option = RealtimeBeautyOption(lightening = 0.5f)
        val processors = listOf(
            XmaxBeautyProcessor(context, option),
            XmaxBeautyProcessor(context, option) { RealtimeBeautyFrameBuffer.createFileBacked(it) },
        )

        for (processor in processors) {
            try {
                for (luminance in listOf(75, 130)) {
                    val frame = RealtimeVideoFrame(
                        width = 256,
                        height = 144,
                        presentationTimeUs = 0L,
                        durationUs = null,
                        rotationDegrees = 0,
                        y = ByteArray(256 * 144) { luminance.toByte() },
                        u = ByteArray(128 * 72) { 121.toByte() },
                        v = ByteArray(128 * 72) { 136.toByte() },
                    )
                    val result = withTimeout(10_000) { processor.process(frame) }
                    assertEquals(frame.yData.remaining(), result.y.size)
                    assertEquals(frame.uData.remaining(), result.u.size)
                    assertEquals(frame.vData.remaining(), result.v.size)
                    assertTrue(result.y.any { it != 0.toByte() })
                }
            } finally {
                processor.close()
            }
        }
    }
}
