//
//  AgoraGenerationFrameMetadata.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.foundation.rtc.room.RtcVideoFrameMetadata
import java.nio.ByteBuffer
import org.json.JSONException
import org.json.JSONObject

/**
 * The generation metadata round-tripped with an Agora video frame.
 *
 * @property taskId The task ID sent in the generation start signal.
 * @property frameId The input frame number within the task, or null when absent.
 */
internal data class AgoraGenerationFrameMetadata(
    override val taskId: String,
    override val frameId: Long?,
) : RtcVideoFrameMetadata {

    /**
     * Serializes the metadata as UTF-8 JSON for the Agora encoder.
     *
     * @return The exact bytes to carry in SEI.
     */
    fun encode(): ByteArray = JSONObject()
        .put("taskId", taskId)
        .put("frameId", frameId)
        .toString()
        .encodeToByteArray()

    /**
     * Defines the metadata buffer limit and decodes payloads attached to result frames.
     */
    companion object {

        /**
         * The maximum payload size, in bytes, registered with the Agora encoder.
         */
        const val MAX_SIZE = 128

        /**
         * Reads the generation metadata from a decoded frame without changing the native buffer position.
         *
         * @param buffer The frame's borrowed metadata buffer, or null when there is no SEI.
         * @return The decoded metadata, or null when the payload lacks a valid task ID.
         */
        fun decode(
            buffer: ByteBuffer?,
        ): AgoraGenerationFrameMetadata? {
            if (buffer == null || buffer.remaining() !in 1..MAX_SIZE) return null

            val bytes = ByteArray(buffer.remaining())
            buffer.duplicate().get(bytes)
            val json = try {
                JSONObject(bytes.decodeToString())
            } catch (_: JSONException) {
                return null
            }
            val taskId = (json.opt("taskId") as? String)?.takeIf(String::isNotBlank) ?: return null
            val frameId = when (val value = json.opt("frameId")) {
                is Int -> value.toLong()
                is Long -> value
                else -> null
            }
            return AgoraGenerationFrameMetadata(taskId, frameId)
        }
    }
}
