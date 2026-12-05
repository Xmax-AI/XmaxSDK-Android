//
//  AgoraInputFrameTrackerTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.RealtimeVideoFrame
import ai.xmax.sdk.foundation.rtc.agora.AgoraInputFrameTracker.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AgoraInputFrameTrackerTest {
    @Test
    fun `pairs the actual timestamp and source in either callback order`() {
        val tracker = AgoraInputFrameTracker()
        val first = Key(100, 5)
        val second = Key(133, 5)
        val firstFrame = frame(100)
        val secondFrame = frame(133)
        val firstMetadata = AgoraGenerationFrameMetadata("task", 0)
        val secondMetadata = AgoraGenerationFrameMetadata("task", 1)

        assertNull(tracker.frame(first, 1, firstFrame, 6))
        assertNull(tracker.metadata(second, 1, secondMetadata))
        assertNull(tracker.metadata(Key(100, 6), 1, secondMetadata))

        val secondMatch = checkNotNull(tracker.frame(second, 1, secondFrame, 6))
        assertSame(secondFrame, secondMatch.frame)
        assertEquals(secondMetadata, secondMatch.metadata)
        val firstMatch = checkNotNull(tracker.metadata(first, 1, firstMetadata))
        assertSame(firstFrame, firstMatch.frame)
        assertEquals(firstMetadata, firstMatch.metadata)
        assertNull(tracker.frame(first, 1, firstFrame, 6))
    }

    @Test
    fun `drops duplicate timestamps and entries from replaced listeners`() {
        val tracker = AgoraInputFrameTracker()
        val key = Key(100, 5)
        val metadata = AgoraGenerationFrameMetadata("task", 0)
        assertNull(tracker.frame(key, 1, frame(100), 6))
        assertNull(tracker.frame(key, 1, frame(100), 6))
        assertNull(tracker.metadata(key, 1, metadata))
        assertNull(tracker.metadata(key, 2, metadata))
        assertNull(tracker.frame(key, 1, frame(100), 6))
        val current = frame(100)
        val match = checkNotNull(tracker.frame(key, 2, current, 6))
        assertSame(current, match.frame)
        assertEquals(2L, match.version)
    }

    @Test
    fun `bounded retention drops unmatched older input pixels`() {
        val tracker = AgoraInputFrameTracker(maximumBytes = 6)
        val old = Key(100, 5)
        val current = Key(133, 5)
        val metadata = AgoraGenerationFrameMetadata("task", 1)
        val retained = frame(133)
        assertNull(tracker.frame(old, 1, frame(100), 6))
        assertNull(tracker.frame(current, 1, retained, 6))
        assertNull(tracker.metadata(old, 1, metadata))
        assertSame(retained, tracker.metadata(current, 1, metadata)?.frame)
    }

    private fun frame(
        timestampMs: Long,
    ): RealtimeVideoFrame =
        RealtimeVideoFrame(2, 2, timestampMs * 1_000, null, 0, ByteArray(4), ByteArray(1), ByteArray(1))
}
