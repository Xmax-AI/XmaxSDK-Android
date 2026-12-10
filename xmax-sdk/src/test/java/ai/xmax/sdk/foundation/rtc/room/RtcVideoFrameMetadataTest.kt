//
//  RtcVideoFrameMetadataTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.room

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Verifies the wire format read from a borrowed decoder buffer.
 */
class RtcVideoFrameMetadataTest {

    /**
     * Preserves both IDs and leaves the decoder's buffer position unchanged.
     */
    @Test
    fun roundTripsFrameMetadata() {
        val metadata = RtcVideoFrameMetadata("task-123?os=android", 3L)
        val bytes = checkNotNull(metadata.encode())
        assertEquals("task-123?os=android&frameId=3", bytes.decodeToString())
        val buffer = ByteBuffer.allocateDirect(bytes.size + 1)
        buffer.put(0.toByte())
        buffer.put(bytes)
        buffer.flip()
        buffer.position(1)

        assertEquals(metadata, RtcVideoFrameMetadata.decode(buffer))
        assertEquals(1, buffer.position())
    }

    /**
     * Extracts task identity from metadata with no usable frame number.
     */
    @Test
    fun acceptsTaskMetadataWithoutFrameId() {
        val payload = """{"taskId":"task-123","frameId":"unknown"}""".encodeToByteArray()

        assertEquals(
            RtcVideoFrameMetadata("task-123", null),
            RtcVideoFrameMetadata.decode(ByteBuffer.wrap(payload)),
        )
    }

    /**
     * Reads task-only SEI and preserves the task's query when there is no frame number.
     */
    @Test
    fun acceptsTaskIdWithoutFrameNumber() {
        val payload = "task-123?os=ios"
        val metadata = RtcVideoFrameMetadata.decode(ByteBuffer.wrap(payload.encodeToByteArray()))
        assertEquals(RtcVideoFrameMetadata(payload, null), metadata)
        assertEquals("task-123", metadata?.baseTaskId)
        assertEquals(payload, metadata?.encode()?.decodeToString())
    }

    /**
     * Uses a question mark when the task ID has no query parameters.
     */
    @Test
    fun encodesFrameNumberWithoutAnExistingQuery() {
        val metadata = RtcVideoFrameMetadata("task-123", 43L)
        val payload = checkNotNull(metadata.encode())
        assertEquals("task-123?frameId=43", payload.decodeToString())
        assertEquals(metadata, RtcVideoFrameMetadata.decode(ByteBuffer.wrap(payload)))
    }

    /**
     * Rejects payloads over the shared size limit and malformed UTF-8.
     */
    @Test
    fun rejectsOversizedAndMalformedPayloads() {
        val taskId = "task-" + "x".repeat(RtcVideoFrameMetadata.MAX_SIZE)
        assertNull(RtcVideoFrameMetadata(taskId, 1L).encode())
        assertNull(RtcVideoFrameMetadata.decode(ByteBuffer.wrap(taskId.encodeToByteArray())))
        assertNull(RtcVideoFrameMetadata.decode(ByteBuffer.wrap(byteArrayOf(0x80.toByte(), 0xff.toByte()))))
    }

    /**
     * Ignores malformed SEI and payloads without task identity.
     */
    @Test
    fun ignoresMetadataWithoutTaskId() {
        val payloads = listOf(
            "other-sei",
            "task-invalid ID",
            "task-123?os=ios#fragment",
            """{"frameId":0}""",
            """{"taskId":1,"frameId":0}""",
        )

        payloads.forEach { payload ->
            assertNull(RtcVideoFrameMetadata.decode(ByteBuffer.wrap(payload.encodeToByteArray())))
        }
    }
}
