//
//  AgoraInputFrameTracker.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.agora

import ai.xmax.sdk.RealtimeVideoFrame

/**
 * Associates Agora's pre-encode frames with metadata callbacks for one generation.
 *
 * @property maximumEntries The maximum number of pending or recently matched timestamps.
 * @property maximumBytes The maximum number of owned pixel bytes retained while matching.
 */
internal class AgoraInputFrameTracker(
    private val maximumEntries: Int = 32,
    private val maximumBytes: Long = MAXIMUM_BYTES,
) {

    /**
     * Identifies one frame in both native callbacks.
     *
     * @property timestampMs The native video timestamp in milliseconds.
     * @property source The native video source.
     */
    data class Key(
        val timestampMs: Long,
        val source: Int,
    )

    /**
     * An owned input frame and the IDs attached by the encoder.
     *
     * @property version The listener revision that requested the frame.
     * @property frame The owned I420 input frame.
     * @property metadata The IDs shared with the result.
     */
    data class Match(
        val version: Long,
        val frame: RealtimeVideoFrame,
        val metadata: AgoraGenerationFrameMetadata,
    )

    /**
     * The unmatched input and metadata for a timestamp, or a marker blocking repeated callbacks.
     *
     * @property version The listener revision owning this timestamp.
     */
    private class Pending(
        val version: Long,
    ) {
        var frame: RealtimeVideoFrame? = null
        var metadata: AgoraGenerationFrameMetadata? = null
        var bytes: Long = 0
        var consumed = false
    }

    private val lock = Any()
    private val pending = LinkedHashMap<Key, Pending>()
    private var retainedBytes = 0L
    private var revision: Long? = null

    /**
     * Records a copied frame and returns its match if the encoder already supplied metadata.
     *
     * @param key The timestamp and source reported before encoding.
     * @param version The listener revision that requested the frame.
     * @param frame The owned I420 frame.
     * @param bytes The size of the copied planes.
     * @return A matched frame, if both callbacks are present and unambiguous.
     */
    fun frame(
        key: Key,
        version: Long,
        frame: RealtimeVideoFrame,
        bytes: Long,
    ): Match? =
        synchronized(lock) {
            val entry = entry(key, version) ?: return@synchronized null
            if (entry.consumed || entry.frame != null || bytes > maximumBytes) {
                consume(entry)
                trim()
                return@synchronized null
            }
            entry.frame = frame
            entry.bytes = bytes
            retainedBytes += bytes
            match(entry).also { trim() }
        }

    /**
     * Records outgoing SEI and returns its match if the raw frame has arrived.
     *
     * @param key The timestamp and source reported by the metadata callback.
     * @param version The listener revision that requested the frame.
     * @param metadata The exact IDs carried by the outgoing SEI.
     * @return A matched frame, if both callbacks are present and unambiguous.
     */
    fun metadata(
        key: Key,
        version: Long,
        metadata: AgoraGenerationFrameMetadata,
    ): Match? =
        synchronized(lock) {
            val entry = entry(key, version) ?: return@synchronized null
            if (entry.consumed || entry.metadata != null) {
                consume(entry)
                return@synchronized null
            }
            entry.metadata = metadata
            match(entry).also { trim() }
        }

    /**
     * Drops unfinished pairs on listener changes and ignores work from older registrations.
     *
     * @param key The native timestamp and source.
     * @param version The captured listener revision.
     * @return The matching entry, or null for an obsolete registration.
     */
    private fun entry(
        key: Key,
        version: Long,
    ): Pending? {
        if (revision?.let { version < it } == true) return null
        if (version != revision) {
            pending.clear()
            retainedBytes = 0L
            revision = version
        }
        return pending.getOrPut(key) { Pending(version) }
    }

    private fun match(entry: Pending): Match? {
        val frame = entry.frame ?: return null
        val metadata = entry.metadata ?: return null
        return Match(entry.version, frame, metadata).also { consume(entry) }
    }

    private fun consume(entry: Pending) {
        retainedBytes -= entry.bytes
        entry.bytes = 0L
        entry.frame = null
        entry.metadata = null
        entry.consumed = true
    }

    private fun trim() {
        if (pending.size <= maximumEntries && retainedBytes <= maximumBytes) return
        val iterator = pending.entries.iterator()
        while (pending.size > maximumEntries || retainedBytes > maximumBytes) {
            retainedBytes -= iterator.next().value.bytes
            iterator.remove()
        }
    }

    companion object {
        /** The maximum pixel storage retained while matching input frames. */
        const val MAXIMUM_BYTES = 32L * 1_024 * 1_024
    }
}
