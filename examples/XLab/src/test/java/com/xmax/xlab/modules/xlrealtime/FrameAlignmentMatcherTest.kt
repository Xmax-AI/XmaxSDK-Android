//
//  FrameAlignmentMatcherTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package com.xmax.xlab.modules.xlrealtime

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameAlignmentMatcherTest {
    @Test
    fun `delivers results immediately and looks up input by frame number`() {
        val received = mutableListOf<Triple<Long?, String?, String>>()
        val matcher = FrameAlignmentMatcher<String, String>(4) { frameId, input, output ->
            received += Triple(frameId, input, output)
        }
        val stream = UUID.randomUUID()
        val first = 0L
        val second = 1L
        matcher.input(stream, first, "camera 1")
        matcher.output(second, "early result 2")
        matcher.output(first, "result 1")
        matcher.input(stream, second, "camera 2")
        matcher.output(second, "result 2")
        matcher.output(null, "untagged result")
        assertEquals(
            listOf(
                Triple(second, null, "early result 2"),
                Triple(first, "camera 1", "result 1"),
                Triple(second, "camera 2", "result 2"),
                Triple(null, null, "untagged result"),
            ),
            received,
        )
    }

    @Test
    fun `evicts input thumbnails without interrupting remote output`() {
        val received = mutableListOf<String?>()
        val matcher = FrameAlignmentMatcher<String, String>(1) { _, input, _ -> received += input }
        val stream = UUID.randomUUID()
        val old = 1L
        val current = 2L
        matcher.input(stream, old, "camera 1")
        matcher.input(stream, current, "camera 2")
        matcher.output(old, "result 1")
        matcher.output(current, "result 2")
        matcher.output(current, "another result from camera 2")
        assertEquals(listOf(null, "camera 2", "camera 2"), received)

        received.clear()
        matcher.close()
        matcher.output(current, "late result 3")
        assertTrue(received.isEmpty())
    }

    @Test
    fun `a new local stream invalidates its predecessor's frame numbers`() {
        val received = mutableListOf<String?>()
        val matcher = FrameAlignmentMatcher<String, String>(4) { _, input, _ -> received += input }
        val previous = UUID.randomUUID()
        val current = UUID.randomUUID()
        matcher.input(previous, 0, "old frame 0")
        matcher.input(previous, 1, "old frame 1")
        matcher.input(current, 0, "new frame 0")

        matcher.output(0, "new result 0")
        matcher.output(1, "new result 1")

        assertEquals(listOf("new frame 0", null), received)
    }
}
