//
//  VideoController.kt
//  XmaxSDK
//
//  Author: 翁跃庭 (Yueting Weng)
//  GitHub: https://github.com/Xmax-AI/XmaxSDK-Android
//
//  Copyright (c) 2026 XMAX.AI PTE. LTD.
//

package ai.xmax.sdk.media.video

import ai.xmax.sdk.cleanupResources
import ai.xmax.sdk.cleanupAfterFailure
import ai.xmax.sdk.RealtimeMediaStream
import ai.xmax.sdk.RealtimeVideoTrack
import ai.xmax.sdk.XmaxError
import ai.xmax.sdk.XmaxErrorCode
import ai.xmax.sdk.media.MediaSourceControlling
import ai.xmax.sdk.render.video.VideoRenderBinding
import ai.xmax.sdk.render.video.VideoRenderRegistry
import ai.xmax.sdk.stream.StreamID
import android.net.Uri

/**
 * Coordinates video file playback, external RTC media, and preview.
 *
 * @property mediaSourceController The component resolving media input and driving frame output.
 */
internal class VideoController(
    private val mediaSourceController: MediaSourceControlling,
) {

    /**
     * The lock protecting the local video track.
     */
    private val stateLock = Any()

    /**
     * The active video track.
     */
    private var activeTrack: RealtimeVideoTrack? = null

    /**
     * The media track representing the current local video.
     */
    val currentTrack: RealtimeVideoTrack?
        get() = synchronized(stateLock) { activeTrack }

    /**
     * Whether the current video track includes audio.
     */
    val hasAudio: Boolean
        get() = currentTrack != null && mediaSourceController.hasAudio

    /**
     * Creates a looping audio and video stream from a local video URI.
     *
     * Your app must hold read permission. The stream retains the video's display aspect ratio and
     * preserves playback timing, sampling frames up to 30 fps. Dimensions respect model pixel-area
     * limits and four-pixel alignment. The generation canvas is resolved separately.
     *
     * @param uri A media URI your app can read.
     */
    suspend fun createLocalVideoStream(
        uri: Uri,
    ): RealtimeMediaStream {
        if (currentTrack != null) {
            throw XmaxError(
                XmaxErrorCode.INVALID_CONFIGURATION,
                "Stop the current local video stream before creating another one",
            )
        }

        var track: RealtimeVideoTrack? = null

        try {
            val configuration = mediaSourceController.prepare(uri)
            val localTrack = RealtimeVideoTrack(
                id = LOCAL_VIDEO_TRACK_ID,
                videoFormat = configuration.videoFormat,
            )
            track = localTrack
            VideoRenderRegistry.register(
                localTrack,
                VideoRenderBinding(
                    attachHandler = mediaSourceController::attachPreview,
                    detachHandler = mediaSourceController::detachPreview,
                ),
            )
            mediaSourceController.start()

            synchronized(stateLock) { activeTrack = localTrack }
            return RealtimeMediaStream(
                StreamID.LOCAL.value,
                localTrack,
            )
        } catch (
            error: Throwable,
        ) {
            cleanupAfterFailure(
                error,
                { mediaSourceController.stop() },
                { track?.let(VideoRenderRegistry::unregister) },
            )
            throw XmaxError.from(error)
        }
    }

    /**
     * Mutes or unmutes local preview without changing its stored volume.
     *
     * @param muted Whether audio is muted.
     */
    suspend fun setLocalAudioPreviewMuted(
        muted: Boolean,
    ) {
        if (currentTrack != null) mediaSourceController.setLocalAudioPreviewMuted(muted)
    }

    /**
     * Sets local preview volume from 0 to 1 without changing audio submitted to RTC.
     *
     * @param volume The playback volume, from 0 to 1.
     */
    suspend fun setLocalAudioVolume(
        volume: Float,
    ) {
        mediaSourceController.setLocalAudioVolume(volume)
    }

    /**
     * Stops the local file video stream.
     *
     * Other input sources are unaffected.
     */
    suspend fun stopLocalVideoStream() {
        val track = synchronized(stateLock) {
            activeTrack.also { activeTrack = null }
        }

        cleanupResources(
            { mediaSourceController.stop() },
            { track?.let { VideoRenderRegistry.binding(it)?.detach() } },
            { track?.let(VideoRenderRegistry::unregister) },
        )
    }

    /**
     * The local video track identifier.
     */
    private companion object {

        /**
         * The video track identifier for a local file.
         */
        const val LOCAL_VIDEO_TRACK_ID = "video0"
    }
}
