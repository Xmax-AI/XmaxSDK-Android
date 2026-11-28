//
//  AgoraRtcSmokeTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies Agora engine and room allocation on Android without requesting a server session.
 */
@RunWith(AndroidJUnit4::class)
class AgoraRtcSmokeTest {

    /**
     * Allocates external input and a room, and releases both before the test finishes.
     */
    @Test
    fun createsExternalVideoSourceAndReleasesRoom() = runBlocking {
        withContext(Dispatchers.Main) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val engine = checkNotNull(
                createAgoraRtcEngine(
                    context,
                    "00000000000000000000000000000001",
                ),
            )
            try {
                assertEquals(
                    0,
                    engine.useExternalVideoSource(),
                )
                val room = checkNotNull(engine.createRoom("xmax-smoke-test"))
                try {
                    assertEquals(
                        0,
                        room.setEventListener {},
                    )
                } finally {
                    room.destroy()
                }
            } finally {
                engine.destroyEngine()
            }
        }
    }
}
