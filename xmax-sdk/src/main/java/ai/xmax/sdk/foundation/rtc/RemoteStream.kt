//
//  RemoteStream.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.foundation.rtc

import ai.xmax.sdk.VideoContentMode
import android.view.View
import androidx.annotation.RestrictTo

/**
 * A remote main stream in an RTC room.
 *
 * @property roomId The RTC room identifier.
 * @property userId The room's business user identifier.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public data class RemoteStream(
    val roomId: String,
    val userId: String,
) {

    /**
     * Builds a remote stream key unique across rooms.
     */
    val key: String
        get() = "$roomId:$userId"
}

/**
 * The media operations for one remote publication within an RTC room.
 *
 * A stream retains the provider resource identity needed to undo operations after replacement.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public interface RtcRemoteStream {

    /**
     * Updates the video subscription.
     *
     * @param subscribe True to request video, false to cancel it.
     * @return The provider submission result, negative on immediate failure.
     */
    fun subscribeVideo(
        subscribe: Boolean,
    ): Int

    /**
     * Updates the audio subscription.
     *
     * @param subscribe True to request audio, false to cancel it.
     * @return The provider submission result, negative on immediate failure.
     */
    fun subscribeAudio(
        subscribe: Boolean,
    ): Int

    /**
     * Binds this remote video stream to a view with the requested scaling mode.
     *
     * @param view The target view.
     * @param contentMode Aspect-preserving fit or fill scaling.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun bindRemoteVideo(
        view: View,
        contentMode: VideoContentMode,
    ): Int

    /**
     * Unbinds a remote user's video view.
     *
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun unbindRemoteVideo(): Int

    /**
     * Replaces the frame listener for a remote stream.
     *
     * @param listener The event listener, or null to unregister it.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun setRemoteVideoFrameListener(
        listener: RtcRemoteVideoSink?,
    ): Int

    /**
     * Observes a remote publisher's PCM before user mixing without changing playback.
     *
     * @param listener The PCM receiver, or null to unregister it.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun setRemoteAudioFrameListener(
        listener: RtcRemoteAudioFrameListener?,
    ): Int

    /**
     * Sets playback volume for a remote user's audio.
     *
     * @param volume The remote volume, from 0 to 100.
     * @return The RTC result: nonnegative if accepted, negative on failure.
     */
    fun setRemoteAudioVolume(
        volume: Int,
    ): Int
}
