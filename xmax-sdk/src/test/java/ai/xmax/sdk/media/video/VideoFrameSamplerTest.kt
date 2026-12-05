//
//  VideoFrameSamplerTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.media.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFrameSamplerTest {

    @Test
    fun `preserves the cadence of files up to 30 fps`() {
        for (sourceRate in listOf(15, 24, 25, 30)) {
            val sampler = VideoFrameSampler(30)
            val sourceTimes = frameTimes(sourceRate)
            val outputTimes = sourceTimes.mapNotNull { sampler.schedule(it, 1_000_000_000L) }
            assertEquals(sourceTimes.size, outputTimes.size)
            outputTimes.zip(sourceTimes).forEach { (output, source) ->
                assertTrue(output - source in 0L..1_000L)
            }
        }
    }

    @Test
    fun `samples high rate files at 30 fps without shortening playback`() {
        for (sourceRate in listOf(31, 40, 50, 60, 120)) {
            val sampler = VideoFrameSampler(30)
            val outputTimes = frameTimes(sourceRate).mapNotNull { sampler.schedule(it, 1_000_000_000L) }
            val interval = sampler.frameIntervalNanoseconds
            assertEquals(30, outputTimes.size)
            assertEquals(0L, outputTimes.first())
            assertEquals(29 * interval, outputTimes.last())
            assertTrue(outputTimes.zipWithNext().all { (first, second) -> second - first >= interval })
        }
    }

    @Test
    fun `keeps spacing when a new playback loop starts between deadlines`() {
        val sampler = VideoFrameSampler(30)
        val interval = sampler.frameIntervalNanoseconds
        assertEquals(0L, sampler.schedule(0L, 20_000_000L))
        assertEquals(interval, sampler.schedule(20_000_000L, 40_000_000L))
        assertNull(sampler.schedule(30_000_000L, 40_000_000L))
        assertNull(sampler.schedule(40_000_000L, 60_000_000L))
        assertEquals(2 * interval, sampler.schedule(60_000_000L, 80_000_000L))
    }

    /** Constructs one second of source presentation timestamps rounded by the decoder to microseconds. */
    private fun frameTimes(sourceRate: Int): List<Long> =
        List(sourceRate) { index -> (index * 1_000_000L / sourceRate) * 1_000L }
}
