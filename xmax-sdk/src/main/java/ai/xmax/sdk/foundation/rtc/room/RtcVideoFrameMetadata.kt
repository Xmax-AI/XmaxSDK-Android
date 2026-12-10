//
//  RtcVideoFrameMetadata.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.room

import androidx.annotation.RestrictTo
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import org.json.JSONException
import org.json.JSONObject

/**
 * The task and input-frame identity carried in video SEI.
 *
 * @property taskId The task ID sent in the generation start signal.
 * @property frameId The input frame number within the task, or null when absent.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public data class RtcVideoFrameMetadata(
    public val taskId: String,
    public val frameId: Long?,
) {

    /**
     * The task ID without query parameters.
     */
    public val baseTaskId: String
        get() = taskId.substringBefore('?')

    /**
     * Encodes the task ID with its frame number as a query parameter.
     *
     * @return The UTF-8 payload, or null if it exceeds the size limit.
     */
    public fun encode(): ByteArray? {
        val payload = if (frameId == null) {
            taskId
        } else {
            val separator = if ('?' in taskId) '&' else '?'
            "$taskId${separator}frameId=$frameId"
        }
        return payload.encodeToByteArray().takeIf { it.size <= MAX_SIZE }
    }

    /**
     * Defines the metadata buffer limit and decodes payloads attached to result frames.
     */
    public companion object {

        /**
         * The maximum SEI payload size in bytes.
         */
        public const val MAX_SIZE = 128

        /**
         * Matches the URL-safe task ID before the query parameters.
         */
        private val taskIdPattern = Regex("task-[A-Za-z0-9_-]+")

        /**
         * Reads a task ID with optional query parameters or a legacy JSON payload.
         *
         * @param buffer The frame's borrowed metadata buffer, or null when there is no SEI.
         * @return The decoded metadata, or null when the payload lacks a valid task ID.
         */
        public fun decode(
            buffer: ByteBuffer?,
        ): RtcVideoFrameMetadata? {
            if (buffer == null || buffer.remaining() !in 1..MAX_SIZE) return null

            val bytes = ByteArray(buffer.remaining())
            buffer.duplicate().get(bytes)
            val payload = try {
                bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                return null
            }
            if (payload.startsWith("task-")) return decodeTaskId(payload)

            val json = try {
                JSONObject(payload)
            } catch (_: JSONException) {
                return null
            }
            val taskId = (json.opt("taskId") as? String)?.takeIf(String::isNotBlank) ?: return null
            val frameId = when (val value = json.opt("frameId")) {
                is Int -> value.toLong()
                is Long -> value
                else -> null
            }
            return RtcVideoFrameMetadata(taskId, frameId)
        }

        /**
         * Extracts the frame number and retains the task's other query parameters.
         *
         * @param payload The UTF-8 task ID and optional query from a frame.
         * @return The decoded identity, or null if the task ID is invalid.
         */
        private fun decodeTaskId(
            payload: String,
        ): RtcVideoFrameMetadata? {
            val baseTaskId = payload.substringBefore('?')
            if (!taskIdPattern.matches(baseTaskId) || '#' in payload) return null

            val query = payload.substringAfter('?', "")
            val items = query.split('&').filter(String::isNotEmpty)
            val frameId = items.firstOrNull { it.substringBefore('=') == "frameId" }
                ?.substringAfter('=', "")
                ?.toLongOrNull()
            val taskQuery = items.filterNot { it.substringBefore('=') == "frameId" }.joinToString("&")
            val taskId = if (taskQuery.isEmpty()) baseTaskId else "$baseTaskId?$taskQuery"
            return RtcVideoFrameMetadata(taskId, frameId)
        }
    }
}
