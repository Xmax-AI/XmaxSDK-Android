//
//  RtcPlatformFactoriesTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies provider selection with only the core SDK on the classpath.
 */
class RtcPlatformFactoriesTest {

    /**
     * Agora is available without loading an adapter.
     */
    @Test
    fun acceptsBuiltInProvider() {
        RtcPlatformFactories.requireInstalled(RtcProvider.AGORA)
    }

    /**
     * Each missing adapter reports its own dependency.
     */
    @Test
    fun rejectsMissingOptionalProviders() {
        for (provider in listOf(
            RtcProvider.TRTC,
            RtcProvider.VERTC,
        )) {
            val error = assertThrows(XmaxError::class.java) {
                RtcPlatformFactories.requireInstalled(provider)
            }
            assertEquals(
                XmaxErrorCode.RTC_UNAVAILABLE,
                error.code,
            )
            assertTrue(error.message.orEmpty().contains("ai.xmax:xmax-${provider.id}"))
        }
    }
}
