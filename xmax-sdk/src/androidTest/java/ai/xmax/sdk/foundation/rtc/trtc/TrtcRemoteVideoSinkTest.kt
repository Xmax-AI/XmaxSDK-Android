//
//  TrtcRemoteVideoSinkTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.trtc

import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.foundation.rtc.RtcEngineManager
import ai.xmax.sdk.foundation.rtc.RtcRemoteVideoSink
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises remote sink registration against the bundled TRTC SDK.
 */
@RunWith(AndroidJUnit4::class)
class TrtcRemoteVideoSinkTest {

    /**
     * Verifies that TRTC accepts clearing the callback and registering it again.
     */
    @Test
    fun unregistersAndRegistersTheSamePublisherAgain() = runBlocking {
        withContext(Dispatchers.Main) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val manager = RtcEngineManager.shared(context)
            val lease = manager.acquire(RtcProvider.TRTC, "1")
            try {
                val engine = lease.engine
                checkNotNull(engine.createRoom("sink-test"))
                val publisher = "test-publisher"
                val sink = RtcRemoteVideoSink { _, _ -> }
                repeat(2) {
                    assertEquals(0, engine.setRemoteVideoFrameListener(publisher, sink))
                    assertEquals(0, engine.setRemoteVideoFrameListener(publisher, null))
                }
            } finally {
                manager.release(lease)
            }
        }
    }
}
