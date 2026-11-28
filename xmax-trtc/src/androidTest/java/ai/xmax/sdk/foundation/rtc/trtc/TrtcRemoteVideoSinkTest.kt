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
            val engine = RtcFactory().create(
                context,
                "1",
            )
            try {
                val room = checkNotNull(engine.createRoom("sink-test"))
                try {
                    val publisher = "test-publisher"
                    val remote = room.remoteStream(publisher)
                    val sink = RtcRemoteVideoSink { _, _ -> }
                    repeat(2) {
                        assertEquals(0, remote.setRemoteVideoFrameListener(sink))
                        assertEquals(0, remote.setRemoteVideoFrameListener(null))
                    }
                } finally {
                    room.destroy()
                }
            } finally {
                engine.destroyEngine()
            }
        }
    }
}
