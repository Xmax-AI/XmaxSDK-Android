//
//  RtcRemoteVideoRegistration.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc.media

import androidx.annotation.RestrictTo

/**
 * Owns a single native video sink and retains its stream ID until removal succeeds.
 *
 * The engine owner serializes registration and removal. Native callbacks may check delivery
 * validity from any thread.
 *
 * @property removeSink Removes a sink by its native stream ID.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public class RtcRemoteVideoRegistration(
    private val removeSink: (String) -> Int,
) {

    /**
     * The sink installed or awaiting removal.
     */
    private var current: Binding? = null

    /**
     * Installs a sink after clearing any previous registration.
     *
     * @param nativeStreamId The provider's identifier used to remove this exact sink.
     * @param installSink Installs the sink with a validity check to use before delivering frames.
     * @return The result of clearing the previous sink or installing the new one.
     */
    public fun register(
        nativeStreamId: String,
        installSink: (isActive: () -> Boolean) -> Int,
    ): Int {
        val removal = unregister()
        if (removal < 0) return removal

        val binding = Binding(nativeStreamId)
        current = binding
        val result = try {
            installSink { binding.isActive }
        } catch (error: Throwable) {
            binding.isActive = false
            throw error
        }
        if (result < 0) discard()
        return result
    }

    /**
     * Invalidates callbacks before removing the native sink. Failed removal can be retried.
     *
     * @param streamId The native stream identifier, or null to remove the current sink.
     * @return The removal result, or zero if there is no matching sink.
     */
    public fun unregister(
        streamId: String? = null,
    ): Int {
        val binding = current ?: return 0
        if (streamId != null && binding.nativeStreamId != streamId) return 0

        binding.isActive = false
        val result = removeSink(binding.nativeStreamId)
        if (result >= 0) current = null
        return result
    }

    /**
     * Invalidates the registration after the native room releases its sinks.
     */
    public fun discard() {
        current?.isActive = false
        current = null
    }

    /**
     * A sink identity and its delivery state.
     *
     * @property nativeStreamId The provider's stream identifier.
     * @property isActive Whether this sink may still deliver frames.
     */
    private class Binding(
        val nativeStreamId: String,
        @Volatile var isActive: Boolean = true,
    )
}
