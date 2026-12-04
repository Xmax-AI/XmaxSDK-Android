//
//  AgoraGenerationFrameMetadataTest.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Verifies the payload read from a borrowed Agora decoder buffer.
 */
class AgoraGenerationFrameMetadataTest {

    /**
     * Preserves both IDs and leaves the decoder's buffer position unchanged.
     */
    @Test
    fun roundTripsFrameMetadata() {
        val metadata = AgoraGenerationFrameMetadata("task-123?os=android", 3L)
        val bytes = metadata.encode()
        val buffer = ByteBuffer.allocateDirect(bytes.size + 1)
        buffer.put(0.toByte())
        buffer.put(bytes)
        buffer.flip()
        buffer.position(1)

        assertEquals(metadata, AgoraGenerationFrameMetadata.decode(buffer))
        assertEquals(1, buffer.position())
    }

    /**
     * Extracts task identity from metadata with no usable frame number.
     */
    @Test
    fun acceptsTaskMetadataWithoutFrameId() {
        val payload = """{"taskId":"task-123","frameId":"unknown"}""".encodeToByteArray()

        assertEquals(
            AgoraGenerationFrameMetadata("task-123", null),
            AgoraGenerationFrameMetadata.decode(ByteBuffer.wrap(payload)),
        )
    }

    /**
     * Ignores malformed SEI and payloads without task identity.
     */
    @Test
    fun ignoresMetadataWithoutTaskId() {
        val payloads = listOf("other-sei", """{"frameId":0}""", """{"taskId":1,"frameId":0}""")

        payloads.forEach { payload ->
            assertNull(AgoraGenerationFrameMetadata.decode(ByteBuffer.wrap(payload.encodeToByteArray())))
        }
    }
}
