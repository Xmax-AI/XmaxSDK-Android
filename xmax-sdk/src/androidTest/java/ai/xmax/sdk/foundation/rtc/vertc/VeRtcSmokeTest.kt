//
//  VeRtcSmokeTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.vertc

import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.foundation.rtc.RtcEngineManager
import ai.xmax.sdk.RtcProvider
import ai.xmax.sdk.foundation.rtc.VideoEncodingConfiguration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ss.bytertc.engine.data.ReturnStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VeRtcSmokeTest {

    @Test
    fun externalVideoTimestampWarningReportsIntervalsAndAllowsLaterFrames() {
        val results = VeRtcVideoPushResults()
        val warningStatus = ReturnStatus.RETURN_STATUS_VIDEO_TIMESTAMP_WARNING.value()
        assertNull(results.record(0, 100_000L, 200_000L))
        assertEquals(
            "VeRTC external video timestamp warning (-202). Frame interval: 40000 us. Submission interval: 10000 us.",
            results.record(warningStatus, 140_000L, 210_000L),
        )
        assertNull(results.record(0, 180_000L, 250_000L))
        assertNull(results.record(warningStatus, 220_000L, 270_000L))
        assertEquals(
            "VeRTC external video timestamp warning (-202). Frame interval: 6000000 us. Submission interval: 6001000 us.",
            results.record(warningStatus, 6_220_000L, 6_271_000L),
        )
    }

    @Test
    fun externalVideoSubmissionStillReportsFatalErrors() {
        val results = VeRtcVideoPushResults()
        assertNull(results.record(ReturnStatus.RETURN_STATUS_WRONG_STATE.value(), 100_000L, 200_000L))
        val failure = assertThrows(XmaxError::class.java) {
            results.record(ReturnStatus.RETURN_STATUS_PARAMETER_ERR.value(), 140_000L, 240_000L)
        }
        assertEquals(XmaxErrorCode.RTC_ERROR, failure.code)
    }

    @Test
    fun createsExternalTracksAndReleasesTheLeaseForAgora() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = RtcEngineManager.shared(context)
        val lease = manager.acquire(RtcProvider.VERTC, "00000000000000000000000000000001")
        try {
            val engine = lease.engine
            assertTrue(engine is VeRtcPlatform)
            requireVeRtcSuccess(engine.useExternalVideoSource(), "setVideoSourceType")
            requireVeRtcSuccess(engine.startExternalAudioSource(), "setAudioSourceType")
            requireVeRtcSuccess(
                engine.configureVideoEncoding(VideoEncodingConfiguration(832, 1472, 30)),
                "setVideoEncoderConfig",
            )

            val room = checkNotNull(engine.createRoom("xmax-smoke-test"))
            try {
                requireVeRtcSuccess(room.setEventListener { _, _, _ -> }, "setRTCRoomEventHandler")
            } finally {
                room.destroy()
            }
        } finally {
            manager.release(lease)
        }

        val agora = manager.acquire()
        manager.release(agora)
    }
}
