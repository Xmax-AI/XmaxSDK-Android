//
//  RtcRemoteVideoRegistrationTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the native frame registration lifecycle shared by TRTC and VeRTC.
 */
class RtcRemoteVideoRegistrationTest {

    /**
     * Retries native removal with the original stream ID while suppressing late frames.
     */
    @Test
    fun retriesFailedRemovalWithoutReactivatingTheSink() {
        val results = ArrayDeque(listOf(-1, 0))
        val removals = mutableListOf<String>()
        val registration = RtcRemoteVideoRegistration { nativeStreamId ->
            removals += nativeStreamId
            results.removeFirst()
        }
        lateinit var sinkIsActive: () -> Boolean
        registration.register("native-stream") {
            sinkIsActive = it
            0
        }
        assertTrue(sinkIsActive())

        assertEquals(
            -1,
            registration.unregister("native-stream"),
        )
        assertFalse(sinkIsActive())
        assertEquals(
            0,
            registration.unregister("different-publisher"),
        )
        assertEquals(
            0,
            registration.unregister("native-stream"),
        )
        assertEquals(
            0,
            registration.unregister("native-stream"),
        )
        assertEquals(
            listOf(
                "native-stream",
                "native-stream",
            ),
            removals,
        )
        assertFalse(sinkIsActive())
    }

    /**
     * Keeps a failed removal from installing a competing sink.
     */
    @Test
    fun replacementRequiresSuccessfulRemoval() {
        val results = ArrayDeque(listOf(-1, 0))
        val registration = RtcRemoteVideoRegistration { results.removeFirst() }
        lateinit var oldSinkIsActive: () -> Boolean
        registration.register("old-native-stream") {
            oldSinkIsActive = it
            0
        }

        val rejected = registration.register("new-native-stream") { error("New sink installed before clearing the old one") }
        assertEquals(
            -1,
            rejected,
        )
        assertFalse(oldSinkIsActive())

        val installed = registration.register("new-native-stream") { isActive ->
            assertTrue(isActive())
            0
        }
        assertEquals(
            0,
            installed,
        )
        assertFalse(oldSinkIsActive())
    }
}
