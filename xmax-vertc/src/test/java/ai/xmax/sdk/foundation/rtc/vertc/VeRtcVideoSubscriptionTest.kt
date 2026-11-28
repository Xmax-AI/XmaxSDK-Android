//
//  VeRtcVideoSubscriptionTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.XmaxErrorCode
import com.ss.bytertc.engine.data.SubscribeState
import com.ss.bytertc.engine.data.SubscribeStateChangeReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies which VeRTC subscription states can end generation.
 */
class VeRtcVideoSubscriptionTest {

    /**
     * Reports permission and stream limit rejections with the vendor code.
     */
    @Test
    fun surfacesTerminalRejections() {
        val terminalReasons = listOf(
            SubscribeStateChangeReason.NO_SUBSCRIBE_PERMISSION,
            SubscribeStateChangeReason.OVER_STREAM_SUBSCRIBE_LIMIT,
        )
        for (reason in terminalReasons) {
            val error = checkNotNull(
                veRtcVideoSubscriptionFailure(
                    SubscribeState.UNSUBSCRIBED,
                    reason,
                ),
            )
            assertEquals(
                XmaxErrorCode.RTC_ERROR,
                error.code,
            )
            assertTrue(error.message.orEmpty().contains("${reason.name} (${reason.value()})"))
        }
    }

    /**
     * Allows normal transitions and errors VeRTC retries automatically.
     */
    @Test
    fun ignoresNormalTransitionsAndAutomaticRetries() {
        val reasons = listOf(
            SubscribeStateChangeReason.SUBSCRIBE,
            SubscribeStateChangeReason.UNSUBSCRIBE,
            SubscribeStateChangeReason.REMOTE_PUBLISH,
            SubscribeStateChangeReason.REMOTE_UNPUBLISH,
            SubscribeStateChangeReason.STREAM_FAILED_404,
            SubscribeStateChangeReason.STREAM_FAILED_5XX,
        )
        for (reason in reasons) {
            assertNull(
                veRtcVideoSubscriptionFailure(
                    SubscribeState.UNSUBSCRIBED,
                    reason,
                ),
            )
        }
        assertNull(
            veRtcVideoSubscriptionFailure(
                SubscribeState.SUBSCRIBED,
                SubscribeStateChangeReason.SUBSCRIBE,
            ),
        )
    }
}
